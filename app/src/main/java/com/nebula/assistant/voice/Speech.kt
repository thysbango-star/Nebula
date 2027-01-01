package com.nebula.assistant.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.nebula.assistant.data.NebulaPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Hearing for the voice session: Gemini transcribes when its key is set; otherwise Whisper, on OpenAI or on Groq
 * (the brain's key), so a Groq key alone is enough to talk to Nebula.
 */
object Hearing {
    private const val GROQ_WHISPER = "whisper-large-v3-turbo"

    /** 16 kHz WAV → text. Throws with a speakable message on failure. */
    suspend fun transcribe(prefs: NebulaPrefs, wav: ByteArray, attempt: Int = 0, coaching: Boolean = false): String = withContext(Dispatchers.IO) {
        val gemini = NebulaPrefs.cleanKey(prefs.geminiKey)
        val openai = NebulaPrefs.cleanKey(prefs.openaiKey)
        val groq = NebulaPrefs.cleanKey(prefs.groqKey)
        if (gemini.isEmpty() && openai.isEmpty() && groq.isEmpty()) throw IllegalStateException("I need my AI key first. Add your Groq key in Nebula's settings.")
        // Groq's Whisper hears first: it answers in about a second. Gemini, then OpenAI, step in if it can't.
        val ears = buildList<() -> String> {
            if (groq.isNotEmpty()) add { whisper(prefs, groq, wav, coaching, GROQ_BASE, GROQ_WHISPER) }
            if (gemini.isNotEmpty()) add { gemini(prefs, gemini, wav, coaching) }
            if (openai.isNotEmpty()) add { whisper(prefs, openai, wav, coaching) }
        }.let { if (attempt == 0) it else it.take(1) }
        var last: Exception = IllegalStateException("Sorry, I didn't catch that. Say it again?")
        for (hear in ears) {
            try {
                val t = hear()
                // Unclear, or in a different writing system from the user's language: treat it as "didn't catch that".
                return@withContext if (t.contains("[unclear]", ignoreCase = true) || Lang.wrongScript(t, prefs.voiceLanguage)) "" else t
            } catch (e: java.net.UnknownHostException) { throw IllegalStateException("I can't reach the internet right now.")
            } catch (e: IllegalStateException) { last = e
            } catch (e: java.io.IOException) {
                // A slow or dropped connection moves on to the next ear instead of ending the turn with "timeout".
                last = IllegalStateException("Sorry, I couldn't hear that in time. Say it again?")
            }
        }
        throw last
    }

    private fun gemini(prefs: NebulaPrefs, key: String, wav: ByteArray, coaching: Boolean): String {
        val hint = if (prefs.userName.isNotBlank() && !coaching) " The speaker's name is ${prefs.userName}; spell it that way." else ""
        val body = JSONObject().put("contents", org.json.JSONArray().put(JSONObject().put("role", "user").put("parts", org.json.JSONArray()
            .put(JSONObject().put("text", "Transcribe exactly what is said in this recording. The speaker talks in ${Lang.name(prefs.voiceLanguage)}: " +
                "write it in ${Lang.name(prefs.voiceLanguage)}. Only use another language if a whole, clearly spoken sentence is in it. Never translate. " +
                "If the speech is unclear, mumbled, cut off or just noise, reply with exactly [unclear] instead of guessing. " +
                "Reply with only the words, no quotes or notes. If nobody speaks, reply with nothing.$hint"))
            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "audio/wav").put("data", android.util.Base64.encodeToString(wav, android.util.Base64.NO_WRAP)))))))
            .put("generationConfig", JSONObject().put("temperature", 0))
        val c = (URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 10_000; readTimeout = 30_000
            setRequestProperty("x-goog-api-key", key); setRequestProperty("Content-Type", "application/json")
        }
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        c.disconnect()
        if (code !in 200..299) throw IllegalStateException(when (code) { 400, 401, 403 -> "My Gemini key isn't working. Check it in Settings."; else -> "Sorry, I didn't catch that. Say it again?" })
        val parts = runCatching { JSONObject(text).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts") }.getOrNull()
            ?: return ""
        return (0 until parts.length()).joinToString("") { parts.optJSONObject(it)?.optString("text").orEmpty() }.trim().trim('"')
    }

    private const val GROQ_BASE = "https://api.groq.com/openai/v1"

    private fun whisper(prefs: NebulaPrefs, key: String, wav: ByteArray, coaching: Boolean,
                        base: String = "https://api.openai.com/v1", model: String = "whisper-1"): String {
        val boundary = "nebula${System.nanoTime()}"
        val body = ByteArrayOutputStream()
        fun field(name: String, value: String) = body.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
        field("model", model); field("response_format", "json"); field("temperature", "0")
        field("language", Lang.code(prefs.voiceLanguage))
        if (prefs.userName.isNotBlank() && !coaching) field("prompt", "My name is ${prefs.userName}.")
        body.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\nContent-Type: audio/wav\r\n\r\n".toByteArray())
        body.write(wav); body.write("\r\n--$boundary--\r\n".toByteArray())
        val c = (URL("$base/audio/transcriptions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 10_000; readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer $key"); setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        c.disconnect()
        if (code in 200..299) return JSONObject(text).optString("text").trim()
        throw IllegalStateException(if (code == 401) "My ${if (base.contains("groq")) "Groq" else "OpenAI"} key isn't working." else "Sorry, I didn't catch that. Say it again?")
    }
}

