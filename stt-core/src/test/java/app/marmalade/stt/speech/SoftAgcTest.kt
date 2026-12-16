package app.marmalade.stt.speech

import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [SoftAgc] on synthesized hops, and its wiring into the session (the same cases as the harness's test). */
class SoftAgcTest {

    private fun noise(dbfs: Double, seed: Int): FloatArray {
        val rng = Random(seed)
        val amplitude = Math.pow(10.0, dbfs / 20.0) * Math.sqrt(3.0) // uniform noise: RMS = amplitude / sqrt(3)
        return FloatArray(HOP) { ((rng.nextDouble() * 2 - 1) * amplitude).toFloat() }
    }

    private fun gainDb(before: FloatArray, after: FloatArray) =
        NearSilence.rmsDb(after) - NearSilence.rmsDb(before)

    @Test
    fun `quiet input gets the full 30 dB from the first hop`() {
        val quiet = noise(-60.0, 1)
        assertEquals(30f, gainDb(quiet, SoftAgc().process(quiet.copyOf())), 0.01f)
    }

    @Test
    fun `speech louder than the target is left alone, and a loud hop is never over-amplified`() {
        val agc = SoftAgc()
        agc.process(noise(-60.0, 2)) // full gain
        val loud = noise(-15.0, 3)
        assertArrayEquals(loud, agc.process(loud.copyOf()), 0f)
    }

    @Test
    fun `after loud speech the gain comes back slowly`() {
        val agc = SoftAgc()
        agc.process(noise(-15.0, 4))
        val quiet = noise(-60.0, 5)
        // 100 ms later the envelope has released 0.3 dB: the target is still below it.
        assertEquals(0f, gainDb(quiet, agc.process(quiet.copyOf())), 0.01f)
    }

    @Test
    fun `the gain never pushes a peak above -1 dBFS`() {
        val spiky = FloatArray(HOP).also { it[5] = 0.05f } // low RMS, -26 dBFS peak
        val out = SoftAgc().process(spiky)
        assertTrue(out.maxOf { abs(it) } <= Math.pow(10.0, -1 / 20.0).toFloat() + 1e-6f)
    }

    @Test
    fun `the session applies it only when the mic has no platform AGC`() = runTest(timeout = TEST_TIMEOUT) {
        // Boyboard: SttEvent.Level meters the pre-gain hop (the keyboard's level circle
        // follows the user's voice, not SoftAgc's boost), so the gain is observed on the
        // model's audio path — what the session feeds the VAD — instead of on the levels.
        suspend fun run(hasPlatformAgc: Boolean): Pair<List<Float>, List<Float>> {
            lateinit var s: StreamingSession
            val vad = RecordingVad()
            val mic = FakeMic(List(3) { quietHop }, afterScript = { s.stop() }, hasPlatformAgc = hasPlatformAgc)
            s = StreamingSession(FakeTranscriber(listOf("x")), vad, options = SessionOptions(), openMic = { _, _ -> mic })
            val events = s.run().toList()
            return events.filterIsInstance<SttEvent.Level>().map { it.rmsDb } to vad.fed.map { NearSilence.rmsDb(it) }
        }

        val (plainLevels, plainFed) = run(hasPlatformAgc = true)
        val (softLevels, softFed) = run(hasPlatformAgc = false)
        // The meter reads the pre-gain hop — the same level either way.
        assertEquals(3, plainLevels.size)
        assertEquals(3, softLevels.size)
        for ((plain, soft) in plainLevels.zip(softLevels)) assertEquals(plain, soft, 0.01f)
        // The model path, however, gets the gain: the full 30 dB on the quiet script.
        assertEquals(plainFed.size, softFed.size)
        assertTrue(softFed.isNotEmpty())
        for ((plain, gained) in plainFed.zip(softFed)) assertEquals(30f, gained - plain, 0.5f)
    }
}

/** A [SpeechVad] that records every window the session feeds it — the model's audio path. */
private class RecordingVad : SpeechVad {
    val fed = mutableListOf<FloatArray>()

    override fun acceptWaveform(samples: FloatArray) {
        fed += samples.copyOf()
    }

    override fun isSpeechDetected() = false
    override fun empty() = true
    override fun front(): VadSegment = throw UnsupportedOperationException()
    override fun pop() = Unit
    override fun flush() = Unit
    override fun reset() = Unit
    override fun release() = Unit
}
