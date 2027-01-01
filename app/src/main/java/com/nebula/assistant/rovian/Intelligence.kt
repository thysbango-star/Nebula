package com.nebula.assistant.rovian

import com.nebula.assistant.data.NebulaPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Rovian Intelligence 26.4 — the model registry and router.
 *
 * Groq is the brain. Every chat provider here speaks the OpenAI-compatible Chat Completions API (Groq, Gemini's
 * OpenAI endpoint, OpenAI), so one streaming client serves all of them. The registry is data: swap a model by editing a line, not the app.
 */
enum class Category { FAST, REASONING, CODING, VISION }

enum class Provider(val label: String, val base: String) {
    GEMINI("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai"),
    OPENAI("OpenAI", "https://api.openai.com/v1"),
    /** The brain: text, tools and reasoning. Never a voice and never pictures. */
    GROQ("Groq", "https://api.groq.com/openai/v1"),
}

data class ModelEntry(
    val provider: Provider,
    val id: String,
    val categories: Set<Category>,
    val tools: Boolean = true,
    val vision: Boolean = false,
    val context: Int = 128_000,
    /** USD per 1M tokens in / out, where the provider publishes it (15 Dec 2026). */
    val price: String = "",
)

object Registry {
    val models = listOf(
        ModelEntry(Provider.GEMINI, "gemini-3.8-flash", setOf(Category.FAST, Category.VISION), vision = true),
        ModelEntry(Provider.GEMINI, "gemini-4-argon", setOf(Category.REASONING, Category.CODING), vision = true),
        ModelEntry(Provider.OPENAI, "gpt-6.3-astra", setOf(Category.REASONING, Category.CODING), vision = true, price = "$8 / $40"),
        ModelEntry(Provider.GROQ, "openai/gpt-oss-120b", setOf(Category.FAST, Category.REASONING, Category.CODING), context = 131_072, price = "$0.15 / $0.60"),
        // Groq's free plan gives each model its own allowance (8K tokens a minute, 100 requests a day), so when the
        // big model is at its limit the brain moves to these before leaving Groq.
        ModelEntry(Provider.GROQ, "openai/gpt-oss-20b", setOf(Category.FAST, Category.REASONING, Category.CODING), context = 131_072),
        ModelEntry(Provider.GROQ, "qwen/qwen3.8-27b", setOf(Category.FAST, Category.REASONING, Category.CODING), context = 131_072),
    )

    /** Preferred order per category. The first one with a key wins; the rest are fallbacks. */
    private val order = mapOf(
        Category.FAST to listOf("openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b", "gemini-3.8-flash", "gpt-6.3-astra"),
        Category.REASONING to listOf("openai/gpt-oss-120b", "qwen/qwen3.8-27b", "openai/gpt-oss-20b", "gemini-4-argon", "gpt-6.3-astra"),
        Category.CODING to listOf("openai/gpt-oss-120b", "qwen/qwen3.8-27b", "openai/gpt-oss-20b", "gemini-4-argon", "gpt-6.3-astra"),
        Category.VISION to listOf("gemini-3.8-flash", "gpt-6.3-astra"),
    )

    fun candidates(cat: Category, prefs: NebulaPrefs): List<ModelEntry> =
        order.getValue(cat).mapNotNull { id -> models.firstOrNull { it.id == id } }
            .filter { keyFor(it.provider, prefs).isNotBlank() && (benched[it.provider] ?: 0L) < System.currentTimeMillis()
                && (cooling[it.id] ?: 0L) < System.currentTimeMillis() }
            .ifEmpty {
                // Everything is resting: still try the soonest one rather than answer nothing.
                order.getValue(cat).mapNotNull { id -> models.firstOrNull { it.id == id } }
                    .filter { keyFor(it.provider, prefs).isNotBlank() && (benched[it.provider] ?: 0L) < System.currentTimeMillis() }
                    .sortedBy { cooling[it.id] ?: 0L }.take(1)
            }

