package com.rebyb.vokey

import android.Manifest
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.rebyb.vokey.ai.AIClient
import com.rebyb.vokey.ai.AIResult
import com.rebyb.vokey.ai.CameraCaptureTools
import com.rebyb.vokey.ai.EmailNotificationStore
import com.rebyb.vokey.ai.EmailReaderExecutor
import com.rebyb.vokey.ai.Phase2PhoneAndSystemTools
import com.rebyb.vokey.ai.RemoteModelCatalogClient
import com.rebyb.vokey.ai.RemoteModelOption
import com.rebyb.vokey.audio.BondedBluetoothDevice
import com.rebyb.vokey.audio.BluetoothAutoStartCoordinator
import com.rebyb.vokey.service.VoiceAssistantService
import com.rebyb.vokey.service.VoiceServiceState
import com.rebyb.vokey.ui.AssistantScreen
import com.rebyb.vokey.ui.BuiltInToolsScreen
import com.rebyb.vokey.ui.NotesTodosScreen
import com.rebyb.vokey.ui.SettingsScreen
import com.rebyb.vokey.ui.ToolGroupsScreen
import com.rebyb.vokey.ui.theme.RebyBVokeyTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AppDestination {
    ASSISTANT,
    SETTINGS,
    TOOL_GROUPS,
    BUILTIN_TOOLS,
    NOTES_TODOS
}

/**
 * Main entry point hosting RebyB Vokey's Assistant and Settings screens,
 * runtime permissions (Mic, Notifications, Bluetooth Connect), and Service binding.
 */
class MainActivity : ComponentActivity() {

    private val app: RebyBVokeyApp
        get() = application as RebyBVokeyApp

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var aiClient: AIClient
    private val hasMicPermissionFlow = MutableStateFlow(false)
    private val hasNotificationPermissionFlow = MutableStateFlow(false)
    private val hasBtPermissionFlow = MutableStateFlow(false)
    private val hasCallingPermissionsFlow = MutableStateFlow(false)
    private val hasCallScreeningRoleFlow = MutableStateFlow(false)
    private val hasCallControlPermissionsFlow = MutableStateFlow(false)
    private val hasOverlayPermissionFlow = MutableStateFlow(false)
    private val hasLocationPermissionFlow = MutableStateFlow(false)
    private val hasSmsCallLogPermissionsFlow = MutableStateFlow(false)
    private val hasCameraPermissionFlow = MutableStateFlow(false)
    private val hasNotificationAccessFlow = MutableStateFlow(false)
    private val bondedBluetoothDevicesFlow = MutableStateFlow<List<BondedBluetoothDevice>>(emptyList())
    private val serviceStateFlow = MutableStateFlow(VoiceServiceState())

