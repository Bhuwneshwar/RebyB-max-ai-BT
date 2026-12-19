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

enum class TodoPriority(val label: String) {
    LOW("Low"),
    NORMAL("Normal"),
    HIGH("High");

    companion object {
        fun fromRaw(raw: String?): TodoPriority {
            val clean = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return when (clean) {
                "high", "urgent" -> HIGH
                "low" -> LOW
                else -> NORMAL
            }
        }
    }
}

data class NoteItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val content: String,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class TodoItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val isDone: Boolean = false,
    val priority: TodoPriority = TodoPriority.NORMAL,
    val updatedAtMs: Long = System.currentTimeMillis()
)

/**
 * Pure Kotlin Notes & Todo CRUD engine (JVM test-safe without Android org.json stubs).
 */
class NotesTodoEngine(
    initialNotes: List<NoteItem> = emptyList(),
    initialTodos: List<TodoItem> = emptyList()
) {
    private val notesList = initialNotes.toMutableList()
    private val todosList = initialTodos.toMutableList()

    fun snapshotNotes(): List<NoteItem> = notesList.toList()
    fun snapshotTodos(): List<TodoItem> = todosList.toList()

    fun createNote(title: String, content: String, nowMs: Long = System.currentTimeMillis()): NoteItem? {
        val cleanTitle = title.trim()
        val cleanContent = content.trim()
        if (cleanTitle.isEmpty() && cleanContent.isEmpty()) return null
        val resolvedTitle = cleanTitle.ifEmpty {
            cleanContent.lineSequence().firstOrNull()?.take(40)?.trim().orEmpty().ifEmpty { "Untitled Note" }
        }
        val item = NoteItem(
            id = UUID.randomUUID().toString(),
            title = resolvedTitle,
            content = cleanContent,
            updatedAtMs = nowMs
        )
        notesList.add(0, item)
        return item
    }

    fun readNotes(query: String = ""): List<NoteItem> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return notesList.toList()
        return notesList.filter {
            it.title.lowercase(Locale.ROOT).contains(q) ||
                it.content.lowercase(Locale.ROOT).contains(q)
        }
    }

    fun updateNote(
        idOrTitle: String,
        newTitle: String? = null,
        newContent: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): NoteItem? {
        val idx = findNoteIndex(idOrTitle)
        if (idx < 0) return null
        val current = notesList[idx]
        val updated = current.copy(
            title = newTitle?.trim()?.takeIf { it.isNotEmpty() } ?: current.title,
            content = newContent?.trim() ?: current.content,
            updatedAtMs = nowMs
        )
        notesList[idx] = updated
        return updated
    }

    fun deleteNote(idOrTitle: String): NoteItem? {
        val idx = findNoteIndex(idOrTitle)
        if (idx < 0) return null
        return notesList.removeAt(idx)
    }

    fun createTodo(
        title: String,
        priority: TodoPriority = TodoPriority.NORMAL,
        nowMs: Long = System.currentTimeMillis()
    ): TodoItem? {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return null
        val item = TodoItem(
            id = UUID.randomUUID().toString(),
            title = cleanTitle,
            isDone = false,
            priority = priority,
            updatedAtMs = nowMs
        )
        todosList.add(0, item)
        return item
    }

    fun readTodos(filter: String = "all", query: String = ""): List<TodoItem> {
        val f = filter.trim().lowercase(Locale.ROOT)
        val q = query.trim().lowercase(Locale.ROOT)
        return todosList.filter { item ->
            val statusOk = when (f) {
                "pending", "open", "todo", "active" -> !item.isDone
                "done", "completed", "finished" -> item.isDone
                else -> true
            }
            val queryOk = q.isEmpty() || item.title.lowercase(Locale.ROOT).contains(q)
            statusOk && queryOk
        }
    }

    fun updateTodo(
        idOrTitle: String,
        newTitle: String? = null,
        isDone: Boolean? = null,
        priority: TodoPriority? = null,
        nowMs: Long = System.currentTimeMillis()
    ): TodoItem? {
        val idx = findTodoIndex(idOrTitle)
        if (idx < 0) return null
        val current = todosList[idx]
        val updated = current.copy(
            title = newTitle?.trim()?.takeIf { it.isNotEmpty() } ?: current.title,
            isDone = isDone ?: current.isDone,
            priority = priority ?: current.priority,
            updatedAtMs = nowMs
        )
        todosList[idx] = updated
        return updated
    }

    fun toggleTodo(idOrTitle: String, nowMs: Long = System.currentTimeMillis()): TodoItem? {
        val idx = findTodoIndex(idOrTitle)
        if (idx < 0) return null
        val current = todosList[idx]
        val updated = current.copy(isDone = !current.isDone, updatedAtMs = nowMs)
        todosList[idx] = updated
        return updated
    }

    fun deleteTodo(idOrTitle: String): TodoItem? {
        val idx = findTodoIndex(idOrTitle)
        if (idx < 0) return null
        return todosList.removeAt(idx)
    }

    fun clearCompletedTodos(): Int {
        val before = todosList.size
        todosList.removeAll { it.isDone }
        return before - todosList.size
    }

    private fun findNoteIndex(idOrTitle: String): Int {
        val target = idOrTitle.trim()
        if (target.isEmpty()) return -1
        return notesList.indexOfFirst { it.id == target }.takeIf { it >= 0 }
            ?: notesList.indexOfFirst { it.title.equals(target, ignoreCase = true) }.takeIf { it >= 0 }
            ?: notesList.indexOfFirst { it.title.contains(target, ignoreCase = true) }
    }

    private fun findTodoIndex(idOrTitle: String): Int {
        val target = idOrTitle.trim()
        if (target.isEmpty()) return -1
        return todosList.indexOfFirst { it.id == target }.takeIf { it >= 0 }
            ?: todosList.indexOfFirst { it.title.equals(target, ignoreCase = true) }.takeIf { it >= 0 }
            ?: todosList.indexOfFirst { it.title.contains(target, ignoreCase = true) }
    }
}

