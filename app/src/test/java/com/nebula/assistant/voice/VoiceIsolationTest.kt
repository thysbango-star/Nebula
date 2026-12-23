package com.nebula.assistant.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Voice isolation on synthetic audio: a voice in room noise passes and gets cleaner; noise alone is rejected. */
class VoiceIsolationTest {
    private val rate = 16000
    private fun noise(n: Int, amp: Float, r: Random) = FloatArray(n) { (r.nextFloat() * 2 - 1) * amp }
    /** A voice-like signal: a 140 Hz buzz with harmonics, in syllable-sized bursts. */
    private fun voice(n: Int, amp: Float) = FloatArray(n) { i ->
        val t = i.toFloat() / rate
        val env = if (((t * 4).toInt() % 2) == 0) 1f else 0.1f
        var v = 0f; for (h in 1..8) v += sin(2 * PI * 140 * h * t).toFloat() / h
        v * amp * env * 0.5f
    }
    private fun pcm(x: FloatArray) = ShortArray(x.size) { (x[it] * 32768f).toInt().coerceIn(-32768, 32767).toShort() }
    private fun rms(s: ShortArray, from: Int, to: Int): Double { var e = 0.0; for (i in from until to) e += s[i] * s[i].toDouble(); return kotlin.math.sqrt(e / (to - from)) }

    @Test fun voiceInNoiseIsClearAndCleaner() {
        val r = Random(1); val n = rate * 3
        val lead = rate / 2  // half a second of room noise before the voice
        val v = voice(n, 0.3f); for (i in 0 until lead) v[i] = 0f
        val mix = noise(n, 0.03f, r).also { for (i in it.indices) it[i] += v[i] }
        val out = VoiceIsolation.clean(pcm(mix), n, rate)
        assertTrue("voice should be clear: ${out.quality}", out.quality.clear)
        // the noise-only lead-in (trimmed to ≤150 ms padding) should now be much quieter than the input noise
        val inNoise = rms(pcm(mix), 0, lead / 2)
        val outLead = rms(out.pcm, 0, minOf(out.pcm.size, rate / 20))
        assertTrue("noise reduced: in=$inNoise out=$outLead", outLead < inNoise * 0.7)
    }

    @Test fun noiseAloneIsRejected() {
        val n = rate * 2
        val out = VoiceIsolation.clean(pcm(noise(n, 0.05f, Random(2))), n, rate)
        assertFalse("noise must not count as speech: ${out.quality}", out.quality.clear)
    }

    @Test fun wrongScriptIsCaught() {
        assertTrue(Lang.wrongScript("你好，我想要", "en"))
        assertFalse(Lang.wrongScript("Set an alarm for seven", "en"))
        assertFalse(Lang.wrongScript("Café au lait, s'il vous plaît", "en"))
    }
}
