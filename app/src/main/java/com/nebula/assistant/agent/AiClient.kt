package com.nebula.assistant.agent

import com.nebula.assistant.data.NebulaPrefs
import com.nebula.assistant.data.Source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/**
 * Nebula's AI client: Gemini for everything, OpenAI where a request needs it or Gemini isn't set up.
 * Both speak the OpenAI chat format (Gemini through its OpenAI-compatible endpoint), so tools work the same on either.
 * Web search uses Gemini with Google Search grounding and returns real sources.
 */
class AiClient(private val prefs: NebulaPrefs) {

    class ApiError(val code: Int, val msg: String, val raw: String, val retryAfterSec: Double? = null, val provider: String = "Gemini") : Exception(msg)
    class Spoken(val spoken: String, val detail: String? = null) : Exception(spoken)

    data class Reply(val message: JSONObject, val sources: List<Source>)

    /** Called while waiting out a rate limit, so the UI can say so. */
    var onWait: ((String) -> Unit)? = null

    private data class Target(val name: String, val base: String, val key: String, val model: String, val visionModel: String)

    /** Gemini first, then OpenAI, then Groq (text only): whichever keys are set. */
    private fun targets(): List<Target> = listOfNotNull(
        NebulaPrefs.cleanKey(prefs.geminiKey).takeIf { it.isNotEmpty() }?.let { Target("Gemini", GEMINI, it, GEMINI_MODEL, GEMINI_MODEL) },
        NebulaPrefs.cleanKey(prefs.openaiKey).takeIf { it.isNotEmpty() }?.let { Target("OpenAI", OPENAI, it, OPENAI_MODEL, OPENAI_MODEL) },
        NebulaPrefs.cleanKey(prefs.groqKey).takeIf { it.isNotEmpty() }?.let { Target("Groq", GROQ, it, GROQ_MODEL, GROQ_MODEL) },
    )

    suspend fun chat(messages: JSONArray, tools: JSONArray?, effort: String = "medium"): Reply = withContext(Dispatchers.IO) {
        val list = targets()
        if (list.isEmpty()) throw Spoken("I need my AI key first. Open Nebula, go to Settings and paste your Gemini key.")
        var last: ApiError? = null
        for (t in list) {
            var waits = 0
            while (true) {
                val body = JSONObject().put("model", t.model).put("messages", messages).put("temperature", 0.3)
                if (tools != null && tools.length() > 0) body.put("tools", tools).put("tool_choice", "auto")
                try {
                    val json = JSONObject(request(t, "/chat/completions", body.toString()))
                    val msg = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                        ?: throw Spoken("The AI returned an empty answer.")
                    return@withContext Reply(msg, emptyList())
                } catch (e: ApiError) {
                    last = e
                    if (e.code == 429 && waits < 1 && !Regex("quota|billing|credit").containsMatchIn(e.msg.lowercase())) {
                        val wait = (e.retryAfterSec ?: 3.0).coerceIn(1.0, 5.0)
                        onWait?.invoke("One moment…")
                        delay((wait * 1000).toLong()); waits++; continue
                    }
                    break   // try the next provider
                }
            }
        }
        throw toSpoken(last!!)
    }

    /** Asks a vision model about a screenshot (JPEG base64). */
    suspend fun vision(question: String, jpegB64: String): String = withContext(Dispatchers.IO) {
        var last: Exception? = null
        for (t in targets()) {
            val content = JSONArray()
                .put(JSONObject().put("type", "text").put("text", "This is a screenshot of the user's Android phone. " +
                    "Answer precisely and briefly. If you list items, list every one you can see, top to bottom. Question: $question"))
                .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$jpegB64")))
            val body = JSONObject().put("model", t.visionModel).put("temperature", 0.1)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            try {
                val json = JSONObject(request(t, "/chat/completions", body.toString()))
                return@withContext json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
                    .trim().ifBlank { "I couldn't make out anything." }
            } catch (e: ApiError) { last = e }
        }
        "Vision isn't available right now (${(last as? ApiError)?.msg ?: last?.message ?: "no AI key"}). Use read_screen instead."
    }

