package com.rebyb.vokey.audio

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.rebyb.vokey.MainActivity
import com.rebyb.vokey.R
import com.rebyb.vokey.RebyBVokeyApp
import com.rebyb.vokey.service.VoiceAssistantService

/**
 * Pure Kotlin matching and debounce logic for Bluetooth headphone auto-start (JVM test-safe).
 */
object BluetoothDeviceMatcher {

    const val DEFAULT_DEBOUNCE_MS = 3500L

    /**
     * Returns true when [connectedAddress] / [connectedName] matches the configured target device,
     * or when no specific target device was chosen (empty target means any Bluetooth headset).
     */
    fun matchesTargetDevice(
        targetAddress: String,
        targetName: String,
        connectedAddress: String,
        connectedName: String
    ): Boolean {
        val cleanTargetAddr = targetAddress.trim()
        val cleanTargetName = targetName.trim()
        if (cleanTargetAddr.isEmpty() && cleanTargetName.isEmpty()) {
            return true
        }

        val cleanConnAddr = connectedAddress.trim()
        if (cleanTargetAddr.isNotEmpty() && cleanConnAddr.isNotEmpty()) {
            return cleanTargetAddr.equals(cleanConnAddr, ignoreCase = true)
        }

        val cleanConnName = connectedName.trim()
        if (cleanTargetName.isNotEmpty() && cleanConnName.isNotEmpty()) {
            return cleanTargetName.equals(cleanConnName, ignoreCase = true)
        }

        return false
    }

    /**
     * Evaluates all preconditions for auto-starting voice listening on Bluetooth connect.
     */
    fun shouldAutoStart(
        autoStartEnabled: Boolean,
        isServiceCurrentlyRunning: Boolean,
        targetAddress: String,
        targetName: String,
        connectedAddress: String,
        connectedName: String,
        nowMs: Long,
        lastTriggerMs: Long,
        debounceMs: Long = DEFAULT_DEBOUNCE_MS
    ): Boolean {
        if (!autoStartEnabled || isServiceCurrentlyRunning) return false
        if (lastTriggerMs > 0L && (nowMs - lastTriggerMs) < debounceMs) return false
        return matchesTargetDevice(
            targetAddress = targetAddress,
            targetName = targetName,
            connectedAddress = connectedAddress,
            connectedName = connectedName
        )
    }

    /**
     * Evaluates all preconditions for auto-stopping voice listening on Bluetooth disconnect.
     */
    fun shouldAutoStop(
        autoStopEnabled: Boolean,
        isServiceCurrentlyRunning: Boolean,
        targetAddress: String,
        targetName: String,
        disconnectedAddress: String,
        disconnectedName: String
    ): Boolean {
        if (!autoStopEnabled || !isServiceCurrentlyRunning) return false
        return matchesTargetDevice(
            targetAddress = targetAddress,
            targetName = targetName,
            connectedAddress = disconnectedAddress,
            connectedName = disconnectedName
        )
    }
}

/**
 * Coordinates auto-starting [VoiceAssistantService] when a selected Bluetooth headphone
 * connects while listening is currently OFF, with an Android 14/15 notification fallback.
 */
object BluetoothAutoStartCoordinator {

    private const val CHANNEL_ID = "rebyb_vokey_bt_autostart"
    private const val NOTIFICATION_ID = 1003
    const val EXTRA_AUTO_START_LISTENING = "extra_auto_start_listening"

    @Volatile
    private var lastAttemptMs: Long = 0L

    @Synchronized
    fun onDeviceConnected(
        context: Context,
        deviceName: String,
        deviceAddress: String
    ) {
        val appContext = context.applicationContext
        val app = appContext as? RebyBVokeyApp ?: return
        val settings = app.settingsManager.settings.value

        val now = System.currentTimeMillis()
        val shouldStart = BluetoothDeviceMatcher.shouldAutoStart(
            autoStartEnabled = settings.autoStartOnBluetoothConnect,
            isServiceCurrentlyRunning = VoiceAssistantService.isServiceActive,
            targetAddress = settings.autoStartBluetoothDeviceAddress,
            targetName = settings.autoStartBluetoothDeviceName,
            connectedAddress = deviceAddress,
            connectedName = deviceName,
            nowMs = now,
            lastTriggerMs = lastAttemptMs
        )
        if (!shouldStart) return

        val hasMic = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) return

