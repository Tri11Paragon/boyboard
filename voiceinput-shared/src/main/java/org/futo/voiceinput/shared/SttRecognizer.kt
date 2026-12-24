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
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.futo.voiceinput.shared.BuildConfig
import org.futo.voiceinput.shared.types.AudioRecognizerListener
import org.futo.voiceinput.shared.types.MagnitudeState
import org.futo.voiceinput.shared.ui.MicrophoneDeviceState
import org.futo.voiceinput.shared.util.MagnitudeCurve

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
 * Never-erase guarantee (the "text completely removed" bug): in TAP_STOP mode the
 * dictation's only Final arrives at stop, and a blank [finished] would make
 * ActionInputTransactionIME.commit("") clear the composing preview and insert nothing.
 * Two guards keep shown text from being erased: Finals are dropped only when judged
 * *silent* (the mic-floor tier, not the near-silent one that overlaps real quiet
 * speech), and an empty accumulation falls back to the last partial shown.
 *
 * The whisper [AudioRecognizer] is left in place (unused) so this swap is a clean
 * revert if the STT path needs it.
 *
 * NOTE: first cut — compiles clean, but mic/focus/BT-SCO/permission behaviour needs
 * on-device verification (see the Boyboard roadmap). The level-meter curve is the
 * most likely remaining tuning point.
 */
class SttRecognizer(
    private val context: Context,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val listener: AudioRecognizerListener,

    /**
     * Whether to take transient audio focus for the session (pauses media).
     * False keeps music playing — the mic hears it and quality drops. Same
     * setting the whisper path honors via RecordingSettings.requestAudioFocus
     * (the AUDIO_FOCUS key; surfaced as "Pause media while dictating").
     */
    private val requestAudioFocus: Boolean = true,

    /**
     * Recognition-language "Keyboard language" mode: supplies the IME's
     * current subtype locale, or null for Auto-detect / pinned modes (the
     * Marmalade store then decides via SpeechPrefs.languageFor, which reads
     * recognitionLanguage — a pin applies automatically; AUTO means detect).
     * Resolved per session in [startSession].
     */
    private val keyboardLocale: (() -> Locale?)? = null,

    /**
     * Boyboard: the session's personal-word bias — the app's BiasList
     * selected and encoded (sherpa "word :boost" lines), or null when the
     * feature is off (upstream behavior). Resolved per session in
     * [startSession], so list updates apply from the next dictation.
     */
    private val personalWords: (() -> String?)? = null,
) {
    private companion object {
        private const val TAG = "SttRecognizer"
    }

    private var sessionJob: Job? = null
    private val accumulated = StringBuilder()
    private var speechStarted = false

    /** Debug-only: count of Level events seen this session (see handleEvent). */
    private var levelCount = 0

    /**
     * The last [SttEvent.Partial] text forwarded, for the never-erase guard in
     * [emitFinished]: when the engine delivers no usable Final (NoSpeech, an empty
     * stop-time decode, a silence-judged one), the partial the user watched is
     * delivered instead of "".
     */
    private var lastPartial = ""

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
        if (requestAudioFocus) takeAudioFocus()
        accumulated.clear()
        speechStarted = false
        lastPartial = ""
        terminalEmitted = false

        val manager = BoyboardSpeech.manager()
        // Recognition language: a keyboard subtype hint per session only when
        // the app layer is in "Keyboard language" mode (keyboardLocale != null);
        // otherwise null lets the stored SpeechPrefs decide (pin or auto).
        // Upstream applies a request language via forRequestLanguage: it never
        // writes the stored choice, and routes/rebuilds the engine if needed.
        val sessionLanguage = keyboardLocale?.invoke()?.toLanguageTag()
        sessionJob = lifecycleScope.launch {
            try {
                manager.listen(
                    ListenSurface.KEYBOARD,
                    language = sessionLanguage,
                    hotwords = personalWords?.invoke(),
                ).collect { event ->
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

            is SttEvent.Level -> {
                // Boyboard debug: sample the level stream (1 per 100 ms is too many;
                // 1 per ~2 s is enough to prove the mic is alive and how loud).
                levelCount++
                if (BuildConfig.DEBUG && levelCount % 20 == 1) {
                    Log.d(TAG, "Level #$levelCount rmsDb=${event.rmsDb}")
                }
                listener.updateMagnitude(
                    dbToMagnitude(event.rmsDb),
                    if (speechStarted) MagnitudeState.TALKING else MagnitudeState.NOT_TALKED_YET,
                )
            }

            is SttEvent.SpeechStarted -> {
                if (BuildConfig.DEBUG) Log.d(TAG, "SpeechStarted")
                speechStarted = true
            }

            is SttEvent.SpeechEnded -> {
                if (BuildConfig.DEBUG) Log.d(TAG, "SpeechEnded")
                /* utterance boundary; Final carries the text */
            }

            is SttEvent.Partial -> {
                lastPartial = event.text
                listener.partialResult(event.text)
            }

            is SttEvent.Final -> {
                // Drop only Finals judged *silent*: below NearSilence.SILENT_THRESHOLD_DB
                // (-58 dBFS — digital silence or the mic floor), the tier where phantom
                // phrases from noise live (#57 measured every such phantom at or below
                // -60 dBFS, the quietest real speech at -49). Near-silent-but-audible
                // Finals (-50..-58 dBFS) are kept: that band overlaps real quiet speech
                // (calibration measured speech at -34..-49 dBFS), and in TAP_STOP mode
                // the stop-time Final is the dictation's only one — dropping it after the
                // user watched partials would deliver finished("") and erase the shown
                // text (the "text completely removed" bug).
                when {
                    event.text.isBlank() -> { /* nothing to keep */ }
                    event.silent -> Log.d(TAG, "Final dropped as silent: ${event.text.length} chars")
                    else -> {
                        if (event.nearSilent) Log.d(TAG, "Final kept despite near-silence: ${event.text.length} chars")
                        appendFinal(event.text)
                    }
                }
            }

            is SttEvent.TooSlow -> { /* engine-recommender signal; not a UI concern here */ }

            is SttEvent.NoSpeech -> { /* nothing kept; finish() delivers "", or the last partial if one was shown */ }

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
        var result = accumulated.toString().trim()
        if (result.isEmpty() && lastPartial.isNotBlank()) {
            // Never-erase guard: the engine delivered no usable Final (NoSpeech, an
            // empty stop-time decode, or a silent-judged one), but the user watched
            // partial text while speaking. Deliver the last partial instead of "":
            // committing "" would clear the composing preview and insert nothing.
            Log.i(TAG, "No Final text; delivering the last partial instead (never-erase guard)")
            result = lastPartial.trim()
        }
        listener.finished(result)
        sessionJob = null
    }

    // ---------------------------------------------------------------- helpers

    /**
     * [SttEvent.Level.rmsDb] is the pre-gain mic level in dBFS (speech ~ -34..-49,
     * floor -100) — Boyboard's StreamingSession fix meters it before SoftAgc, whose
     * boost would otherwise peg the circle near full scale. The dB->magnitude curve
     * is the whisper path's, shared in [MagnitudeCurve] so both bubbles animate
     * consistently and retune together. Tuning point for on-device feel.
     */
    private fun dbToMagnitude(db: Float): Float = MagnitudeCurve.fromDb(db)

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

    private fun takeAudioFocus() {
        abandonAudioFocus()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .build()
            audioManager.requestAudioFocus(focusRequest!!)
        } catch (e: Exception) {
            Log.w(TAG, "Audio focus request failed", e)
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            focusRequest?.let {
                (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(it)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Audio focus abandon failed", e)
        }
        focusRequest = null
    }
}