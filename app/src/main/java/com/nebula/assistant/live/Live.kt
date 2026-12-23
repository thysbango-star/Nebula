package com.nebula.assistant.live

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Base64
import androidx.core.content.ContextCompat
import com.nebula.assistant.data.ChatMessage
import com.nebula.assistant.data.NebulaPrefs
import com.nebula.assistant.data.Store
import com.nebula.assistant.rovian.Coin
import com.nebula.assistant.rovian.CoinState
import com.nebula.assistant.rovian.Memory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/**
 * Nebula Live — a real-time voice (and camera / screen) conversation over the Gemini Live API.
 *
 *  - Audio in: 16 kHz mono PCM from the mic (echo cancelling on), streamed in 100 ms chunks.
 *  - Audio out: 24 kHz mono PCM, played as it arrives.
 *  - Interruption: Gemini's own voice detection hears you talk over it and sends "interrupted": Nebula flushes every
 *    queued sound at once and listens.
 *  - Video: one JPEG frame a second, only while the camera or screen sharing is switched on by the user.
 *  - Connections last ~10 minutes: when Gemini says it's going away, Nebula reconnects with the session handle so the
 *    conversation carries on.
 */
object Live {
    enum class Phase { OFF, CONNECTING, LIVE, RECONNECTING, ERROR }
    enum class Source { NONE, CAMERA, SCREEN }
    data class Line(val who: String, val text: String)

    private val _phase = MutableStateFlow(Phase.OFF); val phase: StateFlow<Phase> = _phase.asStateFlow()
    private val _lines = MutableStateFlow<List<Line>>(emptyList()); val lines: StateFlow<List<Line>> = _lines.asStateFlow()
    private val _level = MutableStateFlow(0f); val level: StateFlow<Float> = _level.asStateFlow()
    private val _mic = MutableStateFlow(0f); val mic: StateFlow<Float> = _mic.asStateFlow()
    private val _muted = MutableStateFlow(false); val muted: StateFlow<Boolean> = _muted.asStateFlow()
    private val _source = MutableStateFlow(Source.NONE); val source: StateFlow<Source> = _source.asStateFlow()
    private val _error = MutableStateFlow(""); val error: StateFlow<String> = _error.asStateFlow()
    private val _framesSent = MutableStateFlow(0); val framesSent: StateFlow<Int> = _framesSent.asStateFlow()
    /** Live is running but its screen isn't showing (you went to another app): the floating bar takes over. */
    private val _minimized = MutableStateFlow(false); val minimized: StateFlow<Boolean> = _minimized.asStateFlow()
    fun setMinimized(m: Boolean) { _minimized.value = m }
    val active: Boolean get() = _phase.value == Phase.LIVE || _phase.value == Phase.CONNECTING || _phase.value == Phase.RECONNECTING

    private val http = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ws: WebSocket? = null
    private var ready = false
    private var handle: String? = null
    private var reconnects = 0
    private var app: Context? = null
    private var prefs: NebulaPrefs? = null
    private var micJob: Job? = null
    private var player: Thread? = null
    private val audio = LinkedBlockingQueue<ByteArray>()
    @Volatile private var track: AudioTrack? = null
    @Volatile private var playing = false
    private var conversationId: String? = null
    private val turn = StringBuilder()
    private val heard = StringBuilder()

    /** A phone action Live wants to take, waiting for your yes (said out loud or tapped). */
    data class Approval(val question: String, val yes: String)
    private val _approval = MutableStateFlow<Approval?>(null); val approval: StateFlow<Approval?> = _approval.asStateFlow()
    private var approvalAnswer: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
    fun answer(yes: Boolean) { approvalAnswer?.complete(yes) }
    private var tools: com.nebula.assistant.agent.ToolExecutor? = null
    private var endAfterTurn = false
    /** Thinking: you've finished and Nebula hasn't started answering yet (or a tool is running). */
    private var thinkJob: kotlinx.coroutines.Job? = null
    private fun thinking(on: Boolean) {
        thinkJob?.cancel(); thinkJob = null
        app?.let { com.nebula.assistant.audio.ThinkingLoop.set(it, "live", on) }
    }

