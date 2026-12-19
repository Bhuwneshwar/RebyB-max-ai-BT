package com.rebyb.vokey.ai

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.rebyb.vokey.R
import com.rebyb.vokey.RebyBVokeyApp
import com.rebyb.vokey.audio.BluetoothAudioManager
import com.rebyb.vokey.ui.AssistantSettings
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Schema descriptor for an AI-callable function/tool.
 */
data class AIToolSchema(
    val name: String,
    val description: String,
    val parametersJsonString: String
)

/**
 * Contract for executing AI tool calls on-device or in unit tests.
 */
interface AIToolExecutor {
    fun availableTools(settings: AssistantSettings): List<AIToolSchema>
    fun execute(name: String, argumentsJson: String): String
}

/**
 * Built-in on-device tool registry & executor for RebyB Vokey:
 * - get_current_datetime
 * - get_device_status (battery + Bluetooth headset status)
 * - open_app (launch installed Android apps)
 * - set_bluetooth (turn Bluetooth ON or OFF)
 * - remember_fact / forget_fact (persistent AI memory)
 * - trigger_automation (broadcasts ACTION_AI_TOOL for MacroDroid / Tasker)
 * - search_contact / call_phone_number / reject_call (contacts & call control)
 */
class AndroidAIToolExecutor(
    context: Context,
    private val memoryManager: MemoryManager,
    private val bluetoothAudioManager: BluetoothAudioManager,
    private val contactsHelper: ContactsHelper,
    private val toolGroupManager: ToolGroupManager
) : AIToolExecutor {

    private val appContext = context.applicationContext
    private var onCallInitiatedListener: (() -> Unit)? = null

    fun setOnCallInitiatedListener(listener: (() -> Unit)?) {
        onCallInitiatedListener = listener
    }

    override fun availableTools(settings: AssistantSettings): List<AIToolSchema> {
        if (!settings.enableAiTools) return emptyList()

        return buildList {
            if (settings.enableDeviceTools) {
                add(
                    AIToolSchema(
                        name = TOOL_GET_DATETIME,
                        description = "Get the user's current local date, day of week, and time.",
                        parametersJsonString = EMPTY_OBJECT_SCHEMA
                    )
                )
                add(
                    AIToolSchema(
                        name = TOOL_GET_DEVICE_STATUS,
                        description = "Get current phone battery percentage, charging status, and Bluetooth headset connection state.",
                        parametersJsonString = EMPTY_OBJECT_SCHEMA
                    )
                )
                add(
                    AIToolSchema(
                        name = TOOL_OPEN_APP,
                        description = "Open an installed Android app on the phone by its display name.",
                        parametersJsonString = """{"type":"object","properties":{"app_name":{"type":"string","description":"App name such as WhatsApp, YouTube, Camera, Settings"}},"required":["app_name"]}"""
                    )
                )
                add(
                    AIToolSchema(
                        name = TOOL_SET_BLUETOOTH,
                        description = "Turn phone Bluetooth ON or OFF. Uses direct BluetoothAdapter on Android 12 and below; on Android 13+ dispatches MacroDroid/Tasker bluetooth_on/bluetooth_off broadcast or opens system Bluetooth prompt/settings.",
                        parametersJsonString = """{"type":"object","properties":{"enabled":{"type":"boolean","description":"true to turn Bluetooth ON, false to turn Bluetooth OFF"}},"required":["enabled"]}"""
                    )
                )
            }

            if (settings.enableMemoryTools) {
                add(
                    AIToolSchema(
                        name = TOOL_REMEMBER_FACT,
                        description = "Save an important long-term fact or user preference so RebyB Vokey remembers it in future conversations.",
                        parametersJsonString = """{"type":"object","properties":{"fact":{"type":"string","description":"Short concise fact about Boss to remember"}},"required":["fact"]}"""
                    )
                )
                add(
                    AIToolSchema(
                        name = TOOL_FORGET_FACT,
                        description = "Forget/remove a previously saved memory matching the given keyword or topic.",
                        parametersJsonString = """{"type":"object","properties":{"query":{"type":"string","description":"Keyword or phrase to remove from saved memory"}},"required":["query"]}"""
                    )
                )
            }

            if (settings.enableAutomationTool) {
                add(
                    AIToolSchema(
                        name = TOOL_TRIGGER_AUTOMATION,
                        description = "Send a local Android automation broadcast (com.rebyb.vokey.ACTION_AI_TOOL) for MacroDroid or Tasker to perform device toggles like bluetooth_on, bluetooth_off, wifi_on, wifi_off, torch_on, torch_off.",
                        parametersJsonString = """{"type":"object","properties":{"action_name":{"type":"string","description":"Action identifier such as bluetooth_on, bluetooth_off, torch_on, wifi_on"},"parameter":{"type":"string","description":"Optional parameter value for the automation"}},"required":["action_name"]}"""
                    )
                )
            }

            if (settings.enableCallingTools) {
                add(
                    AIToolSchema(
                        name = TOOL_SEARCH_CONTACT,
                        description = "Search the phone's contacts by name (filtered query returning max 5 matches). Always call this first before calling someone by name. If multiple matches return, ask Boss which one to call.",
                        parametersJsonString = """{"type":"object","properties":{"name_query":{"type":"string","description":"Contact name to search, e.g. Suraj"}},"required":["name_query"]}"""
                    )
                )
                add(
                    AIToolSchema(
                        name = TOOL_CALL_PHONE_NUMBER,
                        description = "Place a phone call to a specific phone number obtained from search_contact or provided directly by Boss.",
                        parametersJsonString = """{"type":"object","properties":{"phone_number":{"type":"string","description":"Phone number to dial"},"contact_name":{"type":"string","description":"Display name of the contact being called"}},"required":["phone_number"]}"""
                    )
                )
                add(
                    AIToolSchema(
                        name = TOOL_REJECT_CALL,
                        description = "Reject an incoming ringing call or end the current ongoing phone call using TelecomManager (with MacroDroid/Tasker reject broadcast fallback).",
                        parametersJsonString = EMPTY_OBJECT_SCHEMA
                    )
                )
            }

            if (settings.enableCustomToolGroups) {
                val activeGroups = toolGroupManager.groups.value.filter { it.enabled && it.tools.isNotEmpty() }
                activeGroups.forEach { group ->
                    add(
                        AIToolSchema(
                            name = group.name,
                            description = "[Tool Group] ${group.description}. Call this first to inspect available tools and required/optional parameters.",
                            parametersJsonString = EMPTY_OBJECT_SCHEMA
                        )
                    )
                }
                if (activeGroups.isNotEmpty()) {
                    add(
                        AIToolSchema(
                            name = TOOL_EXECUTE_GROUP_TOOL,
                            description = "Execute a tool belonging to a discovered Tool Group and send its Android broadcast Intent to MacroDroid/Tasker.",
                            parametersJsonString = """{"type":"object","properties":{"group_name":{"type":"string","description":"Tool Group name, e.g. messageTools"},"tool_name":{"type":"string","description":"Tool name inside the group, e.g. sendWhatsAppMessage"},"params_json":{"type":"string","description":"JSON object string of parameter key-value pairs, e.g. {\"recipient\":\"Suraj\",\"message\":\"Hello\"}"}},"required":["group_name","tool_name","params_json"]}"""
                        )
                    )
                }
            }
        }
    }

    override fun execute(name: String, argumentsJson: String): String {
        val args = runCatching {
            if (argumentsJson.isBlank()) JSONObject() else JSONObject(argumentsJson)
        }.getOrDefault(JSONObject())

        return when (name) {
            TOOL_GET_DATETIME -> executeGetDateTime()
            TOOL_GET_DEVICE_STATUS -> executeGetDeviceStatus()
            TOOL_OPEN_APP -> executeOpenApp(args.optString("app_name", ""))
            TOOL_SET_BLUETOOTH -> executeSetBluetooth(args.opt("enabled"))
            TOOL_REMEMBER_FACT -> executeRememberFact(args.optString("fact", ""))
            TOOL_FORGET_FACT -> executeForgetFact(args.optString("query", ""))
            TOOL_TRIGGER_AUTOMATION -> executeTriggerAutomation(
                actionName = args.optString("action_name", ""),
                parameter = args.optString("parameter", "")
            )
            TOOL_SEARCH_CONTACT -> executeSearchContact(args.optString("name_query", ""))
            TOOL_CALL_PHONE_NUMBER -> executeCallPhoneNumber(
                phoneNumber = args.optString("phone_number", ""),
                contactName = args.optString("contact_name", "")
            )
            TOOL_REJECT_CALL -> executeRejectCall()
            TOOL_EXECUTE_GROUP_TOOL -> executeGroupTool(args)
            else -> {
                val matchedGroup = toolGroupManager.findEnabledGroupByName(name)
                if (matchedGroup != null) {
                    toolGroupManager.buildGroupSchemaPayload(matchedGroup)
                } else {
                    JSONObject().put("error", "Unknown tool: $name").toString()
                }
            }
        }
    }

    /**
     * Fires a test broadcast for a custom Intent tool from the UI using sample parameter values.
     */
    fun sendTestMacroBroadcast(group: IntentToolGroup, tool: IntentToolItem): String {
        val sampleParams = linkedMapOf<String, String>()
        tool.params.forEach { param ->
            sampleParams[param.name] = when (param.type) {
                ToolParamType.BOOLEAN -> "true"
                ToolParamType.NUMBER -> "1"
                ToolParamType.STRING -> "test_${param.name}"
            }
        }
        return sendMacroToolBroadcast(group, tool, sampleParams)
    }

    /**
     * Broadcasts an incoming-call decision ("answer" or "reject") explicitly to
     * installed automation apps (MacroDroid / Tasker) for Android 14/15 compatibility.
     */
    fun dispatchCallDecisionBroadcast(
        decision: String,
        callerName: String,
        callerNumber: String
    ): List<String> {
        val baseIntent = Intent(ACTION_CALL_DECISION_BROADCAST).apply {
            putExtra("decision", decision)
            putExtra("caller_name", callerName)
            putExtra("caller_number", callerNumber)
            putExtra("timestamp", System.currentTimeMillis())
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        }
        return dispatchBroadcastToAutomationApps(baseIntent, explicitPackage = "")
    }

    private fun executeGetDateTime(): String {
        val now = Date()
        val formatted = SimpleDateFormat("EEEE, dd MMMM yyyy, hh:mm a", Locale.getDefault()).format(now)
        return JSONObject().apply {
            put("datetime", formatted)
            put("epoch_millis", now.time)
        }.toString()
    }

    private fun executeGetDeviceStatus(): String {
        val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val batteryPct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val isCharging = bm?.isCharging ?: false
        val bt = bluetoothAudioManager.refreshStatus()

        return JSONObject().apply {
            put("battery_percent", batteryPct)
            put("is_charging", isCharging)
            put("bluetooth_connected", bt.isConnected)
            put("bluetooth_device", bt.deviceName ?: "")
            put("bluetooth_has_mic", bt.hasBluetoothMic)
            put("bluetooth_has_speaker", bt.hasBluetoothSpeaker)
            put("bluetooth_profile", bt.profileLabel)
        }.toString()
    }

    private fun executeOpenApp(appName: String): String {
        val query = appName.trim().lowercase(Locale.ROOT)
        if (query.isEmpty()) {
            return JSONObject().put("ok", false).put("message", "App name empty").toString()
        }

        val pm = appContext.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)

        val match = activities.firstOrNull { info ->
            info.loadLabel(pm).toString().lowercase(Locale.ROOT) == query
        } ?: activities.firstOrNull { info ->
            info.loadLabel(pm).toString().lowercase(Locale.ROOT).contains(query)
        }

        if (match == null) {
            return JSONObject().put("ok", false).put("message", "App '$appName' not found").toString()
        }

        val pkg = match.activityInfo.packageName
        val label = match.loadLabel(pm).toString()
        val launch = pm.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (launch != null && runCatching { appContext.startActivity(launch) }.isSuccess) {
            JSONObject().put("ok", true).put("opened_app", label).put("package", pkg).toString()
        } else {
            JSONObject().put("ok", false).put("message", "Could not launch $label (may be blocked while screen is locked)").toString()
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun executeSetBluetooth(rawEnabled: Any?): String {
        val desiredEnabled = parseBooleanValue(rawEnabled)
            ?: return JSONObject()
                .put("ok", false)
                .put("error", "Parameter 'enabled' (true/false) required hai.")
                .toString()

        val btManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
            ?: return JSONObject()
                .put("ok", false)
                .put("error", "Is device par Bluetooth adapter available nahi hai.")
                .toString()

        if (!bluetoothAudioManager.hasBluetoothConnectPermission()) {
            return JSONObject()
                .put("ok", false)
                .put("error", "BLUETOOTH_CONNECT permission granted nahi hai. Settings mein Bluetooth permission grant karein.")
                .toString()
        }

        val currentlyEnabled = runCatching { adapter.isEnabled }.getOrDefault(false)
        if (currentlyEnabled == desiredEnabled) {
            return JSONObject()
                .put("ok", true)
                .put("enabled", desiredEnabled)
                .put("mode", "already_in_state")
                .put("message", "Bluetooth pehle se ${if (desiredEnabled) "ON" else "OFF"} hai.")
                .toString()
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            val toggled = runCatching {
                if (desiredEnabled) adapter.enable() else adapter.disable()
            }.getOrDefault(false)
            if (toggled) {
                bluetoothAudioManager.refreshStatus()
                return JSONObject()
                    .put("ok", true)
                    .put("enabled", desiredEnabled)
                    .put("mode", "direct_adapter")
                    .put("message", "Bluetooth ${if (desiredEnabled) "ON" else "OFF"} kar diya gaya hai.")
                    .toString()
            }
        }

        val actionName = if (desiredEnabled) "bluetooth_on" else "bluetooth_off"
        val installedMacroDroid = findInstalledPackages(MACRODROID_PACKAGES)
        if (installedMacroDroid.isNotEmpty()) {
            val macroIntent = Intent(ACTION_AI_TOOL_BROADCAST).apply {
                putExtra("action_name", actionName)
                putExtra("parameter", desiredEnabled.toString())
                putExtra("timestamp", System.currentTimeMillis())
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            }
            installedMacroDroid.forEach { pkg ->
                runCatching { appContext.sendBroadcast(Intent(macroIntent).setPackage(pkg)) }
            }

            // Briefly poll adapter state so we never falsely claim Bluetooth changed if no macro ran
            var updatedState = runCatching { adapter.isEnabled }.getOrDefault(currentlyEnabled)
            repeat(5) {
                if (updatedState == desiredEnabled) return@repeat
                runCatching { Thread.sleep(120L) }
                updatedState = runCatching { adapter.isEnabled }.getOrDefault(currentlyEnabled)
            }
            bluetoothAudioManager.refreshStatus()

            return if (updatedState == desiredEnabled) {
                JSONObject()
                    .put("ok", true)
                    .put("enabled", updatedState)
                    .put("confirmed", true)
                    .put("mode", "macrodroid_confirmed")
                    .put("action_name", actionName)
                    .put("targeted_packages", JSONArray(installedMacroDroid))
                    .put("message", "MacroDroid ke through Bluetooth ${if (desiredEnabled) "ON" else "OFF"} ho gaya hai.")
                    .toString()
            } else {
                JSONObject()
                    .put("ok", true)
                    .put("enabled", updatedState)
                    .put("confirmed", false)
                    .put("mode", "macrodroid_broadcast_sent")
                    .put("action_name", actionName)
                    .put("targeted_packages", JSONArray(installedMacroDroid))
                    .put(
                        "message",
                        "MacroDroid ko $actionName intent bhej diya hai, lekin Bluetooth abhi ${if (updatedState) "ON" else "OFF"} hi hai. Boss ko batayein ki agar toggle nahi hua toh MacroDroid mein '$actionName' macro configure karein."
                    )
                    .toString()
            }
        }

        // MacroDroid is not installed -> trigger system Bluetooth popup (or Settings for OFF on Android 13+)
        val popupIntent = if (desiredEnabled) {
            Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
        } else {
            Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        }
        val resumedActivity = (appContext as? RebyBVokeyApp)?.currentResumedActivity()
        val canDrawOverlays = Settings.canDrawOverlays(appContext)

        val launchedPopup = when {
            resumedActivity != null -> runCatching {
                resumedActivity.startActivity(popupIntent)
                true
            }.getOrDefault(false)

            canDrawOverlays -> runCatching {
                appContext.startActivity(Intent(popupIntent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)

            else -> false
        }

        if (launchedPopup) {
            return JSONObject()
                .put("ok", true)
                .put("enabled", currentlyEnabled)
                .put("awaiting_user_tap", true)
                .put("mode", if (desiredEnabled) "system_enable_popup" else "bluetooth_settings_popup")
                .put(
                    "message",
                    if (desiredEnabled) {
                        "Bluetooth ON karne ke liye system popup screen par khol diya hai. Boss se popup par Allow tap karne ko bolein; Bluetooth abhi tak ON nahi hua hai."
                    } else {
                        "Android 13+ direct Bluetooth OFF popup allow nahi karta, isliye Bluetooth Settings screen par khol di hai. Boss se Bluetooth OFF toggle karne ko bolein."
                    }
                )
                .toString()
        }

        postBluetoothActionNotification(desiredEnabled, popupIntent)
        return JSONObject()
            .put("ok", false)
            .put("enabled", currentlyEnabled)
            .put("mode", "background_popup_blocked")
            .put("needs_overlay_permission", !canDrawOverlays)
            .put(
                "error",
                if (!canDrawOverlays) {
                    "App background mein hone se Android ne Bluetooth popup block kar diya. Notification par tap karke popup kholein, ya Settings mein 'Background Popup Permission' (Display over other apps) allow karein."
                } else {
                    "Bluetooth popup nahi khul paya (screen locked ho sakti hai). Notification par tap karke kholein."
                }
            )
            .toString()
    }

    private fun findInstalledPackages(candidates: List<String>): List<String> {
        val pm = appContext.packageManager
        return candidates.filter { pkg ->
            runCatching { pm.getPackageInfo(pkg, 0); true }.getOrDefault(false)
        }
    }

    private fun postBluetoothActionNotification(desiredEnabled: Boolean, targetIntent: Intent) {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            BT_PROMPT_CHANNEL_ID,
            "RebyB Vokey Action Prompts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Quick tap prompt when Android blocks background Bluetooth popups."
        }
        runCatching { nm.createNotificationChannel(channel) }

        val launchIntent = Intent(targetIntent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pending = PendingIntent.getActivity(
            appContext,
            BT_PROMPT_NOTIFICATION_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (desiredEnabled) "Bluetooth ON karne ke liye tap karein" else "Bluetooth OFF karne ke liye tap karein"
        val body = if (desiredEnabled) {
            "Tap karke Android Bluetooth Allow popup kholein."
        } else {
            "Tap karke Bluetooth Settings kholein."
        }
        val notif = NotificationCompat.Builder(appContext, BT_PROMPT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { nm.notify(BT_PROMPT_NOTIFICATION_ID, notif) }
    }

    private fun parseBooleanValue(raw: Any?): Boolean? {
        return when (raw) {
            is Boolean -> raw
            is String -> when (raw.trim().lowercase(Locale.ROOT)) {
                "true", "on", "1", "yes", "enable" -> true
                "false", "off", "0", "no", "disable" -> false
                else -> null
            }
            else -> null
        }
    }

    private fun executeRememberFact(fact: String): String {
        val added = memoryManager.addMemory(fact)
        return JSONObject()
            .put("ok", true)
            .put("saved", added)
            .put("fact", fact.trim())
            .toString()
    }

    private fun executeForgetFact(query: String): String {
        val count = memoryManager.forgetMatching(query)
        return JSONObject()
            .put("ok", true)
            .put("removed_count", count)
            .put("query", query.trim())
            .toString()
    }

    private fun executeTriggerAutomation(actionName: String, parameter: String): String {
        val cleanAction = actionName.trim()
        if (cleanAction.isEmpty()) {
            return JSONObject().put("ok", false).put("message", "action_name required").toString()
        }
        val baseIntent = Intent(ACTION_AI_TOOL_BROADCAST).apply {
            putExtra("action_name", cleanAction)
            putExtra("parameter", parameter.trim())
            putExtra("timestamp", System.currentTimeMillis())
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        }
        val targeted = dispatchBroadcastToAutomationApps(baseIntent, explicitPackage = "")
        return JSONObject()
            .put("ok", true)
            .put("broadcast_action", ACTION_AI_TOOL_BROADCAST)
            .put("action_name", cleanAction)
            .put("parameter", parameter.trim())
            .put("targeted_packages", JSONArray(targeted))
            .toString()
    }

    private fun executeSearchContact(nameQuery: String): String {
        return when (val result = contactsHelper.searchContacts(nameQuery, maxResults = 5)) {
            is ContactSearchResult.PermissionMissing -> JSONObject()
                .put("ok", false)
                .put("error", "READ_CONTACTS permission is not granted yet. Ask Boss to grant Contacts permission in Settings.")
                .toString()

            is ContactSearchResult.Matches -> {
                val arr = JSONArray()
                result.items.forEach { contact ->
                    arr.put(
                        JSONObject()
                            .put("name", contact.name)
                            .put("number", contact.phoneNumber)
                            .put("type", contact.phoneType)
                    )
                }
                JSONObject()
                    .put("ok", true)
                    .put("count", result.items.size)
                    .put("matches", arr)
                    .toString()
            }
        }
    }

    private fun executeCallPhoneNumber(phoneNumber: String, contactName: String): String {
        val attempt = contactsHelper.placeCall(phoneNumber, contactName)
        if (attempt.ok) {
            onCallInitiatedListener?.invoke()
        }
        return JSONObject()
            .put("ok", attempt.ok)
            .put("mode", attempt.mode)
            .put("message", attempt.message)
            .toString()
    }

    private fun executeRejectCall(): String {
        if (contactsHelper.endRingingCall()) {
            return JSONObject()
                .put("ok", true)
                .put("mode", "telecom_end_call")
                .put("message", "Call reject/end kar diya gaya hai.")
                .toString()
        }

        val targeted = dispatchCallDecisionBroadcast(
            decision = "reject",
            callerName = "",
            callerNumber = ""
        )
        if (targeted.isNotEmpty()) {
            return JSONObject()
                .put("ok", true)
                .put("mode", "automation_broadcast")
                .put("targeted_packages", JSONArray(targeted))
                .put("message", "Direct call reject unavailable tha, isliye MacroDroid/Tasker ko reject broadcast bhej diya hai.")
                .toString()
        }

        val errorMsg = if (!contactsHelper.hasAnswerPhoneCallsPermission()) {
            "ANSWER_PHONE_CALLS permission granted nahi hai. Settings mein Call Control / Phone permissions grant karein."
        } else {
            "Koi active ya incoming call reject nahi ho payi (ya device ne TelecomManager.endCall block kiya hai)."
        }
        return JSONObject()
            .put("ok", false)
            .put("error", errorMsg)
            .toString()
    }

    private fun executeGroupTool(args: JSONObject): String {
        val groupName = args.optString("group_name", "").trim()
        val toolName = args.optString("tool_name", "").trim()

        val group = toolGroupManager.findEnabledGroupByName(groupName)
            ?: return JSONObject()
                .put("ok", false)
                .put("error", "Enabled tool group '$groupName' not found.")
                .toString()

        val tool = group.tools.firstOrNull { it.name.equals(toolName, ignoreCase = true) }
            ?: return JSONObject()
                .put("ok", false)
                .put("error", "Tool '$toolName' not found in group '${group.name}'.")
                .toString()

        val providedParams = extractParamsMap(args)
        val missingRequired = ToolGroupValidator.findMissingRequiredParams(tool, providedParams)
        if (missingRequired.isNotEmpty()) {
            return JSONObject()
                .put("ok", false)
                .put("missing_required_params", JSONArray(missingRequired))
                .put("error", "Missing required parameter(s): ${missingRequired.joinToString(", ")}. Ask Boss for them.")
                .toString()
        }

        val cleanParams = ToolGroupValidator.normalizeProvidedParams(tool, providedParams)
        return sendMacroToolBroadcast(group, tool, cleanParams)
    }

    private fun extractParamsMap(args: JSONObject): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val rawObj = args.optJSONObject("params")
        val parsedObj = when {
            rawObj != null -> rawObj
            args.has("params_json") -> {
                when (val rawVal = args.opt("params_json")) {
                    is JSONObject -> rawVal
                    is String -> runCatching {
                        if (rawVal.isBlank()) JSONObject() else JSONObject(rawVal)
                    }.getOrNull()
                    else -> null
                }
            }
            else -> null
        }

        parsedObj?.keys()?.forEach { key ->
            val value = parsedObj.opt(key)
            if (value != null && value != JSONObject.NULL) {
                result[key] = value.toString()
            }
        }
        return result
    }

    private fun sendMacroToolBroadcast(
        group: IntentToolGroup,
        tool: IntentToolItem,
        params: Map<String, String>
    ): String {
        val action = group.broadcastAction.trim().ifEmpty { ToolGroupManager.DEFAULT_MACRO_BROADCAST_ACTION }
        val paramsJsonObj = JSONObject()
        params.forEach { (k, v) -> paramsJsonObj.put(k, v) }

        val baseIntent = Intent(action).apply {
            putExtra("group_name", group.name)
            putExtra("tool_name", tool.name)
            putExtra("params_json", paramsJsonObj.toString())
            putExtra("timestamp", System.currentTimeMillis())
            params.forEach { (k, v) -> putExtra(k, v) }
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        }
        val targeted = dispatchBroadcastToAutomationApps(baseIntent, group.targetPackage.trim())

        return JSONObject()
            .put("ok", true)
            .put("group_name", group.name)
            .put("tool_name", tool.name)
            .put("broadcast_action", action)
            .put("targeted_packages", JSONArray(targeted))
            .put("sent_params", paramsJsonObj)
            .toString()
    }

    /**
     * Android 14/15+ restricts implicit broadcasts for background receivers.
     * Sends explicit package-targeted broadcasts to installed automation apps
     * (MacroDroid / Tasker) in addition to a general broadcast when no specific target is set.
     */
    private fun dispatchBroadcastToAutomationApps(
        baseIntent: Intent,
        explicitPackage: String
    ): List<String> {
        if (explicitPackage.isNotBlank()) {
            val targetedIntent = Intent(baseIntent).setPackage(explicitPackage)
            appContext.sendBroadcast(targetedIntent)
            return listOf(explicitPackage)
        }

        val sentPackages = mutableListOf<String>()
        val pm = appContext.packageManager
        KNOWN_AUTOMATION_PACKAGES.forEach { pkg ->
            val installed = runCatching { pm.getPackageInfo(pkg, 0); true }.getOrDefault(false)
            if (installed) {
                val explicitIntent = Intent(baseIntent).setPackage(pkg)
                appContext.sendBroadcast(explicitIntent)
                sentPackages.add(pkg)
            }
        }
        // Fallback implicit broadcast for any other dynamically-registered receiver
        appContext.sendBroadcast(Intent(baseIntent))
        return sentPackages
    }

    companion object {
        const val ACTION_AI_TOOL_BROADCAST = "com.rebyb.vokey.ACTION_AI_TOOL"
        const val ACTION_CALL_DECISION_BROADCAST = "com.rebyb.vokey.ACTION_CALL_DECISION"
        private const val EMPTY_OBJECT_SCHEMA = ""
        private const val BT_PROMPT_CHANNEL_ID = "rebyb_vokey_action_prompts"
        private const val BT_PROMPT_NOTIFICATION_ID = 1002
        private val MACRODROID_PACKAGES = listOf(
            "com.arlosoft.macrodroid",
            "com.arlosoft.macrodroid.helper"
        )
        private val KNOWN_AUTOMATION_PACKAGES = listOf(
            "com.arlosoft.macrodroid",
            "net.dinglisch.android.taskertm"
        )

        const val TOOL_GET_DATETIME = "get_current_datetime"
        const val TOOL_GET_DEVICE_STATUS = "get_device_status"
        const val TOOL_OPEN_APP = "open_app"
        const val TOOL_SET_BLUETOOTH = "set_bluetooth"
        const val TOOL_REMEMBER_FACT = "remember_fact"
        const val TOOL_FORGET_FACT = "forget_fact"
        const val TOOL_TRIGGER_AUTOMATION = "trigger_automation"
        const val TOOL_SEARCH_CONTACT = "search_contact"
        const val TOOL_CALL_PHONE_NUMBER = "call_phone_number"
        const val TOOL_REJECT_CALL = "reject_call"
        const val TOOL_EXECUTE_GROUP_TOOL = "execute_group_tool"
    }
}
