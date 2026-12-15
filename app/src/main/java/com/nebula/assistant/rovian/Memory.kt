package com.nebula.assistant.rovian

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Nebula Memory: short facts the user agreed Nebula may keep. Off until switched on. Only the few relevant ones
 * go into a request, and the user's current words always win over an old memory.
 */
data class MemoryItem(val id: String = UUID.randomUUID().toString(), val text: String, val at: Long = System.currentTimeMillis())

object Memory {
    private val _items = MutableStateFlow<List<MemoryItem>>(emptyList())
    val items: StateFlow<List<MemoryItem>> = _items.asStateFlow()
    private var file: File? = null

    fun init(ctx: Context) {
        if (file != null) return
        file = File(ctx.filesDir, "memory.json")
        _items.value = runCatching {
            val a = JSONArray(file!!.readText())
            (0 until a.length()).map { a.getJSONObject(it) }.map { MemoryItem(it.optString("id"), it.optString("text"), it.optLong("at")) }
        }.getOrDefault(emptyList())
    }

    private fun save() {
        val a = JSONArray(); _items.value.forEach { a.put(JSONObject().put("id", it.id).put("text", it.text).put("at", it.at)) }
        runCatching { file?.writeText(a.toString()) }
    }

    fun add(text: String): MemoryItem? {
        val t = text.trim().take(300)
        if (t.isBlank()) return null
        _items.value.firstOrNull { it.text.equals(t, true) }?.let { return it }
        val m = MemoryItem(text = t)
        _items.value = listOf(m) + _items.value
        save(); return m
    }

    fun edit(id: String, text: String) { _items.value = _items.value.map { if (it.id == id) it.copy(text = text.trim()) else it }; save() }
    fun remove(id: String) { _items.value = _items.value.filterNot { it.id == id }; save() }
    fun forget(match: String): Int {
        val before = _items.value.size
        _items.value = _items.value.filterNot { it.text.contains(match.trim(), true) }
        save(); return before - _items.value.size
    }
    fun clear() { _items.value = emptyList(); save() }

    private val stop = setOf("the", "and", "for", "you", "your", "with", "that", "this", "what", "have", "are", "can", "how", "please", "about", "from", "will", "just")
    private fun words(s: String) = s.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 2 && it !in stop }.toSet()

    /** The memories most related to the request (plus the newest few, which are usually still relevant). */
    fun relevant(query: String, max: Int = 6): List<MemoryItem> {
        val q = words(query)
        val all = _items.value
        val scored = all.map { it to words(it.text).intersect(q).size }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
        return (scored + all.take(3)).distinct().take(max)
    }
}
