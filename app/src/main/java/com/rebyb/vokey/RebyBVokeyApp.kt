package com.rebyb.vokey

import android.app.Application
import com.rebyb.vokey.audio.AudioManagerController
import com.rebyb.vokey.audio.BluetoothAudioManager
import com.rebyb.vokey.conversation.ConversationManager
import com.rebyb.vokey.settings.SettingsManager
import com.rebyb.vokey.wakeword.WakeWordModelManager

/**
 * Application-scoped container sharing persistent settings, conversation history,
 * wake-word model state, and Bluetooth audio routing between UI and Service.
 */
class RebyBVokeyApp : Application() {

    lateinit var settingsManager: SettingsManager
        private set

    lateinit var conversationManager: ConversationManager
        private set

    lateinit var wakeWordModelManager: WakeWordModelManager
        private set

    lateinit var audioManagerController: AudioManagerController
        private set

    lateinit var bluetoothAudioManager: BluetoothAudioManager
        private set

    override fun onCreate() {
        super.onCreate()
        settingsManager = SettingsManager(this)
        conversationManager = ConversationManager(this)
        wakeWordModelManager = WakeWordModelManager(this)
        audioManagerController = AudioManagerController(this)
        bluetoothAudioManager = BluetoothAudioManager(this)
        bluetoothAudioManager.startMonitoring()
    }
}
