package com.rebyb.vokey.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rebyb.vokey.R
import com.rebyb.vokey.ai.PersonaProfile
import com.rebyb.vokey.ui.components.MicOrbAnimation
import com.rebyb.vokey.wakeword.WakeWordModelState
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Primary RebyB Vokey assistant screen showing status, microphone animation,
 * Bluetooth & AI connection indicators, controls, and conversation history.
 */
@Composable
fun AssistantScreen(
    status: AssistantStatus,
    isWakeWordStandby: Boolean,
    isInActiveConversation: Boolean,
    isForegroundServiceActive: Boolean,
    wakeWordModelState: WakeWordModelState,
    settings: AssistantSettings,
    personas: List<PersonaProfile>,
    activePersona: PersonaProfile,
    bluetoothStatus: BluetoothStatus,
    aiStatus: AiConnectionStatus,
    messages: List<ConversationMessage>,
    hasMicPermission: Boolean,
    hasNotificationPermission: Boolean,
    partialTranscript: String,
    speechError: String?,
    wakeDiagnostic: String? = null,
    rmsLevel: Float,
    onSelectPersona: (String) -> Unit,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    onTriggerCommandNow: () -> Unit,
    onDownloadWakeModel: () -> Unit,
    onImportWakeModelZip: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onDismissError: () -> Unit,
    onClearHistory: () -> Unit,
    onOpenNotesTodos: () -> Unit,
    onOpenBuiltInTools: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val isActive = status != AssistantStatus.SLEEPING
    var showPersonaPicker by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }

    BackHandler(enabled = showHistory) {
        showHistory = false
    }

    if (showHistory) {
        ConversationHistoryView(
            messages = messages,
            onClearHistory = onClearHistory,
            onClose = { showHistory = false }
        )
        return
    }

    if (showPersonaPicker) {
        AlertDialog(
            onDismissRequest = { showPersonaPicker = false },
            containerColor = VokeySurface,
            titleContentColor = VokeyTextPrimary,
            textContentColor = VokeyTextPrimary,
            title = { Text("Select AI Persona", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    personas.forEach { persona ->
                        val selected = persona.id == activePersona.id
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectPersona(persona.id)
                                    showPersonaPicker = false
                                },
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (selected) VokeyPrimary.copy(alpha = 0.14f) else VokeySurfaceElevated
                            ),
                            border = BorderStroke(1.dp, if (selected) VokeyPrimary else VokeyBorder)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = "${persona.name}${if (selected) " ✓" else ""}",
                                    color = if (selected) VokeyPrimary else VokeyTextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (persona.tagline.isNotBlank()) {
                                    Text(
                                        text = persona.tagline,
                                        color = VokeyTextSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPersonaPicker = false }) {
                    Text("Close", color = VokeySecondary)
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
        // Header stays pinned at the top so Settings is always accessible
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.hello_max_logo),
                    contentDescription = "Hello Max Logo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(11.dp))
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Hello Max",
                        color = VokeyTextPrimary,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Wake: \"${settings.wakeWord}\" • ${settings.conversationMode.label}",
                        color = VokeyTextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(onClick = onOpenSettings) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "Open Settings",
                    tint = VokeyPrimary
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
        ) {

        // Connection status pills (Bluetooth & AI)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatusPill(
                label = bluetoothStatus.label,
                dotColor = if (bluetoothStatus.isConnected) VokeySuccess else VokeyTextSecondary,
                modifier = Modifier.weight(1f),
                onClick = onOpenSettings
            )
            StatusPill(
                label = aiStatus.label,
                dotColor = if (aiStatus.isConfigured) VokeySuccess else VokeyWarning,
                modifier = Modifier.weight(1f),
                onClick = onOpenSettings
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Quick-access pills for Notes & Todos and Built-in Tools
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatusPill(
                label = "Notes & Todos",
                dotColor = VokeySecondary,
                modifier = Modifier.weight(1f),
                onClick = onOpenNotesTodos
            )
            StatusPill(
                label = "Built-in Tools",
                dotColor = VokeyPrimary,
                modifier = Modifier.weight(1f),
                onClick = onOpenBuiltInTools
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Quick 1-tap AI Persona pill
        StatusPill(
            label = "Persona: ${activePersona.name} • Tap to switch",
            dotColor = Color(0xFFF472B6),
            modifier = Modifier.fillMaxWidth(),
            onClick = { showPersonaPicker = true }
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Centerpiece microphone animation & status card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = VokeySurface),
            border = BorderStroke(1.dp, VokeyBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val statusColor = when (status) {
                    AssistantStatus.SLEEPING -> VokeyTextSecondary
                    AssistantStatus.LISTENING -> VokeyPrimary
                    AssistantStatus.THINKING -> VokeySecondary
                    AssistantStatus.SPEAKING -> VokeySuccess
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = statusColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = if (isForegroundServiceActive) {
                            "${status.label.uppercase(Locale.ROOT)} • SCREEN-OFF READY"
                        } else {
                            status.label.uppercase(Locale.ROOT)
                        },
                        color = statusColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                MicOrbAnimation(
                    status = status,
                    rmsLevel = rmsLevel,
                    onClick = {
                        when {
                            isWakeWordStandby || status == AssistantStatus.SPEAKING -> onTriggerCommandNow()
                            isActive -> onStopListening()
                            else -> onStartListening()
                        }
                    }
                )

                val orbHint = when {
                    status == AssistantStatus.LISTENING && partialTranscript.isNotBlank() -> "\"$partialTranscript\""
                    isWakeWordStandby -> "Wake-word standby: \"${settings.wakeWord}\" bolein (ya orb tap karein)"
                    status == AssistantStatus.SPEAKING -> "Bol rahi hoon... interrupt karne ke liye orb tap karein"
                    status == AssistantStatus.LISTENING && isInActiveConversation ->
                        "Continuous chat active • Boliye Boss (\"Max sleep\" to end)"
                    else -> status.hint
                }
                Text(
                    text = orbHint,
                    color = if (status == AssistantStatus.LISTENING && partialTranscript.isNotBlank()) {
                        VokeyPrimary
                    } else {
                        VokeyTextSecondary
                    },
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (!wakeDiagnostic.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    val matched = wakeDiagnostic.startsWith("Matched")
                    Text(
                        text = wakeDiagnostic,
                        color = if (matched) Color(0xFF34D399) else Color(0xFFFBBF24),
                        fontSize = 11.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onStartListening,
                        enabled = !isActive,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = VokeyPrimary,
                            contentColor = Color(0xFF04131D),
                            disabledContainerColor = VokeySurfaceElevated,
                            disabledContentColor = VokeyTextSecondary
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Start Listening",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        onClick = onStopListening,
                        enabled = isActive,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        border = BorderStroke(
                            1.dp,
                            if (isActive) VokeyDanger.copy(alpha = 0.7f) else VokeyBorder
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = VokeyDanger,
                            disabledContentColor = VokeyTextSecondary
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Stop Listening",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (!hasMicPermission) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = VokeyWarning.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, VokeyWarning.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Voice commands ke liye Microphone permission chahiye.",
                        color = VokeyTextPrimary,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = onRequestMicPermission,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, VokeyWarning),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyWarning),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("Allow Mic", fontSize = 12.sp)
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (!hasNotificationPermission) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = VokeyWarning.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, VokeyWarning.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Background mein service active rakhne aur status notification dikhane ke liye Notification permission allow karein.",
                        color = VokeyTextPrimary,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = onRequestNotificationPermission,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, VokeyWarning),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyWarning),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("Allow", fontSize = 12.sp)
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (wakeWordModelState !is WakeWordModelState.Ready) {
            WakeWordModelCard(
                modelState = wakeWordModelState,
                wakeWord = settings.wakeWord,
                onDownload = onDownloadWakeModel,
                onImportZip = onImportWakeModelZip
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (!speechError.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onDismissError),
                shape = RoundedCornerShape(14.dp),
                color = VokeyDanger.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, VokeyDanger.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = speechError,
                        color = VokeyTextPrimary,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (!hasMicPermission) {
                        Spacer(modifier = Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = onOpenAppSettings,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, VokeyDanger),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyDanger),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("Settings", fontSize = 12.sp)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Conversation History button (shifted off main front view)
        OutlinedButton(
            onClick = { showHistory = true },
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, VokeyBorder),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = VokeySurface,
                contentColor = VokeyTextPrimary
            )
        ) {
            Text(
                text = "Conversation History (${messages.size})",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
        }
        }
    }
}

@Composable
private fun ConversationHistoryView(
    messages: List<ConversationMessage>,
    onClearHistory: () -> Unit,
    onClose: () -> Unit
) {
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = VokeyTextPrimary
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Column {
                    Text(
                        text = "Conversation History",
                        color = VokeyTextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${messages.size} messages saved locally",
                        color = VokeyTextSecondary,
                        fontSize = 12.sp
                    )
                }
            }
            if (messages.isNotEmpty()) {
                IconButton(onClick = onClearHistory) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = "Clear conversation history",
                        tint = VokeyDanger
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (messages.isEmpty()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = VokeySurface),
                border = BorderStroke(1.dp, VokeyBorder)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "Namaste Boss!",
                            color = VokeyPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Abhi koi conversation nahi hai. Start Listening dabakar baat karein.",
                            color = VokeyTextSecondary,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                items(messages, key = { it.id }) { message ->
                    ConversationBubble(message = message)
                }
            }
        }
    }
}

@Composable
private fun WakeWordModelCard(
    modelState: WakeWordModelState,
    wakeWord: String,
    onDownload: () -> Unit,
    onImportZip: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = VokeySurface,
        border = BorderStroke(1.dp, VokeyPrimary.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            when (modelState) {
                is WakeWordModelState.NotInstalled -> {
                    Text(
                        text = "Offline wake-word \"$wakeWord\" ke liye Vosk model (~36 MB) download ya import karein.",
                        color = VokeyTextPrimary,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onDownload,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, VokeyPrimary),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text("Download Model", fontSize = 12.sp)
                        }
                        TextButton(onClick = onImportZip) {
                            Text("Import ZIP", color = VokeySecondary, fontSize = 12.sp)
                        }
                    }
                }

                is WakeWordModelState.Downloading -> {
                    Text(
                        text = "Offline wake-word model download ho raha hai: ${modelState.progressPercent}%",
                        color = VokeyTextPrimary,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { (modelState.progressPercent / 100f).coerceIn(0f, 1f) },
                        color = VokeyPrimary,
                        trackColor = VokeySurfaceElevated,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                is WakeWordModelState.Extracting -> {
                    Text(
                        text = "Offline wake-word model extract ho raha hai...",
                        color = VokeyTextPrimary,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        color = VokeySecondary,
                        trackColor = VokeySurfaceElevated,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                is WakeWordModelState.Error -> {
                    Text(
                        text = modelState.message,
                        color = VokeyDanger,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onDownload,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, VokeyPrimary),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = VokeyPrimary),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text("Retry Download", fontSize = 12.sp)
                        }
                        TextButton(onClick = onImportZip) {
                            Text("Import ZIP", color = VokeySecondary, fontSize = 12.sp)
                        }
                    }
                }

                is WakeWordModelState.Ready -> Unit
            }
        }
    }
}

@Composable
private fun StatusPill(
    label: String,
    dotColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = VokeySurface,
        border = BorderStroke(1.dp, VokeyBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = label,
                color = VokeyTextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ConversationBubble(message: ConversationMessage) {
    val isUser = message.role == MessageRole.USER
    val timeFormat = remember { SimpleDateFormat("hh:mm a", Locale.getDefault()) }
    val formattedTime = remember(message.timestampMillis) {
        timeFormat.format(Date(message.timestampMillis))
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.88f),
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isUser) 16.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 16.dp
            ),
            color = if (isUser) VokeySurfaceElevated else VokeySurface,
            border = BorderStroke(
                1.dp,
                if (isUser) VokeyPrimary.copy(alpha = 0.4f) else VokeyBorder
            )
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isUser) "Boss" else "Hello Max",
                        color = if (isUser) VokeyPrimary else VokeySecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = formattedTime,
                        color = VokeyTextSecondary,
                        fontSize = 11.sp
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = message.text,
                    color = VokeyTextPrimary,
                    fontSize = 14.sp
                )
            }
        }
    }
}
