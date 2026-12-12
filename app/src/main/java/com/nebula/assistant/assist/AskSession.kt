package com.nebula.assistant.assist

import android.content.Context
import android.content.Intent
import com.nebula.assistant.brain.AgentBrain
import com.nebula.assistant.voice.VoiceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Search or Ask: a typed question, answered in the notch.
 *
 * Runs the question through the same brain as voice (so tasks, sources and approvals all work), and drives the
 * same [VoiceState] the island already draws: "Thinking" in a slim pill, then the answer card out of the island.
 * Nothing is spoken (you typed, so you're probably somewhere quiet). The last few questions are kept on the
 * phone, only to offer them again in the panel.
 */
object AskSession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    private val _panel = MutableStateFlow(false)
    /** True while the Search or Ask panel is on screen (the island steps aside for it). */
    val panelOpen: StateFlow<Boolean> = _panel.asStateFlow()
    internal fun panel(open: Boolean) { _panel.value = open }

    fun ask(context: Context, text: String) {
        val q = text.trim()
        if (q.isEmpty()) return
        val app = context.applicationContext
        remember(app, q)
        job?.cancel()
        VoiceState.onStop = { stop() }
        // "Ask a follow-up" from a typed answer: carry on by voice.
        VoiceState.onAgain = {
            stop()
            app.startActivity(Intent(app, com.nebula.assistant.ui.TalkActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }
        job = scope.launch {
            VoiceState.update { VoiceState.Session(phase = VoiceState.Phase.THINKING, transcript = q, startedAt = System.currentTimeMillis()) }
            val reply = try { AgentBrain(app).respond(q) } catch (e: Exception) {
                VoiceState.update { it.copy(phase = VoiceState.Phase.ERROR, reply = e.message?.take(80) ?: "I couldn't answer that.") }
                delay(4500); VoiceState.reset(); return@launch
            }
            reply.launch?.let { i -> runCatching { app.startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            VoiceState.update { it.copy(phase = VoiceState.Phase.DONE, reply = reply.text, sources = reply.sources, taskId = reply.taskId) }
            // Long enough to read, then it tucks back into the island.
            delay((6000L + reply.text.length * 45L).coerceAtMost(30_000L))
            VoiceState.reset()
        }
    }

    fun stop() {
        job?.cancel(); job = null
        VoiceState.reset()
    }

    // ------------------------------------------------------------------ recent questions (on this phone only)

    private const val PREFS = "nebula_ask"
    private const val KEY = "recent"

    fun recent(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty().split('\n').filter { it.isNotBlank() }

    private fun remember(context: Context, q: String) {
        val list = (listOf(q) + recent(context).filter { !it.equals(q, ignoreCase = true) }).take(6)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, list.joinToString("\n")).apply()
    }

    fun forget(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}