    private var boundService: VoiceAssistantService? = null
    private var serviceStateJob: Job? = null
    private var isBound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val localBinder = binder as? VoiceAssistantService.LocalBinder ?: return
            val service = localBinder.getService()
            boundService = service
            serviceStateJob?.cancel()
            serviceStateJob = uiScope.launch {
                service.state.collect { state ->
                    serviceStateFlow.value = state
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceStateJob?.cancel()
            serviceStateJob = null
            boundService = null
            serviceStateFlow.value = VoiceServiceState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        hasMicPermissionFlow.value = checkMicPermission()
        hasNotificationPermissionFlow.value = hasNotificationPermission()
        hasBtPermissionFlow.value = app.bluetoothAudioManager.hasBluetoothConnectPermission()
        hasCallingPermissionsFlow.value = checkCallingPermissions()
        hasCallScreeningRoleFlow.value = checkCallScreeningRole()
        hasCallControlPermissionsFlow.value = checkCallControlPermissions()
        hasOverlayPermissionFlow.value = Settings.canDrawOverlays(this)
        hasLocationPermissionFlow.value = checkLocationPermissions()
        hasSmsCallLogPermissionsFlow.value = checkSmsCallLogPermissions()
        hasCameraPermissionFlow.value = CameraCaptureTools.hasCameraPermission(this)
        hasNotificationAccessFlow.value = EmailNotificationStore.isNotificationAccessEnabled(this)
        bondedBluetoothDevicesFlow.value = app.bluetoothAudioManager.getBondedBluetoothDevices()
        aiClient = AIClient(
            memoryManager = app.memoryManager,
            toolExecutor = app.aiToolExecutor,
            personaManager = app.personaManager
        )
        handleAutoStartIntent(intent)

        setContent {
            RebyBVokeyTheme {
                val settings by app.settingsManager.settings.collectAsState()
                val messages by app.conversationManager.messages.collectAsState()
                val memories by app.memoryManager.memories.collectAsState()
                val personas by app.personaManager.personas.collectAsState()
                val activePersonaId by app.personaManager.activePersonaId.collectAsState()
                val activePersona = remember(personas, activePersonaId) {
                    personas.firstOrNull { it.id == activePersonaId } ?: personas.first()
                }
                val sherpaDownloadState by app.sherpaTtsModelManager.downloadState.collectAsState()
                val installedSherpaModels by app.sherpaTtsModelManager.installedModelIds.collectAsState()
                val wakeEnrollmentProfile by app.voiceEnrollmentManager.profile.collectAsState()
                val sherpaWakeDownloadState by app.sherpaWakeModelManager.downloadState.collectAsState()
                val isNeuralKwsReady by app.sherpaWakeModelManager.isKwsReady.collectAsState()
                val isNeuralSpeakerReady by app.sherpaWakeModelManager.isSpeakerModelReady.collectAsState()
                val toolGroups by app.toolGroupManager.groups.collectAsState()
                val notesList by app.notesAndTodoManager.notes.collectAsState()
                val todosList by app.notesAndTodoManager.todos.collectAsState()
                val wakeWordModelState by app.wakeWordModelManager.state.collectAsState()
                val bluetoothStatus by app.bluetoothAudioManager.status.collectAsState()
                val serviceState by serviceStateFlow.collectAsState()
                val hasMicPermission by hasMicPermissionFlow.collectAsState()
                val hasNotificationPermission by hasNotificationPermissionFlow.collectAsState()
                val hasBtPermission by hasBtPermissionFlow.collectAsState()
                val hasCallingPermissions by hasCallingPermissionsFlow.collectAsState()
                val hasCallScreeningRole by hasCallScreeningRoleFlow.collectAsState()
                val hasCallControlPermissions by hasCallControlPermissionsFlow.collectAsState()
                val hasOverlayPermission by hasOverlayPermissionFlow.collectAsState()
                val hasLocationPermission by hasLocationPermissionFlow.collectAsState()
                val hasSmsCallLogPermissions by hasSmsCallLogPermissionsFlow.collectAsState()
                val hasCameraPermission by hasCameraPermissionFlow.collectAsState()
                val hasNotificationAccess by hasNotificationAccessFlow.collectAsState()
                val bondedBluetoothDevices by bondedBluetoothDevicesFlow.collectAsState()

                var destination by remember { mutableStateOf(AppDestination.ASSISTANT) }
                var askedOptionalPermissions by remember { mutableStateOf(false) }
                var isTestingAi by remember { mutableStateOf(false) }
                var aiTestResult by remember { mutableStateOf<String?>(null) }
                var isTestingEmail by remember { mutableStateOf(false) }
                var emailTestResult by remember { mutableStateOf<String?>(null) }
                var isFetchingModels by remember { mutableStateOf(false) }
                var fetchedModels by remember { mutableStateOf<List<RemoteModelOption>>(emptyList()) }
                var modelsFetchError by remember { mutableStateOf<String?>(null) }

                val aiStatus = remember(settings) {
                    app.settingsManager.getAiConnectionStatus(settings)
                }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) { results ->
                    val micGranted = results[Manifest.permission.RECORD_AUDIO] ?: checkMicPermission()
                    hasMicPermissionFlow.value = micGranted
                    hasNotificationPermissionFlow.value = hasNotificationPermission()
                    val btGranted = app.bluetoothAudioManager.hasBluetoothConnectPermission()
                    hasBtPermissionFlow.value = btGranted
                    hasCallingPermissionsFlow.value = checkCallingPermissions()
                    app.bluetoothAudioManager.refreshStatus()

                    if (micGranted && destination == AppDestination.ASSISTANT) {
                        boundService?.clearError()
                        startVoiceForegroundService()
                    }
                }

                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    hasNotificationPermissionFlow.value = granted || hasNotificationPermission()
                }

                val callingPermissionsLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    hasCallingPermissionsFlow.value = checkCallingPermissions()
                    hasCallControlPermissionsFlow.value = checkCallControlPermissions()
                    hasLocationPermissionFlow.value = checkLocationPermissions()
                    hasSmsCallLogPermissionsFlow.value = checkSmsCallLogPermissions()
                    hasCameraPermissionFlow.value = CameraCaptureTools.hasCameraPermission(this)
                }

                val callRoleLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) {
                    hasCallScreeningRoleFlow.value = checkCallScreeningRole()
                }

