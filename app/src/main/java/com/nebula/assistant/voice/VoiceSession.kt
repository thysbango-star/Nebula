package com.nebula.assistant.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.nebula.assistant.audio.NebulaSound
import com.nebula.assistant.audio.Sounds
import com.nebula.assistant.brain.AgentBrain
import com.nebula.assistant.data.NebulaPrefs
import com.nebula.assistant.game.R3cket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * "Hey Nebula" inside the Notch: listen → Whisper → task engine → natural voice → (listen again
 * if Nebula asked something) → close. Runs inside the microphone foreground service.
 */
class VoiceSession(private val context: Context, private val scope: CoroutineScope, private val onFinished: () -> Unit) {

    private val prefs = NebulaPrefs(context)
    private val speaker = Speaker(context).also { it.init() }
    private val brain = AgentBrain(context)
    private var job: Job? = null
    @Volatile private var stopRequested = false
    @Volatile private var finishListening = false

    val running get() = job?.isActive == true

    fun start() {
        if (running) { finishListening = true; return } // second trigger = "I'm done talking"
        stopRequested = false
        VoiceState.onStop = { stop() }
        VoiceState.onAgain = { if (!running) start() else finishListening = true }
        job = scope.launch { runTurns() }
    }

    fun stop() {
        stopRequested = true
        speaker.stop()
        job?.cancel()
        end()
    }

    private fun end() {
        VoiceState.reset()
        onFinished()
    }

