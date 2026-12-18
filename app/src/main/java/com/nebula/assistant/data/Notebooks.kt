package com.nebula.assistant.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Nebula Notebooks: plain notebooks kept on the phone, written by you or by Nebula ("put that in my trip notebook"). */
object Notebooks {
    data class Notebook(val id: String = UUID.randomUUID().toString(), val title: String, val body: String = "",
                        val createdAt: Long = System.currentTimeMillis(), val updatedAt: Long = System.currentTimeMillis())

    private var file: File? = null
    private val _all = MutableStateFlow<List<Notebook>>(emptyList())
    val all: StateFlow<List<Notebook>> = _all.asStateFlow()

    @Synchronized fun init(ctx: Context) {
        if (file != null) return
        val f = File(ctx.applicationContext.filesDir, "notebooks.json"); file = f
        _all.value = runCatching {
            val a = JSONArray(f.readText())
            (0 until a.length()).map { a.getJSONObject(it).let { o ->
                Notebook(o.getString("id"), o.optString("title"), o.optString("body"), o.optLong("createdAt"), o.optLong("updatedAt")) } }
        }.getOrDefault(emptyList()).sortedByDescending { it.updatedAt }
    }

    private fun save(list: List<Notebook>) {
        _all.value = list.sortedByDescending { it.updatedAt }
        runCatching {
            file?.writeText(JSONArray(_all.value.map { JSONObject().put("id", it.id).put("title", it.title).put("body", it.body)
                .put("createdAt", it.createdAt).put("updatedAt", it.updatedAt) }).toString())
        }
    }

    fun get(id: String) = _all.value.firstOrNull { it.id == id }

    fun create(title: String, body: String = ""): Notebook =
        Notebook(title = title.trim().ifBlank { "Untitled notebook" }.take(80), body = body).also { save(_all.value + it) }

    fun update(id: String, title: String, body: String) =
        save(_all.value.map { if (it.id == id) it.copy(title = title.trim().ifBlank { "Untitled notebook" }.take(80), body = body, updatedAt = System.currentTimeMillis()) else it })

    fun delete(id: String) = save(_all.value.filterNot { it.id == id })

    /** Nebula's tool: add text to the notebook with this title, making it if it doesn't exist. */
    fun append(title: String, text: String): Notebook {
        val hit = _all.value.firstOrNull { it.title.equals(title.trim(), true) }
            ?: _all.value.firstOrNull { title.isNotBlank() && it.title.contains(title.trim(), true) }
        return if (hit == null) create(title, text.trim())
        else { val body = if (hit.body.isBlank()) text.trim() else hit.body.trimEnd() + "\n\n" + text.trim(); update(hit.id, hit.title, body); get(hit.id)!! }
    }
}
