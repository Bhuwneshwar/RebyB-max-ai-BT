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
 * Supported parameter value types for custom Intent tools.
 */
enum class ToolParamType(val label: String) {
    STRING("string"),
    NUMBER("number"),
    BOOLEAN("boolean")
}

/**
 * Single input parameter inside a custom Intent tool.
 */
data class IntentToolParam(
    val name: String,
    val type: ToolParamType = ToolParamType.STRING,
    val description: String = "",
    val required: Boolean = true
)

/**
 * Single executable tool belonging to an Intent Tool Group (e.g., sendWhatsAppMessage).
 */
data class IntentToolItem(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String,
    val params: List<IntentToolParam> = emptyList()
)

/**
 * MCP-style tool group exposed to the AI by group name & description;
 * calling the group returns all its child tools with parameters & required flags.
 */
data class IntentToolGroup(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String,
    val broadcastAction: String = ToolGroupManager.DEFAULT_MACRO_BROADCAST_ACTION,
    val targetPackage: String = "",
    val enabled: Boolean = true,
    val tools: List<IntentToolItem> = emptyList()
)

/**
 * Pure Kotlin validation and identifier helpers for Intent Tool Groups (JVM test-safe).
 */
object ToolGroupValidator {

    private val RESERVED_TOOL_NAMES = setOf(
        "execute_group_tool",
        "get_current_datetime",
        "get_device_status",
        "open_app",
        "remember_fact",
        "forget_fact",
        "trigger_automation",
        "search_contact",
        "call_phone_number"
    )

    /**
     * Converts an arbitrary user-entered group or tool name into a valid
     * OpenAI/Gemini function identifier matching ^[a-zA-Z0-9_-]{1,64}$.
     */
    fun sanitizeIdentifier(raw: String, fallback: String = "customTool"): String {
        val replaced = raw.trim()
            .replace(Regex("\\s+"), "_")
            .replace(Regex("[^a-zA-Z0-9_-]"), "")
            .take(64)
        val candidate = replaced.ifEmpty { fallback }
        val prefixed = if (candidate.first().isLetter() || candidate.first() == '_') {
            candidate
        } else {
            "t_$candidate".take(64)
        }
        return if (prefixed in RESERVED_TOOL_NAMES) "${prefixed}_custom" else prefixed
    }

    /**
     * Sanitizes a parameter key name.
     */
    fun sanitizeParamName(raw: String): String {
        return raw.trim()
            .replace(Regex("\\s+"), "_")
            .replace(Regex("[^a-zA-Z0-9_]"), "")
            .take(48)
    }

    /**
     * Validates that all required parameters of [tool] are present and non-blank in [provided].
     * Returns a list of missing required parameter names (empty when valid).
     */
    fun findMissingRequiredParams(
        tool: IntentToolItem,
        provided: Map<String, String>
    ): List<String> {
        return tool.params
            .filter { it.required }
            .map { it.name }
            .filter { reqName ->
                val match = provided.entries.firstOrNull {
                    it.key.equals(reqName, ignoreCase = true)
                }?.value
                match.isNullOrBlank()
            }
    }

    /**
     * Filters [provided] down to declared tool parameters (preserving declared param casing)
     * plus any extra non-blank keys if the tool declared none.
     */
    fun normalizeProvidedParams(
        tool: IntentToolItem,
        provided: Map<String, String>
    ): Map<String, String> {
        if (tool.params.isEmpty()) {
            return provided.filterValues { it.isNotBlank() }
        }
        val result = linkedMapOf<String, String>()
        tool.params.forEach { param ->
            val value = provided.entries.firstOrNull {
                it.key.equals(param.name, ignoreCase = true)
            }?.value
            if (!value.isNullOrBlank()) {
                result[param.name] = value.trim()
            }
        }
        return result
    }

