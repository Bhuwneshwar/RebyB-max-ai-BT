package com.rebyb.vokey.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rebyb.vokey.ai.NoteItem
import com.rebyb.vokey.ai.TodoItem
import com.rebyb.vokey.ai.TodoPriority
import com.rebyb.vokey.ui.theme.VokeyBackground
import com.rebyb.vokey.ui.theme.VokeyBorder
import com.rebyb.vokey.ui.theme.VokeyDanger
import com.rebyb.vokey.ui.theme.VokeyPrimary
import com.rebyb.vokey.ui.theme.VokeySecondary
import com.rebyb.vokey.ui.theme.VokeySuccess
import com.rebyb.vokey.ui.theme.VokeySurface
import com.rebyb.vokey.ui.theme.VokeySurfaceElevated
import com.rebyb.vokey.ui.theme.VokeyTextPrimary
import com.rebyb.vokey.ui.theme.VokeyTextSecondary
import com.rebyb.vokey.ui.theme.VokeyWarning

private enum class NotesTodosTab {
    NOTES,
    TODOS
}

/**
 * In-app UI for viewing, creating, editing, toggling, and deleting Notes & Todos
 * shared live with RebyB Vokey's AI CRUD tools.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotesTodosScreen(
    notes: List<NoteItem>,
    todos: List<TodoItem>,
    onCreateNote: (title: String, content: String) -> Unit,
    onUpdateNote: (id: String, title: String, content: String) -> Unit,
    onDeleteNote: (id: String) -> Unit,
    onCreateTodo: (title: String, priority: TodoPriority) -> Unit,
    onUpdateTodo: (id: String, title: String, priority: TodoPriority) -> Unit,
    onToggleTodo: (id: String) -> Unit,
    onDeleteTodo: (id: String) -> Unit,
    onClearCompletedTodos: () -> Unit,
    onBack: () -> Unit
) {
    var activeTab by remember { mutableStateOf(NotesTodosTab.NOTES) }
    var searchQuery by remember { mutableStateOf("") }
    var todoFilter by remember { mutableStateOf("all") }

    var showNoteDialog by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf<NoteItem?>(null) }

    var showTodoDialog by remember { mutableStateOf(false) }
    var editingTodo by remember { mutableStateOf<TodoItem?>(null) }

    if (showNoteDialog) {
        NoteEditorDialog(
            initialNote = editingNote,
            onDismiss = {
                showNoteDialog = false
                editingNote = null
            },
            onSave = { title, content ->
                val target = editingNote
                if (target == null) {
                    onCreateNote(title, content)
                } else {
                    onUpdateNote(target.id, title, content)
                }
                showNoteDialog = false
                editingNote = null
            }
        )
    }

    if (showTodoDialog) {
        TodoEditorDialog(
            initialTodo = editingTodo,
            onDismiss = {
                showTodoDialog = false
                editingTodo = null
            },
            onSave = { title, priority ->
                val target = editingTodo
                if (target == null) {
                    onCreateTodo(title, priority)
                } else {
                    onUpdateTodo(target.id, title, priority)
                }
                showTodoDialog = false
                editingTodo = null
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VokeyBackground)
            .systemBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = VokeyTextPrimary
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Notes & Todos",
                    color = VokeyTextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            OutlinedButton(
                onClick = {
                    if (activeTab == NotesTodosTab.NOTES) {
                        editingNote = null
                        showNoteDialog = true
                    } else {
                        editingTodo = null
                        showTodoDialog = true
                    }
                },
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, VokeyPrimary),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text(if (activeTab == NotesTodosTab.NOTES) "New Note" else "New Todo", fontSize = 12.sp)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = activeTab == NotesTodosTab.NOTES,
                onClick = { activeTab = NotesTodosTab.NOTES },
                label = { Text("Notes (${notes.size})", fontSize = 13.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = VokeyPrimary.copy(alpha = 0.2f),
                    selectedLabelColor = VokeyPrimary,
                    containerColor = VokeySurface,
                    labelColor = VokeyTextSecondary
                )
            )
            FilterChip(
                selected = activeTab == NotesTodosTab.TODOS,
                onClick = { activeTab = NotesTodosTab.TODOS },
                label = { Text("Todos (${todos.size})", fontSize = 13.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = VokeyPrimary.copy(alpha = 0.2f),
                    selectedLabelColor = VokeyPrimary,
                    containerColor = VokeySurface,
                    labelColor = VokeyTextSecondary
                )
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            label = {
                Text(if (activeTab == NotesTodosTab.NOTES) "Search notes..." else "Search todos...")
            },
            singleLine = true,
            colors = notesFieldColors(),
            modifier = Modifier.fillMaxWidth()
        )

        if (activeTab == NotesTodosTab.TODOS) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("all" to "All", "pending" to "Pending", "done" to "Done").forEach { (key, label) ->
                        FilterChip(
                            selected = todoFilter == key,
                            onClick = { todoFilter = key },
                            label = { Text(label, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VokeySecondary.copy(alpha = 0.2f),
                                selectedLabelColor = VokeySecondary,
                                containerColor = VokeySurface,
                                labelColor = VokeyTextSecondary
                            )
                        )
                    }
                }
                if (todos.any { it.isDone }) {
                    TextButton(onClick = onClearCompletedTodos) {
                        Text("Clear Done", color = VokeyDanger, fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val q = searchQuery.trim().lowercase()
            if (activeTab == NotesTodosTab.NOTES) {
                val visibleNotes = notes.filter {
                    q.isEmpty() || it.title.lowercase().contains(q) || it.content.lowercase().contains(q)
                }
                if (visibleNotes.isEmpty()) {
                    Text(
                        text = "Abhi koi note nahi hai. '+ New Note' dabakar add karein ya AI se bolein: \"Note save karo...\".",
                        color = VokeyTextSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                } else {
                    visibleNotes.forEach { note ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = VokeySurface),
                            border = BorderStroke(1.dp, VokeyBorder)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = note.title,
                                    color = VokeyPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                if (note.content.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = note.content,
                                        color = VokeyTextPrimary,
                                        fontSize = 13.sp
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(
                                        onClick = {
                                            editingNote = note
                                            showNoteDialog = true
                                        }
                                    ) {
                                        Icon(Icons.Rounded.Edit, contentDescription = null, tint = VokeySecondary)
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Edit", color = VokeySecondary, fontSize = 12.sp)
                                    }
                                    TextButton(onClick = { onDeleteNote(note.id) }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = null, tint = VokeyDanger)
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Delete", color = VokeyDanger, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                val visibleTodos = todos.filter { item ->
                    val statusMatch = when (todoFilter) {
                        "pending" -> !item.isDone
                        "done" -> item.isDone
                        else -> true
                    }
                    val textMatch = q.isEmpty() || item.title.lowercase().contains(q)
                    statusMatch && textMatch
                }
                if (visibleTodos.isEmpty()) {
                    Text(
                        text = "Koi todo item nahi hai. '+ New Todo' se add karein ya AI se bolein: \"Mere todo mein add karo...\".",
                        color = VokeyTextSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                } else {
                    visibleTodos.forEach { todo ->
                        val priorityColor = when (todo.priority) {
                            TodoPriority.HIGH -> VokeyDanger
                            TodoPriority.NORMAL -> VokeySecondary
                            TodoPriority.LOW -> VokeyTextSecondary
                        }
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleTodo(todo.id) },
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (todo.isDone) VokeySurfaceElevated else VokeySurface
                            ),
                            border = BorderStroke(1.dp, VokeyBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = todo.isDone,
                                    onCheckedChange = { onToggleTodo(todo.id) },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = VokeySuccess,
                                        uncheckedColor = VokeyTextSecondary,
                                        checkmarkColor = Color(0xFF04131D)
                                    )
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = todo.title,
                                        color = if (todo.isDone) VokeyTextSecondary else VokeyTextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        textDecoration = if (todo.isDone) TextDecoration.LineThrough else TextDecoration.None
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = priorityColor.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = todo.priority.label,
                                            color = priorityColor,
                                            fontSize = 10.sp,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        editingTodo = todo
                                        showTodoDialog = true
                                    }
                                ) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "Edit Todo", tint = VokeySecondary)
                                }
                                IconButton(onClick = { onDeleteTodo(todo.id) }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Delete Todo", tint = VokeyDanger)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun NoteEditorDialog(
    initialNote: NoteItem?,
    onDismiss: () -> Unit,
    onSave: (title: String, content: String) -> Unit
) {
    var title by remember { mutableStateOf(initialNote?.title.orEmpty()) }
    var content by remember { mutableStateOf(initialNote?.content.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VokeySurface,
        titleContentColor = VokeyTextPrimary,
        textContentColor = VokeyTextPrimary,
        title = {
            Text(if (initialNote == null) "New Note" else "Edit Note", fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    colors = notesFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Content") },
                    minLines = 4,
                    maxLines = 8,
                    colors = notesFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (title.isNotBlank() || content.isNotBlank()) {
                        onSave(title, content)
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = VokeyPrimary,
                    contentColor = Color(0xFF04131D)
                )
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = VokeyTextSecondary)
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TodoEditorDialog(
    initialTodo: TodoItem?,
    onDismiss: () -> Unit,
    onSave: (title: String, priority: TodoPriority) -> Unit
) {
    var title by remember { mutableStateOf(initialTodo?.title.orEmpty()) }
    var priority by remember { mutableStateOf(initialTodo?.priority ?: TodoPriority.NORMAL) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VokeySurface,
        titleContentColor = VokeyTextPrimary,
        textContentColor = VokeyTextPrimary,
        title = {
            Text(if (initialTodo == null) "New Todo" else "Edit Todo", fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Task Title") },
                    minLines = 2,
                    maxLines = 4,
                    colors = notesFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Priority", color = VokeyTextSecondary, fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TodoPriority.entries.forEach { p ->
                        FilterChip(
                            selected = priority == p,
                            onClick = { priority = p },
                            label = { Text(p.label, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VokeyPrimary.copy(alpha = 0.2f),
                                selectedLabelColor = VokeyPrimary,
                                containerColor = VokeySurfaceElevated,
                                labelColor = VokeyTextSecondary
                            )
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (title.isNotBlank()) {
                        onSave(title, priority)
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = VokeyPrimary,
                    contentColor = Color(0xFF04131D)
                )
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = VokeyTextSecondary)
            }
        }
    )
}

@Composable
private fun notesFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = VokeyTextPrimary,
    unfocusedTextColor = VokeyTextPrimary,
    focusedBorderColor = VokeyPrimary,
    unfocusedBorderColor = VokeyBorder,
    focusedLabelColor = VokeyPrimary,
    unfocusedLabelColor = VokeyTextSecondary,
    cursorColor = VokeyPrimary
)
