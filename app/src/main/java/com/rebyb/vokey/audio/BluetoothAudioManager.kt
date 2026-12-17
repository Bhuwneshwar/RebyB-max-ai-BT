package com.rebyb.vokey.audio

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.rebyb.vokey.ui.BluetoothStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages Bluetooth headset detection, separate input/output device inspection,
 * modern communication-device routing (API 31+), SCO fallback (API < 31),
 * automatic connect/disconnect switching, and phone audio restoration.
 */
class BluetoothAudioManager(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _status = MutableStateFlow(BluetoothStatus())
    val status: StateFlow<BluetoothStatus> = _status.asStateFlow()

    private var onRouteChangedListener: ((BluetoothStatus) -> Unit)? = null
    private var commDeviceListener: AudioManager.OnCommunicationDeviceChangedListener? = null
    private var isStarted = false
    private var wantBluetoothRoute = false

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            handleDeviceTopologyChanged()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            handleDeviceTopologyChanged()
        }
    }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED -> handleDeviceTopologyChanged()
            }
        }
    }

    /**
     * Begins monitoring Bluetooth audio device connect/disconnect events.
     */
    fun startMonitoring() {
        if (isStarted) {
            refreshStatus()
            return
        }
        isStarted = true

        audioManager.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)

        val filter = IntentFilter().apply {
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
        }
        ContextCompat.registerReceiver(
            appContext,
            bluetoothReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val listener = AudioManager.OnCommunicationDeviceChangedListener {
                refreshStatus()
            }
            commDeviceListener = listener
            runCatching {
                audioManager.addOnCommunicationDeviceChangedListener(
                    appContext.mainExecutor,
                    listener
                )
            }
        }

        refreshStatus()
    }

    /**
     * Stops monitoring and restores normal phone audio routing.
     */
    fun stopMonitoring() {
        if (!isStarted) return
        isStarted = false

        runCatching { audioManager.unregisterAudioDeviceCallback(audioDeviceCallback) }
        runCatching { appContext.unregisterReceiver(bluetoothReceiver) }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            commDeviceListener?.let { listener ->
                runCatching { audioManager.removeOnCommunicationDeviceChangedListener(listener) }
            }
            commDeviceListener = null
        }

        restoreNormalAudioRoute()
    }

    /**
     * Registers a callback notified whenever Bluetooth connection or mic/speaker
     * capability changes.
     */
    fun setOnRoutingChangedListener(listener: ((BluetoothStatus) -> Unit)?) {
        onRouteChangedListener = listener
    }

    /**
     * Returns whether BLUETOOTH_CONNECT permission is granted (always true below API 31).
     */
    fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    /**
     * Queries AudioManager input/output devices (never assuming output implies mic)
     * and updates current BluetoothStatus.
     */
    fun refreshStatus(): BluetoothStatus {
        val inputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS) }
            .getOrDefault(emptyArray())
        val outputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }
            .getOrDefault(emptyArray())

        val btInput = inputs.firstOrNull { isBluetoothMicDevice(it) }
        val btCommOutput = outputs.firstOrNull { isBluetoothCommunicationDevice(it) }
        val btA2dpOutput = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        val btSpeaker = btCommOutput ?: btA2dpOutput

        val profile = when {
            btInput != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                btInput.type == AudioDeviceInfo.TYPE_BLE_HEADSET -> "LE Audio"
            btInput != null && btInput.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "HFP/SCO"
            btCommOutput != null -> "HFP/BLE"
            btA2dpOutput != null -> "A2DP Output"
            hasConnectedHeadsetProfile() -> "HFP Connected"
            else -> "None"
        }

        val commActive = isBluetoothCommunicationRouteCurrentlyActive()
        val deviceName = btInput?.productName?.toString()
            ?: btSpeaker?.productName?.toString()
            ?: connectedBluetoothDeviceName()

        val updated = BluetoothStatus(
            isConnected = btInput != null || btSpeaker != null || hasConnectedHeadsetProfile(),
            deviceName = deviceName,
            hasBluetoothMic = btInput != null,
            hasBluetoothSpeaker = btSpeaker != null,
            isCommunicationRouteActive = commActive,
            profileLabel = profile
        )
        _status.value = updated
        return updated
    }

    /**
     * Returns the preferred Bluetooth microphone AudioDeviceInfo when available and enabled.
     */
    fun preferredBluetoothMicDevice(preferBluetooth: Boolean): AudioDeviceInfo? {
        if (!preferBluetooth) return null
        val inputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS) }
            .getOrDefault(emptyArray())
        return inputs.firstOrNull { isBluetoothMicDevice(it) }
    }

    /**
     * Routes communication audio (both mic input and assistant voice output) through
     * a connected Bluetooth communication headset when available and preferred.
     * Restores normal phone routing when no Bluetooth mic/comm headset is available.
     */
    fun activateAssistantAudioRoute(preferBluetooth: Boolean): Boolean {
        wantBluetoothRoute = preferBluetooth
        val current = refreshStatus()
        if (!preferBluetooth || !current.hasBluetoothMic) {
            // Do not force SCO/communication mode when only A2DP output or phone mic is available
            restoreNormalAudioRoute(keepWantFlag = true)
            return false
        }

        var routed = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val commDevice = audioManager.availableCommunicationDevices.firstOrNull {
                isBluetoothCommunicationDevice(it)
            }
            if (commDevice != null) {
                runCatching {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    routed = audioManager.setCommunicationDevice(commDevice)
                }
            }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                audioManager.isBluetoothScoOn = true
                audioManager.startBluetoothSco()
                routed = true
            }
        }

        refreshStatus()
        return routed
    }

    /**
     * Restores default phone speaker/earpiece and phone microphone routing.
     */
    fun restoreNormalAudioRoute(keepWantFlag: Boolean = false) {
        if (!keepWantFlag) {
            wantBluetoothRoute = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.clearCommunicationDevice() }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                if (audioManager.isBluetoothScoOn) {
                    audioManager.isBluetoothScoOn = false
                }
                audioManager.stopBluetoothSco()
            }
        }
        runCatching { audioManager.mode = AudioManager.MODE_NORMAL }
        refreshStatus()
    }

    private fun handleDeviceTopologyChanged() {
        val previous = _status.value
        val latest = refreshStatus()

        if (wantBluetoothRoute) {
            if (latest.hasBluetoothMic && !latest.isCommunicationRouteActive) {
                activateAssistantAudioRoute(preferBluetooth = true)
            } else if (!latest.hasBluetoothMic && previous.hasBluetoothMic) {
                restoreNormalAudioRoute(keepWantFlag = true)
            }
        }

        if (previous.isConnected != latest.isConnected ||
            previous.hasBluetoothMic != latest.hasBluetoothMic ||
            previous.hasBluetoothSpeaker != latest.hasBluetoothSpeaker
        ) {
            onRouteChangedListener?.invoke(_status.value)
        }
    }

    private fun isBluetoothMicDevice(device: AudioDeviceInfo): Boolean {
        return device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                device.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
    }

    private fun isBluetoothCommunicationDevice(device: AudioDeviceInfo): Boolean {
        return device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                (device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    device.type == AudioDeviceInfo.TYPE_HEARING_AID))
    }

    private fun isBluetoothCommunicationRouteCurrentlyActive(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val active = runCatching { audioManager.communicationDevice }.getOrNull()
            active != null && isBluetoothCommunicationDevice(active)
        } else {
            @Suppress("DEPRECATION")
            audioManager.isBluetoothScoOn
        }
    }

    private fun hasConnectedHeadsetProfile(): Boolean {
        if (!hasBluetoothConnectPermission()) return false
        return try {
            val btManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter: BluetoothAdapter = btManager?.adapter ?: return false
            if (!adapter.isEnabled) return false
            adapter.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothProfile.STATE_CONNECTED ||
                adapter.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothProfile.STATE_CONNECTED
        } catch (_: SecurityException) {
            false
        }
    }

    @Suppress("MissingPermission")
    private fun connectedBluetoothDeviceName(): String? {
        if (!hasBluetoothConnectPermission()) return null
        return try {
            val btManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = btManager?.adapter ?: return null
            if (!adapter.isEnabled) return null
            adapter.bondedDevices?.firstOrNull()?.name
        } catch (_: SecurityException) {
            null
        }
    }
}
