package com.nebula.assistant.voice

import android.media.AudioRecord
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Voice isolation: help Nebula hear *you*, not the room.
 *
 * 1. At the microphone: the phone's own noise suppression, echo cancelling and gain control where it has them, and on
 *    Android 10+ the microphone pointed towards the person holding the phone, with a narrower pickup.
 * 2. On what was recorded, before anything is sent: rumble and hum removed (high-pass), steady background noise
 *    (fans, traffic, TV hiss) taken out bin by bin from a noise profile learned in the quiet parts (spectral gating),
 *    and the silence trimmed from both ends.
 * 3. A quality check: if there's too little clear speech (a cough, a mumble, the TV), Nebula says it didn't catch that
 *    instead of sending noise to the transcriber — which is what made it "hear" words in the wrong language.
 */
object VoiceIsolation {

    /** Turns on the phone's own voice processing for this recording. Call [release] on the result when done. */
    fun attach(rec: AudioRecord): AutoCloseable {
        val fx = mutableListOf<android.media.audiofx.AudioEffect>()
        val id = rec.audioSessionId
        if (NoiseSuppressor.isAvailable()) runCatching { NoiseSuppressor.create(id)?.apply { enabled = true }?.let(fx::add) }
        if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(id)?.apply { enabled = true }?.let(fx::add) }
        if (AutomaticGainControl.isAvailable()) runCatching { AutomaticGainControl.create(id)?.apply { enabled = true }?.let(fx::add) }
        if (Build.VERSION.SDK_INT >= 29) runCatching {
            rec.setPreferredMicrophoneDirection(1 /* MicrophoneDirection.MIC_DIRECTION_TOWARDS_USER */)
            rec.setPreferredMicrophoneFieldDimension(0.4f)   // narrower pickup, towards the speaker
        }
        return AutoCloseable { fx.forEach { runCatching { it.release() } } }
    }

    data class Quality(val voicedMs: Int, val snrDb: Float) {
        /** Enough clear speech to be worth transcribing. */
        val clear get() = voicedMs >= 260 && snrDb >= 6f
    }

    class Result(val pcm: ShortArray, val quality: Quality)

    /** Cleans [n] samples of 16-bit mono [pcm] at [rate] Hz. Never makes speech quieter than it was. */
    fun clean(pcm: ShortArray, n: Int, rate: Int): Result {
        if (n < rate / 10) return Result(pcm.copyOf(n), Quality(0, 0f))
        val x = FloatArray(n) { pcm[it] / 32768f }
        highPass(x, rate, 90f)

        // ---- spectral gating (STFT, Hann, 50% overlap)
        val N = 512; val hop = N / 2
        val win = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
        val frames = max(1, (n - N) / hop + 1)
        val bins = N / 2 + 1
        val re = FloatArray(N); val im = FloatArray(N)
        val mags = Array(frames) { FloatArray(bins) }
        val energy = FloatArray(frames)
        for (f in 0 until frames) {
            val o = f * hop
            for (i in 0 until N) { re[i] = (if (o + i < n) x[o + i] else 0f) * win[i]; im[i] = 0f }
            fft(re, im)
            var e = 0f
            for (b in 0 until bins) { val m = sqrt(re[b] * re[b] + im[b] * im[b]); mags[f][b] = m; e += m * m }
            energy[f] = e
        }
        // noise profile: the average spectrum of the quietest 15% of frames
        val order = energy.indices.sortedBy { energy[it] }
        val quiet = order.take(max(2, frames * 15 / 100))
        val noise = FloatArray(bins)
        for (f in quiet) for (b in 0 until bins) noise[b] += mags[f][b] / quiet.size
        val noiseE = quiet.map { energy[it] }.average().toFloat().coerceAtLeast(1e-9f)

        // gains with a floor (never fully silences — keeps voices natural) and smoothing across time
        val out = FloatArray(n + N)
        val norm = FloatArray(n + N)
        val prev = FloatArray(bins) { 1f }
        var voicedFrames = 0; var voicedE = 0.0
        for (f in 0 until frames) {
            val o = f * hop
            for (i in 0 until N) { re[i] = (if (o + i < n) x[o + i] else 0f) * win[i]; im[i] = 0f }
            fft(re, im)
            for (b in 0 until bins) {
                val m = mags[f][b].coerceAtLeast(1e-9f)
                val ratio = 1.6f * noise[b] / m
                var g = (1f - ratio * ratio).coerceIn(0.10f, 1f)
                g = 0.6f * g + 0.4f * prev[b]; prev[b] = g
                re[b] *= g; im[b] *= g
                if (b in 1 until N / 2) { re[N - b] = re[b]; im[N - b] = -im[b] }
            }
            ifft(re, im)
            for (i in 0 until N) { out[o + i] += re[i] * win[i]; norm[o + i] += win[i] * win[i] }
            // speech-ish: clearly above the noise in the voice band
            if (energy[f] > noiseE * 4f) { voicedFrames++; voicedE += energy[f] }
        }
        for (i in 0 until n) if (norm[i] > 1e-6f) out[i] /= norm[i]

        // ---- trim silence at both ends (keep 150 ms either side of the speech)
        val frameMs = hop * 1000f / rate
        val firstV = energy.indexOfFirst { it > noiseE * 4f }
        val lastV = energy.indexOfLast { it > noiseE * 4f }
        val pad = (150 / frameMs).toInt()
        val from = if (firstV < 0) 0 else max(0, (firstV - pad) * hop)
        val to = if (lastV < 0) n else minOf(n, (lastV + pad) * hop + N)
        val cleaned = ShortArray(max(0, to - from)) { (out[from + it] * 32768f).toInt().coerceIn(-32768, 32767).toShort() }

        val snr = if (voicedFrames == 0) 0f else (10 * log10((voicedE / voicedFrames) / noiseE)).toFloat()
        return Result(cleaned, Quality((voicedFrames * frameMs).toInt(), snr))
    }

    /** Second-order Butterworth high-pass, in place. */
    private fun highPass(x: FloatArray, rate: Int, cutoff: Float) {
        val w0 = 2 * PI * cutoff / rate; val q = 0.7071
        val a = sin(w0) / (2 * q); val c = cos(w0)
        val b0 = (1 + c) / 2; val b1 = -(1 + c); val b2 = (1 + c) / 2
        val a0 = 1 + a; val a1 = -2 * c; val a2 = 1 - a
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        for (i in x.indices) {
            val x0 = x[i].toDouble()
            val y0 = (b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2) / a0
            x2 = x1; x1 = x0; y2 = y1; y1 = y0; x[i] = y0.toFloat()
        }
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val ar = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val ai = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k + len / 2] = re[i + k] - ar; im[i + k + len / 2] = im[i + k] - ai
                    re[i + k] += ar; im[i + k] += ai
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun ifft(re: FloatArray, im: FloatArray) {
        for (i in im.indices) im[i] = -im[i]
        fft(re, im)
        val n = re.size
        for (i in re.indices) { re[i] /= n; im[i] = -im[i] / n }
    }
}

