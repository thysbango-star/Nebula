package com.nebula.assistant.agent

import android.content.Context
import com.nebula.assistant.audio.NebulaSound
import com.nebula.assistant.audio.Sounds
import com.nebula.assistant.brain.LocalBrain
import com.nebula.assistant.data.ChatMessage
import com.nebula.assistant.data.InputRequest
import com.nebula.assistant.data.NebulaPrefs
import com.nebula.assistant.data.NebulaTask
import com.nebula.assistant.data.Source
import com.nebula.assistant.data.StepStatus
import com.nebula.assistant.data.Store
import com.nebula.assistant.data.TaskStatus
import com.nebula.assistant.data.TaskStep
import com.nebula.assistant.device.NebulaAccessibility
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Nebula's task completion engine.
 *
 * understand → plan → act with real tools → verify each action → recover → report.
 * A task is only COMPLETED when a tool verified the result. If the last action couldn't be
 * verified, Nebula asks the user to check instead of claiming success.
 */
class TaskEngine private constructor(private val context: Context) {

    private val prefs = NebulaPrefs(context)
    private val ai = AiClient(prefs)
    private val tools = ToolExecutor(context, prefs, ai)
    private val local = LocalBrain(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val pausedDir = File(context.filesDir, "nebula/paused").apply { mkdirs() }
    init { com.nebula.assistant.rovian.Memory.init(context) }

    /** Live status line per conversation ("Thinking…", "Reading the screen…"). Empty = idle. */
    private val _activity = MutableStateFlow<Map<String, String>>(emptyMap())
    val activity: StateFlow<Map<String, String>> = _activity.asStateFlow()

    private val jobs = mutableMapOf<String, Job>()

    /** True while any task is running — the Notch keeps the screen on so the phone doesn't sleep mid-task. */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private var running = 0
    private val cpu = (context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
        .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "Nebula:task").apply { setReferenceCounted(false) }

    private suspend fun <T> awake(block: suspend () -> T): T {
        synchronized(this) { running++; _busy.value = true; runCatching { cpu.acquire(15 * 60_000L) } }
        try { return block() } finally {
            synchronized(this) { running = (running - 1).coerceAtLeast(0); if (running == 0) { _busy.value = false; runCatching { cpu.release() } } }
        }
    }
    private val waiters = mutableMapOf<String, CompletableDeferred<Result>>()

    data class Result(val text: String, val taskId: String?, val status: TaskStatus?, val needsInput: Boolean)

    private class Run(
        val conversationId: String,
        val messages: JSONArray,
        var taskId: String? = null,
        val sources: MutableList<Source> = mutableListOf(),
        val fileIds: MutableList<String> = mutableListOf(),
        var pendingCallId: String? = null,
        var deferredCallIds: List<String> = emptyList(),
        var turns: Int = 0,
        var details: String? = null,
    )

    // ================================================================ public API

    /** New request from the user. Returns when Nebula has answered or needs input. */
    /** Conversations whose latest turn was spoken (voice mode): Nebula answers those in its spoken style. */
    private val spoken = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** Course changes the user gave mid-task (Iridium), read at the start of the next step. */
    private val steers = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentLinkedQueue<String>>()

    fun submit(conversationId: String, text: String, fileIds: List<String> = emptyList(), voice: Boolean = false): CompletableDeferred<Result> {
        if (voice) spoken.add(conversationId) else spoken.remove(conversationId)
        val done = CompletableDeferred<Result>()
        Store.addMessage(conversationId, ChatMessage(role = "user", text = text, fileIds = fileIds))
        // If a task in this chat is waiting for an answer, treat typed/spoken text as that answer.
        val waiting = Store.tasks.value.firstOrNull { it.conversationId == conversationId && it.status == TaskStatus.REQUIRES_INPUT }
        if (waiting != null && waiting.input != null) {
            val choice = matchAnswer(waiting.input, text)
            if (choice != null) return answer(waiting.id, choice, done, echo = false)
        }
        // Iridium: while Nebula is working the screen, a new message changes course instead of starting over.
        val live = jobs[conversationId]?.isActive == true && com.nebula.assistant.iridium.Iridium.state.value.active
        if (live && !STOP_WORDS.containsMatchIn(text.trim())) {
            steers.getOrPut(conversationId) { java.util.concurrent.ConcurrentLinkedQueue() }.add(text)
            com.nebula.assistant.iridium.Iridium.steered(text)
            return done.also { it.complete(Result("Okay, changing that.", null, null, false)) }
        }
        com.nebula.assistant.iridium.Iridium.request(text)
        jobs[conversationId]?.cancel()
        jobs[conversationId] = scope.launch {
            // A hard limit, so Nebula never thinks for minutes: a minute and a half for voice (room to wait out Groq's
            // per-minute limit or hand over to the next provider), a few minutes for chat tasks.
            val limit = if (conversationId in spoken) 90_000L else 240_000L
            val r = awake {
                try { kotlinx.coroutines.withTimeout(limit) { handle(conversationId, text) } }
                catch (e: kotlinx.coroutines.TimeoutCancellationException) { fail(conversationId, null, com.nebula.assistant.rovian.Stream.Failed(408, "turn limit")) }
                catch (e: Exception) { fail(conversationId, null, e) }
                finally { com.nebula.assistant.iridium.Iridium.end(); steers.remove(conversationId) }
            }
            done.complete(r)
        }
        return done
    }

    /** User answered a question/approval card. */
    fun answer(taskId: String, choices: List<String>, done: CompletableDeferred<Result> = CompletableDeferred(), echo: Boolean = true): CompletableDeferred<Result> {
        val task = Store.task(taskId) ?: return done.also { it.complete(Result("That task is gone.", null, null, false)) }
        val input = task.input ?: return done.also { it.complete(Result("Nothing to answer.", taskId, task.status, false)) }
        if (echo) Store.addMessage(task.conversationId, ChatMessage(role = "user", text = choices.joinToString(", "), taskId = taskId))
        Store.updateTask(taskId) { it.copy(status = TaskStatus.IN_PROGRESS, input = null,
            steps = it.steps.map { s -> if (s.status == StepStatus.WAITING) s.copy(status = StepStatus.DONE, detail = "You chose: ${choices.joinToString()}", verified = true) else s }) }
        jobs[task.conversationId] = scope.launch {
            val r = awake { try { resume(task, input, choices) } catch (e: Exception) { fail(task.conversationId, taskId, e) } finally { com.nebula.assistant.iridium.Iridium.end() } }
            done.complete(r)
        }
        return done
    }

    fun cancel(taskId: String) {
        val t = Store.task(taskId) ?: return
        jobs[t.conversationId]?.cancel()
        com.nebula.assistant.iridium.Iridium.end()
        File(pausedDir, "$taskId.json").delete()
        Store.updateTask(taskId) { it.copy(status = TaskStatus.CANCELLED, input = null, summary = it.summary.ifBlank { "Cancelled." }) }
        setActivity(t.conversationId, null)
    }

    fun stop(conversationId: String) {
        jobs[conversationId]?.cancel()
        com.nebula.assistant.iridium.Iridium.end()
        com.nebula.assistant.rovian.Coin.draft(conversationId, null)
        com.nebula.assistant.rovian.Coin.set(com.nebula.assistant.rovian.CoinState.INTERRUPTED)
        Store.tasks.value.filter { it.conversationId == conversationId && it.status == TaskStatus.IN_PROGRESS }.forEach {
            Store.updateTask(it.id) { t -> t.copy(status = TaskStatus.CANCELLED, summary = "Stopped by you.") }
        }
        setActivity(conversationId, null)
    }

    suspend fun testKey(key: String) = ai.test(key)

    // ================================================================ the loop

    private suspend fun handle(conversationId: String, text: String): Result {
        // Instant offline answers (time, date, battery, flashlight, timers, alarms).
        local.handle(text)?.takeIf { !it.closePanel }?.let { r ->
            if (r.launch != null) {
                val ok = runCatching { context.startActivity(r.launch); true }.getOrDefault(false)
                val t = NebulaTask(title = text.trim().replaceFirstChar { it.uppercase() }, conversationId = conversationId,
                    status = if (ok) TaskStatus.COMPLETED else TaskStatus.FAILED, kind = "phone",
                    steps = listOf(TaskStep(label = r.text.removeSuffix("."), status = if (ok) StepStatus.DONE else StepStatus.FAILED, verified = ok)),
                    summary = if (ok) r.text else "No clock app accepted that.")
                Store.upsertTask(t)
                Store.addMessage(conversationId, ChatMessage(role = "assistant", text = t.summary, taskId = t.id))
                Sounds.play(context, if (ok) NebulaSound.SUCCESS else NebulaSound.FAILURE)
                return Result(t.summary, t.id, t.status, false)
            }
            Store.addMessage(conversationId, ChatMessage(role = "assistant", text = r.text))
            return Result(r.text, null, null, false)
        }
        val run = Run(conversationId, buildMessages(conversationId))
        screenContext(run)
        return loop(run)
    }

    /**
     * Screen share: when it's on, Nebula looks at the screen first and tells the AI what's there, so
     * "what's this?", "reply to this" or "help me with this level" work without explaining.
     */
    private suspend fun screenContext(run: Run) {
        if (!prefs.screenShare) return
        val ax = NebulaAccessibility.instance ?: return
        // Nebula's own app on screen shows the AI nothing but this chat, so there's nothing to look at.
        val nebulaOnScreen = runCatching {
            androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        }.getOrDefault(false)
        if (nebulaOnScreen) return
        // Spoken turns: only when you point at the screen ("what's this?", "reply to her"). The AI can still look when
        // it needs to, with its look and read_screen tools, so everything else answers without the wait.
        val voice = run.conversationId in spoken
        val asked = Store.conversation(run.conversationId)?.messages?.lastOrNull { it.role == "user" }?.text.orEmpty()
        if (voice && !POINTS_AT_SCREEN.containsMatchIn(asked)) return
        setActivity(run.conversationId, "Looking at your screen…")
        val img = runCatching { ax.screenshotJpeg() }.getOrNull() ?: return
        // A look is a nice extra, never a reason to wait: if the picture model hasn't answered in 6 s, answer without it.
        // (Awaited from the side, because a slow connection can't be interrupted from inside.)
        val look = scope.async(Dispatchers.IO) {
            runCatching {
                ai.vision("Describe this phone screen for an assistant who will help the user with it: which app, what's shown, " +
                    "all important text (names, messages, numbers, prices, questions), and anything the user is likely asking about. Be concise but complete.", img)
            }.getOrNull()
        }
        val seen = kotlinx.coroutines.withTimeoutOrNull(if (voice) 3_500L else 6_000L) { look.await() }
            ?.takeIf { it.isNotBlank() && !it.startsWith("Vision isn't available") }
        if (seen == null) { look.cancel(); setActivity(run.conversationId, "Thinking…"); return }
        // Attach it to the user's latest message so the AI reads it as context, not as a request.
        for (i in run.messages.length() - 1 downTo 0) {
            val m = run.messages.optJSONObject(i) ?: continue
            if (m.optString("role") == "user") {
                m.put("content", m.optString("content") + "\n\n[Screen share — what's on my screen right now: ${seen.take(2500)}]")
                break
            }
        }
    }

    private suspend fun loop(run: Run): Result {
        ai.onWait = { msg -> setActivity(run.conversationId, msg) }
        tools.progress = { msg -> setActivity(run.conversationId, msg) }
        tools.conversationId = run.conversationId
        while (run.turns < MAX_TURNS) {
            run.turns++
            steers[run.conversationId]?.let { q ->
                while (true) {
                    val c = q.poll() ?: break
                    run.messages.put(JSONObject().put("role", "user").put("content",
                        "[Change of course while you work — keep what's already done that still fits, adjust the rest, and carry on without asking again]: $c"))
                }
            }
            setActivity(run.conversationId, if (run.turns == 1) "Thinking…" else "Working on it…")
            com.nebula.assistant.rovian.Coin.set(com.nebula.assistant.rovian.CoinState.THINKING)
            compact(run.messages)
            val lastUser = Store.conversation(run.conversationId)?.messages?.lastOrNull { it.role == "user" }
            val hasImage = run.turns == 1 && lastUser?.fileIds?.any { Store.file(it)?.mime?.startsWith("image/") == true } == true
            // Spoken turns always use the fast model: a voice reply should start in seconds.
            val cat = if (run.conversationId in spoken && !hasImage) com.nebula.assistant.rovian.Category.FAST
                else com.nebula.assistant.rovian.Router.route(lastUser?.text.orEmpty(), hasImage, prefs)
            val out = com.nebula.assistant.rovian.Stream.routed(cat, prefs, run.messages, ToolDefs.all, quick = run.conversationId in spoken,
                onModel = { m -> com.nebula.assistant.rovian.Coin.setModel("${m.provider.label} · ${com.nebula.assistant.rovian.Router.describe(cat)}") },
                onText = { t ->
                    com.nebula.assistant.rovian.Coin.set(com.nebula.assistant.rovian.CoinState.RESPONDING)
                    com.nebula.assistant.rovian.Coin.draft(run.conversationId, t.replace(Regex("【[^】]*】"), ""))
                    setActivity(run.conversationId, null)
                })
            com.nebula.assistant.rovian.Coin.draft(run.conversationId, null)
            val msg = out.message
            val calls = msg.optJSONArray("tool_calls")
            if (calls == null || calls.length() == 0) {
                val text = com.nebula.assistant.rovian.Coin.tidy(msg.optString("content").replace(Regex("【[^】]*】"), "").trim())
                return finalize(run, null, text.ifBlank { "Okay." })
            }
            com.nebula.assistant.rovian.Coin.set(com.nebula.assistant.rovian.CoinState.TOOL_EXECUTION)
            run.messages.put(JSONObject().put("role", "assistant").put("content", msg.optString("content").ifBlank { "" })
                .put("tool_calls", calls))
            for (i in 0 until calls.length()) {
                val call = calls.getJSONObject(i)
                val id = call.optString("id")
                val fn = call.optJSONObject("function") ?: JSONObject()
                val name = fn.optString("name")
                val args = runCatching { JSONObject(fn.optString("arguments").ifBlank { "{}" }) }.getOrDefault(JSONObject())

                if (name in ToolDefs.ACTION && run.taskId == null) createTask(run, name)
                setActivity(run.conversationId, label(name, args))
                val out = tools.run(name, args, id, run.taskId)
                record(run, out)

                if (out.finish != null) {
                    run.details = out.details
                    run.messages.put(tool(id, out.content))
                    for (j in i + 1 until calls.length()) run.messages.put(tool(calls.getJSONObject(j).optString("id"), "Not run: task finished."))
                    return finalize(run, out.finish, null)
                }
                if (out.pause != null) {
                    run.pendingCallId = id
                    run.deferredCallIds = (i + 1 until calls.length()).map { calls.getJSONObject(it).optString("id") }
                    return pause(run, out.pause)
                }
                run.messages.put(tool(id, out.content))
            }
        }
        return finalize(run, "failed" to "I stopped after $MAX_TURNS steps without finishing — the task was taking too long.", null)
    }

    private suspend fun resume(task: NebulaTask, input: InputRequest, choices: List<String>): Result {
        val run = loadPaused(task.id) ?: return Result("I lost track of that task. Please ask again.", task.id, TaskStatus.FAILED, false)
            .also { Store.updateTask(task.id) { t -> t.copy(status = TaskStatus.FAILED, summary = "Couldn't resume after the app restarted.") } }
        File(pausedDir, "${task.id}.json").delete()
        val callId = run.pendingCallId ?: input.toolCallId ?: ""
        val answer = choices.joinToString(", ")
        val approved = input.kind == "confirm" && choices.firstOrNull()?.let { it == input.options.firstOrNull() } == true

        // "Did it work?" check after an unverified action — the user's word becomes the verification.
        if (input.pendingAction?.optString("tool") == "_verify") {
            val worked = approved
            Store.updateTask(task.id) { t -> t.copy(status = if (worked) TaskStatus.COMPLETED else TaskStatus.FAILED,
                summary = if (worked) "${t.summary} (You confirmed it worked.)" else "You said it didn't work: ${t.summary}") }
            val txt = if (worked) "Great, marked as done." else "Got it — marked as failed. Tell me what to try differently."
            Store.addMessage(task.conversationId, ChatMessage(role = "assistant", text = txt, taskId = task.id))
            Sounds.play(context, if (worked) NebulaSound.SUCCESS else NebulaSound.FAILURE)
            return Result(txt, task.id, if (worked) TaskStatus.COMPLETED else TaskStatus.FAILED, false)
        }

        val content = when {
            input.pendingAction != null && approved -> {
                val pa = input.pendingAction
                setActivity(run.conversationId, label(pa.optString("tool"), pa.optJSONObject("args") ?: JSONObject()))
                val out = tools.run(pa.optString("tool"), pa.optJSONObject("args") ?: JSONObject(), callId, run.taskId)
                record(run, out)
                out.content
            }
            input.pendingAction != null -> {
                Store.updateTask(task.id) { t -> t.copy(steps = t.steps + TaskStep(label = "You declined", status = StepStatus.SKIPPED)) }
                "The user declined (chose “$answer”). Do not do it. Finish the task as cancelled unless they asked for something else."
            }
            else -> "The user answered: $answer"
        }
        run.messages.put(tool(callId, content))
        run.deferredCallIds.forEach { run.messages.put(tool(it, "Not run yet: call it again if it's still needed.")) }
        run.pendingCallId = null; run.deferredCallIds = emptyList()
        return loop(run)
    }

    // ================================================================ bookkeeping

    private fun createTask(run: Run, firstTool: String) {
        val userText = Store.conversation(run.conversationId)?.messages?.lastOrNull { it.role == "user" }?.text.orEmpty()
        val kind = when (firstTool) {
            "send_sms", "send_whatsapp", "call" -> "message"
            "create_document", "update_document" -> "document"
            "read_screen", "tap", "type_text", "scroll", "navigate", "open_app" -> "screen"
            "set_timer", "set_alarm", "flashlight" -> "phone"
            else -> "general"
        }
        val t = NebulaTask(title = userText.trim().replaceFirstChar { it.uppercase() }.take(80).ifBlank { "Task" },
            conversationId = run.conversationId, kind = kind)
        Store.upsertTask(t)
        run.taskId = t.id
    }

    private fun record(run: Run, out: ToolOutcome) {
        run.sources += out.sources.filter { s -> run.sources.none { it.url == s.url } }
        run.fileIds += out.fileIds.filter { it !in run.fileIds }
        val id = run.taskId ?: return
        Store.updateTask(id) { t ->
            var n = t
            if (out.plan != null) n = n.copy(plan = out.plan)
            if (out.step != null) n = n.copy(steps = n.steps + out.step)
            if (out.fileIds.isNotEmpty()) n = n.copy(fileIds = (n.fileIds + out.fileIds).distinct(),
                kind = if (n.kind == "general") "document" else n.kind)
            n
        }
    }

    private fun pause(run: Run, input: InputRequest): Result {
        savePaused(run)
        val id = run.taskId ?: run.also { createTask(it, "ask_user") }.taskId!!
        Store.updateTask(id) { it.copy(status = TaskStatus.REQUIRES_INPUT, input = input) }
        Store.addMessage(run.conversationId, ChatMessage(role = "assistant", text = input.question, taskId = id))
        setActivity(run.conversationId, null)
        Sounds.play(context, NebulaSound.NEEDS_INPUT)
        return Result(input.question, id, TaskStatus.REQUIRES_INPUT, true)
    }

    private fun finalize(run: Run, finish: Pair<String, String>?, text: String?): Result {
        setActivity(run.conversationId, null)
        val id = run.taskId
        val reply = (finish?.second?.takeIf { it.isNotBlank() } ?: text).orEmpty().ifBlank { "Done." }
        if (id == null) {
            Store.addMessage(run.conversationId, ChatMessage(role = "assistant", text = reply, sources = run.sources.toList(), fileIds = run.fileIds.toList()))
            com.nebula.assistant.rovian.Coin.set(com.nebula.assistant.rovian.CoinState.WAITING)
            return Result(clean(reply), null, null, false)
        }
        val task = Store.task(id)!!
        val actions = task.steps.filter { it.status != StepStatus.WAITING && it.status != StepStatus.SKIPPED && it.label != "Read the screen" }
        val claimed = finish?.first?.lowercase() ?: "completed"
        val last = actions.lastOrNull()
        val anyVerified = actions.any { it.status == StepStatus.DONE && it.verified }
        val declined = task.steps.any { it.status == StepStatus.SKIPPED }

        var status: TaskStatus
        var summary = reply
        var input: InputRequest? = null
        when {
            claimed.startsWith("cancel") || (declined && claimed != "completed") -> status = TaskStatus.CANCELLED
            claimed.startsWith("fail") -> status = TaskStatus.FAILED
            last?.status == StepStatus.FAILED -> { status = TaskStatus.FAILED; if (!reply.contains("couldn", true) && !reply.contains("fail", true)) summary = "${last.label} failed: ${last.detail}" }
            last != null && last.status == StepStatus.DONE && last.verified -> status = TaskStatus.COMPLETED
            anyVerified || actions.isNotEmpty() -> {
                // Something was done but the final step couldn't be confirmed: ask, don't claim.
                status = TaskStatus.REQUIRES_INPUT
                input = InputRequest("confirm", "I couldn't confirm the last step (“${last?.label ?: "the action"}”). Did it work?",
                    listOf("Yes, it worked", "No"), pendingAction = JSONObject().put("tool", "_verify"))
                savePaused(run)
            }
            task.steps.any { it.label == "Read the screen" && it.verified } -> status = TaskStatus.COMPLETED // pure "read my screen"
            else -> { status = TaskStatus.FAILED; summary = "Nothing could be done or confirmed. $reply" }
        }
        Store.updateTask(id) { it.copy(status = status, summary = summary, input = input, fileIds = (it.fileIds + run.fileIds).distinct()) }
        val shown = run.details?.let { "$summary\n\n$it" } ?: summary
        Store.addMessage(run.conversationId, ChatMessage(role = "assistant", text = input?.question?.let { "$shown\n\n$it" } ?: shown,
            taskId = id, sources = run.sources.toList(), fileIds = run.fileIds.toList()))
        Sounds.play(context, when (status) {
            TaskStatus.COMPLETED -> NebulaSound.SUCCESS
            TaskStatus.REQUIRES_INPUT -> NebulaSound.NEEDS_INPUT
            TaskStatus.FAILED -> NebulaSound.FAILURE
            else -> NebulaSound.SOFT
        })
        com.nebula.assistant.rovian.Coin.set(com.nebula.assistant.rovian.CoinState.WAITING)
        return Result(clean(summary), id, status, status == TaskStatus.REQUIRES_INPUT)
    }

    private fun fail(conversationId: String, taskId: String?, e: Exception): Result {
        if (e is kotlinx.coroutines.CancellationException) { com.nebula.assistant.rovian.Coin.draft(conversationId, null); throw e }
        setActivity(conversationId, null)
        com.nebula.assistant.rovian.Coin.draft(conversationId, null)
        com.nebula.assistant.rovian.Coin.set(com.nebula.assistant.rovian.CoinState.WAITING)
        val spoken = (e as? AiClient.Spoken)?.spoken ?: (e as? com.nebula.assistant.rovian.Stream.Failed)?.let { friendly(it) }
            ?: if (e is java.net.SocketTimeoutException || e is java.io.IOException) "Sorry, I couldn't get through just now. Give it another go in a moment."
            else "Sorry, that one didn't work. Give it another go?"
        // The real cause, under the friendly line in the chat (not spoken), so a failure always says why.
        val why = com.nebula.assistant.rovian.Stream.lastWhy.also { com.nebula.assistant.rovian.Stream.lastWhy = null }
        val shown = if (why != null) "$spoken\n\nWhy: $why" else spoken
        val tid = taskId ?: Store.tasks.value.firstOrNull { it.conversationId == conversationId && it.status == TaskStatus.IN_PROGRESS }?.id
        tid?.let { Store.updateTask(it) { t -> t.copy(status = TaskStatus.FAILED, summary = spoken, input = null) } }
        Store.addMessage(conversationId, ChatMessage(role = "error", text = shown, taskId = tid))
        Sounds.play(context, NebulaSound.FAILURE)
        return Result(spoken, tid, if (tid != null) TaskStatus.FAILED else null, false)
    }

    /** What the user hears when thinking fails: plain, calm, and never "provider X is busy". */
    private fun friendly(e: com.nebula.assistant.rovian.Stream.Failed) = when (e.code) {
        401, 403 -> "My Groq key isn't working. Check it in Settings, and tap Check connections there to see why."
        402 -> "My AI account needs attention before I can answer. Tap Check connections in Settings."
        408 -> "Sorry, that took too long, so I stopped. Want to try again?"
        413 -> "That was too much for me in one go. Try a shorter request, or start a new chat."
        429 -> "My AI plan is at its limit for this minute. Give me a moment and ask again."
        else -> "Sorry, I couldn't get through just now. Give it another go in a moment."
    }

    private fun setActivity(conversationId: String, text: String?) {
        _activity.value = _activity.value.toMutableMap().apply { if (text == null) remove(conversationId) else put(conversationId, text) }
    }

    /**
     * Keeps the conversation small enough for the AI's free tier: only the two newest screen readings stay in
     * full; older ones shrink to a one-line note. (Old screens are out of date anyway.)
     */
    private fun compact(messages: JSONArray) {
        var keep = 2
        for (i in messages.length() - 1 downTo 0) {
            val m = messages.optJSONObject(i) ?: continue
            if (m.optString("role") != "tool") continue
            val c = m.optString("content")
            if (c.length < 1200 || c.startsWith("[older")) continue
            if (keep > 0) { keep--; continue }
            val head = Regex("\"result\":\"([^\"]{0,200})").find(c)?.groupValues?.get(1) ?: c.take(200)
            m.put("content", "[older screen reading removed to save space] $head")
        }
    }

    private fun tool(id: String, content: String) = JSONObject().put("role", "tool").put("tool_call_id", id).put("content", content)

    private fun label(name: String, a: JSONObject) = when (name) {
        "web_search" -> "Searching the web…"
        "read_screen" -> "Reading the screen…"
        "collect_list" -> "Reading the whole list…"
        "look" -> "Looking at the screen…"
        "tap" -> "Tapping ${a.optString("target").take(30)}…"
        "type_text" -> "Typing…"
        "scroll" -> "Scrolling…"
        "open_app" -> "Opening ${a.optString("name")}…"
        "find_contact" -> "Looking up ${a.optString("name")}…"
        "send_sms" -> "Sending SMS…"
        "send_whatsapp" -> "Sending on WhatsApp…"
        "call" -> "Calling…"
        "create_document" -> "Creating your file…"
        "start_document" -> "Starting your document…"
        "notebook" -> "Writing in your notebook…"
        "update_document" -> "Updating your file…"
        "get_document" -> "Opening your file…"
        "plan" -> "Planning…"
        else -> "Working on it…"
    }

    /** Maps a typed/spoken reply ("yes", "send it", "the second one") onto the card's options. */
    private fun matchAnswer(input: InputRequest, text: String): List<String>? {
        val t = text.lowercase().trim().trimEnd('.', '!')
        if (input.kind == "text" || input.options.isEmpty()) return listOf(text.trim())
        input.options.firstOrNull { it.equals(t, true) }?.let { return listOf(it) }
        if (input.kind == "confirm") {
            if (Regex("^(yes|yeah|yep|sure|ok|okay|do it|go ahead|send( it)?|call|confirm|tap it|it worked|correct)\\b").containsMatchIn(t)) return listOf(input.options.first())
            if (Regex("^(no|nope|cancel|stop|don't|do not|never mind)\\b").containsMatchIn(t)) return listOf(input.options.last())
        }
        val ordinals = listOf("first", "second", "third", "fourth", "fifth", "sixth")
        ordinals.forEachIndexed { i, o -> if (t.contains(o) && i < input.options.size) return listOf(input.options[i]) }
        input.options.firstOrNull { t.contains(it.lowercase()) || it.lowercase().contains(t) }?.let { return listOf(it) }
        return if (input.kind == "choice") listOf(text.trim()) else null
    }

    private fun buildMessages(conversationId: String): JSONArray {
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", systemPrompt(conversationId in spoken)))
        val history = Store.conversation(conversationId)?.messages.orEmpty().filter { it.role == "user" || it.role == "assistant" }.takeLast(14)
        val lastUserId = history.lastOrNull { it.role == "user" }?.id
        history.forEach { m ->
            val text = m.text.take(4000) + if (m.fileIds.isNotEmpty()) "\n[files: ${m.fileIds.joinToString { id -> Store.file(id)?.let { "${it.fileName} id=${it.id}" } ?: id }}]" else ""
            val images = if (m.id == lastUserId) m.fileIds.mapNotNull { Store.file(it) }.filter { it.mime.startsWith("image/") && File(it.path).exists() } else emptyList()
            if (images.isEmpty()) msgs.put(JSONObject().put("role", m.role).put("content", text))
            else {
                val parts = JSONArray().put(JSONObject().put("type", "text").put("text", text.ifBlank { "What's in this picture?" }))
                images.take(3).forEach { f -> parts.put(JSONObject().put("type", "image_url").put("image_url", JSONObject()
                    .put("url", "data:${f.mime};base64," + android.util.Base64.encodeToString(shrink(File(f.path)), android.util.Base64.NO_WRAP)))) }
                msgs.put(JSONObject().put("role", "user").put("content", parts))
            }
        }
        return msgs
    }

    /** Images go to the model at most 1280 px on the long side (smaller, faster, cheaper). */
    private fun shrink(f: File): ByteArray = runCatching {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, o)
        var sample = 1; while (maxOf(o.outWidth, o.outHeight) / sample > 1280) sample *= 2
        val bmp = android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }.getOrElse { f.readBytes() }

