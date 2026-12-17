package com.rebyb.vokey.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * Centralizes Android AudioAttributes and transient AudioFocus handling for
 * assistant TTS playback across phone speakers and Bluetooth headsets.
 */
class AudioManagerController(context: Context) {

    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var activeFocusRequest: AudioFocusRequest? = null

    /**
     * Builds AudioAttributes matching whether a bidirectional Bluetooth
     * communication route (HFP/SCO or BLE Headset) is active.
     */
    fun buildTtsAudioAttributes(useCommunicationRoute: Boolean): AudioAttributes {
        val usage = if (useCommunicationRoute) {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        } else {
            AudioAttributes.USAGE_ASSISTANT
        }
        return AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    /**
     * Requests transient ducking audio focus for assistant voice playback.
     */
    fun requestSpeechFocus(useCommunicationRoute: Boolean) {
        abandonSpeechFocus()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(buildTtsAudioAttributes(useCommunicationRoute))
            .setAcceptsDelayedFocusGain(false)
            .build()
        activeFocusRequest = request
        runCatching { audioManager.requestAudioFocus(request) }
    }

    /**
     * Releases any active speech audio focus request.
     */
    fun abandonSpeechFocus() {
        val request = activeFocusRequest ?: return
        activeFocusRequest = null
        runCatching { audioManager.abandonAudioFocusRequest(request) }
    }
}
