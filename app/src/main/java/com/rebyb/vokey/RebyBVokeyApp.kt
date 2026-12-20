package com.rebyb.vokey

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.rebyb.vokey.ai.AndroidAIToolExecutor
import java.lang.ref.WeakReference
import com.rebyb.vokey.ai.ContactsHelper
import com.rebyb.vokey.ai.MemoryManager
import com.rebyb.vokey.ai.NotesAndTodoManager
import com.rebyb.vokey.ai.PersonaManager
import com.rebyb.vokey.ai.PersonaProfile
import com.rebyb.vokey.ai.ToolGroupManager
import com.rebyb.vokey.audio.AudioManagerController
import com.rebyb.vokey.audio.BluetoothAudioManager
import com.rebyb.vokey.audio.BluetoothAutoStartCoordinator
import com.rebyb.vokey.conversation.ConversationManager
import com.rebyb.vokey.settings.SettingsManager
import com.rebyb.vokey.speech.SherpaTtsModelManager
import com.rebyb.vokey.wakeword.SherpaWakeModelManager
import com.rebyb.vokey.wakeword.VoiceEnrollmentManager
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

    lateinit var notesAndTodoManager: NotesAndTodoManager
        private set

    lateinit var personaManager: PersonaManager
        private set

    lateinit var sherpaTtsModelManager: SherpaTtsModelManager
        private set

    lateinit var wakeWordModelManager: WakeWordModelManager
        private set

    lateinit var voiceEnrollmentManager: VoiceEnrollmentManager
        private set

    lateinit var sherpaWakeModelManager: SherpaWakeModelManager
        private set

    lateinit var audioManagerController: AudioManagerController
        private set

    lateinit var bluetoothAudioManager: BluetoothAudioManager
        private set

    lateinit var aiToolExecutor: AndroidAIToolExecutor
        private set

    @Volatile
    private var resumedActivityRef: WeakReference<Activity>? = null

    fun currentResumedActivity(): Activity? = resumedActivityRef?.get()

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                resumedActivityRef = WeakReference(activity)
            }

            override fun onActivityPaused(activity: Activity) {
                if (resumedActivityRef?.get() === activity) {
                    resumedActivityRef = null
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        settingsManager = SettingsManager(this)
        conversationManager = ConversationManager(this)
        memoryManager = MemoryManager(this)
        contactsHelper = ContactsHelper(this)
        toolGroupManager = ToolGroupManager(this)
        notesAndTodoManager = NotesAndTodoManager(this)
        personaManager = PersonaManager(this)
        sherpaTtsModelManager = SherpaTtsModelManager(this)
        wakeWordModelManager = WakeWordModelManager(this)
        voiceEnrollmentManager = VoiceEnrollmentManager(this)
        sherpaWakeModelManager = SherpaWakeModelManager(this)
        audioManagerController = AudioManagerController(this)
        bluetoothAudioManager = BluetoothAudioManager(this)
        bluetoothAudioManager.setOnDeviceConnectedListener { name, address ->
            BluetoothAutoStartCoordinator.onDeviceConnected(this, name, address)
        }
        bluetoothAudioManager.setOnDeviceDisconnectedListener { name, address ->
            BluetoothAutoStartCoordinator.onDeviceDisconnected(this, name, address)
        }
        bluetoothAudioManager.startMonitoring()
        aiToolExecutor = AndroidAIToolExecutor(
            context = this,
            memoryManager = memoryManager,
            bluetoothAudioManager = bluetoothAudioManager,
            contactsHelper = contactsHelper,
            toolGroupManager = toolGroupManager,
            notesAndTodoManager = notesAndTodoManager,
            personaManager = personaManager,
            onPersonaSwitched = { switched ->
                settingsManager.updateSettings {
                    it.copy(
                        speechPitch = switched.speechPitch,
                        speechRate = switched.speechRate
                    )
                }
            },
            settingsProvider = { settingsManager.settings.value }
        )
    }

    /**
     * Switches active AI persona and syncs its voice pitch/rate to assistant settings.
     */
    fun applyPersonaSelection(idOrQuery: String): PersonaProfile? {
        val selected = personaManager.selectPersona(idOrQuery) ?: return null
        settingsManager.updateSettings {
            it.copy(
                speechPitch = selected.speechPitch,
                speechRate = selected.speechRate
            )
        }
        return selected
    }
}
