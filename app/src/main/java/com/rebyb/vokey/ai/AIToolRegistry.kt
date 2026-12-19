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
 * UI-friendly summary of a built-in tool, its category, screen-OFF readiness, and status.
 */
data class BuiltInToolInfo(
    val name: String,
    val category: String,
    val description: String,
    val paramsSummary: String,
    val worksScreenOff: Boolean,
    val screenOffNote: String,
    val isEnabled: Boolean,
    val isReady: Boolean,
    val missingRequirement: String? = null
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
    private val toolGroupManager: ToolGroupManager,
    private val notesAndTodoManager: NotesAndTodoManager,
    private val personaManager: PersonaManager? = null,
    private val onPersonaSwitched: ((PersonaProfile) -> Unit)? = null,
    private val settingsProvider: () -> AssistantSettings = { AssistantSettings() }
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
                add(
                    AIToolSchema(
                        name = TOOL_FLASHLIGHT_ON,
                        description = "Turn the phone's rear camera flashlight torch ON (works screen OFF).",
                        parametersJsonString = EMPTY_OBJECT_SCHEMA
                    )
                )
                add(
                    AIToolSchema(
                        name = TOOL_FLASHLIGHT_OFF,
                        description = "Turn the phone's rear camera flashlight torch OFF (works screen OFF).",
                        parametersJsonString = EMPTY_OBJECT_SCHEMA
                    )
                )
                add(
                    AIToolSchema(
                        name = TOOL_WAIT_SECONDS,
                        description = "Pause execution for a particular number of seconds (1 to 120) before continuing, useful for timed follow-up actions.",
                        parametersJsonString = """{"type":"object","properties":{"seconds":{"type":"integer","description":"Number of seconds to wait (1..120)"}},"required":["seconds"]}"""
                    )
                )
                add(
                    AIToolSchema(
                        name = TOOL_RECORD_AUDIO,
                        description = "Record an audio voice clip from the microphone for a specified duration (1..60 seconds) and save it to Music/RebyB-Vokey (works screen OFF).",
                        parametersJsonString = """{"type":"object","properties":{"duration_seconds":{"type":"integer","description":"Recording duration in seconds (1..60, default 10)"},"label":{"type":"string","description":"Optional short filename label, e.g. meeting_note"}},"required":["duration_seconds"]}"""
                    )
                )
            }

            if (settings.enableLocationAndWifiTools) {
                add(
                    AIToolSchema(
                        name = TOOL_GET_WIFI_INFO,
                        description = "Get current Wi-Fi connection status, SSID, signal RSSI, link speed, and IPv4 address.",
                        parametersJsonString = EMPTY_OBJECT_SCHEMA
                    )
                )
                add(
                    AIToolSchema(
                        name = TOOL_GET_LOCATION,
                        description = "Get current GPS/Network latitude, longitude, accuracy, and approximate street/city address.",
                        parametersJsonString = EMPTY_OBJECT_SCHEMA
                    )
                )
            }

            if (settings.enableSmsAndCallLogTools) {
                add(
                    AIToolSchema(
                        name = TOOL_READ_SMS,
                        description = "Read recent SMS messages (inbox/sent), optionally filtered by keyword or sender.",
                        parametersJsonString = """{"type":"object","properties":{"query":{"type":"string","description":"Optional filter keyword or sender number"},"limit":{"type":"integer","description":"Max messages to return (1..20, default 5)"},"box":{"type":"string","description":"inbox, sent, or all (default inbox)"}}}"""
                    )
                )
                add(
                    AIToolSchema(
                        name = TOOL_SEND_SMS,
                        description = "Send an SMS text message directly to a phone number without needing any external app (always confirm recipient/number first if unsure).",
                        parametersJsonString = """{"type":"object","properties":{"phone_number":{"type":"string","description":"Recipient phone number"},"message":{"type":"string","description":"SMS text message body"}},"required":["phone_number","message"]}"""
                    )
                )
                add(
                    AIToolSchema(
                        name = TOOL_GET_CALL_LOG,
                        description = "Read recent phone call log entries (incoming, outgoing, missed, rejected) with contact name, number, duration, and date.",
                        parametersJsonString = """{"type":"object","properties":{"limit":{"type":"integer","description":"Max call entries (1..20, default 5)"},"type_filter":{"type":"string","description":"all, incoming, outgoing, missed, or rejected"}}}"""
                    )
                )
            }

            if (settings.enableShellTool) {
                add(
                    AIToolSchema(
                        name = TOOL_RUN_SHELL,
                        description = "Run a local Android shell command via sh -c inside the app sandbox (timeout 1..20s). Only use when explicitly requested by Boss.",
                        parametersJsonString = """{"type":"object","properties":{"command":{"type":"string","description":"Shell command to execute"},"timeout_seconds":{"type":"integer","description":"Timeout in seconds (1..20, default 10)"}},"required":["command"]}"""
                    )
                )
            }

            if (settings.enableEmailTool) {
                add(
                    AIToolSchema(
                        name = TOOL_GET_LATEST_EMAIL,
                        description = "Get the latest 1 email (sender, subject, date, preview) using IMAP (if configured) or captured Email Notifications.",
                        parametersJsonString = """{"type":"object","properties":{"source":{"type":"string","description":"Optional: auto, imap, or notification (default auto)"}}}"""
                    )
                )
            }

            if (settings.enableCameraTools) {
                add(
                    AIToolSchema(
                        name = TOOL_TAKE_PHOTO,
                        description = "Capture a rear-camera photo and save it to Pictures/RebyB-Vokey (subject to Android 15 screen-lock camera policies).",
                        parametersJsonString = EMPTY_OBJECT_SCHEMA
                    )
                )
                add(
                    AIToolSchema(
                        name = TOOL_TAKE_SELFIE,
                        description = "Capture a front-camera selfie photo and save it to Pictures/RebyB-Vokey (subject to Android 15 screen-lock camera policies).",
                        parametersJsonString = EMPTY_OBJECT_SCHEMA
                    )
                )
            }

            // Always available when AI Tools are enabled: Calculator, Web/Weather/HTTP, Notes & Todos CRUD
            add(
                AIToolSchema(
                    name = TOOL_CALCULATE,
                    description = "Evaluate arithmetic and scientific math expressions (e.g. '25 * 4 + sqrt(144)', '15% of 1200').",
                    parametersJsonString = """{"type":"object","properties":{"expression":{"type":"string","description":"Math expression to evaluate"}},"required":["expression"]}"""
                )
            )
            add(
                AIToolSchema(
                    name = TOOL_GET_WEATHER,
                    description = "Get current live weather, temperature, humidity, wind, and daily min/max for a city or location.",
                    parametersJsonString = """{"type":"object","properties":{"location":{"type":"string","description":"City or place name, e.g. Delhi, Mumbai"}},"required":["location"]}"""
                )
            )
            add(
                AIToolSchema(
                    name = TOOL_WEB_SEARCH,
                    description = "Search the web and return top results (title, url, snippet) without needing any external app.",
                    parametersJsonString = """{"type":"object","properties":{"query":{"type":"string","description":"Search query"},"max_results":{"type":"integer","description":"Number of results to return (1..10, default 5)"}},"required":["query"]}"""
                )
            )
            add(
                AIToolSchema(
                    name = TOOL_SCRAPE_URL,
                    description = "Fetch a webpage URL and extract clean readable plain text content.",
                    parametersJsonString = """{"type":"object","properties":{"url":{"type":"string","description":"Full http:// or https:// URL"},"max_chars":{"type":"integer","description":"Max text characters to return (default 5000)"}},"required":["url"]}"""
                )
            )
            add(
                AIToolSchema(
                    name = TOOL_HTTP_REQUEST,
                    description = "Make a built-in HTTP request (GET, POST, PUT, PATCH, DELETE) to any URL or API.",
                    parametersJsonString = """{"type":"object","properties":{"url":{"type":"string","description":"Full http:// or https:// URL"},"method":{"type":"string","description":"HTTP method: GET, POST, PUT, PATCH, DELETE"},"headers_json":{"type":"string","description":"Optional JSON object string of request headers"},"body":{"type":"string","description":"Optional request body string"}},"required":["url"]}"""
                )
            )

            // Notes CRUD
            add(
                AIToolSchema(
                    name = TOOL_NOTES_CREATE,
                    description = "Create and save a new note in RebyB Vokey's local Notes store.",
                    parametersJsonString = """{"type":"object","properties":{"title":{"type":"string","description":"Short title of the note"},"content":{"type":"string","description":"Note body text"}},"required":["content"]}"""
                )
            )
            add(
                AIToolSchema(
                    name = TOOL_NOTES_READ,
                    description = "Read or search saved notes from RebyB Vokey's local Notes store.",
                    parametersJsonString = """{"type":"object","properties":{"query":{"type":"string","description":"Optional search text to filter notes by title or content"}}}"""
                )
            )
            add(
                AIToolSchema(
                    name = TOOL_NOTES_UPDATE,
                    description = "Update an existing note's title or content by its ID or title.",
                    parametersJsonString = """{"type":"object","properties":{"id_or_title":{"type":"string","description":"Note ID or title to match"},"new_title":{"type":"string","description":"Updated title (optional)"},"new_content":{"type":"string","description":"Updated content (optional)"}},"required":["id_or_title"]}"""
                )
            )
            add(
                AIToolSchema(
                    name = TOOL_NOTES_DELETE,
                    description = "Delete a note by its ID or title.",
                    parametersJsonString = """{"type":"object","properties":{"id_or_title":{"type":"string","description":"Note ID or title to delete"}},"required":["id_or_title"]}"""
                )
            )

            // Todo CRUD
            add(
                AIToolSchema(
                    name = TOOL_TODO_CREATE,
                    description = "Create a new Todo task in RebyB Vokey's Todo list.",
                    parametersJsonString = """{"type":"object","properties":{"title":{"type":"string","description":"Task description"},"priority":{"type":"string","description":"Optional priority: low, normal, or high"}},"required":["title"]}"""
                )
            )
            add(
                AIToolSchema(
                    name = TOOL_TODO_READ,
                    description = "List or filter Todo tasks (all, pending, or done).",
                    parametersJsonString = """{"type":"object","properties":{"filter":{"type":"string","description":"Filter: all, pending, or done"},"query":{"type":"string","description":"Optional search keyword"}}}"""
                )
            )
            add(
                AIToolSchema(
                    name = TOOL_TODO_UPDATE,
                    description = "Update a Todo task's title, completion status (is_done), or priority by ID or title.",
                    parametersJsonString = """{"type":"object","properties":{"id_or_title":{"type":"string","description":"Todo ID or title"},"new_title":{"type":"string","description":"New title (optional)"},"is_done":{"type":"boolean","description":"true to mark completed, false for pending"},"priority":{"type":"string","description":"low, normal, or high"}},"required":["id_or_title"]}"""
                )
            )
            add(
                AIToolSchema(
                    name = TOOL_TODO_DELETE,
                    description = "Delete a Todo task by its ID or title.",
                    parametersJsonString = """{"type":"object","properties":{"id_or_title":{"type":"string","description":"Todo ID or title to delete"}},"required":["id_or_title"]}"""
                )
            )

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

            if (personaManager != null) {
                add(
                    AIToolSchema(
                        name = TOOL_SWITCH_PERSONA,
                        description = "Switch AI voice & personality persona live (e.g. 'sweet', 'productivity', 'mentor', 'jarvis', or any custom persona name), or pass 'list' to see available personas.",
                        parametersJsonString = """{"type":"object","properties":{"persona":{"type":"string","description":"Target persona name, id, or style such as sweet, productivity, mentor, jarvis, or 'list'"}},"required":["persona"]}"""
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
            TOOL_FLASHLIGHT_ON -> WebAndUtilityExecutor.setFlashlight(appContext, enabled = true)
            TOOL_FLASHLIGHT_OFF -> WebAndUtilityExecutor.setFlashlight(appContext, enabled = false)
            TOOL_WAIT_SECONDS -> WebAndUtilityExecutor.waitSeconds(args.optInt("seconds", 1))
            TOOL_RECORD_AUDIO -> Phase2PhoneAndSystemTools.recordAudio(
                context = appContext,
                durationSecondsRaw = args.optInt("duration_seconds", 10),
                labelRaw = args.optString("label", "vokey_rec")
            )
            TOOL_GET_WIFI_INFO -> Phase2PhoneAndSystemTools.getWifiInfo(appContext)
            TOOL_GET_LOCATION -> Phase2PhoneAndSystemTools.getLocationJson(appContext)
            TOOL_READ_SMS -> Phase2PhoneAndSystemTools.readSms(
                context = appContext,
                query = args.optString("query", ""),
                limitRaw = args.optInt("limit", 5),
                boxRaw = args.optString("box", "inbox")
            )
            TOOL_SEND_SMS -> Phase2PhoneAndSystemTools.sendSms(
                context = appContext,
                phoneNumberRaw = args.optString("phone_number", ""),
                messageRaw = args.optString("message", "")
            )
            TOOL_GET_CALL_LOG -> Phase2PhoneAndSystemTools.getCallLog(
                context = appContext,
                limitRaw = args.optInt("limit", 5),
                typeFilterRaw = args.optString("type_filter", "all")
            )
            TOOL_RUN_SHELL -> Phase2PhoneAndSystemTools.runShell(
                commandRaw = args.optString("command", ""),
                timeoutSecondsRaw = args.optInt("timeout_seconds", 10),
                isEnabled = settingsProvider().enableShellTool
            )
            TOOL_GET_LATEST_EMAIL -> EmailReaderExecutor.getLatestEmail(
                context = appContext,
                settings = settingsProvider(),
                sourceRaw = args.optString("source", "auto")
            )
            TOOL_TAKE_PHOTO -> CameraCaptureTools.capturePhoto(appContext, isSelfie = false)
            TOOL_TAKE_SELFIE -> CameraCaptureTools.capturePhoto(appContext, isSelfie = true)
            TOOL_CALCULATE -> executeCalculate(args.optString("expression", ""))
            TOOL_GET_WEATHER -> executeWeather(args.optString("location", ""))
            TOOL_WEB_SEARCH -> WebAndUtilityExecutor.webSearch(
                query = args.optString("query", ""),
                maxResults = args.optInt("max_results", 5)
            )
            TOOL_SCRAPE_URL -> WebAndUtilityExecutor.scrapeUrl(
                rawUrl = args.optString("url", ""),
                maxChars = args.optInt("max_chars", 5000)
            )
            TOOL_HTTP_REQUEST -> WebAndUtilityExecutor.executeHttpRequest(
                rawUrl = args.optString("url", ""),
                methodRaw = args.optString("method", "GET"),
                headersJson = args.optString("headers_json", ""),
                body = args.optString("body", "")
            )
            TOOL_NOTES_CREATE -> executeNotesCreate(
                title = args.optString("title", ""),
                content = args.optString("content", "")
            )
            TOOL_NOTES_READ -> executeNotesRead(args.optString("query", ""))
            TOOL_NOTES_UPDATE -> executeNotesUpdate(args)
            TOOL_NOTES_DELETE -> executeNotesDelete(args.optString("id_or_title", ""))
            TOOL_TODO_CREATE -> executeTodoCreate(
                title = args.optString("title", ""),
                priority = args.optString("priority", "normal")
            )
            TOOL_TODO_READ -> executeTodoRead(
                filter = args.optString("filter", "all"),
                query = args.optString("query", "")
            )
            TOOL_TODO_UPDATE -> executeTodoUpdate(args)
            TOOL_TODO_DELETE -> executeTodoDelete(args.optString("id_or_title", ""))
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
            TOOL_SWITCH_PERSONA -> executeSwitchPersona(args.optString("persona", ""))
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

    private fun executeSwitchPersona(rawPersonaQuery: String): String {
        val manager = personaManager ?: return JSONObject()
            .put("ok", false)
            .put("error", "Persona manager unavailable.")
            .toString()

        val query = rawPersonaQuery.trim()
        val all = manager.personas.value
        if (query.isEmpty() || query.equals("list", ignoreCase = true)) {
            val active = manager.activePersona()
            val arr = JSONArray().apply {
                all.forEach { p ->
                    put(
                        JSONObject()
                            .put("id", p.id)
                            .put("name", p.name)
                            .put("tagline", p.tagline)
                            .put("active", p.id == active.id)
                    )
                }
            }
            return JSONObject()
                .put("ok", true)
                .put("active_persona_id", active.id)
                .put("active_persona_name", active.name)
                .put("personas", arr)
                .toString()
        }

        val switched = manager.selectPersona(query)
        if (switched == null) {
            val names = all.joinToString(", ") { it.name }
            return JSONObject()
                .put("ok", false)
                .put("error", "Persona '$query' nahi mila. Available personas: $names")
                .toString()
        }
        onPersonaSwitched?.invoke(switched)
        return JSONObject()
            .put("ok", true)
            .put("active_persona_id", switched.id)
            .put("active_persona_name", switched.name)
            .put("tagline", switched.tagline)
            .put("wake_greeting", switched.wakeGreeting)
            .put("speech_pitch", switched.speechPitch.toDouble())
            .put("speech_rate", switched.speechRate.toDouble())
            .toString()
    }

    private fun executeWeather(rawLocation: String): String {
        val clean = rawLocation.trim()
        val wantsCurrent = clean.isEmpty() ||
            clean.equals("current", ignoreCase = true) ||
            clean.equals("here", ignoreCase = true) ||
            clean.equals("my location", ignoreCase = true) ||
            clean.equals("current location", ignoreCase = true)
        if (wantsCurrent) {
            val (loc, _) = Phase2PhoneAndSystemTools.resolveCurrentLocation(appContext)
            if (loc != null) {
                return WebAndUtilityExecutor.fetchWeatherByCoordinates(
                    lat = loc.latitude,
                    lon = loc.longitude,
                    locationLabel = "Current Location"
                )
            }
        }
        return WebAndUtilityExecutor.fetchWeather(clean)
    }

    private fun executeCalculate(expression: String): String {
        val evaluated = MathEvaluator.evaluate(expression)
        return evaluated.fold(
            onSuccess = { value ->
                JSONObject()
                    .put("ok", true)
                    .put("expression", expression.trim())
                    .put("result", MathEvaluator.formatResult(value))
                    .toString()
            },
            onFailure = { err ->
                JSONObject()
                    .put("ok", false)
                    .put("expression", expression.trim())
                    .put("error", err.message ?: "Invalid math expression")
                    .toString()
            }
        )
    }

    private fun executeNotesCreate(title: String, content: String): String {
        val created = notesAndTodoManager.createNote(title, content)
            ?: return JSONObject().put("ok", false).put("error", "Note title ya content empty hai.").toString()
        return JSONObject()
            .put("ok", true)
            .put("note", noteToJson(created))
            .toString()
    }

    private fun executeNotesRead(query: String): String {
        val list = notesAndTodoManager.readNotes(query)
        val arr = JSONArray()
        list.forEach { arr.put(noteToJson(it)) }
        return JSONObject()
            .put("ok", true)
            .put("count", list.size)
            .put("notes", arr)
            .toString()
    }

    private fun executeNotesUpdate(args: JSONObject): String {
        val target = args.optString("id_or_title", "")
        val newTitle = if (args.has("new_title")) args.optString("new_title", "") else null
        val newContent = if (args.has("new_content")) args.optString("new_content", "") else null
        val updated = notesAndTodoManager.updateNote(target, newTitle, newContent)
            ?: return JSONObject().put("ok", false).put("error", "'$target' note nahi mili.").toString()
        return JSONObject()
            .put("ok", true)
            .put("note", noteToJson(updated))
            .toString()
    }

    private fun executeNotesDelete(idOrTitle: String): String {
        val removed = notesAndTodoManager.deleteNote(idOrTitle)
            ?: return JSONObject().put("ok", false).put("error", "'$idOrTitle' note nahi mili.").toString()
        return JSONObject()
            .put("ok", true)
            .put("deleted_note", noteToJson(removed))
            .toString()
    }

    private fun executeTodoCreate(title: String, priority: String): String {
        val created = notesAndTodoManager.createTodo(title, TodoPriority.fromRaw(priority))
            ?: return JSONObject().put("ok", false).put("error", "Todo title empty hai.").toString()
        return JSONObject()
            .put("ok", true)
            .put("todo", todoToJson(created))
            .toString()
    }

    private fun executeTodoRead(filter: String, query: String): String {
        val list = notesAndTodoManager.readTodos(filter, query)
        val arr = JSONArray()
        list.forEach { arr.put(todoToJson(it)) }
        return JSONObject()
            .put("ok", true)
            .put("count", list.size)
            .put("todos", arr)
            .toString()
    }

    private fun executeTodoUpdate(args: JSONObject): String {
        val target = args.optString("id_or_title", "")
        val newTitle = if (args.has("new_title")) args.optString("new_title", "") else null
        val isDone = if (args.has("is_done")) parseBooleanValue(args.opt("is_done")) else null
        val priority = if (args.has("priority")) TodoPriority.fromRaw(args.optString("priority", "normal")) else null
        val updated = notesAndTodoManager.updateTodo(target, newTitle, isDone, priority)
            ?: return JSONObject().put("ok", false).put("error", "'$target' todo item nahi mila.").toString()
        return JSONObject()
            .put("ok", true)
            .put("todo", todoToJson(updated))
            .toString()
    }

    private fun executeTodoDelete(idOrTitle: String): String {
        val removed = notesAndTodoManager.deleteTodo(idOrTitle)
            ?: return JSONObject().put("ok", false).put("error", "'$idOrTitle' todo item nahi mila.").toString()
        return JSONObject()
            .put("ok", true)
            .put("deleted_todo", todoToJson(removed))
            .toString()
    }

    private fun noteToJson(note: NoteItem): JSONObject = JSONObject().apply {
        put("id", note.id)
        put("title", note.title)
        put("content", note.content)
        put("updated_at_ms", note.updatedAtMs)
    }

    private fun todoToJson(todo: TodoItem): JSONObject = JSONObject().apply {
        put("id", todo.id)
        put("title", todo.title)
        put("is_done", todo.isDone)
        put("priority", todo.priority.label)
        put("updated_at_ms", todo.updatedAtMs)
    }

    /**
     * Returns a live inventory of all built-in tools for display inside the Built-in Tools screen.
     */
    fun inspectBuiltInTools(settings: AssistantSettings): List<BuiltInToolInfo> {
        val aiToolsOn = settings.enableAiTools
        val deviceOn = aiToolsOn && settings.enableDeviceTools
        val memoryOn = aiToolsOn && settings.enableMemoryTools
        val autoOn = aiToolsOn && settings.enableAutomationTool
        val callingOn = aiToolsOn && settings.enableCallingTools
        val smsCallLogOn = aiToolsOn && settings.enableSmsAndCallLogTools
        val locWifiOn = aiToolsOn && settings.enableLocationAndWifiTools
        val shellOn = aiToolsOn && settings.enableShellTool
        val emailOn = aiToolsOn && settings.enableEmailTool
        val cameraOn = aiToolsOn && settings.enableCameraTools

        val hasBt = bluetoothAudioManager.hasBluetoothConnectPermission()
        val hasContacts = contactsHelper.hasReadContactsPermission()
        val hasCallPhone = contactsHelper.hasCallPhonePermission()
        val hasAnswerCalls = contactsHelper.hasAnswerPhoneCallsPermission()
        val hasLocation = Phase2PhoneAndSystemTools.hasLocationPermission(appContext)
        val hasFineLoc = Phase2PhoneAndSystemTools.hasFineLocationPermission(appContext)
        val hasReadSms = Phase2PhoneAndSystemTools.hasReadSmsPermission(appContext)
        val hasSendSms = Phase2PhoneAndSystemTools.hasSendSmsPermission(appContext)
        val hasCallLog = Phase2PhoneAndSystemTools.hasReadCallLogPermission(appContext)
        val hasRecordAudio = Phase2PhoneAndSystemTools.hasRecordAudioPermission(appContext)
        val hasCamera = CameraCaptureTools.hasCameraPermission(appContext)
        val imapReady = settings.imapEmail.isNotBlank() && settings.imapAppPassword.isNotBlank()
        val notifEmailReady = EmailNotificationStore.isNotificationAccessEnabled(appContext)
        val emailReady = imapReady || notifEmailReady

        return listOf(
            BuiltInToolInfo(
                name = TOOL_GET_DATETIME,
                category = "Device & Utility",
                description = "Current local date, day of week, and time batata hai.",
                paramsSummary = "no params",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = deviceOn,
                isReady = deviceOn
            ),
            BuiltInToolInfo(
                name = TOOL_GET_DEVICE_STATUS,
                category = "Device & Utility",
                description = "Phone battery %, charging state, aur Bluetooth connection state check karta hai.",
                paramsSummary = "no params",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = deviceOn,
                isReady = deviceOn
            ),
            BuiltInToolInfo(
                name = TOOL_FLASHLIGHT_ON,
                category = "Device & Utility",
                description = "Rear camera torch flashlight ON karta hai (bina MacroDroid).",
                paramsSummary = "no params",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = deviceOn,
                isReady = deviceOn
            ),
            BuiltInToolInfo(
                name = TOOL_FLASHLIGHT_OFF,
                category = "Device & Utility",
                description = "Rear camera torch flashlight OFF karta hai.",
                paramsSummary = "no params",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = deviceOn,
                isReady = deviceOn
            ),
            BuiltInToolInfo(
                name = TOOL_WAIT_SECONDS,
                category = "Device & Utility",
                description = "1 se 120 seconds tak pause/wait karta hai agle step se pehle.",
                paramsSummary = "seconds (required)",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = deviceOn,
                isReady = deviceOn
            ),
            BuiltInToolInfo(
                name = TOOL_SET_BLUETOOTH,
                category = "Device & Utility",
                description = "Bluetooth ON/OFF karta hai (Android 13+ par MacroDroid intent ya popup fallback).",
                paramsSummary = "enabled (boolean, required)",
                worksScreenOff = true,
                screenOffNote = "Screen-OFF (Android <13 ya MacroDroid); Android 13+ popup",
                isEnabled = deviceOn,
                isReady = deviceOn && hasBt,
                missingRequirement = if (!hasBt) "BLUETOOTH_CONNECT permission chahiye" else null
            ),
            BuiltInToolInfo(
                name = TOOL_OPEN_APP,
                category = "Device & Utility",
                description = "Phone par installed app ko naam se open karta hai.",
                paramsSummary = "app_name (required)",
                worksScreenOff = false,
                screenOffNote = "Screen unlocked hone par launch hota hai",
                isEnabled = deviceOn,
                isReady = deviceOn
            ),
            BuiltInToolInfo(
                name = TOOL_CALCULATE,
                category = "Math, Web & HTTP",
                description = "Math expressions evaluate karta hai (+, -, *, /, %, ^, sqrt, sin/cos/tan, log).",
                paramsSummary = "expression (required)",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF (Offline)",
                isEnabled = aiToolsOn,
                isReady = aiToolsOn
            ),
            BuiltInToolInfo(
                name = TOOL_GET_WEATHER,
                category = "Math, Web & HTTP",
                description = "Free Open-Meteo API se kisi bhi city ka live weather batata hai.",
                paramsSummary = "location (required)",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = aiToolsOn,
                isReady = aiToolsOn
            ),
            BuiltInToolInfo(
                name = TOOL_WEB_SEARCH,
                category = "Math, Web & HTTP",
                description = "Built-in DuckDuckGo web search (title, url, snippet).",
                paramsSummary = "query (required), max_results",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = aiToolsOn,
                isReady = aiToolsOn
            ),
            BuiltInToolInfo(
                name = TOOL_SCRAPE_URL,
                category = "Math, Web & HTTP",
                description = "Kisi webpage URL ka clean plain text extract karta hai.",
                paramsSummary = "url (required), max_chars",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = aiToolsOn,
                isReady = aiToolsOn
            ),
            BuiltInToolInfo(
                name = TOOL_HTTP_REQUEST,
                category = "Math, Web & HTTP",
                description = "GET/POST/PUT/PATCH/DELETE HTTP API request bhejta hai.",
                paramsSummary = "url (required), method, headers_json, body",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = aiToolsOn,
                isReady = aiToolsOn
            ),
            BuiltInToolInfo(
                name = TOOL_NOTES_CREATE,
                category = "Notes & Todo CRUD",
                description = "Naya note create aur save karta hai (UI mein bhi dikhta hai).",
                paramsSummary = "title, content (required)",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF (Offline)",
                isEnabled = aiToolsOn,
                isReady = aiToolsOn
            ),
            BuiltInToolInfo(
                name = TOOL_NOTES_READ,
                category = "Notes & Todo CRUD",
                description = "Saved notes padhta ya search karta hai.",
                paramsSummary = "query (optional)",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF (Offline)",
                isEnabled = aiToolsOn,
                isReady = aiToolsOn
            ),
            BuiltInToolInfo(
                name = TOOL_NOTES_UPDATE,
                category = "Notes & Todo CRUD",
                description = "Existing note ka title ya content update karta hai.",
                paramsSummary = "id_or_title (required), new_title, new_content",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF (Offline)",
                isEnabled = aiToolsOn,
                isReady = aiToolsOn
            ),
            BuiltInToolInfo(
                name = TOOL_NOTES_DELETE,
                category = "Notes & Todo CRUD",
                description = "ID ya title se note delete karta hai.",
                paramsSummary = "id_or_title (required)",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF (Offline)",
                isEnabled = aiToolsOn,
                isReady = aiToolsOn
            ),
            BuiltInToolInfo(
                name = TOOL_TODO_CREATE,
                category = "Notes & Todo CRUD",
                description = "Naya Todo task add karta hai (priority ke saath).",
                paramsSummary = "title (required), priority",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF (Offline)",
                isEnabled = aiToolsOn,
                isReady = aiToolsOn
            ),
            BuiltInToolInfo(
                name = TOOL_TODO_READ,
                category = "Notes & Todo CRUD",
                description = "Todo tasks list/filter karta hai (all/pending/done).",
                paramsSummary = "filter, query",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF (Offline)",
                isEnabled = aiToolsOn,
                isReady = aiToolsOn
            ),
            BuiltInToolInfo(
                name = TOOL_TODO_UPDATE,
                category = "Notes & Todo CRUD",
                description = "Todo task ka title, priority, ya done status update karta hai.",
                paramsSummary = "id_or_title (required), new_title, is_done, priority",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF (Offline)",
                isEnabled = aiToolsOn,
                isReady = aiToolsOn
            ),
            BuiltInToolInfo(
                name = TOOL_TODO_DELETE,
                category = "Notes & Todo CRUD",
                description = "Todo task delete karta hai.",
                paramsSummary = "id_or_title (required)",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF (Offline)",
                isEnabled = aiToolsOn,
                isReady = aiToolsOn
            ),
            BuiltInToolInfo(
                name = TOOL_REMEMBER_FACT,
                category = "Memory & Calling",
                description = "Long-term memory mein fact save karta hai.",
                paramsSummary = "fact (required)",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = memoryOn,
                isReady = memoryOn
            ),
            BuiltInToolInfo(
                name = TOOL_FORGET_FACT,
                category = "Memory & Calling",
                description = "Saved memory keyword match karke remove karta hai.",
                paramsSummary = "query (required)",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = memoryOn,
                isReady = memoryOn
            ),
            BuiltInToolInfo(
                name = TOOL_SEARCH_CONTACT,
                category = "Memory & Calling",
                description = "Naam se filtered contacts search karta hai (max 5 matches).",
                paramsSummary = "name_query (required)",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = callingOn,
                isReady = callingOn && hasContacts,
                missingRequirement = if (!hasContacts) "READ_CONTACTS permission chahiye" else null
            ),
            BuiltInToolInfo(
                name = TOOL_CALL_PHONE_NUMBER,
                category = "Memory & Calling",
                description = "Phone number par direct voice call lagata hai.",
                paramsSummary = "phone_number (required), contact_name",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF (CALL_PHONE permission par)",
                isEnabled = callingOn,
                isReady = callingOn && hasCallPhone,
                missingRequirement = if (!hasCallPhone) "CALL_PHONE permission chahiye" else null
            ),
            BuiltInToolInfo(
                name = TOOL_REJECT_CALL,
                category = "Memory & Calling",
                description = "Ringing ya ongoing call ko TelecomManager.endCall() se reject/end karta hai.",
                paramsSummary = "no params",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = callingOn,
                isReady = callingOn && hasAnswerCalls,
                missingRequirement = if (!hasAnswerCalls) "ANSWER_PHONE_CALLS permission chahiye" else null
            ),
            BuiltInToolInfo(
                name = TOOL_RECORD_AUDIO,
                category = "Device & Utility",
                description = "Mic se 1..60s audio clip record karke Music/RebyB-Vokey mein save karta hai.",
                paramsSummary = "duration_seconds (required), label",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = deviceOn,
                isReady = deviceOn && hasRecordAudio,
                missingRequirement = if (!hasRecordAudio) "RECORD_AUDIO permission chahiye" else null
            ),
            BuiltInToolInfo(
                name = TOOL_GET_WIFI_INFO,
                category = "Location & Network",
                description = "Wi-Fi status, SSID, RSSI, link speed, aur IPv4 address batata hai.",
                paramsSummary = "no params",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = locWifiOn,
                isReady = locWifiOn,
                missingRequirement = if (!hasFineLoc) "SSID ke liye Fine Location permission optional hai" else null
            ),
            BuiltInToolInfo(
                name = TOOL_GET_LOCATION,
                category = "Location & Network",
                description = "Current GPS/Network latitude, longitude, accuracy, aur address nikalta hai.",
                paramsSummary = "no params",
                worksScreenOff = true,
                screenOffNote = "Screen-OFF (FGS Location + permission par)",
                isEnabled = locWifiOn,
                isReady = locWifiOn && hasLocation,
                missingRequirement = if (!hasLocation) "Location permission (Settings se grant karein)" else null
            ),
            BuiltInToolInfo(
                name = TOOL_READ_SMS,
                category = "SMS & Call Log",
                description = "Recent SMS messages padhta hai (inbox/sent, optional filter).",
                paramsSummary = "query, limit, box",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = smsCallLogOn,
                isReady = smsCallLogOn && hasReadSms,
                missingRequirement = if (!hasReadSms) "READ_SMS permission chahiye (Restricted settings check karein)" else null
            ),
            BuiltInToolInfo(
                name = TOOL_SEND_SMS,
                category = "SMS & Call Log",
                description = "Phone number par direct SMS bhejta hai (bina MacroDroid).",
                paramsSummary = "phone_number (required), message (required)",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = smsCallLogOn,
                isReady = smsCallLogOn && hasSendSms,
                missingRequirement = if (!hasSendSms) "SEND_SMS permission chahiye (Restricted settings check karein)" else null
            ),
            BuiltInToolInfo(
                name = TOOL_GET_CALL_LOG,
                category = "SMS & Call Log",
                description = "Recent incoming/outgoing/missed call history padhta hai.",
                paramsSummary = "limit, type_filter",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = smsCallLogOn,
                isReady = smsCallLogOn && hasCallLog,
                missingRequirement = if (!hasCallLog) "READ_CALL_LOG permission chahiye (Restricted settings check karein)" else null
            ),
            BuiltInToolInfo(
                name = TOOL_RUN_SHELL,
                category = "System",
                description = "App sandbox mein sh -c shell command chalata hai (Settings toggle se guarded).",
                paramsSummary = "command (required), timeout_seconds",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF (Sandbox UID)",
                isEnabled = shellOn,
                isReady = shellOn,
                missingRequirement = if (!shellOn) "Settings mein 'Enable Shell Command Tool' ON karein" else null
            ),
            BuiltInToolInfo(
                name = TOOL_GET_LATEST_EMAIL,
                category = "Email & Camera",
                description = "Latest 1 email padhta hai (IMAP App Password + Email Notification Listener dono support).",
                paramsSummary = "source (auto/imap/notification)",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = emailOn,
                isReady = emailOn && emailReady,
                missingRequirement = if (!emailReady) "Settings -> Email Reader mein IMAP ya Notification Access enable karein" else null
            ),
            BuiltInToolInfo(
                name = TOOL_TAKE_PHOTO,
                category = "Email & Camera",
                description = "Rear camera se photo capture karke Pictures/RebyB-Vokey mein save karta hai.",
                paramsSummary = "no params",
                worksScreenOff = false,
                screenOffNote = "Unlocked / Active FGS (Android 15 screen-lock par camera block ho sakta hai)",
                isEnabled = cameraOn,
                isReady = cameraOn && hasCamera,
                missingRequirement = if (!hasCamera) "CAMERA permission chahiye" else null
            ),
            BuiltInToolInfo(
                name = TOOL_TAKE_SELFIE,
                category = "Email & Camera",
                description = "Front camera se selfie capture karke Pictures/RebyB-Vokey mein save karta hai.",
                paramsSummary = "no params",
                worksScreenOff = false,
                screenOffNote = "Unlocked / Active FGS (Android 15 screen-lock par camera block ho sakta hai)",
                isEnabled = cameraOn,
                isReady = cameraOn && hasCamera,
                missingRequirement = if (!hasCamera) "CAMERA permission chahiye" else null
            ),
            BuiltInToolInfo(
                name = TOOL_TRIGGER_AUTOMATION,
                category = "Automation",
                description = "Optional MacroDroid/Tasker ACTION_AI_TOOL broadcast bhejta hai.",
                paramsSummary = "action_name (required), parameter",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF",
                isEnabled = autoOn,
                isReady = autoOn
            ),
            BuiltInToolInfo(
                name = TOOL_SWITCH_PERSONA,
                category = "Memory & Personas",
                description = "Voice se live AI persona (Sweet, Focus, Mentor, JARVIS, ya custom) switch karta hai.",
                paramsSummary = "persona (required: name/style/list)",
                worksScreenOff = true,
                screenOffNote = "100% Screen-OFF (Offline)",
                isEnabled = aiToolsOn && personaManager != null,
                isReady = aiToolsOn && personaManager != null
            )
        )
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
        const val TOOL_FLASHLIGHT_ON = "flashlight_on"
        const val TOOL_FLASHLIGHT_OFF = "flashlight_off"
        const val TOOL_WAIT_SECONDS = "wait_seconds"
        const val TOOL_RECORD_AUDIO = "record_audio"
        const val TOOL_GET_WIFI_INFO = "get_wifi_info"
        const val TOOL_GET_LOCATION = "get_location"
        const val TOOL_READ_SMS = "read_sms"
        const val TOOL_SEND_SMS = "send_sms"
        const val TOOL_GET_CALL_LOG = "get_call_log"
        const val TOOL_RUN_SHELL = "run_shell"
        const val TOOL_GET_LATEST_EMAIL = "get_latest_email"
        const val TOOL_TAKE_PHOTO = "take_photo"
        const val TOOL_TAKE_SELFIE = "take_selfie"
        const val TOOL_CALCULATE = "calculate"
        const val TOOL_GET_WEATHER = "get_weather"
        const val TOOL_WEB_SEARCH = "web_search"
        const val TOOL_SCRAPE_URL = "scrape_url"
        const val TOOL_HTTP_REQUEST = "http_request"
        const val TOOL_NOTES_CREATE = "notes_create"
        const val TOOL_NOTES_READ = "notes_read"
        const val TOOL_NOTES_UPDATE = "notes_update"
        const val TOOL_NOTES_DELETE = "notes_delete"
        const val TOOL_TODO_CREATE = "todo_create"
        const val TOOL_TODO_READ = "todo_read"
        const val TOOL_TODO_UPDATE = "todo_update"
        const val TOOL_TODO_DELETE = "todo_delete"
        const val TOOL_REMEMBER_FACT = "remember_fact"
        const val TOOL_FORGET_FACT = "forget_fact"
        const val TOOL_TRIGGER_AUTOMATION = "trigger_automation"
        const val TOOL_SEARCH_CONTACT = "search_contact"
        const val TOOL_CALL_PHONE_NUMBER = "call_phone_number"
        const val TOOL_REJECT_CALL = "reject_call"
        const val TOOL_SWITCH_PERSONA = "switch_persona"
        const val TOOL_EXECUTE_GROUP_TOOL = "execute_group_tool"
    }
}