    // Echo protection: while Nebula's voice is playing, the mic only counts as you when it's clearly louder than
    // the echo of Nebula itself (barge-in). Otherwise silence is sent, so Live never answers its own voice.
    @Volatile private var lastPlay = 0L
    @Volatile private var bargeUntil = 0L
    private var echo = 0.0
    private var loud = 0
    private var audioMode: Int? = null

    fun available(prefs: NebulaPrefs) = prefs.geminiKey.isNotBlank()

    fun start(ctx: Context, conversation: String?) {
        if (_phase.value == Phase.LIVE || _phase.value == Phase.CONNECTING) return
        app = ctx.applicationContext; prefs = NebulaPrefs(ctx)
        conversationId = conversation
        _lines.value = emptyList(); _error.value = ""; _framesSent.value = 0; handle = null; reconnects = 0
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        endAfterTurn = false; echo = 0.0; loud = 0
        tools = com.nebula.assistant.agent.ToolExecutor(app!!, prefs!!, com.nebula.assistant.agent.AiClient(prefs!!))
        // COX Tier 2: work started in this call (a document, an image) finishes in the background; when it does,
        // Nebula tells you in a sentence and carries on with whatever you're talking about now.
        com.nebula.assistant.agent.Jobs.onSettled = { j ->
            if (active) {
                add("nebula", "· ${if (j.kind == "image") "image" else "document"} ready: ${j.title.take(60)}")
                sendNote("(Background update, not something the user said: ${j.note} It's in the chat and in Files. " +
                    "Tell the user in one short, natural sentence, then carry on with what you were talking about.)")
            }
        }
        communicationAudio(true)
        ContextCompat.startForegroundService(ctx, Intent(ctx, LiveService::class.java))
        startPlayer()
        connect(Phase.CONNECTING)
    }

    fun stop() {
        if (_phase.value == Phase.OFF) return
        _phase.value = Phase.OFF
        ready = false
        thinking(false)
        ws?.close(1000, "bye"); ws = null
        micJob?.cancel(); micJob = null
        playing = false; audio.clear(); player?.interrupt(); player = null
        runCatching { track?.pause(); track?.flush(); track?.release() }; track = null
        _source.value = Source.NONE; _level.value = 0f; _mic.value = 0f; _minimized.value = false
        approvalAnswer?.complete(false); _approval.value = null
        communicationAudio(false)
        app?.let { it.stopService(Intent(it, LiveService::class.java)) }
        saveTranscript()
        Coin.set(CoinState.SESSION_ENDED)
        scope.coroutineContext[Job]?.cancel()
    }

    fun setMuted(m: Boolean) { _muted.value = m }
    fun setSource(s: Source) { _source.value = s; if (s == Source.NONE) app?.let { LiveService.stopScreen(it) } }