    /**
     * Creates a ready-to-use sample "messageTools" group matching the WhatsApp / SMS MacroDroid pattern.
     */
    fun createSampleMessageToolsGroup(): IntentToolGroup {
        return IntentToolGroup(
            name = "messageTools",
            description = "Messaging tools for sending WhatsApp messages or SMS via MacroDroid.",
            broadcastAction = ToolGroupManager.DEFAULT_MACRO_BROADCAST_ACTION,
            targetPackage = "",
            enabled = true,
            tools = listOf(
                IntentToolItem(
                    name = "sendWhatsAppMessage",
                    description = "Send a WhatsApp message to a contact or phone number via MacroDroid.",
                    params = listOf(
                        IntentToolParam(
                            name = "recipient",
                            type = ToolParamType.STRING,
                            description = "Contact name or phone number",
                            required = true
                        ),
                        IntentToolParam(
                            name = "message",
                            type = ToolParamType.STRING,
                            description = "Message text to send",
                            required = true
                        ),
                        IntentToolParam(
                            name = "is_business",
                            type = ToolParamType.BOOLEAN,
                            description = "Optional: true for WhatsApp Business",
                            required = false
                        )
                    )
                ),
                IntentToolItem(
                    name = "sendMessage",
                    description = "Send a standard SMS text message to a phone number via MacroDroid.",
                    params = listOf(
                        IntentToolParam(
                            name = "recipient",
                            type = ToolParamType.STRING,
                            description = "Phone number or contact name",
                            required = true
                        ),
                        IntentToolParam(
                            name = "message",
                            type = ToolParamType.STRING,
                            description = "SMS body text",
                            required = true
                        )
                    )
                )
            )
        )
    }
}

/**
 * Manages user-defined MCP-style Intent Tool Groups persisted in private SharedPreferences.
 */
class ToolGroupManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _groups = MutableStateFlow(loadGroups())
    val groups: StateFlow<List<IntentToolGroup>> = _groups.asStateFlow()

    /**
     * Inserts or updates an IntentToolGroup and persists changes immediately.
     */
    @Synchronized
    fun saveGroup(group: IntentToolGroup) {
        val cleanGroup = sanitizeGroup(group)
        val current = _groups.value.toMutableList()
        val existingIdx = current.indexOfFirst { it.id == cleanGroup.id }
        if (existingIdx >= 0) {
            current[existingIdx] = cleanGroup
        } else {
            current.add(cleanGroup)
        }
        _groups.value = current
        saveGroupsToPrefs(current)
    }

    /**
     * Toggles whether a tool group is exposed to the AI.
     */
    @Synchronized
    fun setGroupEnabled(groupId: String, enabled: Boolean) {
        val updated = _groups.value.map { group ->
            if (group.id == groupId) group.copy(enabled = enabled) else group
        }
        _groups.value = updated
        saveGroupsToPrefs(updated)
    }

    /**
     * Deletes a tool group by its ID.
     */
    @Synchronized
    fun deleteGroup(groupId: String) {
        val updated = _groups.value.filterNot { it.id == groupId }
        _groups.value = updated
        saveGroupsToPrefs(updated)
    }

    /**
     * Adds the sample `messageTools` group if no group with that name already exists.
     */
    @Synchronized
    fun addSampleMessageToolsIfMissing(): Boolean {
        if (_groups.value.any { it.name.equals("messageTools", ignoreCase = true) }) {
            return false
        }
        saveGroup(ToolGroupValidator.createSampleMessageToolsGroup())
        return true
    }

    /**
     * Finds an enabled group by its tool identifier name (case-insensitive).
     */
    fun findEnabledGroupByName(groupName: String): IntentToolGroup? {
        val target = groupName.trim().lowercase(Locale.ROOT)
        return _groups.value.firstOrNull {
            it.enabled && it.name.lowercase(Locale.ROOT) == target
        }
    }

    /**
     * Serializes a group's child tools, descriptions, and parameters into JSON
     * returned to the AI when the group discovery tool is invoked.
     */
    fun buildGroupSchemaPayload(group: IntentToolGroup): String {
        val toolsArray = JSONArray()
        group.tools.forEach { tool ->
            val paramsArray = JSONArray()
            tool.params.forEach { p ->
                paramsArray.put(
                    JSONObject().apply {
                        put("name", p.name)
                        put("type", p.type.label)
                        put("description", p.description)
                        put("required", p.required)
                    }
                )
            }
            toolsArray.put(
                JSONObject().apply {
                    put("tool_name", tool.name)
                    put("description", tool.description)
                    put("params", paramsArray)
                }
            )
        }
        return JSONObject().apply {
            put("group_name", group.name)
            put("description", group.description)
            put("broadcast_action", group.broadcastAction)
            put("tools", toolsArray)
            put(
                "instruction",
                "Call execute_group_tool with group_name='${group.name}', tool_name, and params_json containing all required params."
            )
        }.toString()
    }

    private fun sanitizeGroup(group: IntentToolGroup): IntentToolGroup {
        val cleanTools = group.tools.map { tool ->
            val cleanParams = tool.params
                .mapNotNull { param ->
                    val name = ToolGroupValidator.sanitizeParamName(param.name)
                    if (name.isEmpty()) null else param.copy(name = name, description = param.description.trim())
                }
                .distinctBy { it.name.lowercase(Locale.ROOT) }
            tool.copy(
                name = ToolGroupValidator.sanitizeIdentifier(tool.name, "customAction"),
                description = tool.description.trim().ifEmpty { "Execute ${tool.name} via MacroDroid" },
                params = cleanParams
            )
        }.distinctBy { it.name.lowercase(Locale.ROOT) }

        return group.copy(
            name = ToolGroupValidator.sanitizeIdentifier(group.name, "customTools"),
            description = group.description.trim().ifEmpty { "Custom MacroDroid intent tools" },
            broadcastAction = group.broadcastAction.trim().ifEmpty { DEFAULT_MACRO_BROADCAST_ACTION },
            targetPackage = group.targetPackage.trim(),
            tools = cleanTools
        )
    }

    private fun loadGroups(): List<IntentToolGroup> {
        val raw = prefs.getString(KEY_GROUPS_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val toolsArr = obj.optJSONArray("tools") ?: JSONArray()
                    val tools = buildList {
                        for (j in 0 until toolsArr.length()) {
                            val tObj = toolsArr.getJSONObject(j)
                            val paramsArr = tObj.optJSONArray("params") ?: JSONArray()
                            val params = buildList {
                                for (k in 0 until paramsArr.length()) {
                                    val pObj = paramsArr.getJSONObject(k)
                                    val typeName = pObj.optString("type", ToolParamType.STRING.name)
                                    val type = ToolParamType.entries.firstOrNull { it.name == typeName }
                                        ?: ToolParamType.STRING
                                    add(
                                        IntentToolParam(
                                            name = pObj.optString("name", ""),
                                            type = type,
                                            description = pObj.optString("description", ""),
                                            required = pObj.optBoolean("required", true)
                                        )
                                    )
                                }
                            }
                            add(
                                IntentToolItem(
                                    id = tObj.optString("id", UUID.randomUUID().toString()),
                                    name = tObj.optString("name", ""),
                                    description = tObj.optString("description", ""),
                                    params = params
                                )
                            )
                        }
                    }
                    add(
                        IntentToolGroup(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            name = obj.optString("name", ""),
                            description = obj.optString("description", ""),
                            broadcastAction = obj.optString("broadcastAction", DEFAULT_MACRO_BROADCAST_ACTION),
                            targetPackage = obj.optString("targetPackage", ""),
                            enabled = obj.optBoolean("enabled", true),
                            tools = tools
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveGroupsToPrefs(groups: List<IntentToolGroup>) {
        val arr = JSONArray()
        groups.forEach { group ->
            val toolsArr = JSONArray()
            group.tools.forEach { tool ->
                val paramsArr = JSONArray()
                tool.params.forEach { p ->
                    paramsArr.put(
                        JSONObject().apply {
                            put("name", p.name)
                            put("type", p.type.name)
                            put("description", p.description)
                            put("required", p.required)
                        }
                    )
                }
                toolsArr.put(
                    JSONObject().apply {
                        put("id", tool.id)
                        put("name", tool.name)
                        put("description", tool.description)
                        put("params", paramsArr)
                    }
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", group.id)
                    put("name", group.name)
                    put("description", group.description)
                    put("broadcastAction", group.broadcastAction)
                    put("targetPackage", group.targetPackage)
                    put("enabled", group.enabled)
                    put("tools", toolsArr)
                }
            )
        }
        prefs.edit().putString(KEY_GROUPS_JSON, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "rebyb_vokey_tool_groups"
        private const val KEY_GROUPS_JSON = "groups_json"
        const val DEFAULT_MACRO_BROADCAST_ACTION = "com.rebyb.vokey.ACTION_MACRO_TOOL"
    }
}
