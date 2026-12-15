package com.nebula.assistant.rovian

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import com.nebula.assistant.data.FileRecord
import com.nebula.assistant.data.NebulaPrefs
import com.nebula.assistant.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Nebula Create — media generation through specialised providers (Groq has no image models).
 * Images and edits: Gemini Nano Banana first, OpenAI gpt-image second. Every result keeps its prompt, model and the
 * image it came from, so "make it warmer" continues from it.
 */
object Create {
    const val GEMINI_IMAGE = "gemini-3.1-flash-image"
    const val OPENAI_IMAGE = "gpt-image-2.6-flare"

    class Failed(msg: String) : Exception(msg)

    data class Creation(val file: FileRecord, val prompt: String, val model: String, val note: String)

    fun available(prefs: NebulaPrefs) = prefs.geminiKey.isNotBlank() || prefs.openaiKey.isNotBlank()

    /** The newest image Nebula made or was given, to edit when the user says "change it". */
    fun lastImage(): FileRecord? = Store.files.value.filter { it.ext in setOf("png", "jpg", "jpeg", "webp") }.maxByOrNull { it.createdAt }

    fun promptOf(f: FileRecord): String = f.specPath?.let { runCatching { JSONObject(File(it).readText()).optString("prompt") }.getOrNull() }.orEmpty()

    suspend fun image(ctx: Context, prefs: NebulaPrefs, prompt: String, source: FileRecord? = null, taskId: String? = null): Creation = withContext(Dispatchers.IO) {
        if (!available(prefs)) throw Failed("Image generation needs a Gemini or OpenAI key. Add one in Settings › Rovian Intelligence.")
        val src = source?.let { File(it.path).takeIf { f -> f.exists() }?.readBytes() }
        var lastErr: String? = null
        if (prefs.geminiKey.isNotBlank()) {
            runCatching { gemini(prefs.geminiKey, prompt, src, source?.mime ?: "image/png") }
                .onSuccess { (bytes, note) -> return@withContext save(ctx, bytes, prompt, GEMINI_IMAGE, source, taskId, note) }
                .onFailure { lastErr = it.message }
        }
        if (prefs.openaiKey.isNotBlank() && src == null) {
            runCatching { openai(prefs.openaiKey, prompt) }
                .onSuccess { bytes -> return@withContext save(ctx, bytes, prompt, OPENAI_IMAGE, null, taskId, "") }
                .onFailure { lastErr = it.message }
        } else if (src != null && prefs.geminiKey.isBlank()) lastErr = "Editing a picture needs a Gemini key."
        throw Failed(lastErr ?: "The image couldn't be made.")
    }

    private fun gemini(key: String, prompt: String, src: ByteArray?, mime: String): Pair<ByteArray, String> {
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (src != null) parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", mime).put("data", Base64.encodeToString(src, Base64.NO_WRAP))))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("TEXT").put("IMAGE")))
        val json = JSONObject(post("https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_IMAGE:generateContent", mapOf("x-goog-api-key" to key), body))
        val out = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        var note = ""
        for (i in 0 until out.length()) {
            val p = out.getJSONObject(i)
            val inline = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data")
            if (inline != null) return Base64.decode(inline.optString("data"), Base64.DEFAULT) to note
            p.optString("text").takeIf { it.isNotBlank() }?.let { note = it }
        }
        val reason = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
        throw Failed(if (reason.isNotBlank()) "Gemini declined that prompt ($reason)." else note.ifBlank { "Gemini returned no image." })
    }

    private fun openai(key: String, prompt: String): ByteArray {
        val body = JSONObject().put("model", OPENAI_IMAGE).put("prompt", prompt).put("size", "1024x1024")
        val json = JSONObject(post("https://api.openai.com/v1/images/generations", mapOf("Authorization" to "Bearer $key"), body))
        val b64 = json.optJSONArray("data")?.optJSONObject(0)?.optString("b64_json").orEmpty()
        if (b64.isBlank()) throw Failed("OpenAI returned no image.")
        return Base64.decode(b64, Base64.DEFAULT)
    }

    private fun post(url: String, headers: Map<String, String>, body: JSONObject): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 20_000; readTimeout = 180_000
            setRequestProperty("Content-Type", "application/json"); headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode !in 200..299) {
                val err = c.errorStream?.bufferedReader()?.readText().orEmpty()
                throw Failed(runCatching { JSONObject(err).getJSONObject("error").optString("message") }.getOrNull()?.take(220) ?: "HTTP ${c.responseCode}")
            }
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    private fun save(ctx: Context, bytes: ByteArray, prompt: String, model: String, parent: FileRecord?, taskId: String?, note: String): Creation {
        val png = bytes.size > 4 && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte()
        val ext = if (png) "png" else "jpg"
        val dir = File(ctx.filesDir, "documents/creations").apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        val title = prompt.trim().replace(Regex("\\s+"), " ").take(48).ifBlank { "Creation" }
        val f = File(dir, "$stamp.$ext").apply { writeBytes(bytes) }
        val spec = File(dir, "$stamp.spec.json").apply {
            writeText(JSONObject().put("prompt", prompt).put("model", model).put("parent", parent?.id ?: JSONObject.NULL).toString())
        }
        var rec = FileRecord(title = title, fileName = "Nebula ${java.text.SimpleDateFormat("yyyy-MM-dd HHmm", java.util.Locale.US).format(java.util.Date(stamp))}.$ext",
            ext = ext, mime = if (png) "image/png" else "image/jpeg", path = f.path, specPath = spec.path, size = bytes.size.toLong(), taskId = taskId)
        if (Build.VERSION.SDK_INT >= 29) runCatching {
            val v = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, rec.fileName); put(MediaStore.Images.Media.MIME_TYPE, rec.mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Nebula")
            }
            ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)?.let { uri ->
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }; rec = rec.copy(publicUri = uri.toString())
            }
        }
        Store.upsertFile(rec)
        return Creation(rec, prompt, model, note)
    }

    /** A picture the user attached: kept as a file so it can be discussed and edited. */
    fun saveAttachment(ctx: Context, bytes: ByteArray, mime: String): FileRecord {
        val ext = if (mime.contains("png")) "png" else "jpg"
        val dir = File(ctx.filesDir, "documents/creations").apply { mkdirs() }
        val f = File(dir, "in_${System.currentTimeMillis()}.$ext").apply { writeBytes(bytes) }
        val rec = FileRecord(title = "Photo", fileName = f.name, ext = ext, mime = if (ext == "png") "image/png" else "image/jpeg", path = f.path, size = bytes.size.toLong())
        Store.upsertFile(rec)
        return rec
    }
}
