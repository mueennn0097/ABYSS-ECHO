package com.example

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SecureSettingsStore
import com.example.data.voice.AndroidVoiceEngine
import com.example.data.wakeword.AcousticEarconPlayer
import com.example.data.wakeword.OpenWakeWordLiteRtEngine
import com.example.data.wakeword.WakeWordEngine
import com.example.data.wakeword.WakeWordModelStore
import com.example.ui.screens.voice.VoiceAssistantViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Automated JVM / Robolectric validation suite for Hey Jarvis wake-word lifecycle,
 * command prefix stripping, preference migration, and voice engine callbacks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WakeWordValidationTest {

    @Test
    fun `stripWakeWordPrefix handles case punctuation greetings and custom words`() {
        assertEquals(
            "call Rahul",
            VoiceAssistantViewModel.stripWakeWordPrefix("Hey Jarvis, call Rahul", "Hey Jarvis"),
        )
        assertEquals(
            "call Rahul",
            VoiceAssistantViewModel.stripWakeWordPrefix("hey jarvis call Rahul", "Hey Jarvis"),
        )
        assertEquals(
            "battery status",
            VoiceAssistantViewModel.stripWakeWordPrefix("HEY JARVIS: battery status", "Hey Jarvis"),
        )
        assertEquals(
            "text Alex Running late",
            VoiceAssistantViewModel.stripWakeWordPrefix("Okay Hey Jarvis, text Alex Running late", "Hey Jarvis"),
        )
        assertEquals(
            "remind me in 5 minutes to drink water",
            VoiceAssistantViewModel.stripWakeWordPrefix("jarvis - remind me in 5 minutes to drink water", "Hey Jarvis"),
        )
        assertEquals(
            "",
            VoiceAssistantViewModel.stripWakeWordPrefix("Hey Jarvis,", "Hey Jarvis"),
        )
        assertEquals(
            "battery status",
            VoiceAssistantViewModel.stripWakeWordPrefix("ok jarvis, battery status", "Jarvis"),
        )
        // Must not strip partial prefix inside another word
        assertEquals(
            "Jarvisly is nice",
            VoiceAssistantViewModel.stripWakeWordPrefix("Jarvisly is nice", "Jarvis"),
        )
    }

    @Test
    fun `legacy stored mueennn preference migrates cleanly to Hey Jarvis`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("smartwatch_ai_secure_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString("custom_wake_word", "Mueennn").commit()

        val settingsStore = SecureSettingsStore(context)
        assertEquals("Hey Jarvis", settingsStore.settings.value.wakeWord)
        assertEquals("Hey Jarvis", prefs.getString("custom_wake_word", ""))
    }

    @Test
    fun `wake word engine reports error cleanly without mic permission and handles idle lifecycle`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settingsStore = SecureSettingsStore(context)
        val earcon = AcousticEarconPlayer()
        val liteRtEngine = OpenWakeWordLiteRtEngine(WakeWordModelStore(context))
        val btRouter = com.example.data.audio.BluetoothAudioRouter(context)
        val engine = WakeWordEngine(context, earcon, settingsStore, liteRtEngine, btRouter)

        val (started, msg) = engine.startDetection()
        assertFalse("Should not start without RECORD_AUDIO permission", started)
        assertTrue("Error message should mention microphone permission", msg.contains("permission", ignoreCase = true))
        assertNotNull("lastError should be populated on start failure", engine.lastError.value)
        assertFalse(engine.isListening.value)

        // Calling pause/resume/stop when idle must be safe no-ops
        engine.pauseForCommand()
        engine.resumeAfterCommand()
        engine.stopDetection()
        engine.release()
        btRouter.release()
    }

    @Test
    fun `android voice engine invokes onComplete when tts is not initialized`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settingsStore = SecureSettingsStore(context)
        val btRouter = com.example.data.audio.BluetoothAudioRouter(context)
        val connMonitor = com.example.data.network.ConnectivityMonitor(context)
        val voiceEngine = AndroidVoiceEngine(context, btRouter, settingsStore, connMonitor)
        var completed = false

        voiceEngine.speak("Hello") {
            completed = true
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue(
            "onComplete must fire even when TTS is uninitialized so wake-word resumes",
            completed,
        )
        voiceEngine.release()
        btRouter.release()
        connMonitor.release()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `legacy offline stt and 0_75 sensitivity migrate once to high accuracy defaults`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("smartwatch_ai_secure_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .remove("audio_accuracy_migrated_v2")
            .putBoolean("prefer_offline_stt", true)
            .putFloat("wake_word_sensitivity", 0.75f)
            .commit()

        val settingsStore = SecureSettingsStore(context)
        assertFalse(settingsStore.settings.value.preferOfflineStt)
        assertEquals(0.88f, settingsStore.settings.value.wakeWordSensitivity, 0.001f)
    }

    @Test
    fun `wake triggered startListening synchronously moves to WAKE_WORD_DETECTED without async race`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settingsStore = SecureSettingsStore(context)
        val btRouter = com.example.data.audio.BluetoothAudioRouter(context)
        val connMonitor = com.example.data.network.ConnectivityMonitor(context)
        val voiceEngine = AndroidVoiceEngine(context, btRouter, settingsStore, connMonitor)

        // Ensure sync execution on main thread does not drop fromWakeWord=true status or keep stale state
        voiceEngine.markWakeWordDetected("Hey Jarvis")
        assertEquals(
            com.example.domain.model.VoiceSessionPhase.WAKE_WORD_DETECTED,
            voiceEngine.phase.value,
        )

        voiceEngine.startListening(
            onFinalResult = {},
            onError = { _, _ -> },
            fromWakeWord = true,
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val phaseAfterStart = voiceEngine.phase.value
        assertTrue(
            "Expected WAKE_WORD_DETECTED/LISTENING/UNAVAILABLE depending on host STT availability, got $phaseAfterStart",
            phaseAfterStart == com.example.domain.model.VoiceSessionPhase.WAKE_WORD_DETECTED ||
                phaseAfterStart == com.example.domain.model.VoiceSessionPhase.LISTENING ||
                phaseAfterStart == com.example.domain.model.VoiceSessionPhase.UNAVAILABLE,
        )

        voiceEngine.release()
        btRouter.release()
        connMonitor.release()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `instant partial command detection triggers for Hey Jarvis open YouTube without truncating unfinished speech`() {
        assertTrue(AndroidVoiceEngine.isKnownInstantPartialCommand("Hey Jarvis open YouTube"))
        assertTrue(AndroidVoiceEngine.isKnownInstantPartialCommand("open youtube"))
        assertTrue(AndroidVoiceEngine.isKnownInstantPartialCommand("Hey Jarvis, launch settings"))
        assertTrue(AndroidVoiceEngine.isKnownInstantPartialCommand("battery status"))

        assertFalse(AndroidVoiceEngine.isKnownInstantPartialCommand("Hey Jarvis"))
        assertFalse(AndroidVoiceEngine.isKnownInstantPartialCommand("open"))
        assertFalse(AndroidVoiceEngine.isKnownInstantPartialCommand("call Rahul"))
        assertFalse(AndroidVoiceEngine.isKnownInstantPartialCommand("explain quantum mechanics"))
    }

    @Test
    fun `pcm16 little endian encoding preserves signed samples accurately for audio pipe handoff`() {
        val samples = shortArrayOf(0, 1, -1, 32767, -32768)
        val encoded = ByteArray(10)
        val len = WakeWordEngine.encodePcm16Le(samples, samples.size, encoded)
        assertEquals(10, len)
        assertEquals(0x00.toByte(), encoded[0])
        assertEquals(0x00.toByte(), encoded[1])
        assertEquals(0x01.toByte(), encoded[2])
        assertEquals(0x00.toByte(), encoded[3])
        assertEquals(0xFF.toByte(), encoded[4])
        assertEquals(0xFF.toByte(), encoded[5])
        assertEquals(0xFF.toByte(), encoded[6])
        assertEquals(0x7F.toByte(), encoded[7])
        assertEquals(0x00.toByte(), encoded[8])
        assertEquals(0x80.toByte(), encoded[9])
    }
}
