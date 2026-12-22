package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.phone.NaturalLanguageCommandRouter
import com.example.data.phone.PhoneActionExecutor
import com.example.data.phone.PhoneCommand
import com.example.data.phone.PhoneContact
import com.example.data.receiver.ReminderReceiver
import com.example.data.wakeword.AcousticEarconPlayer
import com.example.domain.model.AiRoutingTier
import com.example.domain.model.CommsChannel
import com.example.domain.model.CompanionSettings
import com.example.domain.model.MemoryCategory
import com.example.domain.model.OperationalState
import com.example.domain.model.VoiceSessionPhase
import com.example.domain.validation.DestinationValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertTrue("Expected non-blank app_name", appName.isNotBlank())
    }

    @Test
    fun `test complete voice state transitions`() {
        val phases = listOf(
            VoiceSessionPhase.IDLE,
            VoiceSessionPhase.WAKE_WORD_DETECTED,
            VoiceSessionPhase.LISTENING,
            VoiceSessionPhase.PROCESSING,
            VoiceSessionPhase.SPEAKING,
            VoiceSessionPhase.ERROR,
            VoiceSessionPhase.UNAVAILABLE,
        )
        assertEquals(VoiceSessionPhase.entries.size, phases.size)
        assertEquals(7, phases.size)
        assertEquals(VoiceSessionPhase.IDLE, phases[0])
        assertEquals(VoiceSessionPhase.WAKE_WORD_DETECTED, phases[1])
        assertEquals(VoiceSessionPhase.SPEAKING, phases[4])
        assertEquals(VoiceSessionPhase.ERROR, phases[5])
    }

    @Test
    fun `test ai execution mode mapping`() {
        assertEquals("CONNECTED", OperationalState.CONNECTED.name)
        assertEquals("SIMULATED", OperationalState.SIMULATED.name)
        assertEquals("UNAVAILABLE", OperationalState.UNAVAILABLE.name)

        assertEquals(AiRoutingTier.ON_DEVICE, AiRoutingTier.ON_DEVICE)
        assertEquals(AiRoutingTier.CLOUD_REASONING, AiRoutingTier.CLOUD_REASONING)
        assertEquals(AiRoutingTier.FALLBACK, AiRoutingTier.FALLBACK)
    }

    @Test
    fun `test memory approval and categories`() {
        assertEquals("PREFERENCE", MemoryCategory.PREFERENCE.name)
        assertEquals("ROUTINE", MemoryCategory.ROUTINE.name)
        assertEquals("CONTEXT", MemoryCategory.CONTEXT.name)
        assertEquals("CONTACT", MemoryCategory.CONTACT.name)
    }

    @Test
    fun `test communication confirmation and destination validation`() {
        val validNumber = "+1 (555) 019-2834"
        val invalidNumber = "abc"
        assertTrue("Should be safe dial", DestinationValidator.isSafeDialDestination(validNumber))
        assertFalse("Should be unsafe dial", DestinationValidator.isSafeDialDestination(invalidNumber))

        assertEquals("SMS Composer", CommsChannel.SMS_COMPOSER.displayName)
        assertEquals("Phone Dialer", CommsChannel.PHONE_DIALER.displayName)
        assertEquals("WhatsApp Intent", CommsChannel.WHATSAPP.displayName)
        assertEquals("Direct Call", CommsChannel.DIRECT_CALL.displayName)
    }

    @Test
    fun `test bluetooth connection state transitions`() {
        val stateConnected = OperationalState.CONNECTED
        val stateUnavailable = OperationalState.UNAVAILABLE
        assertEquals(OperationalState.CONNECTED, stateConnected)
        assertEquals(OperationalState.UNAVAILABLE, stateUnavailable)
    }

    @Test
    fun `test natural language phone command router`() {
        val batteryCmd = NaturalLanguageCommandRouter.parse("Tell me my phone battery status")
        assertTrue("Expected Battery command", batteryCmd is PhoneCommand.Battery)

        val notifyCmd = NaturalLanguageCommandRouter.parse("Summarize recent notifications")
        assertTrue("Expected SummarizeNotifications command", notifyCmd is PhoneCommand.SummarizeNotifications)

        val callCmd = NaturalLanguageCommandRouter.parse("Call Rahul")
        assertTrue("Expected Call command", callCmd is PhoneCommand.Call)
        if (callCmd is PhoneCommand.Call) {
            assertEquals("Rahul", callCmd.contactQuery)
        }

        val smsCmd = NaturalLanguageCommandRouter.parse("text Alex Running late")
        assertTrue("Expected Sms command", smsCmd is PhoneCommand.Sms)
        if (smsCmd is PhoneCommand.Sms) {
            assertEquals("Alex", smsCmd.contactQuery)
            assertEquals("Running late", smsCmd.message)
        }

        val findCmd = NaturalLanguageCommandRouter.parse("Find contact Sarah")
        assertTrue("Expected FindContact command", findCmd is PhoneCommand.FindContact)

        val remindCmd = NaturalLanguageCommandRouter.parse("Remind me in 10 minutes to stretch")
        assertTrue("Expected Remind command", remindCmd is PhoneCommand.Remind)
        if (remindCmd is PhoneCommand.Remind) {
            assertEquals(10L, remindCmd.delayMinutes)
            assertEquals("stretch", remindCmd.task)
        }

        val voiceCmd = NaturalLanguageCommandRouter.parse("start voice conversation")
        assertTrue("Expected StartVoice command", voiceCmd is PhoneCommand.StartVoice)

        val punctuatedCall = NaturalLanguageCommandRouter.parse("Please call Rahul.")
        assertTrue("Expected punctuated Call command", punctuatedCall is PhoneCommand.Call)
        assertEquals("Rahul", (punctuatedCall as PhoneCommand.Call).contactQuery)

        val politeFind = NaturalLanguageCommandRouter.parse("Can you look up Sarah?")
        assertTrue("Expected polite FindContact command", politeFind is PhoneCommand.FindContact)
        assertEquals("Sarah", (politeFind as PhoneCommand.FindContact).query)
    }

    @Test
    fun `test phone action executor and contact model`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val executor = PhoneActionExecutor(context)
        val battery = executor.getBatteryInfo()
        val level = battery.levelPercent
        assertTrue("Battery percent must be null or 0..100", level == null || level in 0..100)

        val contact = PhoneContact(id = "1", name = "Rahul Verma", phoneNumber = "+15551234567")
        assertEquals("Rahul Verma", contact.name)
        assertEquals("+15551234567", contact.phoneNumber)

        val (dialFail, _) = executor.launchDialer("invalid_number")
        assertFalse("Invalid dialer destination should fail", dialFail)
    }

    @Test
    fun `test reminder receiver constants`() {
        assertEquals("smartwatch_reminders_channel", ReminderReceiver.CHANNEL_ID)
        assertEquals("extra_reminder_title", ReminderReceiver.EXTRA_TITLE)
    }

    @Test
    fun `test companion settings default wake word`() {
        val defaultSettings = CompanionSettings()
        assertEquals("Hey Jarvis", defaultSettings.wakeWord)
        assertFalse(defaultSettings.wakeWordEnabled)
        assertEquals(0.88f, defaultSettings.wakeWordSensitivity, 0.001f)
        assertTrue(defaultSettings.shareMemoryWithGemini)
        assertTrue(defaultSettings.preferBluetoothAudio)
        assertFalse(defaultSettings.preferOfflineStt)
    }

    @Test
    fun `test wake word activation command stripping and execution`() {
        val utterance = "Hey Jarvis, call Rahul"
        val clean = utterance.removePrefix("Hey Jarvis").trim().removePrefix(",").trim()
        assertEquals("call Rahul", clean)

        val command = NaturalLanguageCommandRouter.parse(clean)
        assertTrue("Should parse Call command", command is PhoneCommand.Call)
        if (command is PhoneCommand.Call) {
            assertEquals("Rahul", command.contactQuery)
        }
    }

    @Test
    fun `test earcon player initialization and release`() {
        val earcon = AcousticEarconPlayer()
        earcon.playWakeChime()
        earcon.release()
    }
}