/**
 * Nebula's voice. "eleven" = ElevenLabs (the default: clean, sophisticated voices; needs their key),
 * "gemini" = the natural Gemini voice (same as Live), "system" = the phone's voice.
 * ElevenLabs falls back to the Gemini voice, then the phone's voice, so Nebula never goes silent.
 */
class Speaker(private val context: Context) : TextToSpeech.OnInitListener {
    private val prefs = NebulaPrefs(context)
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var player: MediaPlayer? = null
    @Volatile private var stopped = false
    /** Last cloud-voice problem, shown in Settings so the user knows why it fell back. */
    var lastProblem: String? = null; private set
    @Volatile private var lastCode = 0
    /** The sentence(s) being spoken right now — so an interruption knows what you cut in on. */
    @Volatile var saying: String = ""; private set

    fun init() { if (tts == null) tts = TextToSpeech(context, this) }
    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.setLanguage(Locale.getDefault())
            tts?.setSpeechRate(1.03f); ttsReady = true
        }
    }

    fun stop() { stopped = true; forgetWarm(); runCatching { player?.stop() }; player?.release(); player = null; tts?.stop() }
    fun release() { stop(); tts?.shutdown(); tts = null; warmScope.cancel() }

    /** The voice for the reply's first sentence, made while the rest of the reply is still being written. */
    private val warm = java.util.concurrent.ConcurrentHashMap<String, Deferred<Pair<ByteArray, String>?>>()
    private val warmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun engineNow() = prefs.voiceEngine.let { if (it == "eleven" && prefs.elevenKey.isBlank()) "gemini" else it }

    /** Starts making the voice for [sentence] now, so speaking can begin the moment the answer is ready. Once per reply. */
    fun prewarm(sentence: String) {
        val s = sentence.trim()
        if (s.length < 8 || warm.isNotEmpty()) return
        val engine = engineNow()
        val make: (String) -> Pair<ByteArray, String>? = when (engine) {
            "eleven" -> this::elevenChunk
            "gemini" -> this::geminiChunk
            else -> return
        }
        warm["$engine|$s"] = warmScope.async { runCatching { make(s) }.getOrNull() }
    }

    private fun forgetWarm() { warm.values.forEach { it.cancel() }; warm.clear() }

    /** Speaks [text]; [onLevel] gets a gentle 0..1 pulse for animations. Returns when finished. */
    suspend fun speak(text: String, onLevel: (Float) -> Unit = {}) {
        stopped = false; saying = ""
        if (text.isBlank()) return
        // Nebula's voice: ElevenLabs when its key is set (Gemini's voice otherwise, and as the backup).
        val engine = engineNow()
        try {
            val ok = when (engine) {
                "eleven" -> cloud(text, onLevel, "eleven") { elevenChunk(it) } || (prefs.geminiKey.isNotBlank() && cloud(text, onLevel, "gemini") { geminiChunk(it) })
                "gemini" -> cloud(text, onLevel, "gemini") { geminiChunk(it) }
                else -> false
            }
            if (!ok && !stopped) system(text)
        } finally { forgetWarm() }
    }

    private suspend fun cloud(text: String, onLevel: (Float) -> Unit, engine: String, fetch: suspend (String) -> Pair<ByteArray, String>?): Boolean {
        // The first sentence on its own: a short clip is made in a second, so Nebula starts talking sooner.
        val chunks = speechChunks(text)
        if (chunks.isEmpty()) return true
        // Fetch the next chunk while the current one plays, so there's no gap.
        // Network calls must never run on the main thread (Android refuses them, and we'd fall back to the phone voice).
        val ready = warm.remove("$engine|${chunks.first()}")?.let { runCatching { it.await() }.getOrNull() }
        var next: Pair<ByteArray, String>? = ready ?: withContext(Dispatchers.IO) { fetch(chunks.first()) } ?: return false
        for (i in chunks.indices) {
            if (stopped) return true
            val cur = next ?: return i > 0
            next = null
            saying = chunks[i]
            val prefetch = if (i + 1 < chunks.size) kotlinx.coroutines.coroutineScope {
                val d = async(Dispatchers.IO) { fetch(chunks[i + 1]) }
                play(cur, onLevel); d.await()
            } else { play(cur, onLevel); null }
            next = prefetch
            if (i + 1 < chunks.size && next == null) return true // spoke what we could
        }
        return true
    }

    private suspend fun play(audio: Pair<ByteArray, String>, onLevel: (Float) -> Unit) {
        val f = File(context.cacheDir, "nebula_voice_${System.nanoTime()}.${audio.second}")
        f.writeBytes(audio.first)
        // How loud Nebula's voice is at each moment, so the island's light moves with what you hear.
        val env = if (audio.second == "wav") VoiceEnvelope.fromWav(audio.first) else null
        try { kotlinx.coroutines.coroutineScope {
            val meter = launch {
                var vis: android.media.audiofx.Visualizer? = null
                try {
                    while (true) {
                        delay(33)
                        val mp = player ?: continue
                        val playing = runCatching { mp.isPlaying }.getOrDefault(false)
                        if (!playing) continue
                        if (env != null) {
                            onLevel(env.at(runCatching { mp.currentPosition }.getOrDefault(0)))
                        } else {
                            // Not WAV (ElevenLabs mp3): read the output itself, if the phone allows it.
                            if (vis == null) vis = runCatching {
                                android.media.audiofx.Visualizer(mp.audioSessionId).apply {
                                    captureSize = android.media.audiofx.Visualizer.getCaptureSizeRange()[0].coerceAtLeast(128); enabled = true
                                }
                            }.getOrNull()
                            val wave = vis?.let { v -> ByteArray(v.captureSize).also { runCatching { v.getWaveForm(it) } } }
                            onLevel(if (wave != null) VoiceEnvelope.levelU8(wave) else 0f)
                        }
                    }
                } finally { runCatching { vis?.release() } }
            }
            try {
            suspendCancellableCoroutine { cont ->
                val mp = MediaPlayer()
                player = mp
                mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                mp.setDataSource(f.path)
                mp.setOnCompletionListener { if (cont.isActive) cont.resume(Unit) }
                mp.setOnErrorListener { _, _, _ -> if (cont.isActive) cont.resume(Unit); true }
                mp.setOnPreparedListener { it.start() }
                mp.prepareAsync()
                cont.invokeOnCancellation { runCatching { mp.stop(); mp.release() } }
            }
            } finally { meter.cancel() }
        } } finally {
            onLevel(0f); runCatching { player?.release() }; player = null; f.delete()
        }
    }

    /** Gemini speech: 24 kHz 16-bit PCM back, wrapped as WAV for the player. */
    /** Tries one voice with a short line, for Settings › Check connections. null = it works, otherwise why not. */
    suspend fun probe(engine: String): String? = withContext(Dispatchers.IO) {
        lastProblem = null
        val audio = when (engine) { "eleven" -> elevenChunk("Hi, I'm Nebula."); "gemini" -> geminiChunk("Hi, I'm Nebula."); else -> null }
        if (audio != null && audio.first.size > 2000) null else lastProblem ?: "No audio came back."
    }

    private fun geminiChunk(text: String): Pair<ByteArray, String>? {
        val key = prefs.geminiKey.trim().ifEmpty { return null }
        // Only the words to say: an instruction in front ("Say this warmly…") was sometimes read out loud.
        // The warmth comes from the chosen voice.
        val body = JSONObject().put("contents", org.json.JSONArray().put(JSONObject().put("parts", org.json.JSONArray().put(JSONObject().put("text", text)))))
            .put("generationConfig", JSONObject().put("responseModalities", org.json.JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", prefs.liveVoice)))))
        val raw = post("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash-tts:generateContent", mapOf("x-goog-api-key" to key), body) ?: return null
        val part = runCatching {
            JSONObject(String(raw)).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts").getJSONObject(0).getJSONObject("inlineData")
        }.getOrNull() ?: run { lastProblem = "Gemini voice returned no audio."; return null }
        val pcm = android.util.Base64.decode(part.optString("data"), android.util.Base64.DEFAULT)
        val rate = Regex("rate=(\\d+)").find(part.optString("mimeType"))?.groupValues?.get(1)?.toIntOrNull() ?: 24000
        return wav(soften(pcm, rate), rate) to "wav"
    }

    /** A 20 ms fade at each end of a clip, so the voice never starts or stops with a click of static. */
    private fun soften(pcm: ByteArray, rate: Int): ByteArray {
        val out = pcm.copyOf(); val n = out.size / 2
        val f = (rate / 50).coerceAtMost(n / 2)
        for (i in 0 until f) {
            val g = i.toFloat() / f
            for (idx in intArrayOf(i, n - 1 - i)) {
                val s = ((out[idx * 2 + 1].toInt() shl 8) or (out[idx * 2].toInt() and 0xFF)).toShort().toInt()
                val v = (s * g).toInt()
                out[idx * 2] = (v and 0xFF).toByte(); out[idx * 2 + 1] = ((v shr 8) and 0xFF).toByte()
            }
        }
        return out
    }

    private fun wav(pcm: ByteArray, rate: Int): ByteArray {
        val b = java.nio.ByteBuffer.allocate(44 + pcm.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVE".toByteArray()).put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.size).put(pcm)
        return b.array()
    }

    private fun elevenChunk(text: String): Pair<ByteArray, String>? {
        val key = prefs.elevenKey.trim().ifEmpty { lastProblem = "Add your ElevenLabs key in Settings."; return null }
        val body = JSONObject().put("text", text).put("model_id", if (prefs.elevenFast) "eleven_flash_v2_5" else "eleven_multilingual_v2")
            .put("voice_settings", JSONObject().put("stability", 0.5).put("similarity_boost", 0.8).put("style", 0.15).put("use_speaker_boost", true))
        // Raw 24 kHz PCM, wrapped as WAV here: clean audio, and the island's light can follow it exactly.
        return post("https://api.elevenlabs.io/v1/text-to-speech/${prefs.elevenVoice}?output_format=pcm_24000", mapOf("xi-api-key" to key), body)
            ?.let { VoiceEnvelope.wav(soften(it, 24000), 24000) to "wav" }
    }

    private fun post(url: String, headers: Map<String, String>, body: JSONObject): ByteArray? = try {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 8_000; readTimeout = 25_000
            setRequestProperty("Content-Type", "application/json"); headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        lastCode = code
        if (code in 200..299) c.inputStream.use { it.readBytes() }.also { lastProblem = null; c.disconnect() }
        else {
            val err = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty(); c.disconnect()
            lastProblem = when {
                code == 401 -> "The voice service rejected the key."
                code == 429 && Regex("quota|billing|credit", RegexOption.IGNORE_CASE).containsMatchIn(err) -> "this key's voice allowance is used up (${errMsg(err).take(120)})."
                code == 429 -> "the voice service is rate-limiting this key right now."
                else -> "Voice service error $code. ${errMsg(err)}".trim()
            }
            null
        }
    } catch (e: Exception) {
        lastProblem = when (e) {
            is java.net.UnknownHostException -> "No internet connection reached the voice service."
            is java.net.SocketTimeoutException -> "The voice service took too long to answer."
            else -> "Voice service unreachable (${e.javaClass.simpleName})."
        }
        null
    }

    private fun errMsg(raw: String) = runCatching { JSONObject(raw).getJSONObject("error").optString("message") }.getOrNull().orEmpty().take(220)

    private suspend fun system(text: String) {
        init()
        var waited = 0
        while (!ttsReady && waited < 3000) { delay(100); waited += 100 }
        val engine = tts ?: return
        if (!ttsReady) return
        saying = text
        suspendCancellableCoroutine { cont ->
            val id = "n${System.nanoTime()}"
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(u: String?) {}
                override fun onDone(u: String?) { if (cont.isActive) cont.resume(Unit) }
                @Deprecated("Deprecated in Java") override fun onError(u: String?) { if (cont.isActive) cont.resume(Unit) }
            })
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
            cont.invokeOnCancellation { engine.stop() }
        }
    }

    companion object {
        private val SENTENCE_END = Regex("(?<=[.!?])\\s+")

        /** The first sentence alone (when it's under 200 characters), then the rest in pieces under 320 characters. */
        fun speechChunks(text: String): List<String> {
            val t = text.trim()
            if (t.isEmpty()) return emptyList()
            val cut = SENTENCE_END.find(t)?.range?.first ?: return chunk(t, 320)
            if (cut < 2 || cut > 200) return chunk(t, 320)
            val rest = t.substring(cut).trim()
            return listOf(t.substring(0, cut).trim()) + if (rest.isEmpty()) emptyList() else chunk(rest, 320)
        }

        /**
         * The first sentence of a reply that is still streaming in, once it's finished and more text has started after
         * it (a lone "Let me check." before a tool runs isn't worth voicing early). Matches [speechChunks]' first piece.
         */
        fun firstSentence(draft: String): String? {
            val t = draft.trim()
            val m = SENTENCE_END.find(t) ?: return null
            if (m.range.first < 2 || m.range.first > 200 || m.range.last + 1 >= t.length) return null
            return t.substring(0, m.range.first).trim()
        }

        /** Splits into sentence-sized pieces under [max] characters. */
        fun chunk(text: String, max: Int): List<String> {
            val out = mutableListOf<String>()
            val sb = StringBuilder()
            for (s in text.split(Regex("(?<=[.!?;:])\\s+"))) {
                if (sb.length + s.length + 1 > max && sb.isNotEmpty()) { out += sb.toString(); sb.clear() }
                if (s.length > max) {
                    s.split(Regex("(?<=,)\\s+|\\s+")).forEach { w -> if (sb.length + w.length + 1 > max && sb.isNotEmpty()) { out += sb.toString(); sb.clear() }; sb.append(w).append(' ') }
                } else sb.append(s).append(' ')
            }
            if (sb.isNotBlank()) out += sb.toString()
            return out.map { it.trim() }.filter { it.isNotEmpty() }
        }
    }
}

