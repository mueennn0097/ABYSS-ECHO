package com.example

import android.content.Context
import android.net.ConnectivityManager
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.CompanionOrchestrator
import com.example.data.ai.GeminiAiClient
import com.example.data.local.CompanionDatabase
import com.example.data.local.MemoryEntryEntity
import com.example.data.local.SecureSettingsStore
import com.example.data.memory.LocalMemoryRetriever
import com.example.data.network.ConnectivityMonitor
import com.example.data.phone.DeviceContactsManager
import com.example.data.phone.NaturalLanguageCommandRouter
import com.example.data.phone.PhoneActionExecutor
import com.example.data.phone.PhoneCommand
import com.example.data.reminder.ReminderScheduler
import com.example.data.security.KeystoreCryptoManager
import com.example.data.wakeword.WakeWordModelState
import com.example.data.wakeword.WakeWordModelStatus
import com.example.data.wakeword.resolveWakeWordModelStatus
import com.example.domain.model.ConnectivityLevel
import com.example.domain.model.MemoryCategory
import com.example.domain.validation.DestinationValidator
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MasterArchitectureVerificationTest {

    @Test
    fun `offline internet message matches exact specification and connectivity monitor detects offline state`() = runTest {
        assertEquals(
            "Your internet connection is off. Please turn on mobile data or Wi-Fi to use AI.",
            ConnectivityMonitor.OFFLINE_AI_MESSAGE,
        )

        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        Shadows.shadowOf(cm).setDefaultNetworkActive(false)
        @Suppress("DEPRECATION")
        Shadows.shadowOf(cm).setActiveNetworkInfo(null)

        val monitor = ConnectivityMonitor(context)
        val snap = monitor.verifyUsableInternet()
        assertFalse("Usable internet should be false when active network is absent", snap.hasUsableInternet)
        assertEquals(ConnectivityLevel.NO_NETWORK, snap.level)
        monitor.release()
    }

    @Test
    fun `natural language command router handles multi-word SMS, recipient-only message, and hours reminders`() {
        val multiWordSms = NaturalLanguageCommandRouter.parse("text John Doe saying Hello I am on my way")
        assertTrue(multiWordSms is PhoneCommand.Sms)
        if (multiWordSms is PhoneCommand.Sms) {
            assertEquals("John Doe", multiWordSms.contactQuery)
            assertEquals("Hello I am on my way", multiWordSms.message)
        }

        val colonSms = NaturalLanguageCommandRouter.parse("message Sarah Miller: Let's meet at 5pm")
        assertTrue(colonSms is PhoneCommand.Sms)
        if (colonSms is PhoneCommand.Sms) {
            assertEquals("Sarah Miller", colonSms.contactQuery)
            assertEquals("Let's meet at 5pm", colonSms.message)
        }

        val bareMessage = NaturalLanguageCommandRouter.parse("message Rahul")
        assertTrue("Recipient-only message should parse cleanly", bareMessage is PhoneCommand.Sms)
        if (bareMessage is PhoneCommand.Sms) {
            assertEquals("Rahul", bareMessage.contactQuery)
            assertEquals("", bareMessage.message)
        }

        val hoursReminder = NaturalLanguageCommandRouter.parse("REMIND ME IN 2 HOURS TO CHECK THE OVEN")
        assertTrue(hoursReminder is PhoneCommand.Remind)
        if (hoursReminder is PhoneCommand.Remind) {
            assertEquals(120L, hoursReminder.delayMinutes)
            assertEquals("CHECK THE OVEN", hoursReminder.task)
        }
    }

    @Test
    fun `wake word status resolves BackboneUnavailable and RuntimeError to ERROR instead of missing model`() {
        val bbErr = resolveWakeWordModelStatus(WakeWordModelState.BackboneUnavailable("missing mel"), false)
        assertEquals(WakeWordModelStatus.ERROR, bbErr)
        assertEquals("Runtime error", bbErr.displayLabel)

        val rtErr = resolveWakeWordModelStatus(WakeWordModelState.RuntimeError("audio fault"), true)
        assertEquals(WakeWordModelStatus.ERROR, rtErr)
    }

    @Test
    fun `destination validator accepts valid phone numbers and rejects letters or injection strings`() {
        assertTrue(DestinationValidator.isSafeDialDestination("+1 (555) 234-5678"))
        assertTrue(DestinationValidator.isSafeDialDestination("9876543210"))
        assertFalse(DestinationValidator.isSafeDialDestination("12"))
        assertFalse(DestinationValidator.isSafeDialDestination("tel:12345;reboot"))
        assertFalse(DestinationValidator.isSafeDialDestination("not-a-number"))
    }

    @Test
    fun `room database migration 1 to 2 preserves existing v1 records and adds reminders table`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_test_${System.currentTimeMillis()}.db"

        // Create version 1 database manually
        val v1Helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE `memory_entries` (`id` TEXT NOT NULL, `category` TEXT NOT NULL, `key` TEXT NOT NULL, `encryptedValue` TEXT NOT NULL, `pinned` INTEGER NOT NULL, `sourceState` TEXT NOT NULL, `updatedAtMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE `watch_notifications` (`id` TEXT NOT NULL, `appName` TEXT NOT NULL, `title` TEXT NOT NULL, `body` TEXT NOT NULL, `priority` TEXT NOT NULL, `timestampMs` INTEGER NOT NULL, `isRead` INTEGER NOT NULL, `forwardedToWatch` INTEGER NOT NULL, `sourceState` TEXT NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE `assistant_messages` (`id` TEXT NOT NULL, `role` TEXT NOT NULL, `text` TEXT NOT NULL, `timestampMs` INTEGER NOT NULL, `state` TEXT NOT NULL, `reasoningTier` TEXT, `latencyMs` INTEGER, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE `comms_audit_log` (`id` TEXT NOT NULL, `channel` TEXT NOT NULL, `recipientName` TEXT NOT NULL, `destination` TEXT NOT NULL, `messageBody` TEXT NOT NULL, `confirmedByUser` INTEGER NOT NULL, `outcomeState` TEXT NOT NULL, `statusNote` TEXT NOT NULL, `timestampMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("INSERT INTO `memory_entries` VALUES ('m1', 'PREFERENCE', 'drink', 'plain_espresso', 1, 'CONNECTED', 1000)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        v1Helper.writableDatabase.close()

        // Open with Room v2 + MIGRATION_1_2
        val migratedDb = Room.databaseBuilder(context, CompanionDatabase::class.java, dbName)
            .addMigrations(CompanionDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()

        val preserved = migratedDb.memoryDao().getAllSnapshot()
        assertEquals(1, preserved.size)
        assertEquals("drink", preserved.first().key)

        // Verify reminders table works
        migratedDb.reminderDao().upsert(
            com.example.data.local.ReminderEntity(
                id = "r1",
                title = "Hydrate",
                message = "Reminder: Hydrate",
                triggerAtMs = 999_999L,
                isActive = true,
                isTriggered = false,
                createdAtMs = 123L,
            ),
        )
        val activeReminders = migratedDb.reminderDao().getActiveReminders()
        assertEquals(1, activeReminders.size)
        assertEquals("Hydrate", activeReminders.first().title)

        migratedDb.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun `local memory retriever injects only relevant or pinned entries and caps volume`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val crypto = object : KeystoreCryptoManager() {
            override fun encryptResult(plainText: String): Result<String> = Result.success("enc:$plainText")
            override fun decryptResult(payload: String): Result<String> =
                Result.success(payload.removePrefix("enc:"))
        }

        db.memoryDao().upsertAll(
            listOf(
                MemoryEntryEntity(
                    id = "1",
                    category = MemoryCategory.PREFERENCE.name,
                    key = "coffee_order",
                    encryptedValue = crypto.encrypt("Oat milk flat white in the morning"),
                    pinned = false,
                    sourceState = "CONNECTED",
                    updatedAtMs = System.currentTimeMillis(),
                ),
                MemoryEntryEntity(
                    id = "2",
                    category = MemoryCategory.CONTEXT.name,
                    key = "wifi_password",
                    encryptedValue = crypto.encrypt("SuperSecretGuestPass999"),
                    pinned = false,
                    sourceState = "CONNECTED",
                    updatedAtMs = System.currentTimeMillis(),
                ),
                MemoryEntryEntity(
                    id = "3",
                    category = MemoryCategory.ROUTINE.name,
                    key = "name",
                    encryptedValue = crypto.encrypt("User prefers short answers"),
                    pinned = true,
                    sourceState = "CONNECTED",
                    updatedAtMs = System.currentTimeMillis(),
                ),
            ),
        )

        val retriever = LocalMemoryRetriever(db.memoryDao(), crypto)
        val results = retriever.retrieveRelevantMemories("What coffee order do I like?")

        assertEquals(2, results.size)
        assertTrue(results.any { it.key == "coffee_order" })
        assertTrue(results.any { it.key == "name" })
        assertFalse("Unrelated unpinned private memory must NOT be included", results.any { it.key == "wifi_password" })

        db.close()
    }

    @Test
    fun `companion orchestrator returns exact offline message for cloud queries and executes local reminders offline`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        Shadows.shadowOf(cm).setDefaultNetworkActive(false)
        @Suppress("DEPRECATION")
        Shadows.shadowOf(cm).setActiveNetworkInfo(null)

        val db = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val crypto = KeystoreCryptoManager()
        val settingsStore = SecureSettingsStore(context)
        val connMonitor = ConnectivityMonitor(context)
        val orchestrator = CompanionOrchestrator(
            messageDao = db.assistantMessageDao(),
            memoryDao = db.memoryDao(),
            notificationDao = db.notificationDao(),
            crypto = crypto,
            settingsStore = settingsStore,
            connectivityMonitor = connMonitor,
            memoryRetriever = LocalMemoryRetriever(db.memoryDao(), crypto),
            geminiClient = GeminiAiClient(),
            contactsManager = DeviceContactsManager(context),
            phoneExecutor = PhoneActionExecutor(context),
            reminderScheduler = ReminderScheduler(context, db.reminderDao()),
        )

        // Cloud AI question offline -> exact mandatory message, zero fabrication
        val aiResp = orchestrator.processInput("Explain quantum entanglement simply", "Voice Assistant")
        assertTrue(aiResp.isOfflineBlocked)
        assertEquals(ConnectivityMonitor.OFFLINE_AI_MESSAGE, aiResp.replyText)

        // Local reminder offline -> succeeds & persists in Room
        val remindResp = orchestrator.processInput("Remind me in 15 minutes to drink water", "Voice Assistant")
        assertFalse(remindResp.isOfflineBlocked)
        assertTrue(remindResp.replyText.contains("drink water", ignoreCase = true))
        assertEquals(1, db.reminderDao().getActiveReminders().size)

        connMonitor.release()
        db.close()
    }
}