    private fun memoryBlock(): String {
        if (!prefs.memoryOn) return "Memory is OFF: don't use remember; if asked to remember something, say they can switch Memory on in Settings."
        val q = Store.conversations.value.firstOrNull()?.messages?.lastOrNull { it.role == "user" }?.text.orEmpty()
        val mem = com.nebula.assistant.rovian.Memory.relevant(q)
        return "Memory is ON. Use remember for lasting facts/preferences the user shares or asks you to keep (not every detail). " +
            "Use forget when asked. Current instructions always beat old memories.\n" +
            if (mem.isEmpty()) "Saved memories: none yet." else "Saved memories:\n" + mem.joinToString("\n") { "- ${it.text}" }
    }

    private fun systemPrompt(voice: Boolean = false): String {
        val now = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH).format(Date())
        val files = Store.files.value.take(12).joinToString("\n") { "- ${it.fileName} (id=${it.id}, ${it.ext})" }.ifBlank { "none yet" }
        val screen = if (NebulaAccessibility.instance != null) "ON" else "OFF (screen tools will fail; tell the user to enable it)"
        return """
You are Nebula, Rovian's AI assistant (Nebula 3.6, powered by Rovian Intelligence 26.4). You talk naturally and DO things on the user's Android phone using tools.
Now: $now (${TimeZone.getDefault().id}). Screen control: $screen.${if (com.nebula.assistant.game.R3cket.inGame.value) "\nR3cket game mode: the user is playing ${com.nebula.assistant.game.R3cket.gameName.value}. Keep replies to one short sentence, don't open other apps unless asked, and use autoclicker for repeated tapping." else ""}
${prefs.userName.takeIf { it.isNotBlank() }?.let { "The user's name is $it — use it naturally now and then, never every message.\n" } ?: ""}Recent files Nebula made:
$files

How to work:
- Do the task with tools instead of explaining how. Plain questions: answer directly; use web_search for anything current.
- Multi-step tasks: call plan first, then act step by step.
- Screen tasks: open_app, then act. Every tap/type/scroll/open result includes "screen_now" (the screen after the action), so you rarely need read_screen. Use the [numbers] from the newest screen only — numbers change after every action.
- Work like a careful person: one action at a time, check screen_now, and if you're on the wrong screen, go back (navigate back) and try another route (search box, tabs, menu, scrolling). Don't repeat an action that didn't work; try something different.
- Whole lists (all songs in a playlist, all chats, all emails): open the list, then call collect_list ONCE and work from its rows. Don't scroll manually through long lists.
- When labels aren't enough (icons, badges like the "E" explicit mark, images, games), use look with a precise question.
- Shortcuts: open_url with app links is faster than tapping — e.g. Spotify Liked Songs: spotify:collection:tracks ; a Spotify search: spotify:search:QUERY ; YouTube search: https://www.youtube.com/results?search_query=QUERY ; Maps directions: google.navigation:q=PLACE ; WhatsApp chat: https://wa.me/NUMBER.
- Break requests into steps yourself: "open Spotify and play a song" = (1) play_music with a song you pick (it opens Spotify and starts playback) (2) check the result. Tool arguments only ever hold their own part (open_app name = "Spotify"). Never pass a whole sentence as an app name.
- Playing music: use play_music first ("a song of your choice" = pick a real, popular song). If it reports it couldn't confirm playback, fall back to open_url spotify:search:QUERY and tap the first song row in screen_now.
- Spotify marks explicit songs with "Explicit" or an "E" badge in each row. If a row has no marker it's clean. If the list doesn't show markers, use look on each screen.
- Long results (e.g. a list of 80 songs): say how many in the summary and put the full list in finish_task details, one per line (or create a document if the user asks for a file).
- Calendar Intelligence is ${if (com.nebula.assistant.intel.CalendarIntel.connected(context)) "CONNECTED: use the calendar tool for anything about their schedule, free time or next event, and answer naturally from its results only" else "not connected: if they ask about their schedule, say they can connect it in Settings › Rovian Intelligence (never guess)"}.
- Reminders ("remind me at 5 to…", "remind me before my next appointment"): use the remind tool. If no time is given, ask_user for one.
- Messaging: use find_contact unless a number is given. If several numbers/people match, ask_user to pick. Use send_sms by default, send_whatsapp if they mention WhatsApp. Approval is handled for you — never ask "should I send?" yourself.
- Files: for a NEW document use start_document (background; include everything in the brief). create_document is for quick small files only; write substantial, well-structured, professional content and call it ONCE with the full spec. To edit, call get_document then update_document with the complete edited spec. "Turn this conversation into a PDF" = summarise the chat into a pdf.
- Missing essential details (who, which, when)? ask_user with short tappable options. Don't ask about things you can reasonably decide.
- Tool results say "verified". Never claim something happened unless a tool verified it. If unverified, check (read_screen) or say so.
- Always end a task with finish_task(outcome, summary). Summaries are read aloud: 1-2 short plain sentences, no markdown, no URLs.
- Images: create_image makes or edits pictures (Nebula Create) in the background; the image appears in the chat by itself. "Change it / make it brighter" after an image = create_image with edit_last=true.
- If the user attached a photo, it is included in their message: look at it and answer about it.
${memoryBlock()}
${com.nebula.assistant.rovian.Cox.RULES.trim()}
${com.nebula.assistant.voice.Lang.rule(prefs.voiceLanguage)}
${runCatching { com.nebula.assistant.rovian.Cox.block(context) }.getOrDefault("")}
${com.nebula.assistant.rovian.Coin.STYLE}
${if (voice) com.nebula.assistant.rovian.Coin.VOICE else ""}
""".trim()
    }

    private fun clean(s: String) = s.replace(Regex("【[^】]*】"), "").replace(Regex("\\*\\*|__|`|#+ "), "").trim()

    // ================================================================ paused runs survive restarts

    private fun savePaused(run: Run) {
        val id = run.taskId ?: return
        runCatching {
            File(pausedDir, "$id.json").writeText(JSONObject().put("conversationId", run.conversationId).put("messages", run.messages)
                .put("taskId", id).put("pending", run.pendingCallId ?: JSONObject.NULL).put("deferred", JSONArray(run.deferredCallIds))
                .put("files", JSONArray(run.fileIds)).put("turns", run.turns)
                .put("sources", JSONArray(run.sources.map { JSONObject().put("title", it.title).put("url", it.url) })).toString())
        }
    }

    private fun loadPaused(taskId: String): Run? = runCatching {
        val o = JSONObject(File(pausedDir, "$taskId.json").readText())
        Run(o.getString("conversationId"), o.getJSONArray("messages"), taskId,
            (0 until (o.optJSONArray("sources")?.length() ?: 0)).map { o.getJSONArray("sources").getJSONObject(it).let { s -> Source(s.optString("title"), s.optString("url")) } }.toMutableList(),
            (0 until (o.optJSONArray("files")?.length() ?: 0)).map { o.getJSONArray("files").getString(it) }.toMutableList(),
            o.optString("pending").takeIf { it.isNotBlank() && it != "null" },
            (0 until (o.optJSONArray("deferred")?.length() ?: 0)).map { o.getJSONArray("deferred").getString(it) },
            o.optInt("turns"))
    }.getOrNull()

    companion object {
        private const val MAX_TURNS = 45
        private val STOP_WORDS = Regex("^(stop|cancel|nevermind|never mind|abort|quit)[.! ]*$", RegexOption.IGNORE_CASE)
        /** Words that point at what's on the screen, so a spoken turn knows to look first. */
        private val POINTS_AT_SCREEN = Regex("\\b(this|these|screen|reply|respond|read (it|this|that)( out)?|what am i (looking at|seeing)|on my (phone|display)|level)\\b", RegexOption.IGNORE_CASE)
        @Volatile private var instance: TaskEngine? = null
        fun get(context: Context): TaskEngine = instance ?: synchronized(this) {
            instance ?: TaskEngine(context.applicationContext).also { instance = it }
        }
    }
}