    private suspend fun runTurns() {
        val gaming = R3cket.inGame.value
        VoiceState.update { VoiceState.Session(phase = VoiceState.Phase.LISTENING, gaming = gaming, startedAt = System.currentTimeMillis()) }
        try {
            delay(350) // let the wake-word mic close and the chime finish before we record
            var again = true
            var followUp = false
            var asked = false
            var quietEnd = false
            // Voice Interrupt: what you said over Nebula, and what Nebula was saying when you cut in.
            var interrupted: Utterance? = null
            var cutOn = ""
            var lastSpoken = ""
            while (again && coroutineContext.isActive && !stopRequested) {
                again = false
                val fromInterrupt = interrupted != null
                val u = interrupted ?: run {
                    Interrupt.state = Interrupt.State.LISTENING
                    VoiceState.update { it.copy(phase = VoiceState.Phase.LISTENING, transcript = "", level = 0f, followUp = followUp) }
                    if (followUp) delay(250) // let the last word of Nebula's voice fade before listening
                    // A follow-up only waits a few seconds for you to start talking (longer if Nebula asked you something).
                    // First turn: the wake sound is still ringing for ~1.2 s, so don't treat it as you talking.
                    record(if (!followUp) 7 else if (asked) 8 else 5, ignoreMs = if (!followUp) 1200 else 0)
                } ?: break
                interrupted = null
                if (u.empty) {
                    if (fromInterrupt) { clarify(); again = true; followUp = true; asked = true; continue }
                    if (followUp) { quietEnd = true; break } else { fail("I didn't catch that."); return }
                }
                Sounds.play(context, NebulaSound.LISTEN_END)
                VoiceState.update { it.copy(phase = VoiceState.Phase.THINKING, level = 0f, followUp = false) }
                Interrupt.state = if (fromInterrupt) Interrupt.State.PROCESSING_INTERRUPT else Interrupt.State.THINKING
                // Voice isolation: clean the audio, and don't send a cough, a mumble or the TV to be transcribed.
                val iso = runCatching { u.isolated() }.getOrNull()
                if (iso != null && !iso.quality.clear) {
                    if (fromInterrupt) { clarify(); again = true; followUp = true; asked = true; continue }
                    if (followUp) { quietEnd = true; break } else { fail("Sorry, I didn't catch that. Say it again?"); return }
                }
                val audio = iso?.takeIf { it.pcm.isNotEmpty() }?.let { Audio.wav(it.pcm, it.pcm.size) } ?: u.wav()
                var text = try { Hearing.transcribe(prefs, audio) } catch (e: Exception) {
                    if (fromInterrupt) { clarify(); again = true; followUp = true; asked = true; continue }
                    fail(e.message ?: "I couldn't hear that."); return
                }
                val unclear = text.isBlank() || text.trim('.', ' ').isEmpty() || (fromInterrupt && text.trim(' ', '.', '!').lowercase() in WHISPER_NOISE)
                if (unclear) {
                    if (fromInterrupt) { clarify(); again = true; followUp = true; asked = true; continue }
                    fail("Sorry, I didn't catch that. Say it again?"); return
                }
                // COIN endpointing: "Send an email to… uh" isn't finished. Keep listening and join the two halves.
                if (!fromInterrupt && com.nebula.assistant.rovian.Coin.unfinished(text)) {
                    VoiceState.update { it.copy(phase = VoiceState.Phase.LISTENING, transcript = text.trim() + "…", level = 0f) }
                    val more = record(4)
                    if (more != null && !more.empty) {
                        VoiceState.update { it.copy(phase = VoiceState.Phase.THINKING, level = 0f) }
                        val rest = runCatching { Hearing.transcribe(prefs, more.isolated().pcm.let { if (it.isEmpty()) more.wav() else Audio.wav(it, it.size) }) }.getOrDefault("")
                        if (rest.isNotBlank()) text = text.trim() + " " + rest.trim()
                    }
                    VoiceState.update { it.copy(phase = VoiceState.Phase.THINKING, level = 0f) }
                }
                val heard = Names.fixHeard(prefs, text)
                VoiceState.update { it.copy(transcript = heard) }
                var input = heard
                // COIN backchannel: "mm-hmm" / "right" while Nebula talks means carry on, so pick up where it was.
                if (fromInterrupt && Interrupt.isBackchannel(heard) && lastSpoken.isNotBlank()) {
                    val at = lastSpoken.indexOf(cutOn)
                    val rest = if (at >= 0 && cutOn.isNotBlank()) lastSpoken.substring(at) else ""
                    if (rest.isNotBlank()) {
                        Interrupt.state = Interrupt.State.RESUMING
                        VoiceState.update { it.copy(phase = VoiceState.Phase.SPEAKING, level = 0f) }
                        lastSpoken = rest
                        val cut = speakOrInterrupt(rest)
                        if (cut != null) { interrupted = cut; cutOn = speaker.saying; again = true; followUp = true; asked = false; continue }
                        again = prefs.followUps; followUp = true; continue
                    }
                }
                if (fromInterrupt) {
                    val kind = Interrupt.classify(heard)
                    if (kind == Interrupt.Kind.STOP) {
                        // "Stop." — stop, and don't carry on talking.
                        Interrupt.state = Interrupt.State.CANCELLED
                        VoiceState.update { it.copy(phase = VoiceState.Phase.DONE, reply = "Okay.", level = 0f) }
                        quietEnd = true; break
                    }
                    input = Interrupt.followUp(kind, heard, cutOn, prefs.interruptAck)
                    Interrupt.state = Interrupt.State.RESUMING
                }
                // COIN: a goodbye or a thank-you closes the conversation like a person would, instantly, no AI round trip.
                if (com.nebula.assistant.rovian.Coin.isGoodbye(input) || com.nebula.assistant.rovian.Coin.isThanks(input)) {
                    val bye = com.nebula.assistant.rovian.Coin.closing(input)
                    com.nebula.assistant.rovian.Coin.set(com.nebula.assistant.rovian.CoinState.SESSION_ENDED)
                    VoiceState.update { it.copy(phase = VoiceState.Phase.SPEAKING, reply = bye) }
                    if (prefs.speakReplies) speaker.speak(bye) { VoiceState.level(it) }
                    VoiceState.update { it.copy(phase = VoiceState.Phase.DONE, level = 0f) }
                    quietEnd = true; break
                }
                // While the answer streams in, its first sentence's voice is already being made.
                val warmer = if (prefs.speakReplies) scope.launch {
                    com.nebula.assistant.rovian.Coin.draft.collect { drafts ->
                        val conv = AgentBrain.focusConversationId ?: return@collect
                        val first = Speaker.firstSentence(drafts[conv] ?: return@collect) ?: return@collect
                        speaker.prewarm(Names.forSpeech(prefs, first))
                    }
                } else null
                val reply = try { brain.respond(input) } finally { warmer?.cancel() }
                VoiceState.update { it.copy(phase = VoiceState.Phase.SPEAKING, reply = reply.text, sources = reply.sources, taskId = reply.taskId) }
                if (prefs.speakReplies) {
                    lastSpoken = Names.forSpeech(prefs, reply.text)
                    val cut = speakOrInterrupt(lastSpoken)
                    if (cut != null) { interrupted = cut; cutOn = speaker.saying; again = true; followUp = true; asked = false; continue }
                }
                // Conversation mode: keep listening for a follow-up instead of needing a button.
                asked = reply.expectsAnswer
                again = asked || prefs.followUps
                followUp = true
            }
            if (stopRequested) return
            VoiceState.update { it.copy(phase = VoiceState.Phase.DONE, level = 0f, followUp = false) }
            // You already had time to read while Nebula listened for a follow-up, so close soon after silence.
            delay(if (quietEnd) 900L else (5000L + VoiceState.session.value.reply.length * 35L).coerceAtMost(20_000L))
        } finally {
            Interrupt.state = Interrupt.State.IDLE
            if (!stopRequested) end()
        }
    }