    /** A camera or screen frame (JPEG). Sent only while that source is on. */
    fun sendFrame(jpeg: ByteArray, from: Source) {
        if (!ready || _source.value != from) return
        val msg = JSONObject().put("realtimeInput", JSONObject().put("video", JSONObject().put("mimeType", "image/jpeg").put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))))
        if (ws?.send(msg.toString()) == true) _framesSent.value++
    }

    /** One picture you chose to show Nebula (from your photos), outside the camera/screen stream. */
    fun sendImage(jpeg: ByteArray) {
        if (!ready) return
        add("you", "[shared a photo]")
        ws?.send(JSONObject().put("realtimeInput", JSONObject().put("video", JSONObject().put("mimeType", "image/jpeg").put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP)))).toString())
        val part = JSONObject().put("text", "I'm showing you this photo. Have a look.")
        val turn = JSONObject().put("role", "user").put("parts", JSONArray().put(part))
        val content = JSONObject().put("turns", JSONArray().put(turn)).put("turnComplete", true)
        ws?.send(JSONObject().put("clientContent", content).toString())
    }

    /** A note for Nebula only (never shown as if you'd said it). */
    private fun sendNote(text: String) {
        if (!ready || text.isBlank()) return
        ws?.send(JSONObject().put("clientContent", JSONObject().put("turns", JSONArray().put(JSONObject().put("role", "user")
            .put("parts", JSONArray().put(JSONObject().put("text", text))))).put("turnComplete", true)).toString())
    }

    fun sendText(text: String) {
        if (!ready || text.isBlank()) return
        add("you", text)
        ws?.send(JSONObject().put("clientContent", JSONObject().put("turns", JSONArray().put(JSONObject().put("role", "user")
            .put("parts", JSONArray().put(JSONObject().put("text", text))))).put("turnComplete", true)).toString())
    }

    // ------------------------------------------------------------------ connection

    private fun connect(phase: Phase) {
        val p = prefs ?: return
        _phase.value = phase
        val req = Request.Builder().url("wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=${p.geminiKey}").build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(setup(p).toString()) }
            override fun onMessage(webSocket: WebSocket, text: String) { handle(webSocket, text) }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { handle(webSocket, bytes.utf8()) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (webSocket === ws) dropped("Closed: $reason ($code)") }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket !== ws) return
                val body = runCatching { response?.body?.string() }.getOrNull().orEmpty()
                dropped(body.ifBlank { t.message ?: "connection lost" })
            }
        })
    }

    private fun setup(p: NebulaPrefs): JSONObject {
        val name = p.userName.takeIf { it.isNotBlank() }
        val mem = if (p.memoryOn) Memory.items.value.take(8).joinToString("\n") { "- ${it.text}" } else ""
        val sys = """You are Nebula, Rovian's assistant, in a live voice conversation (Nebula Live, Rovian Intelligence 26.4).
Speak naturally, warmly and briefly, like a person on a call: usually one to three sentences. South African English is welcome.
${name?.let { "The user's name is $it." } ?: ""}
When the camera or screen is shared you receive about one frame a second. Talk only about what you can actually see in the frames; if you can't see it, say so.
If the user interrupts, stop and follow what they say now. If they say goodbye, just say a short goodbye.
You can use the phone for the user with your tools: messages (SMS, WhatsApp), calls, alarms, timers, opening apps and links, music, the torch, documents, images and web search.
Before sending a message or calling, say exactly what you'll send and to whom; the app then asks the user to confirm, so wait for the tool's result.
After a tool runs, say the real result briefly. Never claim something happened if the tool said it didn't.
${if (mem.isNotBlank()) "Things the user asked you to remember:\n$mem" else ""}
${com.nebula.assistant.rovian.Cox.RULES.trim()}
${com.nebula.assistant.voice.Lang.rule(p.voiceLanguage)}
- This is a live call that can run for a while: when "this", "here", the app on screen, battery, music or the next meeting matters, call phone_context first for a fresh reading.
${app?.let { runCatching { com.nebula.assistant.rovian.Cox.block(it) }.getOrNull() } ?: ""}
${Coin.STYLE}
${Coin.VOICE}""".trim()
        val setup = JSONObject()
            .put("model", "models/${p.liveModel}")
            .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("languageCode", com.nebula.assistant.voice.Lang.liveCode(p.voiceLanguage))
                    .put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", p.liveVoice)))))
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
            .put("inputAudioTranscription", JSONObject().put("languageCodes", JSONArray().put(com.nebula.assistant.voice.Lang.liveCode(p.voiceLanguage))))
            .put("outputAudioTranscription", JSONObject())
            .put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))
            .put("sessionResumption", JSONObject().apply { handle?.let { put("handle", it) } })
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", declarations())))
        return JSONObject().put("setup", setup)
    }

    private fun handle(socket: WebSocket, raw: String) {
        if (socket !== ws) return
        val m = runCatching { JSONObject(raw) }.getOrNull() ?: return
        if (m.has("setupComplete")) {
            ready = true; reconnects = 0; _phase.value = Phase.LIVE
            Coin.set(CoinState.LISTENING)
            if (micJob == null) startMic()
        }
        m.optJSONObject("sessionResumptionUpdate")?.let { u -> if (u.optBoolean("resumable")) u.optString("newHandle").takeIf { it.isNotBlank() }?.let { handle = it } }
        if (m.has("goAway")) reconnect()
        m.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { calls ->
            for (i in 0 until calls.length()) { val c = calls.getJSONObject(i); scope.launch { runTool(c) } }
        }
        val sc = m.optJSONObject("serverContent") ?: return
        sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let {
            heard.append(it); setLive("you", heard.toString().trim())
            // When your words stop and no answer has started within a moment, Nebula is thinking.
            thinking(false)
            thinkJob = scope.launch { delay(1100); app?.let { com.nebula.assistant.audio.ThinkingLoop.set(it, "live", true) }; Coin.set(CoinState.THINKING) }
            val said = heard.toString().trim()
            // A spoken yes / no answers a waiting approval.
            if (_approval.value != null) {
                if (Regex("^(yes|yeah|yep|sure|ok(ay)?|do it|go ahead|send( it)?|call( them)?|please do|confirm)\\b", RegexOption.IGNORE_CASE).containsMatchIn(said)) answer(true)
                else if (Regex("^(no|nope|don'?t|cancel|stop|wait)\\b", RegexOption.IGNORE_CASE).containsMatchIn(said)) answer(false)
            }
            // COIN: a goodbye ends Live once Nebula has said its goodbye back.
            if (Coin.isGoodbye(said)) endAfterTurn = true
        }
        sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let {
            if (heard.isNotEmpty()) heard.clear()
            turn.append(it); setLive("nebula", turn.toString())
        }
        sc.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
            for (i in 0 until parts.length()) {
                val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                if (inline.optString("mimeType").startsWith("audio/")) {
                    audio.offer(Base64.decode(inline.optString("data"), Base64.DEFAULT))
                    thinking(false)
                    Coin.set(CoinState.RESPONDING)
                }
            }
        }
        if (sc.optBoolean("interrupted")) {
            // You talked over Nebula: throw away everything still queued, right now.
            audio.clear(); runCatching { track?.pause(); track?.flush(); track?.play() }
            thinking(false)
            Coin.set(CoinState.INTERRUPTED); closeTurn(); Coin.set(CoinState.LISTENING)
        }
        if (sc.optBoolean("turnComplete")) {
            thinking(false)
            closeTurn()
            scope.launch {
                while (audio.isNotEmpty()) delay(60)
                if (endAfterTurn) { delay(700); kotlinx.coroutines.withContext(Dispatchers.Main) { stop() } } else Coin.set(CoinState.LISTENING)
            }
        }
    }

    private fun closeTurn() { turn.clear(); heard.clear(); _lines.value = _lines.value.map { if (it.who.endsWith("~")) it.copy(who = it.who.removeSuffix("~")) else it } }

    /** Updates the line being spoken/heard right now ("~" marks it as still growing). */
    private fun setLive(who: String, text: String) {
        val l = _lines.value
        val open = l.lastOrNull()?.takeIf { it.who == "$who~" }
        _lines.value = if (open != null) l.dropLast(1) + Line("$who~", text) else (l.map { it.copy(who = it.who.removeSuffix("~")) } + Line("$who~", text)).takeLast(80)
    }
    private fun add(who: String, text: String) { _lines.value = (_lines.value.map { it.copy(who = it.who.removeSuffix("~")) } + Line(who, text)).takeLast(80) }

    private fun dropped(why: String) {
        ready = false
        if (_phase.value == Phase.OFF) return
        if (_phase.value == Phase.CONNECTING && handle == null) { fail(why); return }
        reconnect()
    }

    private fun reconnect() {
        if (_phase.value == Phase.OFF) return
        if (reconnects >= 4) { fail("The connection to Gemini Live kept dropping."); return }
        reconnects++
        ready = false
        val old = ws; ws = null; old?.close(1000, "reconnect")
        scope.launch { delay(400L * reconnects); if (_phase.value != Phase.OFF) connect(Phase.RECONNECTING) }
    }

    private fun fail(why: String) {
        val msg = when {
            why.contains("API key", true) || why.contains("401") || why.contains("403") -> "Gemini didn't accept the key. Check it in Settings › Rovian Intelligence."
            why.contains("not found", true) || why.contains("not supported", true) -> "This Live model isn't available on your key (${prefs?.liveModel}). Change it in Settings › Rovian Intelligence."
            else -> "Live couldn't connect: ${why.take(160)}"
        }
        _error.value = msg; _phase.value = Phase.ERROR
        micJob?.cancel(); micJob = null
        Coin.set(CoinState.WAITING)
    }

    // ------------------------------------------------------------------ audio

    @SuppressLint("MissingPermission")
    private fun startMic() {
        micJob = scope.launch {
            val rate = 16000
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate)) }.getOrNull()
            if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) { fail("the microphone is busy"); return@launch }
            val aec = if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
            val ns = if (NoiseSuppressor.isAvailable()) runCatching { NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
            // voice isolation at the mic: gain control, and on Android 10+ the mic pointed at the speaker with a narrower pickup
            val agc = if (android.media.audiofx.AutomaticGainControl.isAvailable()) runCatching { android.media.audiofx.AutomaticGainControl.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
            if (android.os.Build.VERSION.SDK_INT >= 29) runCatching { rec.setPreferredMicrophoneDirection(1); rec.setPreferredMicrophoneFieldDimension(0.4f) }
            val buf = ShortArray(rate / 10)
            val bytes = ByteArray(buf.size * 2)
            rec.startRecording()
            try {
                while (isActive && _phase.value != Phase.OFF) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    var sum = 0.0
                    for (i in 0 until n) { val s = buf[i].toInt(); sum += s * s; bytes[i * 2] = (s and 0xFF).toByte(); bytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte() }
                    val rms = sqrt(sum / n)
                    _mic.value = (rms / 6000.0).toFloat().coerceIn(0f, 1f)
                    if (!ready || _muted.value) continue
                    val now = System.currentTimeMillis()
                    val nebulaTalking = now - lastPlay < 450 || audio.isNotEmpty()
                    var send = true
                    if (nebulaTalking && now > bargeUntil) {
                        // learn how loud Nebula's own echo is, and only let a clearly louder voice through
                        echo = if (echo == 0.0) rms else echo * 0.92 + rms * 0.08
                        loud = if (rms > maxOf(1500.0, echo * 2.6)) loud + 1 else 0
                        if (loud >= 3) {
                            bargeUntil = now + 1800; loud = 0
                            audio.clear(); runCatching { track?.pause(); track?.flush(); track?.play() } // you're talking: Nebula stops at once
                        } else send = false
                    } else if (!nebulaTalking) { loud = 0 }
                    if (!send) java.util.Arrays.fill(bytes, 0, n * 2, 0)
                    ws?.send(JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject().put("mimeType", "audio/pcm;rate=16000")
                        .put("data", Base64.encodeToString(bytes, 0, n * 2, Base64.NO_WRAP)))).toString())
                }
            } finally { runCatching { rec.stop() }; rec.release(); aec?.release(); ns?.release(); agc?.release() }
        }
    }

    private fun startPlayer() {
        val rate = 24000
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min, rate)).setTransferMode(AudioTrack.MODE_STREAM).build()
        track = t; t.play(); playing = true
        player = Thread({
            while (playing) {
                val chunk = try { audio.poll(120, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { break }
                if (chunk == null) { _level.value = _level.value * 0.6f; continue }
                var sum = 0.0; var k = 0
                while (k + 1 < chunk.size) { val s = (chunk[k].toInt() and 0xFF) or (chunk[k + 1].toInt() shl 8); sum += s.toShort().toDouble().let { it * it }; k += 2 }
                _level.value = (sqrt(sum / (chunk.size / 2).coerceAtLeast(1)) / 5000.0).toFloat().coerceIn(0f, 1f)
                lastPlay = System.currentTimeMillis()
                runCatching { track?.write(chunk, 0, chunk.size) }
                lastPlay = System.currentTimeMillis()
            }
        }, "live-audio").apply { start() }
    }

    /**
     * Call-style audio: the phone's echo canceller only works when Nebula's voice plays on the communication stream,
     * so Live runs like a call, on the loudspeaker (or your earbuds / headset when connected).
     */
    private fun communicationAudio(on: Boolean) {
        val am = app?.getSystemService(android.media.AudioManager::class.java) ?: return
        runCatching {
            if (on) {
                audioMode = am.mode
                am.mode = android.media.AudioManager.MODE_IN_COMMUNICATION
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    val devs = am.availableCommunicationDevices
                    val pick = devs.firstOrNull { it.type in setOf(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO, android.media.AudioDeviceInfo.TYPE_BLE_HEADSET,
                        android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET, android.media.AudioDeviceInfo.TYPE_USB_HEADSET) }
                        ?: devs.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    pick?.let { am.setCommunicationDevice(it) }
                } else am.isSpeakerphoneOn = true
            } else {
                if (android.os.Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice() else am.isSpeakerphoneOn = false
                am.mode = audioMode ?: android.media.AudioManager.MODE_NORMAL
            }
        }
    }

    // ------------------------------------------------------------------ phone tools (same as the assistant)

    // Live can see and act on the screen too (COX: "write this in my notes" = open the notes app, then type).
    private val skip = setOf("plan", "ask_user", "finish_task", "look", "collect_list", "autoclicker", "set_points")

    /** The assistant's tools, in Gemini's function-declaration format (types upper-case, no JSON-schema extras). */
    private fun declarations(): JSONArray {
        val out = JSONArray()
        val all = com.nebula.assistant.agent.ToolDefs.all
        for (i in 0 until all.length()) {
            val f = all.getJSONObject(i).optJSONObject("function") ?: continue
            if (f.optString("name") in skip) continue
            val d = JSONObject().put("name", f.optString("name")).put("description", f.optString("description").take(900))
            f.optJSONObject("parameters")?.let { p -> if ((p.optJSONObject("properties")?.length() ?: 0) > 0) d.put("parameters", schema(p)) }
            out.put(d)
        }
        return out
    }

    private fun schema(o: JSONObject): JSONObject {
        val r = JSONObject()
        o.optString("type").takeIf { it.isNotBlank() }?.let { r.put("type", it.uppercase()) }
        o.optString("description").takeIf { it.isNotBlank() }?.let { r.put("description", it) }
        o.optJSONArray("enum")?.let { r.put("enum", it) }
        o.optJSONObject("items")?.let { r.put("items", schema(it)) }
        o.optJSONObject("properties")?.let { ps -> val p = JSONObject(); ps.keys().forEach { k -> p.put(k, schema(ps.getJSONObject(k))) }; r.put("properties", p) }
        o.optJSONArray("required")?.let { r.put("required", it) }
        return r
    }

    private suspend fun runTool(call: JSONObject) {
        val id = call.optString("id"); val name = call.optString("name")
        val args = call.optJSONObject("args") ?: JSONObject()
        val ex = tools ?: return
        ex.conversationId = conversationId
        Coin.set(CoinState.TOOL_EXECUTION)
        app?.let { com.nebula.assistant.audio.ThinkingLoop.set(it, "live", true) }
        val result: String = try {
            var out = ex.run(name, args, id, null)
            val pause = out.pause
            if (pause != null && pause.kind == "confirm" && pause.pendingAction != null) {
                // Needs your yes: shown on screen, and a spoken "yes" counts too.
                val wait = kotlinx.coroutines.CompletableDeferred<Boolean>()
                approvalAnswer = wait
                _approval.value = Approval(pause.question, pause.options.firstOrNull() ?: "Yes")
                thinking(false)   // your move now, not Nebula's
                val ok = kotlinx.coroutines.withTimeoutOrNull(45_000) { wait.await() } ?: false
                _approval.value = null; approvalAnswer = null
                if (ok) {
                    app?.let { com.nebula.assistant.audio.ThinkingLoop.set(it, "live", true) }
                    val pa = pause.pendingAction
                    out = ex.run(pa.optString("tool", name), pa.optJSONObject("args") ?: args, id, null)
                    out.content
                } else "The user did not approve, so nothing was done."
            } else if (pause != null) "Ask the user directly by voice: ${pause.question}"
            else out.content
        } catch (e: Exception) { "Tool error: ${e.message}" }
        // Background reads (the phone's context) are for Nebula only; never show their raw text on screen.
        if (name != "phone_context") add("nebula", "· ${name.replace('_', ' ')}: " + if (result.length > 80) result.take(80) + "…" else result)
        val resp = JSONObject().put("functionResponses", JSONArray().put(JSONObject().put("id", id).put("name", name).put("response", JSONObject().put("result", result.take(4000)))))
        ws?.send(JSONObject().put("toolResponse", resp).toString())
        // the answer is on its way; keep the sound until its audio arrives (thinking(false) on first audio)
    }

    /** What was said stays in the chat as text (the audio and frames are never stored). */
    private fun saveTranscript() {
        val lines = _lines.value.map { it.copy(who = it.who.removeSuffix("~")) }.filter { it.text.isNotBlank() }
        if (lines.isEmpty()) return
        val conv = conversationId ?: Store.newConversation().id
        Store.addMessage(conv, ChatMessage(role = "assistant", text = "**Nebula Live**\n\n" + lines.joinToString("\n\n") { (if (it.who == "you") "**You:** " else "**Nebula:** ") + it.text.trim() }))
    }
}
