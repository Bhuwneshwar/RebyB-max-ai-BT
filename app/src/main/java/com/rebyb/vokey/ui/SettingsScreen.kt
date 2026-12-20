package com.rebyb.vokey.ui

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rebyb.vokey.ai.AIRequestConfig
import com.rebyb.vokey.ai.AndroidAIToolExecutor
import com.rebyb.vokey.ai.MemoryEntry
import com.rebyb.vokey.ai.PersonaProfile
import com.rebyb.vokey.ai.RemoteModelOption
import com.rebyb.vokey.audio.BondedBluetoothDevice
import com.rebyb.vokey.speech.HinglishToDevanagariTransliterator
import com.rebyb.vokey.speech.SherpaDownloadState
import com.rebyb.vokey.speech.SherpaModelArchitecture
import com.rebyb.vokey.speech.SherpaTtsCatalog
import com.rebyb.vokey.speech.TtsVoiceOption
import com.rebyb.vokey.wakeword.EnrolledSampleCapture
import com.rebyb.vokey.wakeword.SherpaWakeDownloadState
import com.rebyb.vokey.wakeword.SherpaWakeModelCatalog
import com.rebyb.vokey.wakeword.WakeEnrollmentProfile
import com.rebyb.vokey.wakeword.WakeWordModelState
import kotlinx.coroutines.launch
import com.rebyb.vokey.ui.theme.VokeyBackground
import com.rebyb.vokey.ui.theme.VokeyBorder
import com.rebyb.vokey.ui.theme.VokeyPrimary
import com.rebyb.vokey.ui.theme.VokeySecondary
import com.rebyb.vokey.ui.theme.VokeySurface
import com.rebyb.vokey.ui.theme.VokeySurfaceElevated
import com.rebyb.vokey.ui.theme.VokeyTextPrimary
import com.rebyb.vokey.ui.theme.VokeyTextSecondary
import java.util.Locale

