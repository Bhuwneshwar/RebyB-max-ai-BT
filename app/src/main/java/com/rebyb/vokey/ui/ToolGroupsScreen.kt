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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rebyb.vokey.ai.IntentToolGroup
import com.rebyb.vokey.ai.IntentToolItem
import com.rebyb.vokey.ai.IntentToolParam
import com.rebyb.vokey.ai.ToolGroupManager
import com.rebyb.vokey.ai.ToolGroupValidator
import com.rebyb.vokey.ai.ToolParamType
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
import java.util.UUID

/**
 * Screen for creating, editing, saving, deleting, and testing MCP-style
 * Intent Tool Groups and their child tools/parameters for MacroDroid & Tasker.
 */
@Composable
fun ToolGroupsScreen(
    groups: List<IntentToolGroup>,
    onSaveGroup: (IntentToolGroup) -> Unit,
    onToggleGroupEnabled: (String, Boolean) -> Unit,
    onDeleteGroup: (String) -> Unit,
    onAddSampleMessageTools: () -> Unit,
    onTestToolBroadcast: (IntentToolGroup, IntentToolItem) -> String,
    onBack: () -> Unit
) {
    var editingGroup by remember { mutableStateOf<IntentToolGroup?>(null) }
    var testBanner by remember { mutableStateOf<String?>(null) }

    val activeEditor = editingGroup
    if (activeEditor != null) {
        GroupEditorView(
            initialGroup = activeEditor,
            testBanner = testBanner,
            onDismissBanner = { testBanner = null },
            onSave = { saved ->
                onSaveGroup(saved)
                editingGroup = null
            },
            onTestTool = { groupDraft, tool ->
                val result = onTestToolBroadcast(groupDraft, tool)
                testBanner = "Test Broadcast Sent (${tool.name}): $result"
            },
            onCancel = { editingGroup = null }
        )
        return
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
                Column {
                    Text(
                        text = "Intent Tool Groups",
                        color = VokeyTextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "MCP-Style MacroDroid / Tasker Tools",
                        color = VokeyTextSecondary,
                        fontSize = 12.sp
                    )
                }
            }
            Button(
                onClick = {
                    editingGroup = IntentToolGroup(
                        id = UUID.randomUUID().toString(),
                        name = "",
                        description = "",
                        broadcastAction = ToolGroupManager.DEFAULT_MACRO_BROADCAST_ACTION
                    )
                },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = VokeyPrimary,
                    contentColor = Color(0xFF04131D)
                )
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text("New Group", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (!testBanner.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { testBanner = null },
                shape = RoundedCornerShape(12.dp),
                color = VokeySuccess.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, VokeySuccess.copy(alpha = 0.5f))
            ) {
                Text(
                    text = testBanner.orEmpty(),
                    color = VokeyTextPrimary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(12.dp)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = VokeySurface,
                border = BorderStroke(1.dp, VokeyBorder)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Kaise kaam karta hai (MCP Flow):",
                        color = VokeyPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "1. AI ko sirf Group name & description dikhta hai (low context).\n" +
                            "2. Group call hone par uske andar ke saare tools & params return hote hain.\n" +
                            "3. Required params verify karke app MacroDroid ko Intent broadcast karti hai (extras: group_name, tool_name, params_json + har param apni key par).",
                        color = VokeyTextSecondary,
                        fontSize = 11.sp
                    )
                }
            }

            if (groups.none { it.name.equals("messageTools", ignoreCase = true) }) {
                OutlinedButton(
                    onClick = onAddSampleMessageTools,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, VokeySecondary.copy(alpha = 0.7f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeySecondary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Load Example Group: messageTools (WhatsApp + SMS)")
                }
            }

            if (groups.isEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = VokeySurface),
                    border = BorderStroke(1.dp, VokeyBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Koi Tool Group abhi saved nahi hai.",
                            color = VokeyTextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "\"New Group\" tap karein ya upar se sample messageTools load karein.",
                            color = VokeyTextSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
            } else {
                groups.forEach { group ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = VokeySurface),
                        border = BorderStroke(1.dp, VokeyBorder)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = group.name,
                                        color = VokeyPrimary,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = group.description,
                                        color = VokeyTextSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                                Switch(
                                    checked = group.enabled,
                                    onCheckedChange = { checked -> onToggleGroupEnabled(group.id, checked) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color(0xFF04131D),
                                        checkedTrackColor = VokeyPrimary
                                    )
                                )
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Action: ${group.broadcastAction} • ${group.tools.size} tool(s)",
                                color = VokeyTextSecondary,
                                fontSize = 11.sp
                            )

                            if (group.tools.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                group.tools.forEach { tool ->
                                    val paramSummary = if (tool.params.isEmpty()) {
                                        "no params"
                                    } else {
                                        tool.params.joinToString(", ") {
                                            if (it.required) "${it.name}*" else it.name
                                        }
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 2.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "• ${tool.name}($paramSummary)",
                                            color = VokeyTextPrimary,
                                            fontSize = 12.sp,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(
                                            onClick = {
                                                val res = onTestToolBroadcast(group, tool)
                                                testBanner = "Test Broadcast (${tool.name}): $res"
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                        ) {
                                            Text("Test", color = VokeySuccess, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            HorizontalDivider(color = VokeyBorder)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(onClick = { editingGroup = group }) {
                                    Icon(
                                        Icons.Rounded.Edit,
                                        contentDescription = null,
                                        tint = VokeyPrimary
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Edit Group", color = VokeyPrimary, fontSize = 12.sp)
                                }
                                TextButton(onClick = { onDeleteGroup(group.id) }) {
                                    Icon(
                                        Icons.Rounded.Delete,
                                        contentDescription = null,
                                        tint = VokeyDanger
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Delete", color = VokeyDanger, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun GroupEditorView(
    initialGroup: IntentToolGroup,
    testBanner: String?,
    onDismissBanner: () -> Unit,
    onSave: (IntentToolGroup) -> Unit,
    onTestTool: (IntentToolGroup, IntentToolItem) -> Unit,
    onCancel: () -> Unit
) {
    var groupName by remember { mutableStateOf(initialGroup.name) }
    var groupDesc by remember { mutableStateOf(initialGroup.description) }
    var broadcastAction by remember { mutableStateOf(initialGroup.broadcastAction) }
    var targetPackage by remember { mutableStateOf(initialGroup.targetPackage) }
    var tools by remember { mutableStateOf(initialGroup.tools) }
    var editingTool by remember { mutableStateOf<IntentToolItem?>(null) }
    var showPasteToolsDialog by remember { mutableStateOf(false) }
    var importBanner by remember { mutableStateOf<String?>(null) }

    val buildDraftGroup = {
        initialGroup.copy(
            name = ToolGroupValidator.sanitizeIdentifier(groupName, "customTools"),
            description = groupDesc.trim(),
            broadcastAction = broadcastAction.trim().ifEmpty {
                ToolGroupManager.DEFAULT_MACRO_BROADCAST_ACTION
            },
            targetPackage = targetPackage.trim(),
            tools = tools
        )
    }

    val activeToolDialog = editingTool
    if (activeToolDialog != null) {
        ToolItemEditorDialog(
            initialTool = activeToolDialog,
            onDismiss = { editingTool = null },
            onSaveTool = { savedTool ->
                val list = tools.toMutableList()
                val idx = list.indexOfFirst { it.id == savedTool.id }
                if (idx >= 0) list[idx] = savedTool else list.add(savedTool)
                tools = list
                editingTool = null
            }
        )
    }

    if (showPasteToolsDialog) {
        PasteToolSchemaDialog(
            title = "Paste Tools JSON Schema",
            hintText = "OpenAI ({\"type\":\"function\",...}), Gemini/Anthropic ({\"name\":...,\"parameters\":{...}}), array [...], ya Vokey tools JSON paste karein.",
            placeholder = "{\n  \"name\": \"sendEmail\",\n  \"description\": \"Send an email\",\n  \"parameters\": {\n    \"type\": \"object\",\n    \"properties\": {\n      \"to\": {\"type\": \"string\", \"description\": \"Recipient\"}\n    },\n    \"required\": [\"to\"]\n  }\n}",
            confirmLabel = "Parse & Add Tools",
            onDismiss = { showPasteToolsDialog = false },
            onParse = { rawJson ->
                val result = ToolGroupValidator.parseToolsFromJsonSchema(rawJson)
                result.fold(
                    onSuccess = { parsed ->
                        if (groupName.isBlank() && !parsed.suggestedGroupName.isNullOrBlank()) {
                            groupName = parsed.suggestedGroupName
                        }
                        if (groupDesc.isBlank() && !parsed.suggestedGroupDescription.isNullOrBlank()) {
                            groupDesc = parsed.suggestedGroupDescription
                        }
                        val merged = tools.toMutableList()
                        var addedCount = 0
                        var updatedCount = 0
                        parsed.tools.forEach { incoming ->
                            val existingIdx = merged.indexOfFirst {
                                it.name.equals(incoming.name, ignoreCase = true)
                            }
                            if (existingIdx >= 0) {
                                merged[existingIdx] = incoming.copy(id = merged[existingIdx].id)
                                updatedCount++
                            } else {
                                merged.add(incoming)
                                addedCount++
                            }
                        }
                        tools = merged
                        importBanner = buildString {
                            append("JSON parsed: ")
                            if (addedCount > 0) append("$addedCount added")
                            if (addedCount > 0 && updatedCount > 0) append(", ")
                            if (updatedCount > 0) append("$updatedCount updated")
                            append(".")
                        }
                        showPasteToolsDialog = false
                        null
                    },
                    onFailure = { err ->
                        err.message ?: "JSON parse nahi ho paya."
                    }
                )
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
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onCancel) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Cancel",
                    tint = VokeyTextPrimary
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = if (initialGroup.name.isBlank()) "Create Tool Group" else "Edit ${initialGroup.name}",
                color = VokeyTextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        val activeBanner = testBanner?.takeIf { it.isNotBlank() } ?: importBanner
        if (!activeBanner.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onDismissBanner()
                        importBanner = null
                    },
                shape = RoundedCornerShape(12.dp),
                color = VokeySuccess.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, VokeySuccess.copy(alpha = 0.5f))
            ) {
                Text(
                    text = activeBanner,
                    color = VokeyTextPrimary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(12.dp)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = VokeySurface),
                border = BorderStroke(1.dp, VokeyBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = groupName,
                        onValueChange = { groupName = it },
                        label = { Text("Group Name (e.g. messageTools)") },
                        singleLine = true,
                        colors = groupFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = groupDesc,
                        onValueChange = { groupDesc = it },
                        label = { Text("Group Description (AI reads this)") },
                        minLines = 2,
                        maxLines = 4,
                        colors = groupFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = broadcastAction,
                        onValueChange = { broadcastAction = it },
                        label = { Text("Broadcast Intent Action") },
                        singleLine = true,
                        colors = groupFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = targetPackage,
                        onValueChange = { targetPackage = it },
                        label = { Text("Target Package (Optional, e.g. com.arlosoft.macrodroid)") },
                        singleLine = true,
                        colors = groupFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Tools (${tools.size})",
                    color = VokeyTextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { showPasteToolsDialog = true },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, VokeySecondary),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeySecondary),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("Paste JSON", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            editingTool = IntentToolItem(
                                id = UUID.randomUUID().toString(),
                                name = "",
                                description = ""
                            )
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, VokeyPrimary),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add Tool", fontSize = 12.sp)
                    }
                }
            }

            if (tools.isEmpty()) {
                Text(
                    text = "Is group mein kam se kam 1 tool add karein (jaise sendWhatsAppMessage).",
                    color = VokeyTextSecondary,
                    fontSize = 12.sp
                )
            } else {
                tools.forEach { tool ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = VokeySurfaceElevated),
                        border = BorderStroke(1.dp, VokeyBorder)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = tool.name,
                                color = VokeySecondary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = tool.description,
                                color = VokeyTextSecondary,
                                fontSize = 12.sp
                            )
                            if (tool.params.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                tool.params.forEach { p ->
                                    val reqLabel = if (p.required) "required" else "optional"
                                    Text(
                                        text = "  • ${p.name} (${p.type.label}, $reqLabel): ${p.description}",
                                        color = VokeyTextPrimary,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(onClick = { onTestTool(buildDraftGroup(), tool) }) {
                                    Text("Test", color = VokeySuccess, fontSize = 12.sp)
                                }
                                TextButton(onClick = { editingTool = tool }) {
                                    Text("Edit", color = VokeyPrimary, fontSize = 12.sp)
                                }
                                TextButton(onClick = { tools = tools.filterNot { it.id == tool.id } }) {
                                    Text("Delete", color = VokeyDanger, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onCancel,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, VokeyBorder),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyTextSecondary),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Text("Cancel")
            }
            Button(
                onClick = { onSave(buildDraftGroup()) },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = VokeyPrimary,
                    contentColor = Color(0xFF04131D)
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Text("Save Group", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolItemEditorDialog(
    initialTool: IntentToolItem,
    onDismiss: () -> Unit,
    onSaveTool: (IntentToolItem) -> Unit
) {
    var toolName by remember { mutableStateOf(initialTool.name) }
    var toolDesc by remember { mutableStateOf(initialTool.description) }
    var params by remember { mutableStateOf(initialTool.params) }

    var newParamName by remember { mutableStateOf("") }
    var newParamDesc by remember { mutableStateOf("") }
    var newParamType by remember { mutableStateOf(ToolParamType.STRING) }
    var newParamRequired by remember { mutableStateOf(true) }
    var editingParamIndex by remember { mutableStateOf<Int?>(null) }
    var paramError by remember { mutableStateOf<String?>(null) }
    var showPasteParamsDialog by remember { mutableStateOf(false) }

    val resetParamForm = {
        newParamName = ""
        newParamDesc = ""
        newParamType = ToolParamType.STRING
        newParamRequired = true
        editingParamIndex = null
        paramError = null
    }

    if (showPasteParamsDialog) {
        PasteToolSchemaDialog(
            title = "Paste Parameters JSON Schema",
            hintText = "JSON Schema object ({\"type\":\"object\",\"properties\":{...},\"required\":[...]}) ya tool JSON paste karein.",
            placeholder = "{\n  \"type\": \"object\",\n  \"properties\": {\n    \"recipient\": {\"type\": \"string\", \"description\": \"Contact\"},\n    \"count\": {\"type\": \"integer\", \"description\": \"Repeat\"}\n  },\n  \"required\": [\"recipient\"]\n}",
            confirmLabel = "Import Params",
            onDismiss = { showPasteParamsDialog = false },
            onParse = { rawJson ->
                val result = ToolGroupValidator.parseParamsFromJsonSchema(rawJson)
                result.fold(
                    onSuccess = { importedParams ->
                        val merged = params.toMutableList()
                        importedParams.forEach { incoming ->
                            val existingIdx = merged.indexOfFirst {
                                it.name.equals(incoming.name, ignoreCase = true)
                            }
                            if (existingIdx >= 0) {
                                merged[existingIdx] = incoming
                            } else {
                                merged.add(incoming)
                            }
                        }
                        params = merged
                        resetParamForm()
                        showPasteParamsDialog = false
                        null
                    },
                    onFailure = { err ->
                        err.message ?: "Parameters JSON parse nahi ho paya."
                    }
                )
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VokeySurface,
        titleContentColor = VokeyTextPrimary,
        textContentColor = VokeyTextPrimary,
        title = {
            Text(
                text = if (initialTool.name.isBlank()) "Add Intent Tool" else "Edit ${initialTool.name}",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = toolName,
                    onValueChange = { toolName = it },
                    label = { Text("Tool Name (e.g. sendWhatsAppMessage)") },
                    singleLine = true,
                    colors = groupFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = toolDesc,
                    onValueChange = { toolDesc = it },
                    label = { Text("Tool Description") },
                    minLines = 2,
                    maxLines = 3,
                    colors = groupFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )

                HorizontalDivider(color = VokeyBorder)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Parameters (${params.size})",
                        color = VokeyPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(
                        onClick = { showPasteParamsDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("Paste Schema", color = VokeySecondary, fontSize = 11.sp)
                    }
                }

                params.forEachIndexed { index, param ->
                    val isBeingEdited = editingParamIndex == index
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = if (isBeingEdited) VokeyPrimary.copy(alpha = 0.12f) else Color.Transparent,
                        border = if (isBeingEdited) BorderStroke(1.dp, VokeyPrimary.copy(alpha = 0.5f)) else null
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${param.name} (${param.type.label})",
                                    color = VokeyTextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (param.description.isNotBlank()) {
                                    Text(
                                        text = param.description,
                                        color = VokeyTextSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            TextButton(
                                onClick = {
                                    params = params.toMutableList().also {
                                        it[index] = param.copy(required = !param.required)
                                    }
                                    if (editingParamIndex == index) {
                                        newParamRequired = !param.required
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = if (param.required) "Required" else "Optional",
                                    color = if (param.required) VokeyPrimary else VokeyTextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            TextButton(
                                onClick = {
                                    editingParamIndex = index
                                    newParamName = param.name
                                    newParamDesc = param.description
                                    newParamType = param.type
                                    newParamRequired = param.required
                                    paramError = null
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text("Edit", color = VokeySecondary, fontSize = 11.sp)
                            }
                            TextButton(
                                onClick = {
                                    val currentEdit = editingParamIndex
                                    params = params.filterIndexed { i, _ -> i != index }
                                    if (currentEdit != null) {
                                        when {
                                            currentEdit == index -> resetParamForm()
                                            currentEdit > index -> editingParamIndex = currentEdit - 1
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text("X", color = VokeyDanger, fontSize = 11.sp)
                            }
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = VokeySurfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (editingParamIndex != null) VokeySecondary.copy(alpha = 0.7f) else VokeyBorder
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (editingParamIndex != null) "Edit Parameter" else "Add Parameter",
                                color = VokeySecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (editingParamIndex != null) {
                                TextButton(
                                    onClick = resetParamForm,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                ) {
                                    Text("Cancel", color = VokeyTextSecondary, fontSize = 11.sp)
                                }
                            }
                        }
                        OutlinedTextField(
                            value = newParamName,
                            onValueChange = {
                                newParamName = it
                                paramError = null
                            },
                            label = { Text("Param Name (e.g. recipient)") },
                            singleLine = true,
                            colors = groupFieldColors(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = newParamDesc,
                            onValueChange = { newParamDesc = it },
                            label = { Text("Param Description") },
                            singleLine = true,
                            colors = groupFieldColors(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ToolParamType.entries.forEach { t ->
                                FilterChip(
                                    selected = newParamType == t,
                                    onClick = { newParamType = t },
                                    label = { Text(t.label, fontSize = 11.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = VokeyPrimary.copy(alpha = 0.2f),
                                        selectedLabelColor = VokeyPrimary,
                                        containerColor = VokeySurface,
                                        labelColor = VokeyTextSecondary
                                    )
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (newParamRequired) "Required Parameter" else "Optional Parameter",
                                color = VokeyTextPrimary,
                                fontSize = 12.sp
                            )
                            Switch(
                                checked = newParamRequired,
                                onCheckedChange = { newParamRequired = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color(0xFF04131D),
                                    checkedTrackColor = VokeyPrimary
                                )
                            )
                        }
                        if (!paramError.isNullOrBlank()) {
                            Text(
                                text = paramError.orEmpty(),
                                color = VokeyDanger,
                                fontSize = 11.sp
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val cleanParam = ToolGroupValidator.sanitizeParamName(newParamName)
                                val editIdx = editingParamIndex
                                val duplicateExists = params.withIndex().any { (i, existing) ->
                                    i != editIdx && existing.name.equals(cleanParam, ignoreCase = true)
                                }
                                when {
                                    cleanParam.isEmpty() -> {
                                        paramError = "Valid parameter name likhein (letters, numbers, _)."
                                    }
                                    duplicateExists -> {
                                        paramError = "'$cleanParam' naam ka parameter pehle se maujood hai."
                                    }
                                    else -> {
                                        val builtParam = IntentToolParam(
                                            name = cleanParam,
                                            type = newParamType,
                                            description = newParamDesc.trim(),
                                            required = newParamRequired
                                        )
                                        if (editIdx != null && editIdx in params.indices) {
                                            params = params.toMutableList().also { it[editIdx] = builtParam }
                                        } else {
                                            params = params + builtParam
                                        }
                                        resetParamForm()
                                    }
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (editingParamIndex != null) VokeySecondary else VokeyPrimary
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = if (editingParamIndex != null) VokeySecondary else VokeyPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (editingParamIndex != null) "Save Param" else "+ Add Param",
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val saved = initialTool.copy(
                        name = ToolGroupValidator.sanitizeIdentifier(toolName, "customTool"),
                        description = toolDesc.trim(),
                        params = params
                    )
                    onSaveTool(saved)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = VokeyPrimary,
                    contentColor = Color(0xFF04131D)
                )
            ) {
                Text("Save Tool")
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
private fun PasteToolSchemaDialog(
    title: String,
    hintText: String,
    placeholder: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onParse: (String) -> String?
) {
    var jsonText by remember { mutableStateOf("") }
    var parseError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VokeySurface,
        titleContentColor = VokeyTextPrimary,
        textContentColor = VokeyTextPrimary,
        title = {
            Text(text = title, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = hintText,
                    color = VokeyTextSecondary,
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = jsonText,
                    onValueChange = {
                        jsonText = it
                        parseError = null
                    },
                    label = { Text("Tool JSON Schema") },
                    placeholder = { Text(placeholder, fontSize = 11.sp) },
                    minLines = 7,
                    maxLines = 14,
                    colors = groupFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!parseError.isNullOrBlank()) {
                    Text(
                        text = parseError.orEmpty(),
                        color = VokeyDanger,
                        fontSize = 12.sp
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val error = onParse(jsonText)
                    if (!error.isNullOrBlank()) {
                        parseError = error
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = VokeyPrimary,
                    contentColor = Color(0xFF04131D)
                )
            ) {
                Text(confirmLabel)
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
private fun groupFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = VokeyTextPrimary,
    unfocusedTextColor = VokeyTextPrimary,
    focusedBorderColor = VokeyPrimary,
    unfocusedBorderColor = VokeyBorder,
    focusedLabelColor = VokeyPrimary,
    unfocusedLabelColor = VokeyTextSecondary,
    cursorColor = VokeyPrimary
)