    /** Models resting until their per-minute or per-day allowance comes back, so Nebula doesn't knock on them every turn. */
    val cooling = java.util.concurrent.ConcurrentHashMap<String, Long>()
    fun cool(id: String, seconds: Double) { cooling[id] = System.currentTimeMillis() + (seconds * 1000).toLong().coerceAtMost(6 * 3600_000L) }

    /** Providers set aside for a while because their account can't answer (no credit, key refused). */
    val benched = java.util.concurrent.ConcurrentHashMap<Provider, Long>()
    fun bench(p: Provider, minutes: Int) { benched[p] = System.currentTimeMillis() + minutes * 60_000L }

    /** Keys exactly as AiClient sends them: no spaces, line breaks or quotes from pasting. */
    fun keyFor(p: Provider, prefs: NebulaPrefs) = NebulaPrefs.cleanKey(when (p) {
        Provider.GEMINI -> prefs.geminiKey; Provider.OPENAI -> prefs.openaiKey; Provider.GROQ -> prefs.groqKey
    })
}

object Router {
    private val code = Regex("\\b(code|function|bug|error|stack ?trace|kotlin|python|javascript|typescript|sql|regex|compile|api|script)\\b|```", RegexOption.IGNORE_CASE)
    private val deep = Regex("\\b(analy[sz]e|compare|explain why|prove|plan (a|my|the)|strategy|pros and cons|step[- ]by[- ]step|in depth|detailed|research|calculate|evaluate|design)\\b", RegexOption.IGNORE_CASE)

    /** Picks a category for a request. Phone actions stay on the fast tool model: they need speed, not essays. */
    fun route(text: String, hasImage: Boolean, prefs: NebulaPrefs): Category = when {
        hasImage -> Category.VISION
        prefs.intelMode == "fast" -> Category.FAST
        prefs.intelMode == "reasoning" -> Category.REASONING
        code.containsMatchIn(text) -> Category.CODING
        deep.containsMatchIn(text) && text.length > 60 -> Category.REASONING
        else -> Category.FAST
    }

    fun describe(cat: Category) = when (cat) { Category.FAST -> "Fast"; Category.REASONING -> "Reasoning"; Category.CODING -> "Coding"; Category.VISION -> "Vision" }
}

/** One streaming, cancellable client for any OpenAI-compatible provider. */
object Stream {
    /** [retryAfter]: seconds the provider asked us to wait (Groq's free plan says "try again in 11.2s"). */
    class Failed(val code: Int, msg: String, val retryAfter: Double? = null) : Exception(msg)

    /** Reads "try again in 11.2s", "in 450ms" or "in 1m3.5s" from a provider's error message. */
    fun waitHint(msg: String): Double? {
        val m = Regex("try again in (?:(\\d+)m)?([0-9.]+)(ms|s)", RegexOption.IGNORE_CASE).find(msg) ?: return null
        val v = m.groupValues[2].toDoubleOrNull() ?: return null
        return (m.groupValues[1].toDoubleOrNull() ?: 0.0) * 60 + if (m.groupValues[3].lowercase() == "ms") v / 1000 else v
    }

    /** A copy of the conversation with long tool results and old screen readings cut down, for a provider that says the request is too big. */
    fun slim(messages: JSONArray): JSONArray {
        val out = JSONArray(messages.toString())
        val last = out.length() - 1
        for (i in 0 until out.length()) {
            val m = out.optJSONObject(i) ?: continue
            if (m.optString("role") == "system") continue
            val c = m.opt("content") as? String ?: continue
            val cap = if (i >= last - 1) 3000 else 500
            if (c.length > cap) m.put("content", c.take(cap) + " [shortened]")
        }
        return out
    }

    data class Out(val message: JSONObject, val model: ModelEntry)

    /** Why each provider failed on the last failed turn, in plain words, shown under the error so the cause is visible. */
    @Volatile var lastWhy: String? = null