                val btOnlyPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    hasBtPermissionFlow.value = granted
                    app.bluetoothAudioManager.refreshStatus()
                    bondedBluetoothDevicesFlow.value = app.bluetoothAudioManager.getBondedBluetoothDevices()
                }

                val zipPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        app.wakeWordModelManager.importModelFromZipUri(uri)
                    }
                }

                var previousBeforeOverlay by remember { mutableStateOf(AppDestination.ASSISTANT) }
                BackHandler(enabled = destination != AppDestination.ASSISTANT) {
                    when (destination) {
                        AppDestination.TOOL_GROUPS -> destination = AppDestination.SETTINGS
                        AppDestination.BUILTIN_TOOLS,
                        AppDestination.NOTES_TODOS -> destination = previousBeforeOverlay
                        AppDestination.SETTINGS -> {
                            app.bluetoothAudioManager.refreshStatus()
                            destination = AppDestination.ASSISTANT
                        }
                        AppDestination.ASSISTANT -> Unit
                    }
                }

                when (destination) {
                    AppDestination.ASSISTANT -> {
                        AssistantScreen(
                            status = serviceState.status,
                            isWakeWordStandby = serviceState.isWakeWordStandby,
                            isInActiveConversation = serviceState.isInActiveConversation,
                            isForegroundServiceActive = serviceState.isServiceRunning,
                            wakeWordModelState = wakeWordModelState,
                            settings = settings,
                            personas = personas,
                            activePersona = activePersona,
                            bluetoothStatus = bluetoothStatus,
                            aiStatus = aiStatus,
                            messages = messages,
                            hasMicPermission = hasMicPermission,
                            hasNotificationPermission = hasNotificationPermission,
                            partialTranscript = serviceState.partialTranscript,
                            speechError = serviceState.errorMessage,
                            wakeDiagnostic = serviceState.wakeDiagnostic,
                            rmsLevel = serviceState.rmsLevel,
                            onSelectPersona = { personaId ->
                                app.applyPersonaSelection(personaId)
                            },
                            onStartListening = {
                                app.bluetoothAudioManager.refreshStatus()
                                val granted = checkMicPermission()
                                hasMicPermissionFlow.value = granted
                                val missingOptional = missingOptionalRuntimePermissions()
                                if (granted) {
                                    if (missingOptional.isNotEmpty() && !askedOptionalPermissions) {
                                        askedOptionalPermissions = true
                                        permissionLauncher.launch(missingOptional.toTypedArray())
                                    } else {
                                        startVoiceForegroundService()
                                    }
                                } else {
                                    permissionLauncher.launch(requiredStartPermissions())
                                }
                            },
                            onStopListening = {
                                stopVoiceForegroundService()
                            },
                            onTriggerCommandNow = {
                                if (checkMicPermission()) {
                                    ContextCompat.startForegroundService(
                                        this@MainActivity,
                                        VoiceAssistantService.triggerCommandIntent(this@MainActivity)
                                    )
                                } else {
                                    permissionLauncher.launch(requiredStartPermissions())
                                }
                            },
                            onDownloadWakeModel = {
                                app.wakeWordModelManager.downloadDefaultModel()
                            },
                            onImportWakeModelZip = {
                                zipPickerLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                            },
                            onRequestMicPermission = {
                                permissionLauncher.launch(requiredStartPermissions())
                            },
                            onRequestNotificationPermission = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onOpenAppSettings = {
                                openAppPermissionSettings()
                            },
                            onDismissError = {
                                boundService?.clearError()
                            },
                            onClearHistory = {
                                app.conversationManager.clearHistory()
                            },
                            onOpenNotesTodos = {
                                previousBeforeOverlay = AppDestination.ASSISTANT
                                destination = AppDestination.NOTES_TODOS
                            },
                            onOpenBuiltInTools = {
                                previousBeforeOverlay = AppDestination.ASSISTANT
                                destination = AppDestination.BUILTIN_TOOLS
                            },
                            onOpenSettings = {
                                boundService?.refreshTtsVoices()
                                app.wakeWordModelManager.refreshState()
                                app.bluetoothAudioManager.refreshStatus()
                                bondedBluetoothDevicesFlow.value = app.bluetoothAudioManager.getBondedBluetoothDevices()
                                destination = AppDestination.SETTINGS
                            }
                        )
                    }

                    AppDestination.SETTINGS -> {
                        SettingsScreen(
                            settings = settings,
                            memories = memories,
                            personas = personas,
                            activePersona = activePersona,
                            sherpaDownloadState = sherpaDownloadState,
                            installedSherpaModels = installedSherpaModels,
                            wakeEnrollmentProfile = wakeEnrollmentProfile,
                            sherpaWakeDownloadState = sherpaWakeDownloadState,
                            isNeuralKwsReady = isNeuralKwsReady,
                            isNeuralSpeakerReady = isNeuralSpeakerReady,
                            wakeDiagnostic = serviceState.wakeDiagnostic,
                            hasMicPermission = hasMicPermission,
                            bluetoothStatus = bluetoothStatus,
                            hasBluetoothConnectPermission = hasBtPermission,
                            hasCallingPermissions = hasCallingPermissions,
                            hasCallScreeningRole = hasCallScreeningRole,
                            hasCallControlPermissions = hasCallControlPermissions,
                            hasOverlayPermission = hasOverlayPermission,
                            hasLocationPermission = hasLocationPermission,
                            hasSmsCallLogPermissions = hasSmsCallLogPermissions,
                            hasCameraPermission = hasCameraPermission,
                            hasNotificationAccess = hasNotificationAccess,
                            bondedBluetoothDevices = bondedBluetoothDevices,
                            toolGroupCount = toolGroups.size,
                            builtInToolCount = app.aiToolExecutor.inspectBuiltInTools(settings).size,
                            notesAndTodosCount = notesList.size + todosList.size,
                            wakeWordModelState = wakeWordModelState,
                            availableVoices = serviceState.availableVoices,
                            activeVoiceLabel = serviceState.activeVoiceLabel,
                            isTtsSpeaking = serviceState.isTtsSpeaking,
                            isTestingAi = isTestingAi,
                            aiTestResult = aiTestResult,
                            isFetchingModels = isFetchingModels,
                            fetchedModels = fetchedModels,
                            modelsFetchError = modelsFetchError,
                            isTestingEmail = isTestingEmail,
                            emailTestResult = emailTestResult,
                            onUpdateSettings = { transform ->
                                app.settingsManager.updateSettings(transform)
                                boundService?.refreshTtsVoices()
                            },
                            onSelectAiProvider = { provider ->
                                app.settingsManager.selectAiProvider(provider)
                                fetchedModels = emptyList()
                                modelsFetchError = null
                            },
                            onFetchAiModels = {
                                if (!isFetchingModels) {
                                    isFetchingModels = true
                                    modelsFetchError = null
                                    val snap = app.settingsManager.settings.value
                                    uiScope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            RemoteModelCatalogClient.fetchModels(
                                                providerType = snap.aiProvider,
                                                currentEndpoint = snap.aiEndpoint,
                                                apiKey = snap.aiApiKey
                                            )
                                        }
                                        res.fold(
                                            onSuccess = { list -> fetchedModels = list },
                                            onFailure = { err ->
                                                modelsFetchError = err.message ?: "Models fetch failed"
                                            }
                                        )
                                        isFetchingModels = false
                                    }
                                }
                            },
                            onClearFetchedModels = {
                                fetchedModels = emptyList()
                                modelsFetchError = null
                            },
                            onOpenBuiltInTools = {
                                previousBeforeOverlay = AppDestination.SETTINGS
                                destination = AppDestination.BUILTIN_TOOLS
                            },
                            onOpenNotesTodos = {
                                previousBeforeOverlay = AppDestination.SETTINGS
                                destination = AppDestination.NOTES_TODOS
                            },
                            onOpenToolGroups = {
                                destination = AppDestination.TOOL_GROUPS
                            },
                            onAddMemory = { fact -> app.memoryManager.addMemory(fact) },
                            onRemoveMemory = { id -> app.memoryManager.removeMemory(id) },
                            onClearMemories = { app.memoryManager.clearAll() },
                            onTestAiConnection = {
                                if (!isTestingAi) {
                                    isTestingAi = true
                                    aiTestResult = null
                                    uiScope.launch {
                                        val res = aiClient.testConnection(app.settingsManager.settings.value)
                                        aiTestResult = when (res) {
                                            is AIResult.Success -> "Connected ✓: ${res.text}"
                                            is AIResult.ToolCalls -> "Connected ✓"
                                            is AIResult.Failure -> res.userMessage
                                        }
                                        isTestingAi = false
                                    }
                                }
                            },
                            onRequestBluetoothPermission = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    btOnlyPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                }
                            },
                            onRequestCallingPermissions = {
                                callingPermissionsLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.READ_CONTACTS,
                                        Manifest.permission.CALL_PHONE
                                    )
                                )
                            },
                            onRequestCallScreeningRole = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    val roleManager = getSystemService(Context.ROLE_SERVICE) as? RoleManager
                                    if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
                                        callRoleLauncher.launch(
                                            roleManager.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
                                        )
                                    }
                                }
                            },
                            onRequestCallControlPermissions = {
                                callingPermissionsLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.READ_CONTACTS,
                                        Manifest.permission.ANSWER_PHONE_CALLS,
                                        Manifest.permission.READ_PHONE_STATE
                                    )
                                )
                            },
                            onRequestOverlayPermission = {
                                openOverlayPermissionSettings()
                            },
                            onRequestLocationPermission = {
                                callingPermissionsLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            },
                            onRequestSmsCallLogPermissions = {
                                callingPermissionsLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.READ_SMS,
                                        Manifest.permission.SEND_SMS,
                                        Manifest.permission.READ_CALL_LOG
                                    )
                                )
                            },
                            onRequestCameraPermission = {
                                callingPermissionsLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                            },
                            onOpenNotificationAccessSettings = {
                                runCatching {
                                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                }.onFailure { openAppPermissionSettings() }
                            },
                            onTestLatestEmail = {
                                if (!isTestingEmail) {
                                    isTestingEmail = true
                                    emailTestResult = null
                                    uiScope.launch {
                                        val resJson = withContext(Dispatchers.IO) {
                                            EmailReaderExecutor.getLatestEmail(
                                                context = this@MainActivity,
                                                settings = app.settingsManager.settings.value,
                                                sourceRaw = "auto"
                                            )
                                        }
                                        emailTestResult = resJson
                                        isTestingEmail = false
                                    }
                                }
                            },
                            onRefreshBondedBluetoothDevices = {
                                bondedBluetoothDevicesFlow.value = app.bluetoothAudioManager.getBondedBluetoothDevices()
                            },
                            onDownloadWakeModel = {
                                app.wakeWordModelManager.downloadDefaultModel()
                            },
                            onImportWakeModelZip = {
                                zipPickerLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                            },
                            onDeleteWakeModel = {
                                stopVoiceForegroundService()
                                app.wakeWordModelManager.deleteModel()
                            },
                            onPauseServiceForEnrollment = {
                                stopVoiceForegroundService()
                            },
                            onMeasureEnrollmentRoomNoise = {
                                val btMic = app.bluetoothAudioManager.preferredBluetoothMicDevice(
                                    app.settingsManager.settings.value.preferBluetoothAudio
                                )
                                app.voiceEnrollmentManager.measureRoomNoiseFloor(preferredInputDevice = btMic)
                            },
                            onCaptureEnrollmentSample = { roomNoise, onLiveRms ->
                                val btMic = app.bluetoothAudioManager.preferredBluetoothMicDevice(
                                    app.settingsManager.settings.value.preferBluetoothAudio
                                )
                                app.voiceEnrollmentManager.captureWakeSample(
                                    roomNoiseFloorRms = roomNoise,
                                    preferredInputDevice = btMic,
                                    onLiveRms = onLiveRms
                                )
                            },
                            onSaveWakeEnrollment = { wakePhrase, roomNoise, samples ->
                                app.voiceEnrollmentManager.saveEnrollment(wakePhrase, roomNoise, samples)
                            },
                            onClearWakeEnrollment = {
                                app.voiceEnrollmentManager.clearEnrollment()
                            },
                            onDownloadSherpaKwsModel = {
                                app.sherpaWakeModelManager.downloadKwsModel()
                            },
                            onDeleteSherpaKwsModel = {
                                stopVoiceForegroundService()
                                app.sherpaWakeModelManager.deleteKwsModel()
                            },
                            onDownloadSherpaSpeakerModel = {
                                app.sherpaWakeModelManager.downloadSpeakerModel()
                            },
                            onDeleteSherpaSpeakerModel = {
                                stopVoiceForegroundService()
                                app.sherpaWakeModelManager.deleteSpeakerModel()
                            },
                            onRequestMicPermission = {
                                permissionLauncher.launch(requiredStartPermissions())
                            },
                            onSelectPersona = { personaId ->
                                app.applyPersonaSelection(personaId)
                            },
                            onSavePersona = { profile ->
                                val saved = app.personaManager.savePersona(profile)
                                app.applyPersonaSelection(saved.id)
                            },
                            onDeleteCustomPersona = { id ->
                                if (app.personaManager.deleteCustomPersona(id)) {
                                    app.applyPersonaSelection(app.personaManager.activePersona().id)
                                }
                            },
                            onResetBuiltInPersona = { id ->
                                app.personaManager.resetBuiltInPersona(id)?.let { reset ->
                                    if (app.personaManager.activePersonaId.value == reset.id) {
                                        app.applyPersonaSelection(reset.id)
                                    }
                                }
                            },
                            onDownloadSherpaModel = { modelId ->
                                app.sherpaTtsModelManager.downloadModel(modelId)
                            },
                            onDeleteSherpaModel = { modelId ->
                                app.sherpaTtsModelManager.deleteModel(modelId)
                            },
                            onTestTtsVoice = {
                                boundService?.refreshTtsVoices()
                                boundService?.speakVoiceSample()
                            },
                            onStopTtsVoice = {
                                boundService?.stopTts()
                            },
                            onBack = {
                                app.bluetoothAudioManager.refreshStatus()
                                hasMicPermissionFlow.value = checkMicPermission()
                                hasNotificationPermissionFlow.value = hasNotificationPermission()
                                hasBtPermissionFlow.value = app.bluetoothAudioManager.hasBluetoothConnectPermission()
                                hasCallingPermissionsFlow.value = checkCallingPermissions()
                                hasCallScreeningRoleFlow.value = checkCallScreeningRole()
                                hasCallControlPermissionsFlow.value = checkCallControlPermissions()
                                destination = AppDestination.ASSISTANT
                            }
                        )
                    }

                    AppDestination.TOOL_GROUPS -> {
                        ToolGroupsScreen(
                            groups = toolGroups,
                            onSaveGroup = { group -> app.toolGroupManager.saveGroup(group) },
                            onToggleGroupEnabled = { id, enabled ->
                                app.toolGroupManager.setGroupEnabled(id, enabled)
                            },
                            onDeleteGroup = { id -> app.toolGroupManager.deleteGroup(id) },
                            onAddSampleMessageTools = {
                                app.toolGroupManager.addSampleMessageToolsIfMissing()
                            },
                            onTestToolBroadcast = { group, tool ->
                                app.aiToolExecutor.sendTestMacroBroadcast(group, tool)
                            },
                            onBack = {
                                destination = AppDestination.SETTINGS
                            }
                        )
                    }

                    AppDestination.BUILTIN_TOOLS -> {
                        val toolsInventory = remember(
                            settings,
                            hasBtPermission,
                            hasCallingPermissions,
                            hasCallControlPermissions,
                            hasLocationPermission,
                            hasSmsCallLogPermissions,
                            hasCameraPermission,
                            hasNotificationAccess
                        ) {
                            app.aiToolExecutor.inspectBuiltInTools(settings)
                        }
                        BuiltInToolsScreen(
                            tools = toolsInventory,
                            onBack = { destination = previousBeforeOverlay }
                        )
                    }

                    AppDestination.NOTES_TODOS -> {
                        NotesTodosScreen(
                            notes = notesList,
                            todos = todosList,
                            onCreateNote = { title, content ->
                                app.notesAndTodoManager.createNote(title, content)
                            },
                            onUpdateNote = { id, title, content ->
                                app.notesAndTodoManager.updateNote(id, title, content)
                            },
                            onDeleteNote = { id ->
                                app.notesAndTodoManager.deleteNote(id)
                            },
                            onCreateTodo = { title, priority ->
                                app.notesAndTodoManager.createTodo(title, priority)
                            },
                            onUpdateTodo = { id, title, priority ->
                                app.notesAndTodoManager.updateTodo(id, newTitle = title, priority = priority)
                            },
                            onToggleTodo = { id ->
                                app.notesAndTodoManager.toggleTodo(id)
                            },
                            onDeleteTodo = { id ->
                                app.notesAndTodoManager.deleteTodo(id)
                            },
                            onClearCompletedTodos = {
                                app.notesAndTodoManager.clearCompletedTodos()
                            },
                            onBack = { destination = previousBeforeOverlay }
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val bindIntent = Intent(this, VoiceAssistantService::class.java)
        isBound = bindService(bindIntent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    override fun onResume() {
        super.onResume()
        val granted = checkMicPermission()
        hasMicPermissionFlow.value = granted
        hasNotificationPermissionFlow.value = hasNotificationPermission()
        hasBtPermissionFlow.value = app.bluetoothAudioManager.hasBluetoothConnectPermission()
        hasCallingPermissionsFlow.value = checkCallingPermissions()
        hasCallScreeningRoleFlow.value = checkCallScreeningRole()
        hasCallControlPermissionsFlow.value = checkCallControlPermissions()
        hasOverlayPermissionFlow.value = Settings.canDrawOverlays(this)
        hasLocationPermissionFlow.value = checkLocationPermissions()
        hasSmsCallLogPermissionsFlow.value = checkSmsCallLogPermissions()
        hasCameraPermissionFlow.value = CameraCaptureTools.hasCameraPermission(this)
        hasNotificationAccessFlow.value = EmailNotificationStore.isNotificationAccessEnabled(this)
        bondedBluetoothDevicesFlow.value = app.bluetoothAudioManager.getBondedBluetoothDevices()
        app.bluetoothAudioManager.refreshStatus()
        if (granted) {
            boundService?.clearError()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAutoStartIntent(intent)
    }

    private fun handleAutoStartIntent(intent: Intent?) {
        val shouldStart = intent?.getBooleanExtra(
            BluetoothAutoStartCoordinator.EXTRA_AUTO_START_LISTENING,
            false
        ) == true
        if (!shouldStart) return
        intent.removeExtra(BluetoothAutoStartCoordinator.EXTRA_AUTO_START_LISTENING)
        if (checkMicPermission()) {
            startVoiceForegroundService()
        }
    }

    override fun onStop() {
        if (isBound) {
            serviceStateJob?.cancel()
            serviceStateJob = null
            unbindService(serviceConnection)
            isBound = false
            boundService = null
        }
        super.onStop()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun startVoiceForegroundService() {
        ContextCompat.startForegroundService(this, VoiceAssistantService.startIntent(this))
    }

    private fun stopVoiceForegroundService() {
        val service = boundService
        if (service != null) {
            service.stopAssistantSession()
        } else {
            startService(VoiceAssistantService.stopIntent(this))
        }
    }

    private fun requiredStartPermissions(): Array<String> {
        val list = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !app.bluetoothAudioManager.hasBluetoothConnectPermission()
        ) {
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission()) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return list.toTypedArray()
    }

    private fun missingOptionalRuntimePermissions(): List<String> {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !app.bluetoothAudioManager.hasBluetoothConnectPermission()
        ) {
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission()) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return list
    }

    private fun checkCallingPermissions(): Boolean {
        return app.contactsHelper.hasReadContactsPermission() &&
            app.contactsHelper.hasCallPhonePermission()
    }

    private fun checkCallControlPermissions(): Boolean {
        return app.contactsHelper.hasReadContactsPermission() &&
            app.contactsHelper.hasAnswerPhoneCallsPermission() &&
            app.contactsHelper.hasReadPhoneStatePermission()
    }

    private fun checkLocationPermissions(): Boolean {
        return Phase2PhoneAndSystemTools.hasFineLocationPermission(this)
    }

    private fun checkSmsCallLogPermissions(): Boolean {
        return Phase2PhoneAndSystemTools.hasReadSmsPermission(this) &&
            Phase2PhoneAndSystemTools.hasSendSmsPermission(this) &&
            Phase2PhoneAndSystemTools.hasReadCallLogPermission(this)
    }

    private fun checkCallScreeningRole(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = getSystemService(Context.ROLE_SERVICE) as? RoleManager
            roleManager?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true
        } else {
            false
        }
    }

    private fun checkMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun openAppPermissionSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        runCatching { startActivity(intent) }
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }
            .onFailure { openAppPermissionSettings() }
    }
}
