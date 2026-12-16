package org.futo.voiceinput.shared

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.lifecycle.LifecycleCoroutineScope
import app.marmalade.stt.speech.ListenSurface
import app.marmalade.stt.speech.SttErrorKind
import app.marmalade.stt.speech.SttEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.futo.voiceinput.shared.types.AudioRecognizerListener
import org.futo.voiceinput.shared.types.MagnitudeState
import org.futo.voiceinput.shared.ui.MicrophoneDeviceState
import kotlin.math.pow

/**
 * Boyboard: drives the embedded Marmalade STT engine through FUTO's voice-input
 * seam. It mirrors [AudioRecognizer]'s public surface (start/finish/cancel/reset/
 * openPermissionSettings) and its [AudioRecognizerListener] contract, but instead of
 * whisper.cpp + a hand-rolled AudioRecord loop it collects
 * [SpeechEngineManager.listen][app.marmalade.stt.speech.SpeechEngineManager.listen]
 * on the [ListenSurface.KEYBOARD] surface — the engine opens the mic, runs VAD and
 * decoding, and streams [SttEvent]s, which are mapped onto the listener here.
 *
 * Session model (tap-to-stop, as ListenSurface.KEYBOARD defaults):
 *  - [start] requests the mic permission, then begins collecting the session flow.
 *  - each completed utterance arrives as [SttEvent.Final] and is accumulated; live
 *    [SttEvent.Partial]s are forwarded for the inline preview.
 *  - [finish] (tap-to-stop) calls [SpeechEngineManager.stop], which flushes the VAD
 *    and decodes the in-progress utterance; when the flow completes the accumulated
 *    text is delivered via [AudioRecognizerListener.finished].
 *  - [cancel] tears the session down and delivers [AudioRecognizerListener.cancelled].
 *
 * The whisper [AudioRecognizer] is left in place (unused) so this swap is a clean
 * revert if the STT path needs it.
 *
 * NOTE: first cut — compiles clean, but mic/focus/BT-SCO/permission behaviour needs
 * on-device verification (see the Boyboard roadmap). The level-meter curve and the
 * near/silent-final filtering are the most likely tuning points.
 */