    /** Groq's long error messages, said briefly. */
    fun reason(e: Failed): String {
        val t = e.message.orEmpty()
        val back = e.retryAfter?.let { s -> if (s < 90) " (back in ${s.toInt().coerceAtLeast(1)} s)" else " (back in about ${(s / 60).toInt().coerceAtLeast(1)} min)" } ?: ""
        return when {
            Regex("tokens per day|TPD", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "today's free token allowance is used up$back"
            Regex("requests per day|RPD", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "today's free requests are used up$back"
            Regex("tokens per minute|TPM", RegexOption.IGNORE_CASE).containsMatchIn(t) && e.code == 413 -> "the request is too big for the free plan"
            Regex("tokens per minute|TPM|requests per minute|RPM", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "at the free plan's limit for this minute$back"
            e.code == 401 || e.code == 403 -> "the key was refused"
            e.code == 402 -> "the account needs credit"
            e.code == 404 -> "that model isn't available to this key"
            else -> "error ${e.code}: ${t.take(90)}"
        }
    }

    /**
     * Streams a chat completion. [onText] gets the reply text as it grows. Tool calls are assembled from their deltas.
     * Cancelling the coroutine closes the connection, so the provider stops generating.
     */
    suspend fun chat(m: ModelEntry, key: String, messages: JSONArray, tools: JSONArray?, onText: (String) -> Unit, cat: Category = Category.FAST, quick: Boolean = false): Out = withContext(Dispatchers.IO) {
        val body = JSONObject().put("model", m.id).put("messages", messages).put("stream", true)
        // Light thinking for quick answers and voice; Groq thinks a little more for reasoning and code.
        if (m.id == "gemini-3.8-flash") body.put("reasoning_effort", "low")
        if (m.id.startsWith("openai/gpt-oss")) body.put("reasoning_effort", if (cat == Category.FAST) "low" else "medium")
        // Groq's free plan allows 8K tokens a minute, so ask for a sensible answer length instead of the model's 65K default.
        if (m.provider == Provider.GROQ) body.put("max_completion_tokens", if (cat == Category.FAST) 2048 else 3072)
        if (tools != null && tools.length() > 0 && m.tools) body.put("tools", tools).put("tool_choice", "auto")
        val c = (URL("${m.provider.base}/chat/completions").openConnection() as HttpURLConnection).apply {
            // Groq streams within a second or two, so a silent Groq is a stuck one: give up on it soon enough that
            // the next provider still has time inside the voice minute.
            val groq = m.provider == Provider.GROQ
            requestMethod = "POST"; doOutput = true; connectTimeout = if (groq) 8_000 else 12_000; readTimeout = if (groq) (if (quick) 10_000 else 20_000) else (if (quick) 20_000 else 35_000)
            setRequestProperty("Authorization", "Bearer $key"); setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "text/event-stream")
        }
        try {
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode !in 200..299) {
                val err = c.errorStream?.bufferedReader()?.readText().orEmpty()
                val msg = runCatching { JSONObject(err).getJSONObject("error").optString("message") }.getOrNull() ?: err.take(200)
                // No credit / billing problems come back as 429 too: that isn't "busy", so say what it is.
                val noCredit = Regex("insufficient_quota|quota|billing|credit", RegexOption.IGNORE_CASE).containsMatchIn(err)
                    && !Regex("per minute|rate limit|RPM|TPM", RegexOption.IGNORE_CASE).containsMatchIn(err)
                val wait = c.getHeaderField("retry-after")?.toDoubleOrNull() ?: waitHint(msg)
                throw Failed(if (noCredit) 402 else c.responseCode, msg.ifBlank { "HTTP ${c.responseCode}" }, wait)
            }
            val text = StringBuilder()
            val calls = sortedMapOf<Int, JSONObject>()
            c.inputStream.bufferedReader().use { r ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = r.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    val d = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    // An error in the middle of the stream (Groq sends these): say so instead of ending with an empty answer.
                    d.optJSONObject("error")?.let { e -> throw Failed(502, e.optString("message").ifBlank { "The AI stopped mid-answer." }, waitHint(e.optString("message"))) }
                    val delta = d.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: continue
                    delta.optString("content").takeIf { it.isNotEmpty() && it != "null" }?.let { text.append(it); onText(text.toString()) }
                    val tc = delta.optJSONArray("tool_calls") ?: continue
                    for (i in 0 until tc.length()) {
                        val part = tc.getJSONObject(i)
                        val idx = part.optInt("index", calls.size)
                        val cur = calls.getOrPut(idx) { JSONObject().put("type", "function").put("function", JSONObject().put("name", "").put("arguments", "")) }
                        part.optString("id").takeIf { it.isNotBlank() && it != "null" }?.let { cur.put("id", it) }
                        part.optJSONObject("function")?.let { f ->
                            val fn = cur.getJSONObject("function")
                            f.optString("name").takeIf { it.isNotBlank() && it != "null" }?.let { fn.put("name", fn.optString("name") + it) }
                            f.optString("arguments").takeIf { it != "null" }?.let { fn.put("arguments", fn.optString("arguments") + it) }
                        }
                    }
                }
            }
            val msg = JSONObject().put("role", "assistant").put("content", text.toString())
            if (calls.isNotEmpty()) msg.put("tool_calls", JSONArray().apply {
                calls.values.forEachIndexed { i, o -> if (!o.has("id")) o.put("id", "call_$i"); put(o) }
            })
            Out(msg, m)
        } finally { c.disconnect() }
    }