/**
 * Full dark-themed Settings screen for wake word, AI provider, voice, language,
 * conversation mode, Bluetooth audio preference, and battery optimization guidance.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AssistantSettings,
    memories: List<MemoryEntry>,
    personas: List<PersonaProfile>,
    activePersona: PersonaProfile,
    sherpaDownloadState: SherpaDownloadState,
    installedSherpaModels: Set<String>,
    wakeEnrollmentProfile: WakeEnrollmentProfile?,
    sherpaWakeDownloadState: SherpaWakeDownloadState,
    isNeuralKwsReady: Boolean,
    isNeuralSpeakerReady: Boolean,
    wakeDiagnostic: String? = null,
    hasMicPermission: Boolean,
    bluetoothStatus: BluetoothStatus,
    hasBluetoothConnectPermission: Boolean,
    hasCallingPermissions: Boolean,
    hasCallScreeningRole: Boolean,
    hasCallControlPermissions: Boolean,
    hasOverlayPermission: Boolean,
    hasLocationPermission: Boolean,
    hasSmsCallLogPermissions: Boolean,
    hasCameraPermission: Boolean,
    hasNotificationAccess: Boolean,
    bondedBluetoothDevices: List<BondedBluetoothDevice>,
    toolGroupCount: Int,
    builtInToolCount: Int,
    notesAndTodosCount: Int,
    wakeWordModelState: WakeWordModelState,
    availableVoices: List<TtsVoiceOption>,
    activeVoiceLabel: String,
    isTtsSpeaking: Boolean,
    isTestingAi: Boolean,
    aiTestResult: String?,
    isFetchingModels: Boolean,
    fetchedModels: List<RemoteModelOption>,
    modelsFetchError: String?,
    isTestingEmail: Boolean,
    emailTestResult: String?,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onSelectAiProvider: (AiProviderType) -> Unit,
    onFetchAiModels: () -> Unit,
    onClearFetchedModels: () -> Unit,
    onOpenBuiltInTools: () -> Unit,
    onOpenNotesTodos: () -> Unit,
    onOpenToolGroups: () -> Unit,
    onAddMemory: (String) -> Unit,
    onRemoveMemory: (String) -> Unit,
    onClearMemories: () -> Unit,
    onTestAiConnection: () -> Unit,
    onRequestBluetoothPermission: () -> Unit,
    onRequestCallingPermissions: () -> Unit,
    onRequestCallScreeningRole: () -> Unit,
    onRequestCallControlPermissions: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onRequestSmsCallLogPermissions: () -> Unit,
    onRequestCameraPermission: () -> Unit,
    onOpenNotificationAccessSettings: () -> Unit,
    onTestLatestEmail: () -> Unit,
    onRefreshBondedBluetoothDevices: () -> Unit,
    onDownloadWakeModel: () -> Unit,
    onImportWakeModelZip: () -> Unit,
    onDeleteWakeModel: () -> Unit,
    onPauseServiceForEnrollment: () -> Unit,
    onMeasureEnrollmentRoomNoise: suspend () -> Result<Float>,
    onCaptureEnrollmentSample: suspend (Float, (Float) -> Unit) -> Result<EnrolledSampleCapture>,
    onSaveWakeEnrollment: (String, Float, List<EnrolledSampleCapture>) -> Unit,
    onClearWakeEnrollment: () -> Unit,
    onDownloadSherpaKwsModel: () -> Unit,
    onDeleteSherpaKwsModel: () -> Unit,
    onDownloadSherpaSpeakerModel: () -> Unit,
    onDeleteSherpaSpeakerModel: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onSelectPersona: (String) -> Unit,
    onSavePersona: (PersonaProfile) -> Unit,
    onDeleteCustomPersona: (String) -> Unit,
    onResetBuiltInPersona: (String) -> Unit,
    onDownloadSherpaModel: (String) -> Unit,
    onDeleteSherpaModel: (String) -> Unit,
    onTestTtsVoice: () -> Unit,
    onStopTtsVoice: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var showApiKey by remember { mutableStateOf(false) }
    var showImapPass by remember { mutableStateOf(false) }
    var newMemoryInput by remember { mutableStateOf("") }
    var showBluetoothDevicePicker by remember { mutableStateOf(false) }
    var modelSearchQuery by remember { mutableStateOf("") }
    var modelFilterMode by remember { mutableStateOf("chat") }
    var editingPersona by remember { mutableStateOf<PersonaProfile?>(null) }
    var editPersonaName by remember { mutableStateOf("") }
    var editPersonaShort by remember { mutableStateOf("") }
    var editPersonaTagline by remember { mutableStateOf("") }
    var editPersonaGreeting by remember { mutableStateOf("") }
    var editPersonaPrompt by remember { mutableStateOf("") }
    var editPersonaPitch by remember { mutableStateOf(1.10f) }
    var editPersonaRate by remember { mutableStateOf(0.96f) }
    var translitSampleInput by remember { mutableStateOf("han ji boss main sun rahi hun boliye na.") }
    val uiCoroutineScope = rememberCoroutineScope()
    var showEnrollmentWizard by remember { mutableStateOf(false) }
    var enrollBusy by remember { mutableStateOf(false) }
    var enrollStepError by remember { mutableStateOf<String?>(null) }
    var enrollRoomNoise by remember { mutableStateOf<Float?>(null) }
    var enrollSamples by remember { mutableStateOf<List<EnrolledSampleCapture>>(emptyList()) }
    var enrollLiveRms by remember { mutableStateOf(0f) }

    if (showEnrollmentWizard) {
        AlertDialog(
            onDismissRequest = { if (!enrollBusy) showEnrollmentWizard = false },
            containerColor = VokeySurface,
            titleContentColor = VokeyTextPrimary,
            textContentColor = VokeyTextPrimary,
            title = {
                Text("Train Wake Word (\"Hey Google\" Style)", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Target Phrase: \"${settings.wakeWord}\"",
                        color = VokeyPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (enrollRoomNoise == null) {
                        Text(
                            text = "Step 1: 1 second shant rahein taaki aapke room ka background noise floor measure ho sake.",
                            color = VokeyTextSecondary,
                            fontSize = 12.sp
                        )
                    } else {
                        val nextIdx = enrollSamples.size + 1
                        Text(
                            text = "Room Noise: ${String.format(Locale.US, "%.3f", enrollRoomNoise)} ✓\n" +
                                if (enrollSamples.size < 3) {
                                    "Sample $nextIdx / 3: Niche button dabakar saaf bolein \"${settings.wakeWord}\""
                                } else {
                                    "Teeno voice samples ready hain! Niche Save tap karein."
                                },
                            color = VokeyTextPrimary,
                            fontSize = 12.sp
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (1..3).forEach { step ->
                            val done = enrollSamples.size >= step
                            FilterChip(
                                selected = done,
                                onClick = {},
                                label = { Text(if (done) "Sample $step ✓" else "Sample $step", fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF34D399).copy(alpha = 0.22f),
                                    selectedLabelColor = Color(0xFF34D399),
                                    containerColor = VokeySurfaceElevated,
                                    labelColor = VokeyTextSecondary
                                )
                            )
                        }
                    }
                    if (enrollBusy) {
                        LinearProgressIndicator(
                            progress = { enrollLiveRms.coerceIn(0f, 1f) },
                            color = VokeyPrimary,
                            trackColor = VokeySurfaceElevated,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = if (enrollRoomNoise == null) "Room silence naap rahe hain..." else "Sun rahi hoon... abhi bolein!",
                            color = VokeyPrimary,
                            fontSize = 12.sp
                        )
                    }
                    if (!enrollStepError.isNullOrBlank()) {
                        Text(
                            text = enrollStepError.orEmpty(),
                            color = Color(0xFFF87171),
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                when {
                    enrollRoomNoise == null -> {
                        Button(
                            enabled = !enrollBusy,
                            onClick = {
                                enrollBusy = true
                                enrollStepError = null
                                uiCoroutineScope.launch {
                                    val res = onMeasureEnrollmentRoomNoise()
                                    res.fold(
                                        onSuccess = { rms -> enrollRoomNoise = rms },
                                        onFailure = { err -> enrollStepError = err.message ?: "Room check failed" }
                                    )
                                    enrollBusy = false
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = VokeyPrimary,
                                contentColor = Color(0xFF04131D)
                            )
                        ) {
                            Text("Measure Room Noise")
                        }
                    }

                    enrollSamples.size < 3 -> {
                        Button(
                            enabled = !enrollBusy,
                            onClick = {
                                val roomRms = enrollRoomNoise ?: 0.01f
                                enrollBusy = true
                                enrollStepError = null
                                uiCoroutineScope.launch {
                                    val res = onCaptureEnrollmentSample(roomRms) { rms ->
                                        enrollLiveRms = rms
                                    }
                                    res.fold(
                                        onSuccess = { captured -> enrollSamples = enrollSamples + captured },
                                        onFailure = { err -> enrollStepError = err.message ?: "Sample failed" }
                                    )
                                    enrollLiveRms = 0f
                                    enrollBusy = false
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = VokeyPrimary,
                                contentColor = Color(0xFF04131D)
                            )
                        ) {
                            Text("Record Sample ${enrollSamples.size + 1}/3")
                        }
                    }

                    else -> {
                        Button(
                            enabled = !enrollBusy,
                            onClick = {
                                onSaveWakeEnrollment(
                                    settings.wakeWord,
                                    enrollRoomNoise ?: 0.01f,
                                    enrollSamples
                                )
                                showEnrollmentWizard = false
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF34D399),
                                contentColor = Color(0xFF04131D)
                            )
                        ) {
                            Text("Save Voice Model ✓")
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !enrollBusy,
                    onClick = { showEnrollmentWizard = false }
                ) {
                    Text("Cancel", color = VokeyTextSecondary)
                }
            }
        )
    }

    editingPersona?.let { target ->
        AlertDialog(
            onDismissRequest = { editingPersona = null },
            containerColor = VokeySurface,
            titleContentColor = VokeyTextPrimary,
            textContentColor = VokeyTextPrimary,
            title = {
                Text(
                    text = if (target.id.isBlank()) "Create Custom Persona" else "Edit Persona (${target.name})",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = editPersonaName,
                        onValueChange = { editPersonaName = it },
                        label = { Text("Persona Name (e.g. Pyari Dost)") },
                        singleLine = true,
                        colors = vokeyTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editPersonaShort,
                        onValueChange = { editPersonaShort = it },
                        label = { Text("Short Pill Label (e.g. Dost)") },
                        singleLine = true,
                        colors = vokeyTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editPersonaTagline,
                        onValueChange = { editPersonaTagline = it },
                        label = { Text("Tagline") },
                        singleLine = true,
                        colors = vokeyTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editPersonaGreeting,
                        onValueChange = { editPersonaGreeting = it },
                        label = { Text("Wake Word Greeting") },
                        minLines = 2,
                        maxLines = 3,
                        colors = vokeyTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editPersonaPrompt,
                        onValueChange = { editPersonaPrompt = it },
                        label = { Text("System Prompt (Behavior & Tone)") },
                        minLines = 3,
                        maxLines = 6,
                        colors = vokeyTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Voice Pitch: ${String.format(Locale.US, "%.2f", editPersonaPitch)}",
                        color = VokeyTextPrimary,
                        fontSize = 12.sp
                    )
                    Slider(
                        value = editPersonaPitch,
                        onValueChange = { editPersonaPitch = it },
                        valueRange = 0.7f..1.4f,
                        colors = vokeySliderColors()
                    )
                    Text(
                        text = "Voice Speed: ${String.format(Locale.US, "%.2fx", editPersonaRate)}",
                        color = VokeyTextPrimary,
                        fontSize = 12.sp
                    )
                    Slider(
                        value = editPersonaRate,
                        onValueChange = { editPersonaRate = it },
                        valueRange = 0.6f..1.6f,
                        colors = vokeySliderColors()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val saved = PersonaProfile(
                            id = target.id,
                            name = editPersonaName,
                            shortLabel = editPersonaShort,
                            tagline = editPersonaTagline,
                            systemPrompt = editPersonaPrompt,
                            wakeGreeting = editPersonaGreeting,
                            speechPitch = editPersonaPitch,
                            speechRate = editPersonaRate,
                            isBuiltIn = target.isBuiltIn
                        )
                        onSavePersona(saved)
                        editingPersona = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = VokeyPrimary,
                        contentColor = Color(0xFF04131D)
                    )
                ) {
                    Text("Save Persona")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingPersona = null }) {
                    Text("Cancel", color = VokeyTextSecondary)
                }
            }
        )
    }

    if (fetchedModels.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = onClearFetchedModels,
            containerColor = VokeySurface,
            titleContentColor = VokeyTextPrimary,
            textContentColor = VokeyTextPrimary,
            title = {
                Text("Select Model (${fetchedModels.size})", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = modelSearchQuery,
                        onValueChange = { modelSearchQuery = it },
                        label = { Text("Search model (e.g. pickle, free, llama)") },
                        singleLine = true,
                        colors = vokeyTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "chat" to "Chat Ready",
                            "free" to "Free Only",
                            "all" to "All"
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = modelFilterMode == key,
                                onClick = { modelFilterMode = key },
                                label = { Text(label, fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = VokeyPrimary.copy(alpha = 0.2f),
                                    selectedLabelColor = VokeyPrimary,
                                    containerColor = VokeySurfaceElevated,
                                    labelColor = VokeyTextSecondary
                                )
                            )
                        }
                    }
                    val q = modelSearchQuery.trim().lowercase(Locale.ROOT)
                    val visibleModels = fetchedModels.filter { m ->
                        val modeOk = when (modelFilterMode) {
                            "chat" -> m.isChatCompletionsCompatible
                            "free" -> m.isFree
                            else -> true
                        }
                        val queryOk = q.isEmpty() ||
                            m.id.lowercase(Locale.ROOT).contains(q) ||
                            m.displayName.lowercase(Locale.ROOT).contains(q)
                        modeOk && queryOk
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (visibleModels.isEmpty()) {
                            Text(
                                text = "Is filter mein koi model match nahi hua.",
                                color = VokeyTextSecondary,
                                fontSize = 12.sp
                            )
                        } else {
                            visibleModels.forEach { model ->
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onUpdateSettings { current ->
                                                current.copy(
                                                    aiModel = model.id,
                                                    aiEndpoint = model.chatCompletionsEndpoint
                                                        ?.takeIf { it.isNotBlank() }
                                                        ?: current.aiEndpoint
                                                )
                                            }
                                            onClearFetchedModels()
                                        },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = CardDefaults.cardColors(containerColor = VokeySurfaceElevated),
                                    border = BorderStroke(
                                        1.dp,
                                        if (settings.aiModel == model.id) VokeyPrimary else VokeyBorder
                                    )
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text(
                                            text = model.displayName,
                                            color = VokeyTextPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = model.id,
                                            color = VokeySecondary,
                                            fontSize = 11.sp
                                        )
                                        val tags = buildList {
                                            if (model.isFree) add("FREE")
                                            if (model.supportsTools) add("Tools ✓")
                                            if (!model.isChatCompletionsCompatible) add("API: ${model.recommendedApi}")
                                        }.joinToString(" • ")
                                        if (tags.isNotEmpty()) {
                                            Text(
                                                text = tags,
                                                color = if (model.isFree) Color(0xFF34D399) else VokeyTextSecondary,
                                                fontSize = 10.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onClearFetchedModels) {
                    Text("Close", color = VokeyTextSecondary)
                }
            }
        )
    }

    if (showBluetoothDevicePicker) {
        AlertDialog(
            onDismissRequest = { showBluetoothDevicePicker = false },
            containerColor = VokeySurface,
            titleContentColor = VokeyTextPrimary,
            textContentColor = VokeyTextPrimary,
            title = {
                Text("Select Bluetooth Device", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Choose which Bluetooth headphone triggers auto-start when connected:",
                        color = VokeyTextSecondary,
                        fontSize = 12.sp
                    )
                    val anySelected = settings.autoStartBluetoothDeviceAddress.isBlank() &&
                        settings.autoStartBluetoothDeviceName.isBlank()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onUpdateSettings {
                                    it.copy(
                                        autoStartBluetoothDeviceAddress = "",
                                        autoStartBluetoothDeviceName = ""
                                    )
                                }
                                showBluetoothDevicePicker = false
                            }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = anySelected,
                            onClick = {
                                onUpdateSettings {
                                    it.copy(
                                        autoStartBluetoothDeviceAddress = "",
                                        autoStartBluetoothDeviceName = ""
                                    )
                                }
                                showBluetoothDevicePicker = false
                            },
                            colors = RadioButtonDefaults.colors(selectedColor = VokeyPrimary)
                        )
                        Column {
                            Text(
                                text = "Any Bluetooth Headset",
                                color = VokeyTextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Koi bhi Bluetooth headphone connect hone par start karein",
                                color = VokeyTextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }

                    HorizontalDivider(color = VokeyBorder)

                    if (bondedBluetoothDevices.isEmpty()) {
                        Text(
                            text = if (hasBluetoothConnectPermission) {
                                "Koi paired Bluetooth device nahi mila. Phone Bluetooth Settings mein apna headphone pair karein."
                            } else {
                                "Paired devices dekhne ke liye pehle Bluetooth Connect permission grant karein."
                            },
                            color = VokeyTextSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        bondedBluetoothDevices.forEach { device ->
                            val isSelected = settings.autoStartBluetoothDeviceAddress.equals(
                                device.address,
                                ignoreCase = true
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onUpdateSettings {
                                            it.copy(
                                                autoStartBluetoothDeviceAddress = device.address,
                                                autoStartBluetoothDeviceName = device.name
                                            )
                                        }
                                        showBluetoothDevicePicker = false
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = {
                                        onUpdateSettings {
                                            it.copy(
                                                autoStartBluetoothDeviceAddress = device.address,
                                                autoStartBluetoothDeviceName = device.name
                                            )
                                        }
                                        showBluetoothDevicePicker = false
                                    },
                                    colors = RadioButtonDefaults.colors(selectedColor = VokeyPrimary)
                                )
                                Column {
                                    Text(
                                        text = device.name,
                                        color = VokeyTextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = device.address,
                                        color = VokeyTextSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (!hasBluetoothConnectPermission) {
                            onRequestBluetoothPermission()
                        } else {
                            onRefreshBondedBluetoothDevices()
                        }
                    }
                ) {
                    Text(
                        text = if (hasBluetoothConnectPermission) "Refresh" else "Grant Permission",
                        color = VokeySecondary
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showBluetoothDevicePicker = false }) {
                    Text("Close", color = VokeyTextSecondary)
                }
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
        // Top bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = VokeyTextPrimary
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Column {
                Text(
                    text = "Settings",
                    color = VokeyTextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "RebyB Vokey Configuration",
                    color = VokeyTextSecondary,
                    fontSize = 12.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Wake word configuration
            SettingsCard(title = "Wake Word & Voice Match") {
                OutlinedTextField(
                    value = settings.wakeWord,
                    onValueChange = { value ->
                        onUpdateSettings { it.copy(wakeWord = value) }
                    },
                    label = { Text("Wake word (recommended: Hey Vokey / Hey Max)") },
                    singleLine = true,
                    colors = vokeyTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("Hey Vokey", "Hey Max", "OK Max", "Max").forEach { preset ->
                        FilterChip(
                            selected = settings.wakeWord.equals(preset, ignoreCase = true),
                            onClick = { onUpdateSettings { it.copy(wakeWord = preset) } },
                            label = { Text(preset, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VokeyPrimary.copy(alpha = 0.2f),
                                selectedLabelColor = VokeyPrimary,
                                containerColor = VokeySurfaceElevated,
                                labelColor = VokeyTextSecondary
                            )
                        )
                    }
                }
                if (!settings.wakeWord.trim().contains(' ')) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Tip: 2-word wake phrase (jaise \"Hey Vokey\" ya \"Hey Max\") use karne se random baaton par false start 5x kam hota hai.",
                        color = VokeySecondary,
                        fontSize = 11.sp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Wake Engine Mode",
                    color = VokeyTextSecondary,
                    fontSize = 12.sp
                )
                WakeWordEngine.entries.forEach { engine ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onUpdateSettings { it.copy(wakeWordEngine = engine) } }
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = settings.wakeWordEngine == engine,
                            onClick = { onUpdateSettings { it.copy(wakeWordEngine = engine) } },
                            colors = RadioButtonDefaults.colors(selectedColor = VokeyPrimary)
                        )
                        Text(text = engine.label, color = VokeyTextPrimary, fontSize = 13.sp)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Wake-word Sensitivity: ${String.format(Locale.US, "%.2f", settings.wakeWordSensitivity)}",
                    color = VokeyTextPrimary,
                    fontSize = 13.sp
                )
                Slider(
                    value = settings.wakeWordSensitivity,
                    onValueChange = { value ->
                        onUpdateSettings { it.copy(wakeWordSensitivity = value) }
                    },
                    valueRange = 0.2f..1.0f,
                    colors = vokeySliderColors()
                )
                if (settings.wakeWordEngine == WakeWordEngine.SHERPA_NEURAL) {
                    Text(
                        text = "Neural Trigger Strictness: ${String.format(Locale.US, "%.2f", settings.kwsTriggerThreshold)}",
                        color = VokeyTextPrimary,
                        fontSize = 13.sp
                    )
                    Text(
                        text = "Kam value (0.12–0.18) = wake word aasani se pakdega. Zyada = kam false trigger.",
                        color = VokeyTextSecondary,
                        fontSize = 11.sp
                    )
                    Slider(
                        value = settings.kwsTriggerThreshold,
                        onValueChange = { value ->
                            onUpdateSettings { it.copy(kwsTriggerThreshold = value) }
                        },
                        valueRange = 0.05f..0.50f,
                        colors = vokeySliderColors()
                    )
                    Text(
                        text = "Keyword Boost Score: ${String.format(Locale.US, "%.2f", settings.kwsBoostingScore)}",
                        color = VokeyTextPrimary,
                        fontSize = 13.sp
                    )
                    Slider(
                        value = settings.kwsBoostingScore,
                        onValueChange = { value ->
                            onUpdateSettings { it.copy(kwsBoostingScore = value) }
                        },
                        valueRange = 1.0f..3.5f,
                        colors = vokeySliderColors()
                    )
                }

                if (!wakeDiagnostic.isNullOrBlank()) {
                    Text(
                        text = "Last Wake Status: $wakeDiagnostic",
                        color = if (wakeDiagnostic.startsWith("Matched")) Color(0xFF34D399) else Color(0xFFFBBF24),
                        fontSize = 11.sp
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = VokeySurfaceElevated),
                    border = BorderStroke(1.dp, VokeyBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "\"Hey Google\" Style Voice Enrollment (3 Samples)",
                            color = VokeyPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (wakeEnrollmentProfile != null) {
                                "Enrolled ✓ • Phrase: \"${wakeEnrollmentProfile.wakeWord}\" (${wakeEnrollmentProfile.sampleCount} samples, noise floor ${String.format(Locale.US, "%.3f", wakeEnrollmentProfile.roomNoiseFloorRms)})" +
                                    if (isNeuralSpeakerReady) "\nNeural Boss Voice-Match Active ✓" else ""
                            } else {
                                "Not enrolled — 3 baar bolkar apni aawaz aur room noise calibrate karein taaki kisi aur ki aawaz/TV par assistant start na ho."
                            },
                            color = if (wakeEnrollmentProfile != null) Color(0xFF34D399) else VokeyTextSecondary,
                            fontSize = 11.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    if (!hasMicPermission) {
                                        onRequestMicPermission()
                                    } else {
                                        onPauseServiceForEnrollment()
                                        enrollRoomNoise = null
                                        enrollSamples = emptyList()
                                        enrollStepError = null
                                        showEnrollmentWizard = true
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, VokeyPrimary),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary)
                            ) {
                                Text(
                                    text = if (wakeEnrollmentProfile != null) "Retrain Voice (3x)" else "Train Wake Word (3x)",
                                    fontSize = 12.sp
                                )
                            }
                            if (wakeEnrollmentProfile != null) {
                                TextButton(onClick = onClearWakeEnrollment) {
                                    Text("Clear", color = Color(0xFFF87171), fontSize = 12.sp)
                                }
                            }
                        }
                        SettingsToggleRow(
                            title = "Require Boss Voice Match",
                            subtitle = "Sirf enrolled aawaz match hone par hi wake-word accept karein.",
                            checked = settings.requireEnrolledVoiceMatch,
                            onCheckedChange = { checked ->
                                onUpdateSettings { it.copy(requireEnrolledVoiceMatch = checked) }
                            }
                        )
                        if (settings.requireEnrolledVoiceMatch) {
                            Text(
                                text = "Voice Match Strictness: ${String.format(Locale.US, "%.2f", settings.voiceMatchThreshold)}",
                                color = VokeyTextPrimary,
                                fontSize = 12.sp
                            )
                            Text(
                                text = "Recommended: 0.40–0.50 (1-word \"Max\" ke liye 0.62+ bahut strict hota hai).",
                                color = VokeyTextSecondary,
                                fontSize = 11.sp
                            )
                            Slider(
                                value = settings.voiceMatchThreshold,
                                onValueChange = { value ->
                                    onUpdateSettings { it.copy(voiceMatchThreshold = value) }
                                },
                                valueRange = 0.25f..0.80f,
                                colors = vokeySliderColors()
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                val modelStatusLabel = when (wakeWordModelState) {
                    is WakeWordModelState.Ready -> "Offline Vosk Model: Ready (On-Device)"
                    is WakeWordModelState.NotInstalled -> "Offline Vosk Model: Not Installed (~36 MB)"
                    is WakeWordModelState.Downloading -> "Downloading Vosk: ${wakeWordModelState.progressPercent}%"
                    is WakeWordModelState.Extracting -> "Extracting Vosk archive..."
                    is WakeWordModelState.Error -> "Vosk Error: ${wakeWordModelState.message}"
                }
                Text(
                    text = modelStatusLabel,
                    color = VokeyTextSecondary,
                    fontSize = 12.sp
                )
                if (wakeWordModelState is WakeWordModelState.Downloading) {
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { (wakeWordModelState.progressPercent / 100f).coerceIn(0f, 1f) },
                        color = VokeyPrimary,
                        trackColor = VokeySurfaceElevated,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (wakeWordModelState is WakeWordModelState.Ready) {
                        OutlinedButton(
                            onClick = onDeleteWakeModel,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, VokeyBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyTextSecondary)
                        ) {
                            Text("Remove Vosk", fontSize = 12.sp)
                        }
                    } else {
                        OutlinedButton(
                            onClick = onDownloadWakeModel,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, VokeyPrimary),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary)
                        ) {
                            Text("Download Vosk (~36 MB)", fontSize = 12.sp)
                        }
                        TextButton(onClick = onImportWakeModelZip) {
                            Text("Import ZIP", color = VokeySecondary, fontSize = 12.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = VokeySurfaceElevated),
                    border = BorderStroke(1.dp, VokeyBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Optional Pro Models (Sherpa-ONNX Neural Wake)",
                            color = VokeySecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        val wakeDownloadBusy = sherpaWakeDownloadState is SherpaWakeDownloadState.Downloading ||
                            sherpaWakeDownloadState is SherpaWakeDownloadState.Extracting

                        // 1) Neural KWS model
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Neural Keyword Spotter (~17 MB)", color = VokeyTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    text = if (isNeuralKwsReady) "Installed ✓ (Selectable in Wake Engine Mode)" else "Zipformer GigaSpeech KWS",
                                    color = if (isNeuralKwsReady) Color(0xFF34D399) else VokeyTextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            if (isNeuralKwsReady) {
                                TextButton(onClick = onDeleteSherpaKwsModel) {
                                    Text("Remove", color = Color(0xFFF87171), fontSize = 11.sp)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onDownloadSherpaKwsModel,
                                    enabled = !wakeDownloadBusy,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, VokeySecondary)
                                ) {
                                    Text("Download", fontSize = 11.sp)
                                }
                            }
                        }

                        // 2) Neural Speaker ID model
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Neural Boss Voice-Match (~22 MB)", color = VokeyTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    text = if (isNeuralSpeakerReady) "Installed ✓ (Verifies Boss voice on wake)" else "NeMo SpeakerNet embedding verifier",
                                    color = if (isNeuralSpeakerReady) Color(0xFF34D399) else VokeyTextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            if (isNeuralSpeakerReady) {
                                TextButton(onClick = onDeleteSherpaSpeakerModel) {
                                    Text("Remove", color = Color(0xFFF87171), fontSize = 11.sp)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onDownloadSherpaSpeakerModel,
                                    enabled = !wakeDownloadBusy,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, VokeySecondary)
                                ) {
                                    Text("Download", fontSize = 11.sp)
                                }
                            }
                        }

                        if (sherpaWakeDownloadState is SherpaWakeDownloadState.Downloading) {
                            LinearProgressIndicator(
                                progress = { (sherpaWakeDownloadState.progressPercent / 100f).coerceIn(0f, 1f) },
                                color = VokeySecondary,
                                trackColor = VokeySurface,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "Downloading ${sherpaWakeDownloadState.modelId}: ${sherpaWakeDownloadState.progressPercent}%",
                                color = VokeySecondary,
                                fontSize = 11.sp
                            )
                        } else if (sherpaWakeDownloadState is SherpaWakeDownloadState.Extracting) {
                            Text("Extracting neural KWS files...", color = VokeySecondary, fontSize = 11.sp)
                        } else if (sherpaWakeDownloadState is SherpaWakeDownloadState.Error) {
                            Text(
                                text = sherpaWakeDownloadState.message,
                                color = Color(0xFFF87171),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Android Note: Hardware DSP VoiceInteractionService / AlwaysOnHotwordDetector sirf pre-installed system assistant apps ke liye reserved hota hai. User-installed apps mein offline wake-word Foreground Service ke through chalta hai (app visible hote waqt start karna zaroori hai).",
                    color = VokeyTextSecondary,
                    fontSize = 11.sp
                )
            }

            // 2. AI API configuration
            SettingsCard(title = "AI API Provider") {
                Text(
                    text = "Provider Preset",
                    color = VokeyTextSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AiProviderType.entries.forEach { provider ->
                        FilterChip(
                            selected = settings.aiProvider == provider,
                            onClick = { onSelectAiProvider(provider) },
                            label = { Text(provider.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VokeyPrimary.copy(alpha = 0.2f),
                                selectedLabelColor = VokeyPrimary,
                                containerColor = VokeySurfaceElevated,
                                labelColor = VokeyTextSecondary
                            )
                        )
                    }
                }
                if (settings.aiProvider == AiProviderType.OPENCODE) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "OpenCode Tip: opencode.ai/auth se free API key lein. Free models (jaise big-pickle, mimo-v2.6-flash-free, deepseek-v4.1-flash-free) bina card ke chalte hain.",
                        color = VokeySecondary,
                        fontSize = 11.sp
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = settings.aiEndpoint,
                    onValueChange = { value ->
                        onUpdateSettings { it.copy(aiEndpoint = value) }
                    },
                    label = { Text("API Endpoint URL") },
                    singleLine = true,
                    colors = vokeyTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = settings.aiModel,
                    onValueChange = { value ->
                        onUpdateSettings { it.copy(aiModel = value) }
                    },
                    label = { Text("Model Name") },
                    singleLine = true,
                    colors = vokeyTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onFetchAiModels,
                    enabled = !isFetchingModels,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, VokeySecondary.copy(alpha = 0.7f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeySecondary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isFetchingModels) "Fetching Models..." else "Fetch Live Models (${settings.aiProvider.label})",
                        fontSize = 12.sp
                    )
                }
                if (!modelsFetchError.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = modelsFetchError,
                        color = Color(0xFFF87171),
                        fontSize = 11.sp
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = settings.aiApiKey,
                    onValueChange = { value ->
                        onUpdateSettings { it.copy(aiApiKey = value) }
                    },
                    label = { Text("API Key (Stored Locally Only)") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { showApiKey = !showApiKey }) {
                            Text(
                                text = if (showApiKey) "Hide" else "Show",
                                color = VokeyPrimary,
                                fontSize = 12.sp
                            )
                        }
                    },
                    colors = vokeyTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                SettingsToggleRow(
                    title = "Offline Hinglish → Hindi Script (TTS)",
                    subtitle = "Bolne se pehle Hinglish text (e.g. 'han ji boss...') ko offline Devanagari ('हां जी बॉस...') mein badalta hai.",
                    checked = settings.autoTransliterateHinglishForTts,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(autoTransliterateHinglishForTts = checked) }
                    }
                )
                if (settings.autoTransliterateHinglishForTts) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = translitSampleInput,
                        onValueChange = { translitSampleInput = it },
                        label = { Text("Offline Translator Preview (Hinglish Input)") },
                        singleLine = true,
                        colors = vokeyTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val translitPreview = remember(translitSampleInput) {
                        HinglishToDevanagariTransliterator.transliterate(translitSampleInput)
                    }
                    Text(
                        text = "Devanagari Output: $translitPreview",
                        color = Color(0xFF34D399),
                        fontSize = 12.sp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onTestAiConnection,
                    enabled = !isTestingAi,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, VokeyPrimary.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isTestingAi) "Testing Connection..." else "Test AI Connection")
                }
                if (!aiTestResult.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = aiTestResult,
                        color = if (aiTestResult.startsWith("Connected")) Color(0xFF34D399) else Color(0xFFF87171),
                        fontSize = 12.sp
                    )
                }
            }

            // 2A. AI Personas & Voice Styles
            SettingsCard(title = "AI Personas (${activePersona.name})") {
                Text(
                    text = "Preset ya custom AI personality chunein (Pitch, Speed, Greeting & Tone auto-apply hota hai; Screen-OFF voice se 'Mentor mode on karo' bhi bol sakte hain):",
                    color = VokeyTextSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    personas.forEach { persona ->
                        FilterChip(
                            selected = persona.id == activePersona.id,
                            onClick = { onSelectPersona(persona.id) },
                            label = { Text(persona.name, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VokeyPrimary.copy(alpha = 0.22f),
                                selectedLabelColor = VokeyPrimary,
                                containerColor = VokeySurfaceElevated,
                                labelColor = VokeyTextSecondary
                            )
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = VokeySurfaceElevated),
                    border = BorderStroke(1.dp, VokeyBorder)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = activePersona.tagline.ifBlank { "Active Persona" },
                            color = VokeyPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Wake Greeting: \"${activePersona.wakeGreeting}\"",
                            color = VokeyTextPrimary,
                            fontSize = 12.sp
                        )
                        Text(
                            text = "Pitch: ${String.format(Locale.US, "%.2f", activePersona.speechPitch)} • Speed: ${String.format(Locale.US, "%.2fx", activePersona.speechRate)}",
                            color = VokeyTextSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            editPersonaName = ""
                            editPersonaShort = ""
                            editPersonaTagline = ""
                            editPersonaGreeting = "Haan ji Boss, main sun rahi hoon!"
                            editPersonaPrompt = activePersona.systemPrompt
                            editPersonaPitch = 1.12f
                            editPersonaRate = 0.96f
                            editingPersona = PersonaProfile(
                                id = "",
                                name = "",
                                shortLabel = "",
                                tagline = "",
                                systemPrompt = "",
                                wakeGreeting = "",
                                isBuiltIn = false
                            )
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, VokeyPrimary),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary)
                    ) {
                        Text("+ New Persona", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            editPersonaName = activePersona.name
                            editPersonaShort = activePersona.shortLabel
                            editPersonaTagline = activePersona.tagline
                            editPersonaGreeting = activePersona.wakeGreeting
                            editPersonaPrompt = activePersona.systemPrompt
                            editPersonaPitch = activePersona.speechPitch
                            editPersonaRate = activePersona.speechRate
                            editingPersona = activePersona
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, VokeySecondary),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeySecondary)
                    ) {
                        Text("Edit Active", fontSize = 12.sp)
                    }
                    if (!activePersona.isBuiltIn) {
                        TextButton(onClick = { onDeleteCustomPersona(activePersona.id) }) {
                            Text("Delete", color = Color(0xFFF87171), fontSize = 12.sp)
                        }
                    } else {
                        TextButton(onClick = { onResetBuiltInPersona(activePersona.id) }) {
                            Text("Reset Preset", color = VokeyTextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }

            // 2B. AI System Prompt & Tuning
            SettingsCard(title = "AI System Prompt & Tuning") {
                OutlinedTextField(
                    value = settings.customSystemPrompt.ifEmpty { AIRequestConfig.DEFAULT_SYSTEM_PROMPT },
                    onValueChange = { value ->
                        onUpdateSettings { it.copy(customSystemPrompt = value) }
                    },
                    label = { Text("System Prompt (RebyB Vokey Personality)") },
                    minLines = 3,
                    maxLines = 6,
                    colors = vokeyTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { onUpdateSettings { it.copy(customSystemPrompt = "") } }) {
                        Text("Reset Default Prompt", color = VokeySecondary, fontSize = 12.sp)
                    }
                }
                Text(
                    text = "Creativity (Temperature): ${String.format(Locale.US, "%.2f", settings.aiTemperature)}",
                    color = VokeyTextPrimary,
                    fontSize = 13.sp
                )
                Slider(
                    value = settings.aiTemperature,
                    onValueChange = { value ->
                        onUpdateSettings { it.copy(aiTemperature = value) }
                    },
                    valueRange = 0.0f..1.5f,
                    colors = vokeySliderColors()
                )
                Text(
                    text = "Context History Turns: ${settings.maxContextTurns}",
                    color = VokeyTextPrimary,
                    fontSize = 13.sp
                )
                Slider(
                    value = settings.maxContextTurns.toFloat(),
                    onValueChange = { value ->
                        onUpdateSettings { it.copy(maxContextTurns = value.toInt()) }
                    },
                    valueRange = 4f..30f,
                    colors = vokeySliderColors()
                )
            }

            // 2C. AI Long-Term Memory
            SettingsCard(title = "AI Memory (${memories.size}/50)") {
                SettingsToggleRow(
                    title = "Enable Long-Term AI Memory",
                    subtitle = "Saved facts har conversation mein AI system prompt ke saath bheje jate hain.",
                    checked = settings.enableAiMemory,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(enableAiMemory = checked) }
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newMemoryInput,
                        onValueChange = { newMemoryInput = it },
                        label = { Text("Add fact (e.g. Mera naam Rahul hai)") },
                        singleLine = true,
                        colors = vokeyTextFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            if (newMemoryInput.isNotBlank()) {
                                onAddMemory(newMemoryInput)
                                newMemoryInput = ""
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = VokeyPrimary,
                            contentColor = Color(0xFF04131D)
                        )
                    ) {
                        Text("Add")
                    }
                }
                if (memories.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = VokeyBorder)
                    Spacer(modifier = Modifier.height(6.dp))
                    memories.forEach { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "• ${entry.content}",
                                color = VokeyTextPrimary,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { onRemoveMemory(entry.id) }) {
                                Text("Remove", color = Color(0xFFF87171), fontSize = 11.sp)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onClearMemories) {
                            Text("Clear All Memories", color = Color(0xFFF87171), fontSize = 12.sp)
                        }
                    }
                }
            }

            // 2D. AI Tools / Function Calling
            SettingsCard(title = "AI Tools & Functions") {
                SettingsToggleRow(
                    title = "Enable AI Function Calling (Tools)",
                    subtitle = "AI ko live phone tools call karne ki permission dein (OpenAI/Gemini compatible).",
                    checked = settings.enableAiTools,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(enableAiTools = checked) }
                    }
                )
                if (settings.enableAiTools) {
                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider(color = VokeyBorder)
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingsToggleRow(
                        title = "Device & App Tools",
                        subtitle = "Time/Date, Battery & Bluetooth status, Bluetooth ON/OFF, Flashlight ON/OFF, Wait timer, aur apps open karna.",
                        checked = settings.enableDeviceTools,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(enableDeviceTools = checked) }
                        }
                    )
                    if (settings.enableDeviceTools && !hasOverlayPermission) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = onRequestOverlayPermission,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, VokeySecondary.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeySecondary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Allow Background Popups (Display Over Other Apps)", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsToggleRow(
                        title = "Auto-Memory Tools",
                        subtitle = "Baat karte waqt \"Yaad rakhna...\" ya \"Bhool jao...\" bolne par memory update.",
                        checked = settings.enableMemoryTools,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(enableMemoryTools = checked) }
                        }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsToggleRow(
                        title = "Automation Broadcast Tool (MacroDroid/Tasker)",
                        subtitle = "Broadcasts ${AndroidAIToolExecutor.ACTION_AI_TOOL_BROADCAST} with action_name & parameter.",
                        checked = settings.enableAutomationTool,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(enableAutomationTool = checked) }
                        }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsToggleRow(
                        title = "Contacts & Voice Calling Tools",
                        subtitle = "Filtered contact search (max 5 matches), direct call, aur call reject/end.",
                        checked = settings.enableCallingTools,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(enableCallingTools = checked) }
                            if (checked && !hasCallingPermissions) {
                                onRequestCallingPermissions()
                            }
                        }
                    )
                    if (settings.enableCallingTools && !hasCallingPermissions) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = onRequestCallingPermissions,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, VokeyPrimary.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Grant Contacts & Phone Permissions")
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsToggleRow(
                        title = "Location & Wi-Fi Tools",
                        subtitle = "GPS/Network location (get_location) aur Wi-Fi SSID/IP info (get_wifi_info).",
                        checked = settings.enableLocationAndWifiTools,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(enableLocationAndWifiTools = checked) }
                            if (checked && !hasLocationPermission) {
                                onRequestLocationPermission()
                            }
                        }
                    )
                    if (settings.enableLocationAndWifiTools && !hasLocationPermission) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = onRequestLocationPermission,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, VokeyPrimary.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Grant Location & Wi-Fi SSID Permission", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsToggleRow(
                        title = "SMS & Call Log Tools",
                        subtitle = "read_sms, send_sms, aur recent get_call_log (Android 13-15 par App Info -> Allow restricted settings zaroori ho sakta hai).",
                        checked = settings.enableSmsAndCallLogTools,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(enableSmsAndCallLogTools = checked) }
                            if (checked && !hasSmsCallLogPermissions) {
                                onRequestSmsCallLogPermissions()
                            }
                        }
                    )
                    if (settings.enableSmsAndCallLogTools && !hasSmsCallLogPermissions) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = onRequestSmsCallLogPermissions,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, VokeyPrimary.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Grant SMS & Call Log Permissions", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsToggleRow(
                        title = "Enable Shell Command Tool (run_shell)",
                        subtitle = "Sandbox mein local sh -c commands chalane ki permission (advanced/safety guarded).",
                        checked = settings.enableShellTool,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(enableShellTool = checked) }
                        }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsToggleRow(
                        title = "Email Reader Tool (get_latest_email)",
                        subtitle = "Latest 1 email read karta hai (IMAP + Notification Listener dono).",
                        checked = settings.enableEmailTool,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(enableEmailTool = checked) }
                        }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsToggleRow(
                        title = "Camera Tools (take_photo, take_selfie)",
                        subtitle = "Rear photo aur front selfie capture karta hai (Android 15 screen-lock par camera block ho sakta hai).",
                        checked = settings.enableCameraTools,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(enableCameraTools = checked) }
                            if (checked && !hasCameraPermission) {
                                onRequestCameraPermission()
                            }
                        }
                    )
                    if (settings.enableCameraTools && !hasCameraPermission) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = onRequestCameraPermission,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, VokeyPrimary.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Grant Camera Permission", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingsToggleRow(
                        title = "Intent Tool Groups (Macro MCP)",
                        subtitle = "Custom MacroDroid tool groups ($toolGroupCount configured). Group call par child tools discover hokar broadcast hote hain.",
                        checked = settings.enableCustomToolGroups,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(enableCustomToolGroups = checked) }
                        }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onOpenToolGroups,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, VokeySecondary.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeySecondary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Manage Intent Tool Groups ($toolGroupCount)")
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onOpenBuiltInTools,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, VokeyPrimary.copy(alpha = 0.7f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("View Built-in Tools ($builtInToolCount)")
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onOpenNotesTodos,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, VokeySecondary.copy(alpha = 0.7f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeySecondary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Open Notes & Todos ($notesAndTodosCount)")
                }
            }

            // 2E. Email Reader (IMAP + Notification Listener)
            SettingsCard(title = "Email Reader (IMAP + Notification)") {
                Text(
                    text = if (hasNotificationAccess) {
                        "Notification Access: Enabled ✓ (Gmail/Outlook notifications capture honge)"
                    } else {
                        "Notification Access: Not Enabled (optional, password ke bina latest email notification ke liye)"
                    },
                    color = if (hasNotificationAccess) Color(0xFF34D399) else VokeyTextSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onOpenNotificationAccessSettings,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, VokeySecondary.copy(alpha = 0.7f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeySecondary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (hasNotificationAccess) "Notification Access Settings" else "Enable Email Notification Access",
                        fontSize = 12.sp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = VokeyBorder)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "IMAP Setup (Gmail ke liye Google App Password use karein — locally stored):",
                    color = VokeyTextSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = settings.imapHost,
                        onValueChange = { v -> onUpdateSettings { it.copy(imapHost = v) } },
                        label = { Text("IMAP Host") },
                        singleLine = true,
                        colors = vokeyTextFieldColors(),
                        modifier = Modifier.weight(2f)
                    )
                    OutlinedTextField(
                        value = settings.imapPort.toString(),
                        onValueChange = { v ->
                            val parsed = v.filter { it.isDigit() }.toIntOrNull() ?: 993
                            onUpdateSettings { it.copy(imapPort = parsed) }
                        },
                        label = { Text("Port") },
                        singleLine = true,
                        colors = vokeyTextFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = settings.imapEmail,
                    onValueChange = { v -> onUpdateSettings { it.copy(imapEmail = v) } },
                    label = { Text("Email Address (e.g. you@gmail.com)") },
                    singleLine = true,
                    colors = vokeyTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = settings.imapAppPassword,
                    onValueChange = { v -> onUpdateSettings { it.copy(imapAppPassword = v) } },
                    label = { Text("IMAP / Gmail App Password") },
                    singleLine = true,
                    visualTransformation = if (showImapPass) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { showImapPass = !showImapPass }) {
                            Text(if (showImapPass) "Hide" else "Show", color = VokeySecondary, fontSize = 12.sp)
                        }
                    },
                    colors = vokeyTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onTestLatestEmail,
                    enabled = !isTestingEmail,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = VokeyPrimary,
                        contentColor = Color(0xFF04131D)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isTestingEmail) "Checking Email..." else "Test Latest Email")
                }
                if (!emailTestResult.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = emailTestResult,
                        color = if (emailTestResult.contains("\"ok\":true")) Color(0xFF34D399) else Color(0xFFF87171),
                        fontSize = 11.sp
                    )
                }
            }

            // 3. Language & Voice selection
            SettingsCard(title = "Voice & Language") {
                Text(
                    text = "Language",
                    color = VokeyTextSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                AssistantLanguage.entries.forEach { lang ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onUpdateSettings { it.copy(language = lang) } }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = settings.language == lang,
                            onClick = { onUpdateSettings { it.copy(language = lang) } },
                            colors = RadioButtonDefaults.colors(selectedColor = VokeyPrimary)
                        )
                        Text(text = lang.label, color = VokeyTextPrimary, fontSize = 14.sp)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "TTS Voice Preference",
                    color = VokeyTextSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                VoicePreference.entries.forEach { voice ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onUpdateSettings { it.copy(voicePreference = voice) } }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = settings.voicePreference == voice,
                            onClick = { onUpdateSettings { it.copy(voicePreference = voice) } },
                            colors = RadioButtonDefaults.colors(selectedColor = VokeySecondary)
                        )
                        Text(text = voice.label, color = VokeyTextPrimary, fontSize = 14.sp)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Speech Speed: ${String.format(Locale.US, "%.2fx", settings.speechRate)}",
                    color = VokeyTextPrimary,
                    fontSize = 13.sp
                )
                Slider(
                    value = settings.speechRate,
                    onValueChange = { value ->
                        onUpdateSettings { it.copy(speechRate = value) }
                    },
                    valueRange = 0.6f..1.6f,
                    colors = vokeySliderColors()
                )

                Text(
                    text = "Speech Pitch: ${String.format(Locale.US, "%.2f", settings.speechPitch)}",
                    color = VokeyTextPrimary,
                    fontSize = 13.sp
                )
                Slider(
                    value = settings.speechPitch,
                    onValueChange = { value ->
                        onUpdateSettings { it.copy(speechPitch = value) }
                    },
                    valueRange = 0.7f..1.4f,
                    colors = vokeySliderColors()
                )

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Active Voice: $activeVoiceLabel",
                    color = VokeyTextSecondary,
                    fontSize = 12.sp
                )

                Spacer(modifier = Modifier.height(10.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = VokeySurfaceElevated),
                    border = BorderStroke(1.dp, VokeyBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Sherpa-ONNX Offline Neural Voices (100% Free & On-Device)",
                            color = VokeySecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        SherpaTtsCatalog.MODELS.forEach { spec ->
                            val isInstalled = spec.id in installedSherpaModels
                            val isSelected = settings.sherpaModelId == spec.id
                            val isDownloadingThis = sherpaDownloadState is SherpaDownloadState.Downloading &&
                                sherpaDownloadState.modelId == spec.id
                            val isExtractingThis = sherpaDownloadState is SherpaDownloadState.Extracting &&
                                sherpaDownloadState.modelId == spec.id

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onUpdateSettings {
                                                it.copy(
                                                    sherpaModelId = spec.id,
                                                    sherpaSpeakerId = spec.defaultSpeakerId
                                                )
                                            }
                                        },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = isSelected,
                                        onClick = {
                                            onUpdateSettings {
                                                it.copy(
                                                    sherpaModelId = spec.id,
                                                    sherpaSpeakerId = spec.defaultSpeakerId
                                                )
                                            }
                                        },
                                        colors = RadioButtonDefaults.colors(selectedColor = VokeySecondary)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = spec.title,
                                            color = VokeyTextPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = "${spec.subtitle} • ${if (isInstalled) "Installed ✓" else "Not installed (${spec.sizeLabel})"}",
                                            color = if (isInstalled) Color(0xFF34D399) else VokeyTextSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
                                    if (isInstalled) {
                                        TextButton(onClick = { onDeleteSherpaModel(spec.id) }) {
                                            Text("Remove", color = Color(0xFFF87171), fontSize = 11.sp)
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = { onDownloadSherpaModel(spec.id) },
                                            enabled = sherpaDownloadState is SherpaDownloadState.Idle ||
                                                sherpaDownloadState is SherpaDownloadState.Error,
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, VokeySecondary)
                                        ) {
                                            Text("Download", fontSize = 11.sp)
                                        }
                                    }
                                }
                                if (sherpaDownloadState is SherpaDownloadState.Downloading &&
                                    sherpaDownloadState.modelId == spec.id
                                ) {
                                    val pct = sherpaDownloadState.progressPercent
                                    LinearProgressIndicator(
                                        progress = { (pct / 100f).coerceIn(0f, 1f) },
                                        color = VokeySecondary,
                                        trackColor = VokeySurface,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Text("Downloading $pct%...", color = VokeySecondary, fontSize = 11.sp)
                                } else if (isExtractingThis) {
                                    Text("Extracting archive...", color = VokeySecondary, fontSize = 11.sp)
                                } else if (sherpaDownloadState is SherpaDownloadState.Error &&
                                    sherpaDownloadState.modelId == spec.id
                                ) {
                                    Text(
                                        text = sherpaDownloadState.message,
                                        color = Color(0xFFF87171),
                                        fontSize = 11.sp
                                    )
                                }

                                if (isSelected && spec.architecture == SherpaModelArchitecture.KOKORO) {
                                    Text(
                                        text = "Kokoro Speaker Voice",
                                        color = VokeyTextSecondary,
                                        fontSize = 11.sp
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        spec.speakers.forEach { sp ->
                                            FilterChip(
                                                selected = settings.sherpaSpeakerId == sp.id,
                                                onClick = {
                                                    onUpdateSettings { it.copy(sherpaSpeakerId = sp.id) }
                                                },
                                                label = { Text(sp.label, fontSize = 10.sp) },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = VokeySecondary.copy(alpha = 0.22f),
                                                    selectedLabelColor = VokeySecondary,
                                                    containerColor = VokeySurface,
                                                    labelColor = VokeyTextSecondary
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (availableVoices.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Specific Installed Voice (Optional)",
                        color = VokeyTextSecondary,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onUpdateSettings { it.copy(selectedTtsVoiceName = "") } }
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = settings.selectedTtsVoiceName.isBlank(),
                            onClick = { onUpdateSettings { it.copy(selectedTtsVoiceName = "") } },
                            colors = RadioButtonDefaults.colors(selectedColor = VokeyPrimary)
                        )
                        Text(
                            text = "Auto (Best Female Hindi)",
                            color = VokeyTextPrimary,
                            fontSize = 13.sp
                        )
                    }
                    availableVoices.take(6).forEach { voice ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onUpdateSettings { it.copy(selectedTtsVoiceName = voice.name) } }
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.selectedTtsVoiceName == voice.name,
                                onClick = { onUpdateSettings { it.copy(selectedTtsVoiceName = voice.name) } },
                                colors = RadioButtonDefaults.colors(selectedColor = VokeyPrimary)
                            )
                            Text(
                                text = voice.label,
                                color = VokeyTextPrimary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                SettingsToggleRow(
                    title = "Offline Hinglish → Hindi Script (TTS)",
                    subtitle = "Bolne se pehle Hinglish text (e.g. 'han ji boss...') ko offline Devanagari ('हां जी बॉस...') mein badalta hai.",
                    checked = settings.autoTransliterateHinglishForTts,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(autoTransliterateHinglishForTts = checked) }
                    }
                )
                if (settings.autoTransliterateHinglishForTts) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = translitSampleInput,
                        onValueChange = { translitSampleInput = it },
                        label = { Text("Offline Translator Preview (Hinglish Input)") },
                        singleLine = true,
                        colors = vokeyTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val translitPreview = remember(translitSampleInput) {
                        HinglishToDevanagariTransliterator.transliterate(translitSampleInput)
                    }
                    Text(
                        text = "Devanagari Output: $translitPreview",
                        color = Color(0xFF34D399),
                        fontSize = 12.sp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { if (isTtsSpeaking) onStopTtsVoice() else onTestTtsVoice() },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, VokeySecondary.copy(alpha = 0.7f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeySecondary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isTtsSpeaking) "Stop Voice Test" else "Test Active Voice (${activePersona.shortLabel})")
                }

                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Prefer Offline Speech Recognition",
                            color = VokeyTextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Device par offline Hindi/English speech pack downloaded hone par hi ON karein.",
                            color = VokeyTextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = settings.preferOfflineSpeech,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(preferOfflineSpeech = checked) }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF04131D),
                            checkedTrackColor = VokeyPrimary
                        )
                    )
                }
            }

            // 4. Conversation mode
            SettingsCard(title = "Conversation Mode") {
                ConversationMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onUpdateSettings { it.copy(conversationMode = mode) } }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        RadioButton(
                            selected = settings.conversationMode == mode,
                            onClick = { onUpdateSettings { it.copy(conversationMode = mode) } },
                            colors = RadioButtonDefaults.colors(selectedColor = VokeyPrimary)
                        )
                        Column(modifier = Modifier.padding(top = 6.dp)) {
                            Text(
                                text = mode.label,
                                color = VokeyTextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = mode.description,
                                color = VokeyTextSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            // 5. Bluetooth audio preference
            SettingsCard(title = "Bluetooth Audio") {
                Text(
                    text = "${bluetoothStatus.label} • Profile: ${bluetoothStatus.profileLabel}",
                    color = if (bluetoothStatus.isConnected) Color(0xFF34D399) else VokeyTextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Use Bluetooth Headset Mic & Speaker",
                            color = VokeyTextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Bluetooth headphones connect hone par automatically mic input aur TTS output switch karein.",
                            color = VokeyTextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = settings.preferBluetoothAudio,
                        onCheckedChange = { checked ->
                            onUpdateSettings { it.copy(preferBluetoothAudio = checked) }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF04131D),
                            checkedTrackColor = VokeyPrimary
                        )
                    )
                }
                if (!hasBluetoothConnectPermission) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onRequestBluetoothPermission,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, VokeyPrimary.copy(alpha = 0.6f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Grant Bluetooth Connect Permission")
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = VokeyBorder)
                Spacer(modifier = Modifier.height(8.dp))
                SettingsToggleRow(
                    title = "Auto-Start Listening on Bluetooth Connect",
                    subtitle = "Selected Bluetooth headphone connect hone par agar listening OFF hai toh automatically start karein.",
                    checked = settings.autoStartOnBluetoothConnect,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(autoStartOnBluetoothConnect = checked) }
                        if (checked && !hasBluetoothConnectPermission) {
                            onRequestBluetoothPermission()
                        }
                    }
                )
                Spacer(modifier = Modifier.height(6.dp))
                SettingsToggleRow(
                    title = "Auto-Stop Listening on Bluetooth Disconnect",
                    subtitle = "Selected Bluetooth headphone disconnect hone par agar listening ON hai toh automatically band karein.",
                    checked = settings.autoStopOnBluetoothDisconnect,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(autoStopOnBluetoothDisconnect = checked) }
                        if (checked && !hasBluetoothConnectPermission) {
                            onRequestBluetoothPermission()
                        }
                    }
                )
                if (settings.autoStartOnBluetoothConnect || settings.autoStopOnBluetoothDisconnect) {
                    Spacer(modifier = Modifier.height(8.dp))
                    val targetLabel = when {
                        settings.autoStartBluetoothDeviceName.isNotBlank() &&
                            settings.autoStartBluetoothDeviceAddress.isNotBlank() ->
                            "${settings.autoStartBluetoothDeviceName} (${settings.autoStartBluetoothDeviceAddress})"
                        settings.autoStartBluetoothDeviceName.isNotBlank() ->
                            settings.autoStartBluetoothDeviceName
                        else -> "Any Bluetooth Headset"
                    }
                    Text(
                        text = "Target Device: $targetLabel",
                        color = VokeySecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            onRefreshBondedBluetoothDevices()
                            showBluetoothDevicePicker = true
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, VokeySecondary.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeySecondary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Select Particular Bluetooth Device", fontSize = 12.sp)
                    }
                    if (settings.autoStartOnBluetoothConnect && !hasOverlayPermission) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Note: Android 14/15 par background se mic auto-start karne ke liye Display Over Other Apps allow karein (warna tap-to-start notification aayegi).",
                            color = VokeyTextSecondary,
                            fontSize = 11.sp
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedButton(
                            onClick = onRequestOverlayPermission,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, VokeyPrimary.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Allow Background Auto-Start (Overlay)", fontSize = 12.sp)
                        }
                    }
                }
            }

            // 5B. Bluetooth Incoming Call Announcer
            SettingsCard(title = "Bluetooth Call Announcer (Incoming Calls)") {
                SettingsToggleRow(
                    title = "Announce Incoming Calls on Bluetooth",
                    subtitle = "Bluetooth headphone connected hone par hi caller name bolkar \"Uthana hai ya kaat dein?\" poochhegi. Kuch na bolne par kuch nahi karegi.",
                    checked = settings.enableCallAnnouncer,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(enableCallAnnouncer = checked) }
                    }
                )
                Spacer(modifier = Modifier.height(6.dp))
                SettingsToggleRow(
                    title = "Silence Ringtone During Announcement",
                    subtitle = "Call aate waqt ringtone mute rakhegi taaki Bluetooth par voice clear sunai de.",
                    checked = settings.silenceRingtoneOnCallAnnounce,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(silenceRingtoneOnCallAnnounce = checked) }
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (hasCallScreeningRole) {
                        "Call Screening Role: Active ✓"
                    } else {
                        "Call Screening Role: Not Set (Required for incoming call announcer)"
                    },
                    color = if (hasCallScreeningRole) Color(0xFF34D399) else Color(0xFFFBBF24),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                if (!hasCallScreeningRole) {
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = onRequestCallScreeningRole,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, VokeyPrimary.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Enable Call Screening Role")
                    }
                }
                if (!hasCallControlPermissions) {
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = onRequestCallControlPermissions,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, VokeySecondary.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeySecondary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Grant Contacts & Phone Control Permissions")
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Android 13-15 Note: Answer/Reject bolne par app TelecomManager ke saath MacroDroid broadcast (${AndroidAIToolExecutor.ACTION_CALL_DECISION_BROADCAST}, extra: decision=answer/reject) bhi bhejti hai.",
                    color = VokeyTextSecondary,
                    fontSize = 11.sp
                )
            }

            // 6. Battery optimization instructions
            SettingsCard(title = "Battery Optimization (Screen-Off Mode)") {
                val powerManager = remember {
                    context.getSystemService(Context.POWER_SERVICE) as PowerManager
                }
                val isUnrestricted = remember(context) {
                    runCatching { powerManager.isIgnoringBatteryOptimizations(context.packageName) }
                        .getOrDefault(false)
                }
                Text(
                    text = if (isUnrestricted) {
                        "Status: Unrestricted (Battery optimization disabled ✓)"
                    } else {
                        "Status: Optimized (Screen OFF stability ke liye Unrestricted karein)"
                    },
                    color = if (isUnrestricted) Color(0xFF34D399) else Color(0xFFFBBF24),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Screen OFF hone par microphone foreground service ko stable rakhne ke liye Android Battery Optimization ko \"Unrestricted\" par set karein:\n" +
                        "1. Niche button tap karke Battery settings kholein.\n" +
                        "2. RebyB Vokey select karein.\n" +
                        "3. \"Unrestricted\" / \"Don't optimize\" choose karein.",
                    color = VokeyTextSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                SettingsToggleRow(
                    title = "Offline Hinglish → Hindi Script (TTS)",
                    subtitle = "Bolne se pehle Hinglish text (e.g. 'han ji boss...') ko offline Devanagari ('हां जी बॉस...') mein badalta hai.",
                    checked = settings.autoTransliterateHinglishForTts,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(autoTransliterateHinglishForTts = checked) }
                    }
                )
                if (settings.autoTransliterateHinglishForTts) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = translitSampleInput,
                        onValueChange = { translitSampleInput = it },
                        label = { Text("Offline Translator Preview (Hinglish Input)") },
                        singleLine = true,
                        colors = vokeyTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val translitPreview = remember(translitSampleInput) {
                        HinglishToDevanagariTransliterator.transliterate(translitSampleInput)
                    }
                    Text(
                        text = "Devanagari Output: $translitPreview",
                        color = Color(0xFF34D399),
                        fontSize = 12.sp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        runCatching { context.startActivity(intent) }
                    },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, VokeyPrimary.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Open Battery Optimization Settings")
                }
            }

            Button(
                onClick = onBack,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = VokeyPrimary,
                    contentColor = Color(0xFF04131D)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Done", fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = VokeyTextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                color = VokeyTextSecondary,
                fontSize = 12.sp
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF04131D),
                checkedTrackColor = VokeyPrimary
            )
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = VokeySurface),
        border = BorderStroke(1.dp, VokeyBorder)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                color = VokeyPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun vokeyTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = VokeyTextPrimary,
    unfocusedTextColor = VokeyTextPrimary,
    focusedBorderColor = VokeyPrimary,
    unfocusedBorderColor = VokeyBorder,
    focusedLabelColor = VokeyPrimary,
    unfocusedLabelColor = VokeyTextSecondary,
    cursorColor = VokeyPrimary
)

@Composable
private fun vokeySliderColors() = SliderDefaults.colors(
    thumbColor = VokeyPrimary,
    activeTrackColor = VokeyPrimary,
    inactiveTrackColor = VokeySurfaceElevated
)