/**
 * Persistent Notes & Todo store shared between AI CRUD tools and the in-app Compose UI.
 */
class NotesAndTodoManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val engine = NotesTodoEngine(
        initialNotes = loadNotes(),
        initialTodos = loadTodos()
    )

    private val _notes = MutableStateFlow(engine.snapshotNotes())
    val notes: StateFlow<List<NoteItem>> = _notes.asStateFlow()

    private val _todos = MutableStateFlow(engine.snapshotTodos())
    val todos: StateFlow<List<TodoItem>> = _todos.asStateFlow()

    @Synchronized
    fun createNote(title: String, content: String): NoteItem? {
        val created = engine.createNote(title, content) ?: return null
        persistNotes()
        return created
    }

    @Synchronized
    fun readNotes(query: String = ""): List<NoteItem> = engine.readNotes(query)

    @Synchronized
    fun updateNote(idOrTitle: String, newTitle: String? = null, newContent: String? = null): NoteItem? {
        val updated = engine.updateNote(idOrTitle, newTitle, newContent) ?: return null
        persistNotes()
        return updated
    }

    @Synchronized
    fun deleteNote(idOrTitle: String): NoteItem? {
        val removed = engine.deleteNote(idOrTitle) ?: return null
        persistNotes()
        return removed
    }

    @Synchronized
    fun createTodo(title: String, priority: TodoPriority = TodoPriority.NORMAL): TodoItem? {
        val created = engine.createTodo(title, priority) ?: return null
        persistTodos()
        return created
    }

    @Synchronized
    fun readTodos(filter: String = "all", query: String = ""): List<TodoItem> =
        engine.readTodos(filter, query)

    @Synchronized
    fun updateTodo(
        idOrTitle: String,
        newTitle: String? = null,
        isDone: Boolean? = null,
        priority: TodoPriority? = null
    ): TodoItem? {
        val updated = engine.updateTodo(idOrTitle, newTitle, isDone, priority) ?: return null
        persistTodos()
        return updated
    }

    @Synchronized
    fun toggleTodo(idOrTitle: String): TodoItem? {
        val updated = engine.toggleTodo(idOrTitle) ?: return null
        persistTodos()
        return updated
    }

    @Synchronized
    fun deleteTodo(idOrTitle: String): TodoItem? {
        val removed = engine.deleteTodo(idOrTitle) ?: return null
        persistTodos()
        return removed
    }

    @Synchronized
    fun clearCompletedTodos(): Int {
        val count = engine.clearCompletedTodos()
        if (count > 0) persistTodos()
        return count
    }

    private fun persistNotes() {
        val snapshot = engine.snapshotNotes()
        val arr = JSONArray()
        snapshot.forEach { note ->
            arr.put(
                JSONObject().apply {
                    put("id", note.id)
                    put("title", note.title)
                    put("content", note.content)
                    put("updatedAtMs", note.updatedAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_NOTES_JSON, arr.toString()).apply()
        _notes.value = snapshot
    }

    private fun persistTodos() {
        val snapshot = engine.snapshotTodos()
        val arr = JSONArray()
        snapshot.forEach { todo ->
            arr.put(
                JSONObject().apply {
                    put("id", todo.id)
                    put("title", todo.title)
                    put("isDone", todo.isDone)
                    put("priority", todo.priority.name)
                    put("updatedAtMs", todo.updatedAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_TODOS_JSON, arr.toString()).apply()
        _todos.value = snapshot
    }

    private fun loadNotes(): List<NoteItem> {
        val raw = prefs.getString(KEY_NOTES_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        NoteItem(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            title = obj.optString("title", ""),
                            content = obj.optString("content", ""),
                            updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun loadTodos(): List<TodoItem> {
        val raw = prefs.getString(KEY_TODOS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        TodoItem(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            title = obj.optString("title", ""),
                            isDone = obj.optBoolean("isDone", false),
                            priority = TodoPriority.fromRaw(obj.optString("priority", "NORMAL")),
                            updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val PREFS_NAME = "rebyb_vokey_notes_todos"
        private const val KEY_NOTES_JSON = "notes_json"
        private const val KEY_TODOS_JSON = "todos_json"
    }
}