        lastAttemptMs = now
        val displayLabel = deviceName.trim()
            .ifEmpty { settings.autoStartBluetoothDeviceName.trim() }
            .ifEmpty { deviceAddress.trim() }
            .ifEmpty { "Bluetooth Headset" }

        val intent = VoiceAssistantService.autoStartFromBluetoothIntent(
            context = appContext,
            deviceLabel = displayLabel
        )
        val started = runCatching {
            ContextCompat.startForegroundService(appContext, intent)
            true
        }.getOrDefault(false)

        if (!started) {
            postTapToStartNotification(appContext, displayLabel)
        }
    }

    @Synchronized
    fun onDeviceDisconnected(
        context: Context,
        deviceName: String,
        deviceAddress: String
    ) {
        val appContext = context.applicationContext
        val app = appContext as? RebyBVokeyApp ?: return
        val settings = app.settingsManager.settings.value

        val matchesTarget = BluetoothDeviceMatcher.matchesTargetDevice(
            targetAddress = settings.autoStartBluetoothDeviceAddress,
            targetName = settings.autoStartBluetoothDeviceName,
            connectedAddress = deviceAddress,
            connectedName = deviceName
        )
        if (matchesTarget) {
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            runCatching { nm?.cancel(NOTIFICATION_ID) }
        }

        val shouldStop = BluetoothDeviceMatcher.shouldAutoStop(
            autoStopEnabled = settings.autoStopOnBluetoothDisconnect,
            isServiceCurrentlyRunning = VoiceAssistantService.isServiceActive,
            targetAddress = settings.autoStartBluetoothDeviceAddress,
            targetName = settings.autoStartBluetoothDeviceName,
            disconnectedAddress = deviceAddress,
            disconnectedName = deviceName
        )
        if (!shouldStop) return

        runCatching {
            appContext.startService(VoiceAssistantService.stopIntent(appContext))
        }
    }

    /**
     * Posts a clickable notification when Android 14/15 restricts background microphone
     * foreground service launch so the user can start listening in one tap.
     */
    fun postTapToStartNotification(context: Context, deviceLabel: String) {
        val appContext = context.applicationContext
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Bluetooth Auto-Start Prompts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Tap-to-start listening notification when Bluetooth connects in background."
        }
        runCatching { nm.createNotificationChannel(channel) }

        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_AUTO_START_LISTENING, true)
        }
        val pending = PendingIntent.getActivity(
            appContext,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("$deviceLabel connected")
            .setContentText("Tap to start RebyB Vokey listening.")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, notif) }
    }
}

/**
 * Manifest-registered receiver for Bluetooth headset/A2DP/ACL connection events.
 */
class BluetoothAutoStartReceiver : BroadcastReceiver() {

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

        val app = context.applicationContext as? RebyBVokeyApp
        val settings = app?.settingsManager?.settings?.value
        val hasSpecificTarget = settings != null &&
            (settings.autoStartBluetoothDeviceAddress.isNotBlank() ||
                settings.autoStartBluetoothDeviceName.isNotBlank())
        val isAudioDevice = runCatching {
            device?.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO
        }.getOrDefault(false)

        val isConnectedEvent = when (action) {
            BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == BluetoothProfile.STATE_CONNECTED
            }

            BluetoothDevice.ACTION_ACL_CONNECTED -> hasSpecificTarget || isAudioDevice
            else -> false
        }

        val isDisconnectedEvent = when (action) {
            BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == BluetoothProfile.STATE_DISCONNECTED &&
                    app?.bluetoothAudioManager?.refreshStatus()?.isConnected == false
            }

            BluetoothDevice.ACTION_ACL_DISCONNECTED -> hasSpecificTarget || isAudioDevice
            else -> false
        }

        if ((!isConnectedEvent && !isDisconnectedEvent) || device == null) return

        val hasBtConnect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val name = if (hasBtConnect) {
            runCatching { device.name?.trim().orEmpty() }.getOrDefault("")
        } else {
            ""
        }
        val address = device.address?.trim().orEmpty()

        if (isConnectedEvent) {
            BluetoothAutoStartCoordinator.onDeviceConnected(
                context = context,
                deviceName = name,
                deviceAddress = address
            )
        } else if (isDisconnectedEvent) {
            BluetoothAutoStartCoordinator.onDeviceDisconnected(
                context = context,
                deviceName = name,
                deviceAddress = address
            )
        }
    }
}
