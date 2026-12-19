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
 * Result of parsing pasted JSON tool definitions into [IntentToolItem]s.
 */
data class ToolSchemaParseResult(
    val suggestedGroupName: String? = null,
    val suggestedGroupDescription: String? = null,
    val tools: List<IntentToolItem>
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
        "set_bluetooth",
        "remember_fact",
        "forget_fact",
        "trigger_automation",
        "search_contact",
        "call_phone_number",
        "reject_call",
        "calculate",
        "flashlight_on",
        "flashlight_off",
        "wait_seconds",
        "get_weather",
        "web_search",
        "scrape_url",
        "http_request",
        "notes_create",
        "notes_read",
        "notes_update",
        "notes_delete",
        "todo_create",
        "todo_read",
        "todo_update",
        "todo_delete",
        "get_wifi_info",
        "get_location",
        "read_sms",
        "send_sms",
        "get_call_log",
        "record_audio",
        "run_shell",
        "get_latest_email",
        "take_photo",
        "take_selfie"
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

    /**
     * Parses pasted JSON tool definitions (OpenAI tool schema, Gemini/Anthropic function schema,
     * RebyB Vokey group/tool JSON, or arrays thereof) into [IntentToolItem]s.
     */
    fun parseToolsFromJsonSchema(rawJson: String): Result<ToolSchemaParseResult> {
        val cleaned = stripMarkdownFences(rawJson)
        if (cleaned.isBlank()) {
            return Result.failure(IllegalArgumentException("JSON schema khali hai. Pehle JSON paste karein."))
        }

        val parsed = try {
            SimpleJsonParser(cleaned).parse()
        } catch (ex: Exception) {
            return Result.failure(IllegalArgumentException("Invalid JSON: ${ex.message ?: "parse error"}"))
        }

        var suggestedGroupName: String? = null
        var suggestedGroupDesc: String? = null
        val rawToolObjects = mutableListOf<Map<String, Any?>>()

        when (parsed) {
            is List<*> -> {
                parsed.forEach { item ->
                    val obj = item as? Map<*, *> ?: return Result.failure(
                        IllegalArgumentException("JSON array ke andar har item object {} hona chahiye.")
                    )
                    @Suppress("UNCHECKED_CAST")
                    rawToolObjects.add(obj as Map<String, Any?>)
                }
            }

            is Map<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                val root = parsed as Map<String, Any?>
                val toolsArr = (root["tools"] as? List<*>) ?: (root["functionDeclarations"] as? List<*>)
                if (toolsArr != null) {
                    suggestedGroupName = (root["group_name"] as? String)
                        ?: (root["groupName"] as? String)
                        ?: (root["name"] as? String)
                    suggestedGroupDesc = (root["description"] as? String)
                        ?: (root["group_description"] as? String)
                    toolsArr.forEach { item ->
                        val obj = item as? Map<*, *> ?: return Result.failure(
                            IllegalArgumentException("'tools' array ke andar har item object {} hona chahiye.")
                        )
                        @Suppress("UNCHECKED_CAST")
                        rawToolObjects.add(obj as Map<String, Any?>)
                    }
                } else if (root["function"] is Map<*, *> || root.containsKey("name") || root.containsKey("tool_name")) {
                    rawToolObjects.add(root)
                } else {
                    return Result.failure(
                        IllegalArgumentException("Tool 'name'/'tool_name' ya 'tools'/'functionDeclarations' array nahi mila.")
                    )
                }
            }

            else -> {
                return Result.failure(IllegalArgumentException("Root JSON object {} ya array [] hona chahiye."))
            }
        }

        if (rawToolObjects.isEmpty()) {
            return Result.failure(IllegalArgumentException("JSON mein koi tool definition nahi mili."))
        }

        val parsedTools = rawToolObjects.mapIndexed { idx, obj ->
            parseSingleToolObject(obj, idx + 1).getOrElse { err ->
                return Result.failure(err)
            }
        }.distinctBy { it.name.lowercase(Locale.ROOT) }

        return Result.success(
            ToolSchemaParseResult(
                suggestedGroupName = suggestedGroupName?.trim()?.takeIf { it.isNotEmpty() },
                suggestedGroupDescription = suggestedGroupDesc?.trim()?.takeIf { it.isNotEmpty() },
                tools = parsedTools
            )
        )
    }

    /**
     * Parses a JSON Schema object (`{"type":"object","properties":{...},"required":[...]}`),
     * Vokey `params` array, or single tool JSON into [IntentToolParam]s.
     */
    fun parseParamsFromJsonSchema(rawJson: String): Result<List<IntentToolParam>> {
        val cleaned = stripMarkdownFences(rawJson)
        if (cleaned.isBlank()) {
            return Result.failure(IllegalArgumentException("JSON schema khali hai."))
        }
        val parsed = try {
            SimpleJsonParser(cleaned).parse()
        } catch (ex: Exception) {
            return Result.failure(IllegalArgumentException("Invalid JSON: ${ex.message ?: "parse error"}"))
        }

        return when (parsed) {
            is List<*> -> {
                val params = extractVokeyParamsList(parsed)
                if (params.isEmpty()) {
                    Result.failure(IllegalArgumentException("Array mein valid parameter objects nahi mile."))
                } else {
                    Result.success(params)
                }
            }

            is Map<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                val root = parsed as Map<String, Any?>
                val unwrapped = (root["function"] as? Map<*, *>)?.let {
                    @Suppress("UNCHECKED_CAST")
                    it as Map<String, Any?>
                } ?: root

                val params = extractParamsFromObject(unwrapped)
                if (params == null) {
                    Result.failure(
                        IllegalArgumentException("JSON mein 'properties', 'parameters', 'input_schema', ya 'params' nahi mila.")
                    )
                } else {
                    Result.success(params)
                }
            }

            else -> Result.failure(IllegalArgumentException("JSON object {} ya array [] hona chahiye."))
        }
    }

    private fun parseSingleToolObject(obj: Map<String, Any?>, index: Int): Result<IntentToolItem> {
        @Suppress("UNCHECKED_CAST")
        val target = (obj["function"] as? Map<String, Any?>) ?: obj
        val rawName = (target["name"] as? String)
            ?: (target["tool_name"] as? String)
            ?: (target["toolName"] as? String)
        if (rawName.isNullOrBlank()) {
            return Result.failure(IllegalArgumentException("Tool #$index mein 'name' ya 'tool_name' missing hai."))
        }

        val cleanName = sanitizeIdentifier(rawName, "customTool$index")
        val description = ((target["description"] as? String) ?: "").trim()
        val params = extractParamsFromObject(target).orEmpty()

        return Result.success(
            IntentToolItem(
                name = cleanName,
                description = description,
                params = params
            )
        )
    }

    private fun extractParamsFromObject(obj: Map<String, Any?>): List<IntentToolParam>? {
        val vokeyParams = obj["params"] as? List<*>
        if (vokeyParams != null) {
            return extractVokeyParamsList(vokeyParams)
        }

        val schemaCandidate = obj["parameters"]
            ?: obj["input_schema"]
            ?: obj["inputSchema"]
            ?: if (obj.containsKey("properties")) obj else null

        val schemaObj: Map<*, *>? = when (schemaCandidate) {
            is Map<*, *> -> schemaCandidate
            is String -> runCatching { SimpleJsonParser(schemaCandidate).parse() as? Map<*, *> }.getOrNull()
            else -> null
        }

        if (schemaObj == null) {
            return if (obj.containsKey("name") || obj.containsKey("tool_name")) emptyList() else null
        }

        val properties = schemaObj["properties"] as? Map<*, *> ?: return emptyList()
        val requiredNames = (schemaObj["required"] as? List<*>)
            ?.mapNotNull { (it as? String)?.trim()?.lowercase(Locale.ROOT) }
            ?.toSet()
            ?: emptySet()

        val result = mutableListOf<IntentToolParam>()
        properties.forEach { (rawKey, rawSpec) ->
            val keyStr = rawKey as? String ?: return@forEach
            val cleanParamName = sanitizeParamName(keyStr)
            if (cleanParamName.isEmpty()) return@forEach

            val spec = rawSpec as? Map<*, *>
            val type = mapSchemaType(spec?.get("type"))
            val rawDesc = (spec?.get("description") as? String)?.trim().orEmpty()
            val enumValues = (spec?.get("enum") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
            val descWithEnum = when {
                rawDesc.isNotEmpty() -> rawDesc
                enumValues.isNotEmpty() -> "Allowed values: ${enumValues.joinToString(", ")}"
                else -> ""
            }
            val explicitReq = spec?.get("required") as? Boolean
            val isRequired = explicitReq ?: (keyStr.trim().lowercase(Locale.ROOT) in requiredNames)

            result.add(
                IntentToolParam(
                    name = cleanParamName,
                    type = type,
                    description = descWithEnum,
                    required = isRequired
                )
            )
        }
        return result.distinctBy { it.name.lowercase(Locale.ROOT) }
    }

    private fun extractVokeyParamsList(rawList: List<*>): List<IntentToolParam> {
        return rawList.mapNotNull { item ->
            val pObj = item as? Map<*, *> ?: return@mapNotNull null
            val rawName = pObj["name"] as? String ?: return@mapNotNull null
            val cleanName = sanitizeParamName(rawName)
            if (cleanName.isEmpty()) return@mapNotNull null
            IntentToolParam(
                name = cleanName,
                type = mapSchemaType(pObj["type"]),
                description = (pObj["description"] as? String)?.trim().orEmpty(),
                required = (pObj["required"] as? Boolean) ?: true
            )
        }.distinctBy { it.name.lowercase(Locale.ROOT) }
    }

    private fun mapSchemaType(rawType: Any?): ToolParamType {
        val typeString = when (rawType) {
            is String -> rawType
            is List<*> -> rawType.firstOrNull {
                it is String && !it.equals("null", ignoreCase = true)
            } as? String
            else -> null
        }?.trim()?.lowercase(Locale.ROOT)

        return when (typeString) {
            "number", "integer", "int", "float", "double", "long" -> ToolParamType.NUMBER
            "boolean", "bool" -> ToolParamType.BOOLEAN
            else -> ToolParamType.STRING
        }
    }

    private fun stripMarkdownFences(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstNewline = trimmed.indexOf('\n')
        val withoutStart = if (firstNewline >= 0) trimmed.substring(firstNewline + 1) else trimmed.removePrefix("```")
        val endFence = withoutStart.lastIndexOf("```")
        return (if (endFence >= 0) withoutStart.substring(0, endFence) else withoutStart).trim()
    }

    /**
     * Minimal pure-Kotlin JSON parser so schema parsing runs identically on Android and JVM tests.
     */
    private class SimpleJsonParser(private val input: String) {
        private var pos = 0

        fun parse(): Any? {
            skipWhitespace()
            val value = parseValue()
            skipWhitespace()
            if (pos < input.length) {
                throw IllegalArgumentException("Unexpected trailing character '${input[pos]}' at index $pos")
            }
            return value
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= input.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (val ch = input[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't', 'f' -> parseBoolean()
                'n' -> parseNull()
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected char '$ch' at index $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            val map = linkedMapOf<String, Any?>()
            skipWhitespace()
            if (peek('}')) {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                if (!peek('"')) throw IllegalArgumentException("Expected string key at index $pos")
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                when {
                    peek(',') -> pos++
                    peek('}') -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at index $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            val list = mutableListOf<Any?>()
            skipWhitespace()
            if (peek(']')) {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                when {
                    peek(',') -> pos++
                    peek(']') -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at index $pos")
                }
            }
        }

        private fun parseString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < input.length) {
                val ch = input[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= input.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = input[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > input.length) throw IllegalArgumentException("Invalid unicode escape")
                                val hex = input.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated string literal")
        }

        private fun parseBoolean(): Boolean {
            return if (input.startsWith("true", pos)) {
                pos += 4
                true
            } else if (input.startsWith("false", pos)) {
                pos += 5
                false
            } else {
                throw IllegalArgumentException("Invalid boolean at index $pos")
            }
        }

        private fun parseNull(): Any? {
            if (input.startsWith("null", pos)) {
                pos += 4
                return null
            }
            throw IllegalArgumentException("Invalid null literal at index $pos")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (input[pos] == '-') pos++
            if (pos >= input.length || input[pos] !in '0'..'9') {
                throw IllegalArgumentException("Invalid number at index $start")
            }
            while (pos < input.length && input[pos] in '0'..'9') pos++
            var isFloat = false
            if (pos < input.length && input[pos] == '.') {
                isFloat = true
                pos++
                if (pos >= input.length || input[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid decimal at index $start")
                }
                while (pos < input.length && input[pos] in '0'..'9') pos++
            }
            if (pos < input.length && (input[pos] == 'e' || input[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < input.length && (input[pos] == '+' || input[pos] == '-')) pos++
                if (pos >= input.length || input[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid exponent at index $start")
                }
                while (pos < input.length && input[pos] in '0'..'9') pos++
            }
            val raw = input.substring(start, pos)
            return if (isFloat) raw.toDouble() else raw.toLong()
        }

        private fun skipWhitespace() {
            while (pos < input.length && input[pos].isWhitespace()) pos++
        }

        private fun peek(expected: Char): Boolean = pos < input.length && input[pos] == expected

        private fun expect(expected: Char) {
            if (pos >= input.length || input[pos] != expected) {
                throw IllegalArgumentException("Expected '$expected' at index $pos")
            }
            pos++
        }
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