/**
 * The loudness of a spoken clip over time, worked out once from its WAV samples (20 ms steps),
 * then read at the player's position while it plays. Same 0..1 scale as the microphone level.
 */
class VoiceEnvelope private constructor(private val levels: FloatArray, private val stepMs: Int) {
    fun at(ms: Int): Float = if (levels.isEmpty()) 0f else levels[(ms / stepMs).coerceIn(0, levels.size - 1)]

    companion object {
        /** Raw 16-bit mono PCM → a WAV file. */
        fun wav(pcm: ByteArray, rate: Int): ByteArray {
            val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVE".toByteArray()).put("fmt ".toByteArray())
                .putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
                .put("data".toByteArray()).putInt(pcm.size)
            return h.array() + pcm
        }

        fun fromWav(bytes: ByteArray): VoiceEnvelope? = runCatching {
            val b = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            var pos = 12; var rate = 24000; var channels = 1; var bits = 16; var dataAt = -1; var dataLen = 0
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII); val len = b.getInt(pos + 4)
                if (id == "fmt ") { channels = b.getShort(pos + 10).toInt(); rate = b.getInt(pos + 12); bits = b.getShort(pos + 22).toInt() }
                if (id == "data") { dataAt = pos + 8; dataLen = if (len <= 0 || dataAt + len > bytes.size) bytes.size - dataAt else len; break }
                pos += 8 + len + (len and 1)
            }
            if (dataAt < 0 || bits != 16) return null
            val frameBytes = 2 * channels.coerceAtLeast(1)
            val step = 20; val perStep = rate * step / 1000
            val frames = dataLen / frameBytes
            val out = FloatArray((frames + perStep - 1) / perStep)
            for (i in out.indices) {
                var sum = 0.0; var n = 0
                var f = i * perStep
                val end = minOf(frames, f + perStep)
                while (f < end) { val v = b.getShort(dataAt + f * frameBytes) / 32768.0; sum += v * v; n++; f++ }
                out[i] = Audio.level(kotlin.math.sqrt(sum / n.coerceAtLeast(1)))
            }
            VoiceEnvelope(out, step)
        }.getOrNull()

        /** Visualizer bytes are unsigned 8-bit, centred on 128. */
        fun levelU8(w: ByteArray): Float {
            var sum = 0.0
            for (x in w) { val v = ((x.toInt() and 0xFF) - 128) / 128.0; sum += v * v }
            return Audio.level(kotlin.math.sqrt(sum / w.size.coerceAtLeast(1)))
        }
    }
}
