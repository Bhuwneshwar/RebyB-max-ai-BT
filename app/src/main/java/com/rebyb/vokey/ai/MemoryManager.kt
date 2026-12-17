package com.rebyb.vokey.ai

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * Single persistent long-term memory entry for RebyB Vokey.
 */
data class MemoryEntry(
    val id: String,
    val content: String,
    val createdAtMillis: Long
)

/**
 * Manages long-term user memories (facts & preferences) in private SharedPreferences.
 * Memories are injected into the AI system prompt and can also be managed via AI tools.
 */
class MemoryManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _memories = MutableStateFlow(loadMemories())
    val memories: StateFlow<List<MemoryEntry>> = _memories.asStateFlow()

    /**
     * Adds a memory fact if not already stored (case-insensitive duplicate check).
     */
    @Synchronized
    fun addMemory(rawContent: String): Boolean {
        val cleaned = rawContent.trim()
        if (cleaned.isEmpty()) return false

        val current = _memories.value
        if (current.any { it.content.equals(cleaned, ignoreCase = true) }) {
            return false
        }

        val entry = MemoryEntry(
            id = UUID.randomUUID().toString(),
            content = cleaned,
            createdAtMillis = System.currentTimeMillis()
        )
        val updated = (current + entry).takeLast(MAX_MEMORIES)
        _memories.value = updated
        saveMemories(updated)
        return true
    }

    /**
     * Removes a single memory entry by its ID.
     */
    @Synchronized
    fun removeMemory(id: String) {
        val updated = _memories.value.filterNot { it.id == id }
        _memories.value = updated
        saveMemories(updated)
    }

    /**
     * Removes any memories whose text matches the query substring. Returns removed count.
     */
    @Synchronized
    fun forgetMatching(query: String): Int {
        val normalized = query.lowercase(Locale.ROOT).trim()
        if (normalized.isEmpty()) return 0

        val current = _memories.value
        val remaining = current.filterNot {
            it.content.lowercase(Locale.ROOT).contains(normalized)
        }
        val removedCount = current.size - remaining.size
        if (removedCount > 0) {
            _memories.value = remaining
            saveMemories(remaining)
        }
        return removedCount
    }

    /**
     * Clears all stored memories.
     */
    @Synchronized
    fun clearAll() {
        _memories.value = emptyList()
        prefs.edit().remove(KEY_MEMORIES_JSON).apply()
    }

    /**
     * Formats stored memories into a concise system-prompt block.
     */
    fun buildMemoryPromptBlock(): String {
        val current = _memories.value
        if (current.isEmpty()) return ""
        val lines = current.joinToString(separator = "\n") { "- ${it.content}" }
        return "Saved long-term facts about Boss:\n$lines"
    }

    private fun loadMemories(): List<MemoryEntry> {
        val raw = prefs.getString(KEY_MEMORIES_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val content = obj.optString("content", "").trim()
                    if (content.isNotEmpty()) {
                        add(
                            MemoryEntry(
                                id = obj.optString("id", UUID.randomUUID().toString()),
                                content = content,
                                createdAtMillis = obj.optLong("createdAtMillis", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveMemories(items: List<MemoryEntry>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("content", item.content)
                    put("createdAtMillis", item.createdAtMillis)
                }
            )
        }
        prefs.edit().putString(KEY_MEMORIES_JSON, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "rebyb_vokey_memory"
        private const val KEY_MEMORIES_JSON = "memories_json"
        private const val MAX_MEMORIES = 50
    }
}