    /**
     * Tries each model for the category in order. A provider that fails (down, bad key, model retired) falls through
     * to the next instead of leaving the chat loading. Rate limits on the last option are reported, not hidden.
     */
    suspend fun routed(cat: Category, prefs: NebulaPrefs, messages: JSONArray, tools: JSONArray?, quick: Boolean = false, onModel: (ModelEntry) -> Unit, onText: (String) -> Unit): Out {
        val list = Registry.candidates(cat, prefs).ifEmpty { Registry.candidates(Category.FAST, prefs) }
        if (list.isEmpty()) throw Failed(401, "No AI key yet. Add your Groq key in Settings.")
        var last: Exception? = null
        val why = mutableListOf<String>()
        fun note(w: String) { why += w; lastWhy = why.joinToString("\n") }   // kept as it goes, so a turn cut off by the time limit still says why
        lastWhy = null
        for ((i, m) in list.withIndex()) {
            onModel(m)
            var waits = 0
            var msgs = messages
            var slimmed = false
            while (true) {
                try { return chat(m, Registry.keyFor(m.provider, prefs), msgs, tools, onText, cat, quick) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Failed) {
                    last = e
                    // An account that can't answer (no credit, key refused) is set aside for a while instead of retried.
                    if (e.code == 402) Registry.bench(m.provider, 60)
                    if (e.code == 401 || e.code == 403) Registry.bench(m.provider, 10)
                    // Groq's free plan counts tokens per minute and says how long to wait. A short wait keeps the brain on
                    // Groq instead of handing over; with nowhere else to go, one short wait anyway. Never minutes.
                    val wait = e.retryAfter
                    // Spoken turns can't sit through that: they move straight on, and wait (at most 4 s) only on the last option.
                    val longest = if (quick) 4.0 else 12.0
                    if (e.code == 429 && waits < 1 && ((!quick && wait != null && wait <= 12.0) || i == list.lastIndex)) {
                        waits++; kotlinx.coroutines.delay(((wait ?: 3.0).coerceIn(1.0, longest) * 1000).toLong()); continue
                    }
                    // Too big for the per-minute allowance: send a slimmer copy once before giving up on this provider.
                    if (e.code == 413 && !slimmed) { slimmed = true; msgs = slim(msgs); continue }
                    // At its allowance: rest this model until Groq says it's back, and move on to the next one.
                    if (e.code == 429) Registry.cool(m.id, wait ?: 20.0)
                    note("${m.provider.label} ${m.id.substringAfter('/')}: ${reason(e)}")
                    break
                }
                catch (e: java.net.SocketTimeoutException) { last = Failed(408, "No answer in time"); note("${m.provider.label} ${m.id.substringAfter('/')}: no answer in time"); break }
                catch (e: java.io.IOException) { last = Failed(503, e.message ?: "Connection problem"); note("${m.provider.label}: couldn't connect (${e.javaClass.simpleName})"); break }
                catch (e: Exception) { last = e; note("${m.provider.label}: ${e.javaClass.simpleName}"); break }
            }
        }
        throw last ?: Failed(500, "Every AI provider failed.")
    }
}
