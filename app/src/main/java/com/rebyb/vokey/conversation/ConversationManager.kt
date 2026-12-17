package com.rebyb.vokey.conversation

import android.content.Context
import android.content.SharedPreferences
import com.rebyb.vokey.ui.ConversationMessage
import com.rebyb.vokey.ui.MessageRole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Manages conversation turn history in memory and persists recent turns to SharedPreferences.
 */
class ConversationManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _messages = MutableStateFlow(loadHistory())
    val messages: StateFlow<List<ConversationMessage>> = _messages.asStateFlow()

    /**
     * Appends a new user or assistant message and saves the updated history.
     */
    fun addMessage(role: MessageRole, text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return

        val entry = ConversationMessage(
            id = UUID.randomUUID().toString(),
            role = role,
            text = cleaned,
            timestampMillis = System.currentTimeMillis()
        )
        val updated = (_messages.value + entry).takeLast(MAX_HISTORY_ITEMS)
        _messages.value = updated
        saveHistory(updated)
    }

    /**
     * Clears all stored conversation messages.
     */
    fun clearHistory() {
        _messages.value = emptyList()
        prefs.edit().remove(KEY_MESSAGES_JSON).apply()
    }

    private fun loadHistory(): List<ConversationMessage> {
        val raw = prefs.getString(KEY_MESSAGES_JSON, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val roleName = obj.optString("role", MessageRole.USER.name)
                    val role = MessageRole.entries.firstOrNull { it.name == roleName } ?: MessageRole.USER
                    val text = obj.optString("text", "")
                    if (text.isNotBlank()) {
                        add(
                            ConversationMessage(
                                id = obj.optString("id", UUID.randomUUID().toString()),
                                role = role,
                                text = text,
                                timestampMillis = obj.optLong("timestampMillis", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveHistory(items: List<ConversationMessage>) {
        val array = JSONArray()
        items.forEach { msg ->
            array.put(
                JSONObject().apply {
                    put("id", msg.id)
                    put("role", msg.role.name)
                    put("text", msg.text)
                    put("timestampMillis", msg.timestampMillis)
                }
            )
        }
        prefs.edit().putString(KEY_MESSAGES_JSON, array.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "rebyb_vokey_history"
        private const val KEY_MESSAGES_JSON = "messages_json"
        private const val MAX_HISTORY_ITEMS = 100
    }
}