    /** Speaks, while listening (lightly) for you talking over it. Returns your interruption, or null if Nebula finished. */
    private suspend fun speakOrInterrupt(text: String): Utterance? {
        Interrupt.state = Interrupt.State.SPEAKING
        if (!Interrupt.enabled(context, prefs)) { speaker.speak(text) { VoiceState.level(it) }; return null }
        return kotlinx.coroutines.coroutineScope {
            val finished = java.util.concurrent.atomic.AtomicBoolean(false)
            val talk = launch { try { speaker.speak(text) { VoiceState.level(it) } } finally { finished.set(true) } }
            val heard = async {
                Interrupt.listen(context, prefs, done = { finished.get() }, stopped = { stopRequested }) {
                    // The moment you start talking: Nebula stops (no overlap, nothing more is spoken) and listens.
                    speaker.stop(); talk.cancel()
                    if (prefs.interruptHaptics) buzz()
                    VoiceState.update { it.copy(phase = VoiceState.Phase.LISTENING, transcript = "", level = 0f, followUp = false) }
                }
            }
            talk.join()
            heard.await()
        }
    }

    /** Couldn't make out the interruption: stop and ask briefly, instead of carrying on with the old answer. */
    private suspend fun clarify() {
        val q = "Sorry — what was that?"
        VoiceState.update { it.copy(phase = VoiceState.Phase.SPEAKING, reply = q, level = 0f) }
        if (prefs.speakReplies) speaker.speak(q) { VoiceState.level(it) }
    }

    private fun buzz() = runCatching {
        val v = if (android.os.Build.VERSION.SDK_INT >= 31) context.getSystemService(android.os.VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") context.getSystemService(android.os.Vibrator::class.java)
        v?.vibrate(android.os.VibrationEffect.createOneShot(25, 120))
    }

    private suspend fun fail(msg: String) {
        com.nebula.assistant.support.Reporter.note("voice: $msg")
        VoiceState.update { it.copy(phase = VoiceState.Phase.ERROR, reply = msg, level = 0f) }
        Sounds.play(context, NebulaSound.FAILURE)
        delay(6500) // long enough to tap "Report to Claude"
    }

    @SuppressLint("MissingPermission")
    private suspend fun record(waitSeconds: Int = 7, ignoreMs: Int = 0): Utterance? = withContext(Dispatchers.IO) {
        finishListening = false
        val min = AudioRecord.getMinBufferSize(Audio.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Audio.RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, Audio.RATE / 2))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return@withContext null.also { fail("The microphone is busy.") } }
        val fx = VoiceIsolation.attach(rec)
        val u = Utterance(waitSeconds = waitSeconds + ignoreMs / 1000)
        val startedAt = System.currentTimeMillis()
        val chunk = ShortArray(Audio.RATE / 20) // 50 ms
        try {
            rec.startRecording()
            while (coroutineContext.isActive && !stopRequested) {
                val n = rec.read(chunk, 0, chunk.size)
                if (n <= 0) continue
                VoiceState.level(Audio.level(Audio.rms(chunk, n)))
                if (finishListening) { u.finishNow(); break }
                if (System.currentTimeMillis() - startedAt < ignoreMs) { u.preroll(chunk, n); continue }
                if (u.push(chunk, n)) break
            }
        } finally { runCatching { rec.stop() }; fx.close(); rec.release() }
        if (stopRequested) null else u
    }

    fun release() { speaker.release() }

    companion object {
        /** What Whisper tends to "hear" in noise — not a real interruption. */
        private val WHISPER_NOISE = setOf("you", "thank you", "thanks", "thanks for watching", "bye", "uh", "um", "hmm", "mm", "oh")
    }
}
