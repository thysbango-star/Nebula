package com.nebula.assistant.agent

import android.content.Context
import com.nebula.assistant.audio.NebulaSound
import com.nebula.assistant.audio.Sounds
import com.nebula.assistant.data.ChatMessage
import com.nebula.assistant.data.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * COX Tier 2: background workers. Slow work (images, whole documents) runs here, off the conversation,
 * so Nebula keeps talking and listening while it happens. Each job reports its real stage and,
 * when it settles, leaves its result in the chat and in Files, plays a soft chime, and shows a receipt
 * in the activity bar ("Document ready · Tap to view").
 */
object Jobs {
    enum class Status { RUNNING, DONE, FAILED }

    data class Job(
        val id: String = UUID.randomUUID().toString(),
        val kind: String,               // "image" | "document"
        val title: String,
        val stage: String,
        val progress: Float = -1f,      // 0..1 when known; -1 = working, no honest percentage
        val status: Status = Status.RUNNING,
        val fileId: String? = null,
        val note: String = "",
        val conversationId: String? = null,
        val startedAt: Long = System.currentTimeMillis(),
        val finishedAt: Long = 0L,
        val seen: Boolean = false,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Called when a job settles (e.g. Nebula Live says it out loud, while the conversation carries on). */
    @Volatile var onSettled: ((Job) -> Unit)? = null
    private val _jobs = MutableStateFlow<List<Job>>(emptyList())
    val jobs: StateFlow<List<Job>> = _jobs.asStateFlow()

    /** What a worker reports while it runs. */
    fun interface Stage { fun set(label: String, progress: Float) }

    /** The result of a worker: the file it made (if any) and a one-line note for the chat. */
    data class Outcome(val fileId: String?, val message: String)

    fun running() = _jobs.value.count { it.status == Status.RUNNING }

    fun start(context: Context, kind: String, title: String, conversationId: String?, work: suspend (Stage) -> Outcome): Job {
        val job = Job(kind = kind, title = title.take(80), stage = if (kind == "image") "Starting the image" else "Starting the document", conversationId = conversationId)
        _jobs.value = (listOf(job) + _jobs.value).take(12)
        val app = context.applicationContext
        scope.launch {
            val stage = Stage { label, p -> update(job.id) { it.copy(stage = label, progress = p) } }
            val out = runCatching { work(stage) }
            out.onSuccess { o ->
                update(job.id) { it.copy(status = if (o.fileId != null) Status.DONE else Status.FAILED, fileId = o.fileId, note = o.message,
                    stage = if (o.fileId != null) "Ready" else "Couldn't finish", progress = 1f, finishedAt = System.currentTimeMillis()) }
                conversationId?.let { Store.addMessage(it, ChatMessage(role = if (o.fileId != null) "assistant" else "error", text = o.message, fileIds = listOfNotNull(o.fileId))) }
                Sounds.play(app, if (o.fileId != null) NebulaSound.SUCCESS else NebulaSound.FAILURE)
                _jobs.value.firstOrNull { it.id == job.id }?.let { j -> runCatching { onSettled?.invoke(j) } }
            }.onFailure { e ->
                val msg = "I couldn't finish ${if (kind == "image") "the image" else "the document"}: ${e.message ?: "something went wrong"}."
                update(job.id) { it.copy(status = Status.FAILED, stage = "Couldn't finish", note = msg, finishedAt = System.currentTimeMillis()) }
                conversationId?.let { Store.addMessage(it, ChatMessage(role = "error", text = msg)) }
                Sounds.play(app, NebulaSound.FAILURE)
                _jobs.value.firstOrNull { it.id == job.id }?.let { j -> runCatching { onSettled?.invoke(j) } }
            }
        }
        return job
    }

    /** The user has looked at a settled job's receipt: it leaves the activity bar. */
    fun seen(id: String) = update(id) { it.copy(seen = true) }

    private fun update(id: String, f: (Job) -> Job) { _jobs.value = _jobs.value.map { if (it.id == id) f(it) else it } }
}
