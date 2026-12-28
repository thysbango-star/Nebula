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
    )

    /** Preferred order per category. The first one with a key wins; the rest are fallbacks. */
    private val order = mapOf(
        Category.FAST to listOf("openai/gpt-oss-120b", "gemini-3.8-flash", "gpt-6.3-astra"),
        Category.REASONING to listOf("openai/gpt-oss-120b", "gemini-4-argon", "gpt-6.3-astra"),
        Category.CODING to listOf("openai/gpt-oss-120b", "gemini-4-argon", "gpt-6.3-astra"),
        Category.VISION to listOf("gemini-3.8-flash", "gpt-6.3-astra"),
    )

    fun candidates(cat: Category, prefs: NebulaPrefs): List<ModelEntry> =
        order.getValue(cat).mapNotNull { id -> models.firstOrNull { it.id == id } }
            .filter { keyFor(it.provider, prefs).isNotBlank() && (benched[it.provider] ?: 0L) < System.currentTimeMillis() }

    /** Providers set aside for a while because their account can't answer (no credit, key refused). */
    val benched = java.util.concurrent.ConcurrentHashMap<Provider, Long>()
    fun bench(p: Provider, minutes: Int) { benched[p] = System.currentTimeMillis() + minutes * 60_000L }

    fun keyFor(p: Provider, prefs: NebulaPrefs) = when (p) {
        Provider.GEMINI -> prefs.geminiKey; Provider.OPENAI -> prefs.openaiKey; Provider.GROQ -> prefs.groqKey
    }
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
    class Failed(val code: Int, msg: String) : Exception(msg)

    data class Out(val message: JSONObject, val model: ModelEntry)

    /**
     * Streams a chat completion. [onText] gets the reply text as it grows. Tool calls are assembled from their deltas.
     * Cancelling the coroutine closes the connection, so the provider stops generating.
     */
    suspend fun chat(m: ModelEntry, key: String, messages: JSONArray, tools: JSONArray?, onText: (String) -> Unit, cat: Category = Category.FAST): Out = withContext(Dispatchers.IO) {
        val body = JSONObject().put("model", m.id).put("messages", messages).put("stream", true)
        // Light thinking for quick answers and voice; Groq thinks a little more for reasoning and code.
        if (m.id == "gemini-3.8-flash") body.put("reasoning_effort", "low")
        if (m.provider == Provider.GROQ) body.put("reasoning_effort", if (cat == Category.FAST) "low" else "medium")
        if (tools != null && tools.length() > 0 && m.tools) body.put("tools", tools).put("tool_choice", "auto")
        val c = (URL("${m.provider.base}/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 12_000; readTimeout = 35_000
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
                throw Failed(if (noCredit) 402 else c.responseCode, msg.ifBlank { "HTTP ${c.responseCode}" })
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
    suspend fun routed(cat: Category, prefs: NebulaPrefs, messages: JSONArray, tools: JSONArray?, onModel: (ModelEntry) -> Unit, onText: (String) -> Unit): Out {
        val list = Registry.candidates(cat, prefs).ifEmpty { Registry.candidates(Category.FAST, prefs) }
        if (list.isEmpty()) throw Failed(401, "No AI key yet. Add your Groq key in Settings.")
        var last: Exception? = null
        for ((i, m) in list.withIndex()) {
            onModel(m)
            var waits = 0
            while (true) {
                try { return chat(m, Registry.keyFor(m.provider, prefs), messages, tools, onText, cat) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Failed) {
                    last = e
                    // An account that can't answer (no credit, key refused) is set aside for a while instead of retried.
                    if (e.code == 402) Registry.bench(m.provider, 60)
                    if (e.code == 401 || e.code == 403) Registry.bench(m.provider, 10)
                    // Briefly busy and nowhere else to go: one short wait, never minutes.
                    if (e.code == 429 && i == list.lastIndex && waits < 1) { waits++; kotlinx.coroutines.delay(3_000L); continue }
                    break
                }
                catch (e: java.net.SocketTimeoutException) { last = Failed(408, "No answer in time"); break }
                catch (e: java.io.IOException) { last = Failed(503, e.message ?: "Connection problem"); break }
                catch (e: Exception) { last = e; break }
            }
        }
        throw last ?: Failed(500, "Every AI provider failed.")
    }
}
