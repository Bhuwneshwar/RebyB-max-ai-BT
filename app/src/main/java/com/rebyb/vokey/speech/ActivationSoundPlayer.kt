package com.rebyb.vokey.speech

import android.media.AudioManager
import android.media.ToneGenerator

/**
 * Plays a brief local activation chime when the wake word is detected.
 */
object ActivationSoundPlayer {

    /**
     * Emits a short, non-blocking confirmation tone on the assistant/music stream.
     */
    fun playChime() {
        Thread {
            var generator: ToneGenerator? = null
            try {
                generator = ToneGenerator(AudioManager.STREAM_MUSIC, 65)
                generator.startTone(ToneGenerator.TONE_PROP_BEEP2, 160)
                Thread.sleep(190)
            } catch (_: Exception) {
                // Ignore on devices/states where ToneGenerator cannot initialize
            } finally {
                runCatching { generator?.release() }
            }
        }.start()
    }
}
