package org.futo.voiceinput.shared.util

import kotlin.math.pow

/**
 * Shared level-meter curve for the recognizer bubble (Boyboard).
 *
 * Both recognizers funnel into the same perceptual curve the whisper-path
 * [org.futo.voiceinput.shared.AudioRecognizer] introduced:
 * linear RMS -> (1 - 0.1^(24*rms)), clamped to 0..1. [AudioRecognizer] feeds
 * it raw linear RMS via [fromLinear]; SttRecognizer feeds the engine's
 * pre-gain dBFS level via [fromDb]. One curve, two input units — retune it
 * here, never per-recognizer, or the two bubbles animate differently.
 */
object MagnitudeCurve {
    /** Level-meter magnitude from linear RMS amplitude. */
    fun fromLinear(rms: Float): Float = curve(rms)

    /**
     * Level-meter magnitude from a dBFS level. SttRecognizer passes the
     * engine's pre-gain mic level (speech ~ -34..-49 dBFS, mic floor -100):
     * metering before SoftAgc, whose boost would otherwise peg the bubble
     * near full scale.
     */
    fun fromDb(db: Float): Float = curve(10.0f.pow(db / 20.0f))

    private fun curve(linear: Float): Float =
        (1.0f - 0.1f.pow(24.0f * linear)).coerceIn(0.0f, 1.0f)
}