    /** Answers a question with Google Search (Gemini grounding); returns text + real sources. */
    suspend fun webSearch(query: String): Pair<String, List<Source>> = withContext(Dispatchers.IO) {
        val key = NebulaPrefs.cleanKey(prefs.geminiKey)
        if (key.isEmpty()) return@withContext "Web search needs the Gemini key (Settings › Rovian Intelligence)." to emptyList()
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text",
                "Search the web and answer factually and concisely with concrete facts, numbers and dates. Today is ${java.util.Date()}."))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", query)))))
            .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        var tries = 0
        while (true) {
            try {
                val c = JSONObject(native("$GEMINI_MODEL:generateContent", key, body.toString())).optJSONArray("candidates")?.optJSONObject(0)
                    ?: return@withContext "Search came back empty." to emptyList()
                val parts = c.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
                val text = (0 until parts.length()).joinToString("") { parts.optJSONObject(it)?.optString("text").orEmpty() }.trim()
                val out = mutableListOf<Source>()
                val chunks = c.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks") ?: JSONArray()
                for (i in 0 until chunks.length()) {
                    val w = chunks.optJSONObject(i)?.optJSONObject("web") ?: continue
                    val url = w.optString("uri")
                    if (url.startsWith("http") && out.none { it.url == url }) out += Source(w.optString("title").ifBlank { "Source" }, url)
                }
                return@withContext text to out.take(4)
            } catch (e: ApiError) {
                if (e.code == 429 && tries++ < 2) { onWait?.invoke("Waiting for Gemini…"); delay(((e.retryAfterSec ?: 4.0) * 1000).toLong()); continue }
                return@withContext "Web search isn't available right now (${e.msg})." to emptyList()
            }
        }
        @Suppress("UNREACHABLE_CODE") "" to emptyList()
    }

    /** Checks a Gemini key (or the saved one) with a tiny request. */
    suspend fun test(rawKey: String): String = withContext(Dispatchers.IO) {
        val key = NebulaPrefs.cleanKey(rawKey.ifBlank { prefs.geminiKey })
        if (key.length < 20) return@withContext "That doesn't look like a full key (${key.length} characters)."
        try {
            val body = JSONObject().put("model", GEMINI_MODEL)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Say hello in five words.")))
            val json = JSONObject(request(Target("Gemini", GEMINI, key, GEMINI_MODEL, GEMINI_MODEL), "/chat/completions", body.toString()))
            "Connected to Gemini. Nebula says: " +
                json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty().trim()
        } catch (e: ApiError) {
            val s = toSpoken(e); s.spoken + (s.detail?.let { "\n\nGemini says: $it" } ?: "")
        } catch (e: Spoken) { e.spoken }
    }

    // ---------------------------------------------------------------- HTTP

    private fun request(t: Target, path: String, body: String): String =
        http(t.base + path, mapOf("Authorization" to "Bearer ${t.key}"), body, t.name)

    private fun native(path: String, key: String, body: String): String =
        http("https://generativelanguage.googleapis.com/v1beta/models/$path", mapOf("x-goog-api-key" to key), body, "Gemini")

    private fun http(url: String, headers: Map<String, String>, body: String, provider: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 12_000; readTimeout = 60_000; doOutput = true
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            setRequestProperty("Accept", "application/json"); setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code in 200..299) return text
            val parsed = runCatching { JSONTokener(text).nextValue() }.getOrNull()
            val err = (parsed as? JSONObject)?.optJSONObject("error") ?: ((parsed as? JSONArray)?.optJSONObject(0)?.optJSONObject("error"))
            val msg = err?.optString("message")?.takeIf { it.isNotBlank() } ?: "HTTP $code"
            throw ApiError(code, msg, text, conn.getHeaderField("retry-after")?.toDoubleOrNull(), provider)
        } catch (e: ApiError) { throw e
        } catch (e: UnknownHostException) { throw Spoken("I can't reach the internet right now.")
        } catch (e: SocketTimeoutException) { throw Spoken("The AI took too long to answer. Try again.")
        } catch (e: IOException) { throw Spoken("I couldn't connect to my AI brain. Check your connection.", e.message)
        } finally { conn.disconnect() }
    }

    fun toSpoken(e: ApiError): Spoken {
        val t = e.msg.lowercase(); val d = "${e.msg} (HTTP ${e.code})"; val p = e.provider
        return when {
            e.code == 401 || e.code == 400 && ("api key" in t || "api_key" in t) -> Spoken("My $p key isn't working. Check it in Settings.", d)
            e.code == 403 -> Spoken("My $p key doesn't have access to that.", d)
            e.code == 413 || "too large" in t || "too long" in t -> Spoken("That was too much in one go. Try a shorter request.", d)
            e.code == 429 && Regex("quota|billing|credit").containsMatchIn(t) -> Spoken("My AI account needs attention before I can answer. Tap Check connections in Settings.", d)
            e.code == 429 -> Spoken("Sorry, I couldn't get through just now. Give it another go in a moment.", d)
            e.code == 404 -> Spoken("That AI model isn't available to this $p key.", d)
            e.code >= 500 -> Spoken("Sorry, I couldn't get through just now. Give it another go in a moment.", d)
            else -> Spoken("The AI returned an error (${e.code}).", d)
        }
    }

    companion object {
        const val GEMINI = "https://generativelanguage.googleapis.com/v1beta/openai"
        const val OPENAI = "https://api.openai.com/v1"
        const val GEMINI_MODEL = "gemini-3.8-flash"
        const val OPENAI_MODEL = "gpt-6.3-astra"
        const val GROQ = "https://api.groq.com/openai/v1"
        /** Groq's production model (verified on console.groq.com/docs/models, Dec 2026). Text only. */
        const val GROQ_MODEL = "openai/gpt-oss-120b"
    }
}
