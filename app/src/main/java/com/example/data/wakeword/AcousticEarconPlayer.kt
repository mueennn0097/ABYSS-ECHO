package com.example.data.wakeword

import android.media.AudioManager
import android.media.ToneGenerator
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AcousticEarconPlayer @Inject constructor() {

    private var toneGenerator: ToneGenerator? = null

    init {
        ensureInitialized()
    }

    @Synchronized
    private fun ensureInitialized() {
        if (toneGenerator != null) return
        toneGenerator = try {
            ToneGenerator(AudioManager.STREAM_NOTIFICATION, 45)
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun playWakeChime() {
        try {
            ensureInitialized()
            toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 45)
        } catch (_: Exception) {
            // Audio device busy or muted
        }
    }

    @Synchronized
    fun release() {
        try {
            toneGenerator?.release()
        } catch (_: Exception) {
        } finally {
            toneGenerator = null
        }
    }
}