class SttRecognizer(
    private val context: Context,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val listener: AudioRecognizerListener,
) {
    private companion object {
        private const val TAG = "SttRecognizer"
    }

    private var sessionJob: Job? = null
    private val accumulated = StringBuilder()
    private var speechStarted = false
    /** True once a terminal listener callback (finished/cancelled/load-failed) has fired. */
    private var terminalEmitted = false
    private var focusRequest: AudioFocusRequest? = null

    // ---------------------------------------------------------------- lifecycle

    fun start() {
        listener.loading()
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            listener.needPermission { granted -> if (granted) startSession() }
        } else {
            startSession()
        }
    }

    /** Tap-to-stop: flush the VAD + decode the in-progress utterance, then deliver. */
    fun finish() {
        if (sessionJob == null || terminalEmitted) return
        BoyboardSpeech.manager().stop()
    }

    fun cancel() {
        reset()
        listener.cancelled()
    }

    fun reset() {
        if (!terminalEmitted) terminalEmitted = true // stop a pending finish from emitting
        sessionJob?.cancel()
        sessionJob = null
        accumulated.clear()
        speechStarted = false
        abandonAudioFocus()
    }

    fun openPermissionSettings() {
        val micPermissionRequester = Intent().apply {
            setClassName(context, "org.futo.inputmethod.latin.MicPermissionActivity")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        context.startActivity(micPermissionRequester)
        cancel()
    }

    // ---------------------------------------------------------------- session

    private fun startSession() {
        // A fresh session supersedes any previous one.
        sessionJob?.cancel()
        requestAudioFocus()
        accumulated.clear()
        speechStarted = false
        terminalEmitted = false

        val manager = BoyboardSpeech.manager()
        sessionJob = lifecycleScope.launch {
            try {
                manager.listen(ListenSurface.KEYBOARD).collect { event ->
                    // The engine may emit from a worker thread; listener callbacks drive
                    // Compose state, so hop to the main thread.
                    withContext(Dispatchers.Main.immediate) { handleEvent(event) }
                }
                // Flow completed (tap-stop flush finished, or a natural end): deliver.
                emitFinished()
            } catch (e: CancellationException) {
                // cancel()/reset() already delivered listener.cancelled().
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Speech session failed", e)
                if (!terminalEmitted) {
                    terminalEmitted = true
                    abandonAudioFocus()
                    listener.modelLoadingFailed()
                }
            }
        }
    }

    private fun handleEvent(event: SttEvent) {
        when (event) {
            is SttEvent.Listening -> listener.recordingStarted(defaultMicDevice())

            is SttEvent.Ready -> { /* model loaded; nothing for the listener yet */ }

            is SttEvent.Level -> listener.updateMagnitude(
                dbToMagnitude(event.rmsDb),
                if (speechStarted) MagnitudeState.TALKING else MagnitudeState.NOT_TALKED_YET,
            )

            is SttEvent.SpeechStarted -> speechStarted = true

            is SttEvent.SpeechEnded -> { /* utterance boundary; Final carries the text */ }

            is SttEvent.Partial -> listener.partialResult(event.text)

            is SttEvent.Final -> {
                // Drop near-silent / silent segments (room noise, mic floor) so phantoms
                // never reach the accumulated dictation; keep real words.
                if (event.text.isNotBlank() && !event.nearSilent && !event.silent) {
                    appendFinal(event.text)
                }
            }

            is SttEvent.TooSlow -> { /* engine-recommender signal; not a UI concern here */ }

            is SttEvent.NoSpeech -> { /* nothing spoken; finish() will deliver "" */ }

            is SttEvent.CatchingUp -> { /* engine lagging the mic; partials batched */ }

            is SttEvent.Error -> {
                Log.w(TAG, "Engine error (${event.kind}): ${event.message}")
                if (!terminalEmitted) {
                    terminalEmitted = true
                    abandonAudioFocus()
                    when (event.kind) {
                        // A missing/unloadable model or an unusable mic is the
                        // RecognizerView "model error" path (offers Settings).
                        SttErrorKind.MODEL, SttErrorKind.MIC -> listener.modelLoadingFailed()
                        // Transient: recognition failed or the engine was busy.
                        SttErrorKind.RECOGNITION, SttErrorKind.BUSY -> listener.cancelled()
                    }
                }
                sessionJob = null
            }
        }
    }

    private fun appendFinal(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        if (accumulated.isNotEmpty()) accumulated.append(' ')
        accumulated.append(trimmed)
    }

    private fun emitFinished() {
        if (terminalEmitted) return
        terminalEmitted = true
        abandonAudioFocus()
        listener.finished(accumulated.toString().trim())
        sessionJob = null
    }

    // ---------------------------------------------------------------- helpers

    /**
     * [SttEvent.Level.rmsDb] is the pre-gain mic level in dBFS (speech ~ -34..-49,
     * floor -100) — Boyboard's StreamingSession fix meters it before SoftAgc, whose
     * boost would otherwise peg the circle near full scale. Convert to linear RMS and
     * apply the same perceptual curve the whisper path used so the bubble animates
     * consistently. Tuning point for on-device feel.
     */
    private fun dbToMagnitude(db: Float): Float {
        val linear = 10.0f.pow(db / 20.0f)
        return (1.0f - 0.1f.pow(24.0f * linear)).coerceIn(0.0f, 1.0f)
    }

    /**
     * stt-core owns the mic, so there is no device to report; a neutral state keeps
     * the RecognizerView bubble working (no Bluetooth toggle offered).
     */
    private fun defaultMicDevice() = MicrophoneDeviceState(
        bluetoothAvailable = false,
        bluetoothActive = false,
        bluetoothPreferredByUser = false,
        setBluetooth = { },
        deviceName = "",
    )

    private fun requestAudioFocus() {
        abandonAudioFocus()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .build()
            audioManager.requestAudioFocus(focusRequest!!)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            focusRequest?.let {
                (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(it)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        focusRequest = null
    }
}