package com.rebyb.vokey

import android.app.Application
import com.rebyb.vokey.ai.AndroidAIToolExecutor
import com.rebyb.vokey.ai.ContactsHelper
import com.rebyb.vokey.ai.MemoryManager
import com.rebyb.vokey.ai.ToolGroupManager
import com.rebyb.vokey.audio.AudioManagerController
import com.rebyb.vokey.audio.BluetoothAudioManager
import com.rebyb.vokey.conversation.ConversationManager
import com.rebyb.vokey.settings.SettingsManager
import com.rebyb.vokey.wakeword.WakeWordModelManager

/**
 * Application-scoped container sharing persistent settings, conversation history,
 * long-term AI memory, contacts/tool groups, wake-word model state, and Bluetooth audio routing.
 */
class RebyBVokeyApp : Application() {

    lateinit var settingsManager: SettingsManager
        private set

    lateinit var conversationManager: ConversationManager
        private set

    lateinit var memoryManager: MemoryManager
        private set

    lateinit var contactsHelper: ContactsHelper
        private set

    lateinit var toolGroupManager: ToolGroupManager
        private set

    lateinit var wakeWordModelManager: WakeWordModelManager
        private set

    lateinit var audioManagerController: AudioManagerController
        private set

    lateinit var bluetoothAudioManager: BluetoothAudioManager
        private set

    lateinit var aiToolExecutor: AndroidAIToolExecutor
        private set

    override fun onCreate() {
        super.onCreate()
        settingsManager = SettingsManager(this)
        conversationManager = ConversationManager(this)
        memoryManager = MemoryManager(this)
        contactsHelper = ContactsHelper(this)
        toolGroupManager = ToolGroupManager(this)
        wakeWordModelManager = WakeWordModelManager(this)
        audioManagerController = AudioManagerController(this)
        bluetoothAudioManager = BluetoothAudioManager(this)
        bluetoothAudioManager.startMonitoring()
        aiToolExecutor = AndroidAIToolExecutor(
            context = this,
            memoryManager = memoryManager,
            bluetoothAudioManager = bluetoothAudioManager,
            contactsHelper = contactsHelper,
            toolGroupManager = toolGroupManager
        )
    }
}