/**
 * The language Nebula listens and answers in. Defaults to the phone's language. A transcript in a different script
 * (say, Chinese characters when you speak English) is treated as "didn't catch that", not as a reason to switch.
 */
object Lang {
    fun code(pref: String): String = pref.ifBlank { Locale.getDefault().language }.ifBlank { "en" }
    fun name(pref: String): String = Locale(code(pref)).getDisplayLanguage(Locale.ENGLISH).ifBlank { "English" }

    /** Gemini Live's BCP-47 code for a language (Live supports a fixed set; English defaults to en-US). */
    fun liveCode(pref: String): String = when (code(pref)) {
        "en" -> "en-US"; "de" -> "de-DE"; "es" -> "es-US"; "fr" -> "fr-FR"; "hi" -> "hi-IN"; "pt" -> "pt-BR"
        "ar" -> "ar-EG"; "id" -> "id-ID"; "it" -> "it-IT"; "ja" -> "ja-JP"; "ko" -> "ko-KR"; "ru" -> "ru-RU"
        "nl" -> "nl-NL"; "pl" -> "pl-PL"; "th" -> "th-TH"; "tr" -> "tr-TR"; "vi" -> "vi-VN"; "ro" -> "ro-RO"
        "uk" -> "uk-UA"; "bn" -> "bn-BD"; "mr" -> "mr-IN"; "ta" -> "ta-IN"; "te" -> "te-IN"
        else -> "en-US"
    }

    private enum class Script { LATIN, CJK, CYRILLIC, ARABIC, DEVANAGARI, OTHER }
    private fun scriptOf(lang: String) = when (lang) {
        "zh", "ja", "ko" -> Script.CJK; "ru", "uk", "bg", "sr" -> Script.CYRILLIC; "ar", "fa", "ur" -> Script.ARABIC
        "hi", "mr", "ne" -> Script.DEVANAGARI; "th", "bn", "ta", "te", "el", "he" -> Script.OTHER; else -> Script.LATIN
    }
    private fun scriptOf(c: Char): Script? = when (Character.UnicodeBlock.of(c)) {
        null -> null
        Character.UnicodeBlock.BASIC_LATIN, Character.UnicodeBlock.LATIN_1_SUPPLEMENT, Character.UnicodeBlock.LATIN_EXTENDED_A,
        Character.UnicodeBlock.LATIN_EXTENDED_B, Character.UnicodeBlock.LATIN_EXTENDED_ADDITIONAL -> if (c.isLetter()) Script.LATIN else null
        Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS, Character.UnicodeBlock.HIRAGANA, Character.UnicodeBlock.KATAKANA,
        Character.UnicodeBlock.HANGUL_SYLLABLES, Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION -> Script.CJK
        Character.UnicodeBlock.CYRILLIC -> Script.CYRILLIC
        Character.UnicodeBlock.ARABIC -> Script.ARABIC
        Character.UnicodeBlock.DEVANAGARI -> Script.DEVANAGARI
        else -> if (c.isLetter()) Script.OTHER else null
    }

    /** True when the transcript is mostly in a different writing system from the user's language. */
    fun wrongScript(text: String, pref: String): Boolean {
        val want = scriptOf(code(pref))
        var letters = 0; var other = 0
        for (ch in text) { val s = scriptOf(ch) ?: continue; letters++; if (s != want) other++ }
        return letters >= 2 && other * 10 > letters * 3   // more than 30% in another script
    }

    /** The rule every Nebula prompt carries. */
    fun rule(pref: String): String {
        val n = name(pref)
        return "- Language: always reply in $n. Only switch if the user clearly speaks or writes a whole message in another language. " +
            "Never switch because of a short, garbled or unclear transcript — if what you received looks garbled or is in an unexpected language, " +
            "ask them in $n to say it again."
    }
}
