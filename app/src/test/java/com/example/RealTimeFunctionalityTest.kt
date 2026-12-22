package com.example

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.CompanionOrchestrator
import com.example.data.ai.ConversationTurn
import com.example.data.ai.GeminiAiClient
import com.example.data.ai.GeminiOutcome
import com.example.data.audio.BluetoothAudioRouter
import com.example.data.ble.PlatformBleManager
import com.example.data.local.CompanionDatabase
import com.example.data.local.SecureSettingsStore
import com.example.data.memory.LocalMemoryRetriever
import com.example.data.network.ConnectivityMonitor
import com.example.data.phone.AppPermissionsHelper
import com.example.data.phone.DeviceContactsManager
import com.example.data.phone.NaturalLanguageCommandRouter
import com.example.data.phone.PhoneActionExecutor
import com.example.data.phone.PhoneCommand
import com.example.data.reminder.ReminderScheduler
import com.example.data.repository.CompanionRepository
import com.example.data.security.KeystoreCryptoManager
import com.example.data.voice.AndroidVoiceEngine
import com.example.data.wakeword.AcousticEarconPlayer
import com.example.data.wakeword.OpenWakeWordLiteRtEngine
import com.example.data.wakeword.WakeWordEngine
import com.example.data.wakeword.WakeWordModelStore
import com.example.data.wear.StubWearOsBridge
import com.example.domain.model.CommsChannel
import com.example.domain.model.OperationalState
import com.example.domain.model.VoiceSessionPhase
import com.example.ui.screens.assistant.AssistantViewModel
import com.example.ui.screens.voice.VoiceAssistantViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RealTimeFunctionalityTest {

    @Test
    fun `bluetooth manager rejects scan without permission and reacts cleanly to adapter broadcasts and release`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bleManager = PlatformBleManager(context)

        // Denying permission must never fabricate devices
        bleManager.startDiscovery(hasRuntimePermission = false)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val deniedSnapshot = bleManager.scanState.value
        assertFalse(deniedSnapshot.hasBluetoothPermission)
        assertFalse(deniedSnapshot.isScanning)
        assertTrue(deniedSnapshot.discoveredDevices.isEmpty())

        // Adapter OFF broadcast updates reactive scanState immediately
        context.sendBroadcast(
            Intent(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
                putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_OFF)
            },
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val offSnapshot = bleManager.scanState.value
        assertFalse(offSnapshot.isBluetoothEnabled)
        assertEquals(OperationalState.UNAVAILABLE, offSnapshot.state)

        // Idempotent release() must unregister cleanly without throwing
        bleManager.release()
        bleManager.release()
    }

    @Test
    fun `bluetooth audio router emits disconnection event on adapter power-off when SCO requested and releases safely`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val router = BluetoothAudioRouter(context)

        // Mark internal scoRequested flag indirectly via receiver path: when BT turns off while SCO active,
        // or verify disconnectionEvents stream triggers when adapter turns off during an active SCO route.
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        @Suppress("DEPRECATION")
        am.isBluetoothScoOn = true

        // Simulate receiving SCO connected then BT adapter OFF broadcast
        val eventDeferred = async(Dispatchers.Unconfined) {
            router.disconnectionEvents.first()
        }

        // Reflect-enable scoRequested only if not already set (Robolectric AudioManager has no real hardware BT endpoints)
        val scoField = BluetoothAudioRouter::class.java.getDeclaredField("scoRequested")
        scoField.isAccessible = true
        scoField.setBoolean(router, true)

        context.sendBroadcast(
            Intent(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
                putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_OFF)
            },
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val notice = eventDeferred.await()
        assertTrue("Expected disconnect notice, got: $notice", notice.contains("disconnected", ignoreCase = true))
        assertFalse(router.state.value.isScoOrCommActive)

        // Idempotent release()
        router.release()
        router.release()
    }

    @Test
    fun `phone action executor updates reactive battery telemetry from ACTION_BATTERY_CHANGED broadcasts`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val executor = PhoneActionExecutor(context)

        context.sendBroadcast(
            Intent(Intent.ACTION_BATTERY_CHANGED).apply {
                putExtra(BatteryManager.EXTRA_LEVEL, 64)
                putExtra(BatteryManager.EXTRA_SCALE, 100)
                putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING)
                putExtra(BatteryManager.EXTRA_PLUGGED, BatteryManager.BATTERY_PLUGGED_USB)
            },
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val battery = executor.batteryState.value
        assertEquals(64, battery.levelPercent)
        assertTrue(battery.isCharging)
        assertEquals("USB Port", battery.chargingSource)

        executor.release()
        executor.release()
    }

    @Test
    fun `companion orchestrator aborts in-flight gemini call immediately when network drops mid-request`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadowCm = Shadows.shadowOf(cm)
        val activeNetwork = cm.activeNetwork
        assertNotNull("Expected Robolectric default active network", activeNetwork)

        val validCaps = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(validCaps).apply {
            addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        shadowCm.setNetworkCapabilities(activeNetwork, validCaps)

        val db = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val crypto = KeystoreCryptoManager()
        val settingsStore = SecureSettingsStore(context)
        val connMonitor = ConnectivityMonitor(context)
        assertTrue(connMonitor.verifyUsableInternet().hasUsableInternet)

        val requestStarted = CompletableDeferred<Unit>()
        var requestCancelled = false

        val slowFakeGemini = object : GeminiAiClient() {
            override suspend fun chatStream(
                userPrompt: String,
                history: List<ConversationTurn>,
                memoryContext: String,
                onPartialText: (String) -> Unit,
            ): GeminiOutcome {
                requestStarted.complete(Unit)
                try {
                    delay(10_000L)
                    return GeminiOutcome.Success("Should never complete", PRIMARY_MODEL, 100L)
                } finally {
                    requestCancelled = true
                }
            }
        }

        val executor = PhoneActionExecutor(context)
        val orchestrator = CompanionOrchestrator(
            messageDao = db.assistantMessageDao(),
            memoryDao = db.memoryDao(),
            notificationDao = db.notificationDao(),
            crypto = crypto,
            settingsStore = settingsStore,
            connectivityMonitor = connMonitor,
            memoryRetriever = LocalMemoryRetriever(db.memoryDao(), crypto),
            geminiClient = slowFakeGemini,
            contactsManager = DeviceContactsManager(context),
            phoneExecutor = executor,
            reminderScheduler = ReminderScheduler(context, db.reminderDao()),
        )

        val responseJob = async {
            orchestrator.processInput("Explain solar eclipses", "Voice Assistant")
        }

        // Wait until the Gemini call is actively in flight, then drop internet mid-request
        requestStarted.await()
        shadowCm.setDefaultNetworkActive(false)
        @Suppress("DEPRECATION")
        shadowCm.setActiveNetworkInfo(null)
        connMonitor.refresh()

        val resp = responseJob.await()
        assertTrue("Mid-flight offline drop must flag offlineBlocked", resp.isOfflineBlocked)
        assertEquals(ConnectivityMonitor.OFFLINE_AI_MESSAGE, resp.replyText)
        assertEquals(OperationalState.UNAVAILABLE, resp.state)
        assertTrue("Suspended Gemini job must be cancelled mid-flight", requestCancelled)

        connMonitor.release()
        executor.release()
        db.close()
    }

    @Test
    fun `voice engine manages wake word phase and resets all active speech levels on cancel`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val router = BluetoothAudioRouter(context)
        val settingsStore = SecureSettingsStore(context)
        val connMonitor = ConnectivityMonitor(context)
        val voiceEngine = AndroidVoiceEngine(context, router, settingsStore, connMonitor)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        voiceEngine.markWakeWordDetected("Hey Jarvis")
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(VoiceSessionPhase.WAKE_WORD_DETECTED, voiceEngine.phase.value)
        assertEquals(0f, voiceEngine.rmsLevel.value, 0.001f)
        assertEquals(0f, voiceEngine.ttsSpeechLevel.value, 0.001f)

        voiceEngine.setProcessingStatus("Thinking with Abyss...")
        assertEquals(VoiceSessionPhase.PROCESSING, voiceEngine.phase.value)

        voiceEngine.cancelAllActive("Voice session stopped.")
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(VoiceSessionPhase.IDLE, voiceEngine.phase.value)
        assertEquals(0f, voiceEngine.rmsLevel.value, 0.001f)
        assertEquals(0f, voiceEngine.ttsSpeechLevel.value, 0.001f)

        voiceEngine.release()
        router.release()
        connMonitor.release()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `voice viewmodel prevents duplicate active requests and cancels cleanly on stop or bt disconnect`() = runTest {
        val mainDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(mainDispatcher)
        try {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val activeNetwork = cm.activeNetwork
            val validCaps = ShadowNetworkCapabilities.newInstance()
            Shadows.shadowOf(validCaps).apply {
                addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
            Shadows.shadowOf(cm).setNetworkCapabilities(activeNetwork, validCaps)

            val db = Room.inMemoryDatabaseBuilder(context, CompanionDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            val crypto = KeystoreCryptoManager()
            val settingsStore = SecureSettingsStore(context)
            val connMonitor = ConnectivityMonitor(context)
            val router = BluetoothAudioRouter(context)
            val bleManager = PlatformBleManager(context)
            val executor = PhoneActionExecutor(context)
            val earcon = AcousticEarconPlayer()
            val modelStore = WakeWordModelStore(context)
            val liteRtEngine = OpenWakeWordLiteRtEngine(modelStore)
            val wakeWordEngine = WakeWordEngine(context, earcon, settingsStore, liteRtEngine, router)
            val voiceEngine = AndroidVoiceEngine(context, router, settingsStore, connMonitor)

            var geminiCallCount = 0
            val firstCallStarted = CompletableDeferred<Unit>()
            val firstCallCancelled = CompletableDeferred<Unit>()
            val countingGemini = object : GeminiAiClient() {
                override suspend fun chatStream(
                    userPrompt: String,
                    history: List<ConversationTurn>,
                    memoryContext: String,
                    onPartialText: (String) -> Unit,
                ): GeminiOutcome {
                    geminiCallCount++
                    firstCallStarted.complete(Unit)
                    try {
                        delay(5_000L)
                        return GeminiOutcome.Success("Delayed response", PRIMARY_MODEL, 50L)
                    } finally {
                        firstCallCancelled.complete(Unit)
                    }
                }
            }

            val orchestrator = CompanionOrchestrator(
                messageDao = db.assistantMessageDao(),
                memoryDao = db.memoryDao(),
                notificationDao = db.notificationDao(),
                crypto = crypto,
                settingsStore = settingsStore,
                connectivityMonitor = connMonitor,
                memoryRetriever = LocalMemoryRetriever(db.memoryDao(), crypto),
                geminiClient = countingGemini,
                contactsManager = DeviceContactsManager(context),
                phoneExecutor = executor,
                reminderScheduler = ReminderScheduler(context, db.reminderDao()),
            )

            val repo = CompanionRepository(
                context = context,
                settingsStore = settingsStore,
                crypto = crypto,
                memoryDao = db.memoryDao(),
                notificationDao = db.notificationDao(),
                messageDao = db.assistantMessageDao(),
                commsAuditDao = db.commsAuditDao(),
                reminderDao = db.reminderDao(),
                bleService = bleManager,
                wearBridge = StubWearOsBridge(),
                contactsManager = DeviceContactsManager(context),
                phoneExecutor = executor,
                reminderScheduler = ReminderScheduler(context, db.reminderDao()),
                connectivityMonitor = connMonitor,
                bluetoothAudioRouter = router,
                voiceEngine = voiceEngine,
                wakeWordEngine = wakeWordEngine,
                orchestrator = orchestrator,
                geminiClient = countingGemini,
            )

            val vm = VoiceAssistantViewModel(context, repo, voiceEngine, wakeWordEngine)
            val vmStore = androidx.lifecycle.ViewModelStore().apply { put("voice", vm) }
            testScheduler.runCurrent()

            // Submit twice rapidly: first starts on Dispatchers.IO, second while active must be ignored
            vm.submitTranscript("Explain orbital mechanics")
            testScheduler.runCurrent()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(VoiceSessionPhase.PROCESSING, voiceEngine.phase.value)

            // Wait until the active job is inside Gemini without racing Dispatchers.IO
            kotlinx.coroutines.withTimeout(3_000L) {
                while (!firstCallStarted.isCompleted) {
                    testScheduler.runCurrent()
                    kotlinx.coroutines.yield()
                }
            }

            vm.submitTranscript("Duplicate request while busy")
            testScheduler.runCurrent()
            assertEquals(1, geminiCallCount)

            // User taps Stop / cancels active processing
            vm.cancelActiveSession()
            testScheduler.runCurrent()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            kotlinx.coroutines.withTimeout(3_000L) {
                while (!firstCallCancelled.isCompleted) {
                    testScheduler.runCurrent()
                    kotlinx.coroutines.yield()
                }
            }
            assertEquals(VoiceSessionPhase.IDLE, voiceEngine.phase.value)

            vmStore.clear()
            repo.release()
            voiceEngine.release()
            wakeWordEngine.release()
            earcon.release()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            db.close()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `permissions helper omits location on Android 12 plus and reflects granted permissions accurately`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)

        // Initially denied
        val initial = AppPermissionsHelper.getSummary(app)
        assertFalse(initial.hasMicrophone)
        assertFalse(initial.hasCallPhone)
        assertFalse(initial.hasContacts)
        assertFalse(initial.hasNotifications)
        assertFalse(initial.allCoreGranted)
        val btPerms = AppPermissionsHelper.getRequiredBluetoothPermissions().toList()
        assertTrue(btPerms.contains(Manifest.permission.BLUETOOTH_SCAN))
        assertTrue(btPerms.contains(Manifest.permission.BLUETOOTH_CONNECT))
        assertFalse("Location must not be requested on SDK 36", btPerms.contains(Manifest.permission.ACCESS_FINE_LOCATION))

        // Grant all SDK 36 core permissions
        shadowApp.grantPermissions(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        val granted = AppPermissionsHelper.getSummary(app)
        assertTrue(granted.hasMicrophone)
        assertTrue(granted.hasCallPhone)
        assertTrue(granted.hasContacts)
        assertTrue(granted.hasBluetoothOrLocation)
        assertTrue(granted.hasNotifications)
        assertTrue(granted.allCoreGranted)
        assertTrue(granted.missingPermissions.isEmpty())
    }

    @Test
    fun `orchestrator and assistant viewmodel surface contacts retry and direct call confirmation before CALL_PHONE grant`() = runTest {
        val mainDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(mainDispatcher)
        try {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val db = Room.inMemoryDatabaseBuilder(app, CompanionDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            val crypto = KeystoreCryptoManager()
            val settingsStore = SecureSettingsStore(app)
            settingsStore.setPreferDirectCall(true)
            settingsStore.setRequireConfirmationForComms(true)

            val connMonitor = ConnectivityMonitor(app)
            val router = BluetoothAudioRouter(app)
            val bleManager = PlatformBleManager(app)
            val executor = PhoneActionExecutor(app)
            val earcon = AcousticEarconPlayer()
            val modelStore = WakeWordModelStore(app)
            val wakeWordEngine = WakeWordEngine(app, earcon, settingsStore, OpenWakeWordLiteRtEngine(modelStore), router)
            val voiceEngine = AndroidVoiceEngine(app, router, settingsStore, connMonitor)

            val fakeGemini = object : GeminiAiClient() {
                override suspend fun chatStream(
                    userPrompt: String,
                    history: List<ConversationTurn>,
                    memoryContext: String,
                    onPartialText: (String) -> Unit,
                ): GeminiOutcome = GeminiOutcome.Success("Unused", PRIMARY_MODEL, 10L)
            }

            val orchestrator = CompanionOrchestrator(
                messageDao = db.assistantMessageDao(),
                memoryDao = db.memoryDao(),
                notificationDao = db.notificationDao(),
                crypto = crypto,
                settingsStore = settingsStore,
                connectivityMonitor = connMonitor,
                memoryRetriever = LocalMemoryRetriever(db.memoryDao(), crypto),
                geminiClient = fakeGemini,
                contactsManager = DeviceContactsManager(app),
                phoneExecutor = executor,
                reminderScheduler = ReminderScheduler(app, db.reminderDao()),
            )

            // 1. Name lookup without READ_CONTACTS must signal requiresContactsPermission
            val contactsMissingResp = orchestrator.processInput("Call Rahul", "Text Assistant")
            assertTrue(contactsMissingResp.requiresContactsPermission)

            // 2. Direct number call with preferDirectCall=true but CALL_PHONE missing should yield DIRECT_CALL so UI prompts permission or falls back to dialer
            val callNumberResp = orchestrator.processInput("Call +15551234567", "Text Assistant")
            assertFalse(callNumberResp.requiresContactsPermission)
            assertNotNull(callNumberResp.pendingCommsRequest)
            assertEquals(CommsChannel.DIRECT_CALL, callNumberResp.pendingCommsRequest?.channel)

            val repo = CompanionRepository(
                context = app,
                settingsStore = settingsStore,
                crypto = crypto,
                memoryDao = db.memoryDao(),
                notificationDao = db.notificationDao(),
                messageDao = db.assistantMessageDao(),
                commsAuditDao = db.commsAuditDao(),
                reminderDao = db.reminderDao(),
                bleService = bleManager,
                wearBridge = StubWearOsBridge(),
                contactsManager = DeviceContactsManager(app),
                phoneExecutor = executor,
                reminderScheduler = ReminderScheduler(app, db.reminderDao()),
                connectivityMonitor = connMonitor,
                bluetoothAudioRouter = router,
                voiceEngine = voiceEngine,
                wakeWordEngine = wakeWordEngine,
                orchestrator = orchestrator,
                geminiClient = fakeGemini,
            )

            val assistantVm = AssistantViewModel(repo)
            val assistantStore = androidx.lifecycle.ViewModelStore().apply { put("assistant", assistantVm) }
            testScheduler.runCurrent()

            val subJob = async(Dispatchers.Unconfined) {
                assistantVm.uiState.first { it.pendingContactsRetryPrompt != null }
            }
            assistantVm.sendPrompt("Call Rahul")
            testScheduler.runCurrent()
            val retryState = subJob.await()
            assertEquals("Call Rahul", retryState.pendingContactsRetryPrompt)

            val confirmSub = async(Dispatchers.Unconfined) {
                assistantVm.uiState.first { it.pendingCommsRequest?.destination == "+15551234567" }
            }
            assistantVm.sendPrompt("Call +15551234567")
            testScheduler.runCurrent()
            val pendingState = confirmSub.await()
            assertEquals(CommsChannel.DIRECT_CALL, pendingState.pendingCommsRequest?.channel)

            assistantStore.clear()
            repo.release()
            voiceEngine.release()
            wakeWordEngine.release()
            earcon.release()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            db.close()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `natural language router parses open youtube and settings without hijacking open voice assistant`() {
        val youtubeCmd = NaturalLanguageCommandRouter.parse("open youtube")
        assertTrue(youtubeCmd is PhoneCommand.OpenApp)
        assertEquals("youtube", (youtubeCmd as PhoneCommand.OpenApp).appQuery)

        val settingsCmd = NaturalLanguageCommandRouter.parse("Launch Settings")
        assertTrue(settingsCmd is PhoneCommand.OpenApp)
        assertEquals("Settings", (settingsCmd as PhoneCommand.OpenApp).appQuery)

        val voiceCmd = NaturalLanguageCommandRouter.parse("open voice assistant")
        assertEquals(PhoneCommand.StartVoice, voiceCmd)
    }

    @Test
    fun `phone action executor launches youtube fallback safely without crashing`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val executor = PhoneActionExecutor(app)

        val (launched, detail) = executor.launchApp("youtube")
        assertTrue(launched)
        assertTrue(detail.contains("YouTube", ignoreCase = true))

        val launchedIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected browser or app launch intent for YouTube", launchedIntent)

        executor.release()
    }

    @Test
    fun `gemini client returns safe outcome instead of crashing when firebase is uninitialized`() = runTest {
        val client = GeminiAiClient()
        val outcome = client.chatStream(
            userPrompt = "Hello",
            history = emptyList(),
            memoryContext = "",
            onPartialText = {},
        )
        assertTrue("Expected AuthOrAppCheckError when FirebaseApp is not initialized", outcome is GeminiOutcome.AuthOrAppCheckError)

        val summary = client.summarizeNotifications(listOf("Missed call from Alex"))
        assertTrue("Expected AuthOrAppCheckError for notification summary without Firebase", summary is GeminiOutcome.AuthOrAppCheckError)
    }

    @Test
    fun `settings store defaults to immediate calling and tracks one-time permission prompt`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = SecureSettingsStore(app)
        assertFalse(store.settings.value.requireConfirmationForComms)
        assertTrue(store.settings.value.preferDirectCall)

        assertFalse(store.hasPromptedInitialPermissions())
        store.setInitialPermissionsPrompted(true)
        assertTrue(store.hasPromptedInitialPermissions())
    }

    @Test
    fun `bluetooth friendly name resolvers filter out raw MAC addresses and placeholders`() {
        assertTrue(PlatformBleManager.isMacAddress("AA:BB:CC:DD:EE:FF"))
        assertTrue(PlatformBleManager.isMacAddress("00-11-22-33-44-55"))
        assertFalse(PlatformBleManager.isMacAddress("Galaxy Watch6"))

        assertEquals(
            "Sony WH-1000XM5",
            PlatformBleManager.firstFriendlyName(listOf("AA:BB:CC:DD:EE:FF", "null", "Sony WH-1000XM5")),
        )
        assertNull(PlatformBleManager.firstFriendlyName(listOf("AA:BB:CC:DD:EE:FF", "  ")))

        assertEquals(
            "Pixel Buds Pro",
            BluetoothAudioRouter.resolveFriendlyNameCandidate(
                productName = "12:34:56:78:9A:BC",
                candidates = listOf("Bluetooth", "Pixel Buds Pro"),
            ),
        )
        assertEquals(
            "Bose QC45",
            BluetoothAudioRouter.resolveFriendlyNameCandidate(
                productName = "Bose QC45",
                candidates = emptyList(),
            ),
        )
        assertNull(
            BluetoothAudioRouter.resolveFriendlyNameCandidate(
                productName = "12:34:56:78:9A:BC",
                candidates = listOf("BT"),
            ),
        )
    }

    @Test
    fun `wake word engine handles pause and resume safely even without active AudioRecord`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val settingsStore = SecureSettingsStore(app)
        val earcon = AcousticEarconPlayer()
        val modelStore = WakeWordModelStore(app)
        val liteRtEngine = OpenWakeWordLiteRtEngine(modelStore)
        val router = BluetoothAudioRouter(app)
        val wakeWordEngine = WakeWordEngine(app, earcon, settingsStore, liteRtEngine, router)

        wakeWordEngine.pauseForCommand()
        wakeWordEngine.resumeAfterCommand()
        assertFalse(wakeWordEngine.isListening.value)

        wakeWordEngine.release()
        router.release()
        earcon.release()
    }

    @Test
    fun `voice engine n-best transcript selection prefers valid command candidate over misheard top hypothesis`() {
        val chosen = AndroidVoiceEngine.selectBestTranscript(
            matches = listOf("open you to", "open YouTube", "open u2"),
            confidences = floatArrayOf(0.76f, 0.72f, 0.50f),
        )
        assertEquals("open YouTube", chosen)

        val keepTop = AndroidVoiceEngine.selectBestTranscript(
            matches = listOf("Call Rahul.", "call Raul"),
            confidences = floatArrayOf(0.91f, 0.70f),
        )
        assertEquals("Call Rahul.", keepTop)
    }

    @Test
    fun `natural language router parses open google or youtube and search commands cleanly`() {
        val g1 = NaturalLanguageCommandRouter.parse("open google and search kotlin flows")
        assertTrue(g1 is com.example.data.phone.PhoneCommand.Search)
        assertEquals(com.example.data.phone.SearchPlatform.GOOGLE, (g1 as com.example.data.phone.PhoneCommand.Search).platform)
        assertEquals("kotlin flows", g1.query)

        val yt1 = NaturalLanguageCommandRouter.parse("open youtube and search lo-fi hip hop")
        assertTrue(yt1 is com.example.data.phone.PhoneCommand.Search)
        assertEquals(com.example.data.phone.SearchPlatform.YOUTUBE, (yt1 as com.example.data.phone.PhoneCommand.Search).platform)
        assertEquals("lo-fi hip hop", yt1.query)

        val yt2 = NaturalLanguageCommandRouter.parse("search funny cats on youtube")
        assertTrue(yt2 is com.example.data.phone.PhoneCommand.Search)
        assertEquals(com.example.data.phone.SearchPlatform.YOUTUBE, (yt2 as com.example.data.phone.PhoneCommand.Search).platform)
        assertEquals("funny cats", yt2.query)

        val g2 = NaturalLanguageCommandRouter.parse("google best pizza near me")
        assertTrue(g2 is com.example.data.phone.PhoneCommand.Search)
        assertEquals(com.example.data.phone.SearchPlatform.GOOGLE, (g2 as com.example.data.phone.PhoneCommand.Search).platform)
        assertEquals("best pizza near me", g2.query)

        val sp = NaturalLanguageCommandRouter.parse("open spotify and search blinding lights")
        assertTrue(sp is com.example.data.phone.PhoneCommand.Search)
        assertEquals(com.example.data.phone.SearchPlatform.SPOTIFY, (sp as com.example.data.phone.PhoneCommand.Search).platform)
        assertEquals("blinding lights", sp.query)

        // Ensure standalone open google / youtube still parses as OpenApp
        val openYt = NaturalLanguageCommandRouter.parse("open youtube")
        assertTrue(openYt is PhoneCommand.OpenApp)
        val openGoogle = NaturalLanguageCommandRouter.parse("open google")
        assertTrue(openGoogle is PhoneCommand.OpenApp)
    }

    @Test
    fun `phone action executor dispatches search intents for google and youtube safely`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val executor = PhoneActionExecutor(app)

        val (gOk, gMsg) = executor.executeSearch(
            com.example.data.phone.SearchPlatform.GOOGLE,
            "weather in tokyo",
        )
        assertTrue(gOk)
        assertTrue(gMsg.contains("Google", ignoreCase = true))
        val gIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected Google search intent", gIntent)
        assertTrue(
            gIntent.dataString?.contains("google.com/search") == true ||
                gIntent.action == Intent.ACTION_WEB_SEARCH,
        )

        val (ytOk, ytMsg) = executor.executeSearch(
            com.example.data.phone.SearchPlatform.YOUTUBE,
            "android compose tutorial",
        )
        assertTrue(ytOk)
        assertTrue(ytMsg.contains("YouTube", ignoreCase = true))
        val ytIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected YouTube search intent", ytIntent)
        assertTrue(ytIntent.dataString?.contains("youtube.com/results") == true)

        executor.release()
    }

    @Test
    fun `natural language router distinguishes read notifications, app-filtered alerts, summarize notifications, and datetime`() {
        val readAll = NaturalLanguageCommandRouter.parse("read my notifications")
        assertTrue(readAll is PhoneCommand.ReadNotifications)
        assertNull((readAll as PhoneCommand.ReadNotifications).appFilter)

        val readUnreadWa = NaturalLanguageCommandRouter.parse("any new WhatsApp notifications")
        assertTrue(readUnreadWa is PhoneCommand.ReadNotifications)
        readUnreadWa as PhoneCommand.ReadNotifications
        assertTrue(readUnreadWa.unreadOnly)
        assertEquals("whatsapp", readUnreadWa.appFilter)

        val readFromGmail = NaturalLanguageCommandRouter.parse("check notifications from Gmail")
        assertTrue(readFromGmail is PhoneCommand.ReadNotifications)
        assertEquals("gmail", (readFromGmail as PhoneCommand.ReadNotifications).appFilter)

        val summarize = NaturalLanguageCommandRouter.parse("summarize my notifications")
        assertEquals(PhoneCommand.SummarizeNotifications, summarize)

        val timeCmd = NaturalLanguageCommandRouter.parse("what time is it?")
        assertEquals(PhoneCommand.DateTime, timeCmd)

        val dateCmd = NaturalLanguageCommandRouter.parse("what's today's date")
        assertEquals(PhoneCommand.DateTime, dateCmd)
    }

    @Test
    fun `notification extractor reads CharSequence Spannable titles and EXTRA_BIG_TEXT and skips empty group summaries`() {
        val notif = android.app.Notification().apply {
            extras = android.os.Bundle().apply {
                putCharSequence(android.app.Notification.EXTRA_TITLE, android.text.SpannableString("Alex"))
                putCharSequence(android.app.Notification.EXTRA_TEXT, "Short preview")
                putCharSequence(
                    android.app.Notification.EXTRA_BIG_TEXT,
                    android.text.SpannableString("Full multi-line message from Alex about dinner at 8 PM"),
                )
            }
        }

        val extracted = com.example.data.service.CompanionNotificationListenerService
            .extractFromNotification(
                notification = notif,
                stableId = "0|com.whatsapp|42|null|1000",
                postTimeMs = 1_700_000_000_000L,
                appLabel = "WhatsApp",
            )
        assertNotNull(extracted)
        assertEquals("WhatsApp", extracted!!.appName)
        assertEquals("Alex", extracted.title)
        assertEquals("Full multi-line message from Alex about dinner at 8 PM", extracted.body)

        val emptyGroupSummary = android.app.Notification().apply {
            flags = android.app.Notification.FLAG_GROUP_SUMMARY
            extras = android.os.Bundle().apply {
                putCharSequence(android.app.Notification.EXTRA_TITLE, "WhatsApp")
                putCharSequence(android.app.Notification.EXTRA_TEXT, "2 new messages")
            }
        }
        assertNull(
            com.example.data.service.CompanionNotificationListenerService
                .extractFromNotification(
                    notification = emptyGroupSummary,
                    stableId = "0|com.whatsapp|43|null|1000",
                    postTimeMs = 1_700_000_000_000L,
                    appLabel = "WhatsApp",
                ),
        )
    }

    @Test
    fun `companion orchestrator reads real-time notifications and time offline and injects live telemetry into Abyss AI`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = cm.activeNetwork
        val validCaps = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(validCaps).apply {
            addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        Shadows.shadowOf(cm).setNetworkCapabilities(activeNetwork, validCaps)

        val db = Room.inMemoryDatabaseBuilder(app, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val crypto = KeystoreCryptoManager()
        val settingsStore = SecureSettingsStore(app)
        val connMonitor = ConnectivityMonitor(app)
        val executor = PhoneActionExecutor(app)

        var capturedMemoryContext = ""
        val capturingGemini = object : GeminiAiClient() {
            override suspend fun chatStream(
                userPrompt: String,
                history: List<ConversationTurn>,
                memoryContext: String,
                onPartialText: (String) -> Unit,
            ): GeminiOutcome {
                capturedMemoryContext = memoryContext
                return GeminiOutcome.Success("Checked live context.", PRIMARY_MODEL, 25L)
            }
        }

        val orchestrator = CompanionOrchestrator(
            messageDao = db.assistantMessageDao(),
            memoryDao = db.memoryDao(),
            notificationDao = db.notificationDao(),
            crypto = crypto,
            settingsStore = settingsStore,
            connectivityMonitor = connMonitor,
            memoryRetriever = LocalMemoryRetriever(db.memoryDao(), crypto),
            geminiClient = capturingGemini,
            contactsManager = DeviceContactsManager(app),
            phoneExecutor = executor,
            reminderScheduler = ReminderScheduler(app, db.reminderDao()),
        )

        // 1. Empty notifications + no listener access -> honest permission guidance
        val noAccessResp = orchestrator.processInput("read notifications", "Voice")
        assertTrue(noAccessResp.replyText.contains("Notification access", ignoreCase = true))

        // 2. Seed real-time notification entities and verify live telemetry injection while online
        val now = System.currentTimeMillis()
        db.notificationDao().upsertAll(
            listOf(
                com.example.data.local.WatchNotificationEntity(
                    id = "n_wa",
                    appName = "WhatsApp",
                    title = "Priya",
                    body = "Running 5 mins late",
                    priority = "High",
                    timestampMs = now - 30_000L,
                    isRead = false,
                    forwardedToWatch = false,
                    sourceState = "CONNECTED",
                ),
                com.example.data.local.WatchNotificationEntity(
                    id = "n_gm",
                    appName = "Gmail",
                    title = "Flight Gate B12",
                    body = "Boarding starts in 20 minutes",
                    priority = "Normal",
                    timestampMs = now - 120_000L,
                    isRead = true,
                    forwardedToWatch = false,
                    sourceState = "CONNECTED",
                ),
            ),
        )

        val aiResp = orchestrator.processInput("Did anything urgent happen while I was away?", "Voice")
        assertEquals("Checked live context.", aiResp.replyText)
        assertTrue(capturedMemoryContext.contains("[Live Device Telemetry]"))
        assertTrue(capturedMemoryContext.contains("Flight Gate B12"))
        assertTrue(capturedMemoryContext.contains("Running 5 mins late"))

        // 3. Drop internet completely and confirm local time + notification reading work offline
        Shadows.shadowOf(cm).setDefaultNetworkActive(false)
        @Suppress("DEPRECATION")
        Shadows.shadowOf(cm).setActiveNetworkInfo(null)
        connMonitor.refresh()

        val timeResp = orchestrator.processInput("what time is it", "Voice")
        assertFalse(timeResp.isOfflineBlocked)
        assertTrue(timeResp.replyText.startsWith("It's "))

        val readAllResp = orchestrator.processInput("read my notifications", "Voice")
        assertFalse(readAllResp.isOfflineBlocked)
        assertTrue(readAllResp.replyText.contains("WhatsApp", ignoreCase = true))
        assertTrue(readAllResp.replyText.contains("Priya", ignoreCase = true))

        val readGmailResp = orchestrator.processInput("check notifications from Gmail", "Voice")
        assertFalse(readGmailResp.isOfflineBlocked)
        assertTrue(readGmailResp.replyText.contains("Flight Gate B12"))
        assertFalse(readGmailResp.replyText.contains("Priya"))

        connMonitor.release()
        executor.release()
        db.close()
    }

    @Test
    fun `voice overlay controller drives pure circular orb view and handles unbound assistant service safely`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertFalse(com.example.data.assistant.SmartCompanionVoiceInteractionService.tryShowOverlay("Hey Jarvis"))

        com.example.data.assistant.VoiceOverlayController.show(
            label = "Hey Jarvis",
            caption = "Listening...",
            phase = VoiceSessionPhase.LISTENING,
        )
        com.example.data.assistant.VoiceOverlayController.updateAudioLevels(rmsLevel = 7.5f, speechEnergy = 0f)
        val listening = com.example.data.assistant.VoiceOverlayController.state.value
        assertTrue(listening.isVisible)
        assertEquals(VoiceSessionPhase.LISTENING, listening.phase)
        assertEquals("Listening...", listening.caption)
        assertEquals(7.5f, listening.rmsLevel, 0.001f)

        // Instantiate and measure/draw pure circular orb view safely without crashing
        val orbView = com.example.data.assistant.CircularVoiceOrbView(app)
        orbView.applyState(listening.phase, listening.rmsLevel, listening.speechEnergy)
        orbView.layout(0, 0, 240, 240)
        val bitmap = android.graphics.Bitmap.createBitmap(240, 240, android.graphics.Bitmap.Config.ARGB_8888)
        orbView.draw(android.graphics.Canvas(bitmap))
        bitmap.recycle()

        com.example.data.assistant.VoiceOverlayController.updatePhase(VoiceSessionPhase.PROCESSING, "Open YouTube")
        assertEquals("Open YouTube", com.example.data.assistant.VoiceOverlayController.state.value.caption)

        com.example.data.assistant.VoiceOverlayController.hide()
        assertFalse(com.example.data.assistant.VoiceOverlayController.state.value.isVisible)
    }

    @Test
    fun `natural language router parses flashlight, volume, mute, media, alarm, and timer commands accurately`() {
        assertEquals(PhoneCommand.Flashlight(true), NaturalLanguageCommandRouter.parse("turn on the flashlight"))
        assertEquals(PhoneCommand.Flashlight(false), NaturalLanguageCommandRouter.parse("torch off"))

        assertEquals(PhoneCommand.Volume(com.example.data.phone.VolumeAction.Mute), NaturalLanguageCommandRouter.parse("mute"))
        assertEquals(PhoneCommand.Volume(com.example.data.phone.VolumeAction.Unmute), NaturalLanguageCommandRouter.parse("unmute volume"))
        assertEquals(PhoneCommand.Volume(com.example.data.phone.VolumeAction.Up), NaturalLanguageCommandRouter.parse("volume up"))
        assertEquals(PhoneCommand.Volume(com.example.data.phone.VolumeAction.Down), NaturalLanguageCommandRouter.parse("turn down the volume"))
        assertEquals(PhoneCommand.Volume(com.example.data.phone.VolumeAction.SetPercent(100)), NaturalLanguageCommandRouter.parse("max volume"))
        assertEquals(PhoneCommand.Volume(com.example.data.phone.VolumeAction.SetPercent(70)), NaturalLanguageCommandRouter.parse("set volume to 70%"))
        assertEquals(PhoneCommand.Volume(com.example.data.phone.VolumeAction.SetPercent(45)), NaturalLanguageCommandRouter.parse("volume 45 percent"))

        assertEquals(PhoneCommand.Media(com.example.data.phone.MediaControlAction.PLAY), NaturalLanguageCommandRouter.parse("play music"))
        assertEquals(PhoneCommand.Media(com.example.data.phone.MediaControlAction.PLAY), NaturalLanguageCommandRouter.parse("resume"))
        assertEquals(PhoneCommand.Media(com.example.data.phone.MediaControlAction.PAUSE), NaturalLanguageCommandRouter.parse("pause"))
        assertEquals(PhoneCommand.Media(com.example.data.phone.MediaControlAction.PAUSE), NaturalLanguageCommandRouter.parse("stop music"))
        assertEquals(PhoneCommand.Media(com.example.data.phone.MediaControlAction.PLAY_PAUSE), NaturalLanguageCommandRouter.parse("play/pause"))
        assertEquals(PhoneCommand.Media(com.example.data.phone.MediaControlAction.NEXT), NaturalLanguageCommandRouter.parse("next song"))
        assertEquals(PhoneCommand.Media(com.example.data.phone.MediaControlAction.NEXT), NaturalLanguageCommandRouter.parse("skip track"))
        assertEquals(PhoneCommand.Media(com.example.data.phone.MediaControlAction.PREVIOUS), NaturalLanguageCommandRouter.parse("previous song"))

        // Ensure YouTube play search queries are not hijacked by standalone media controls
        val ytPlay = NaturalLanguageCommandRouter.parse("open youtube and play lo-fi beats")
        assertTrue(ytPlay is PhoneCommand.Search)
        assertEquals(com.example.data.phone.SearchPlatform.YOUTUBE, (ytPlay as PhoneCommand.Search).platform)
        assertEquals("lo-fi beats", ytPlay.query)

        // Alarms
        assertEquals(PhoneCommand.SetAlarm(7, 0, ""), NaturalLanguageCommandRouter.parse("set alarm for 7 am"))
        assertEquals(PhoneCommand.SetAlarm(18, 30, ""), NaturalLanguageCommandRouter.parse("wake me up at 6:30 pm"))
        assertEquals(PhoneCommand.SetAlarm(0, 15, "Check server"), NaturalLanguageCommandRouter.parse("set an alarm for 12:15 am called Check server"))
        assertEquals(PhoneCommand.SetAlarm(12, 0, "Lunch"), NaturalLanguageCommandRouter.parse("alarm for 12 pm named Lunch"))
        assertEquals(PhoneCommand.SetAlarm(14, 45, "Gym"), NaturalLanguageCommandRouter.parse("set alarm 14:45 labeled Gym"))

        // Timers
        assertEquals(PhoneCommand.SetTimer(300, ""), NaturalLanguageCommandRouter.parse("set a timer for 5 minutes"))
        assertEquals(PhoneCommand.SetTimer(30, ""), NaturalLanguageCommandRouter.parse("timer for 30 seconds"))
        assertEquals(PhoneCommand.SetTimer(4500, "pasta"), NaturalLanguageCommandRouter.parse("timer for 1 hour 15 minutes for pasta"))
        assertEquals(PhoneCommand.SetTimer(150, "tea"), NaturalLanguageCommandRouter.parse("timer 2 minutes 30 seconds called tea"))
        assertEquals(PhoneCommand.SetTimer(120, "pasta"), NaturalLanguageCommandRouter.parse("2 minute timer for pasta"))
        assertEquals(PhoneCommand.None, NaturalLanguageCommandRouter.parse("timer for 5 apples"))

        // Instant partial commit support
        assertTrue(AndroidVoiceEngine.isKnownInstantPartialCommand("Hey Jarvis turn on flashlight"))
        assertTrue(AndroidVoiceEngine.isKnownInstantPartialCommand("mute"))
        assertTrue(AndroidVoiceEngine.isKnownInstantPartialCommand("next track"))
    }

    @Test
    fun `phone action executor runs volume, media, alarm, timer, and flashlight controls without runtime prompts`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val executor = PhoneActionExecutor(app)

        val (alarmOk, alarmMsg) = executor.setAlarm(7, 30, "Morning Run")
        assertTrue(alarmOk)
        assertTrue(alarmMsg.contains("7:30 AM"))
        assertTrue(alarmMsg.contains("Morning Run"))
        val alarmIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(alarmIntent)
        assertEquals(android.provider.AlarmClock.ACTION_SET_ALARM, alarmIntent.action)
        assertEquals(7, alarmIntent.getIntExtra(android.provider.AlarmClock.EXTRA_HOUR, -1))
        assertEquals(30, alarmIntent.getIntExtra(android.provider.AlarmClock.EXTRA_MINUTES, -1))
        assertTrue(alarmIntent.getBooleanExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false))
        assertEquals("Morning Run", alarmIntent.getStringExtra(android.provider.AlarmClock.EXTRA_MESSAGE))

        val (timerOk, timerMsg) = executor.setTimer(90, "Tea")
        assertTrue(timerOk)
        assertTrue(timerMsg.contains("1 minute 30 seconds"))
        val timerIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(timerIntent)
        assertEquals(android.provider.AlarmClock.ACTION_SET_TIMER, timerIntent.action)
        assertEquals(90, timerIntent.getIntExtra(android.provider.AlarmClock.EXTRA_LENGTH, -1))
        assertTrue(timerIntent.getBooleanExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false))
        assertEquals("Tea", timerIntent.getStringExtra(android.provider.AlarmClock.EXTRA_MESSAGE))

        val (volSetOk, volSetMsg) = executor.adjustVolume(com.example.data.phone.VolumeAction.SetPercent(60))
        assertTrue(volSetOk)
        assertTrue(volSetMsg.contains("60%"))
        assertTrue(executor.adjustVolume(com.example.data.phone.VolumeAction.Mute).first)
        assertTrue(executor.adjustVolume(com.example.data.phone.VolumeAction.Unmute).first)
        assertTrue(executor.adjustVolume(com.example.data.phone.VolumeAction.Up).first)
        assertTrue(executor.adjustVolume(com.example.data.phone.VolumeAction.Down).first)

        val (mediaOk, mediaMsg) = executor.sendMediaCommand(com.example.data.phone.MediaControlAction.NEXT)
        assertTrue(mediaOk)
        assertTrue(mediaMsg.contains("next track", ignoreCase = true))

        // Robolectric typically has no torch hardware; verify clean non-crashing response
        val (_, flashMsg) = executor.setFlashlight(true)
        assertTrue(flashMsg.isNotBlank())

        executor.release()
    }

    @Test
    fun `companion orchestrator executes instant controls locally while offline`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        Shadows.shadowOf(cm).setDefaultNetworkActive(false)
        @Suppress("DEPRECATION")
        Shadows.shadowOf(cm).setActiveNetworkInfo(null)

        val db = Room.inMemoryDatabaseBuilder(app, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val crypto = KeystoreCryptoManager()
        val settingsStore = SecureSettingsStore(app)
        val connMonitor = ConnectivityMonitor(app)
        val executor = PhoneActionExecutor(app)
        val unusedGemini = object : GeminiAiClient() {}

        val orchestrator = CompanionOrchestrator(
            messageDao = db.assistantMessageDao(),
            memoryDao = db.memoryDao(),
            notificationDao = db.notificationDao(),
            crypto = crypto,
            settingsStore = settingsStore,
            connectivityMonitor = connMonitor,
            memoryRetriever = LocalMemoryRetriever(db.memoryDao(), crypto),
            geminiClient = unusedGemini,
            contactsManager = DeviceContactsManager(app),
            phoneExecutor = executor,
            reminderScheduler = ReminderScheduler(app, db.reminderDao()),
        )

        val volResp = orchestrator.processInput("mute", "Voice")
        assertFalse(volResp.isOfflineBlocked)
        assertEquals(OperationalState.CONNECTED, volResp.state)

        val mediaResp = orchestrator.processInput("pause music", "Voice")
        assertFalse(mediaResp.isOfflineBlocked)
        assertEquals(OperationalState.CONNECTED, mediaResp.state)

        val alarmResp = orchestrator.processInput("set alarm for 8 am", "Voice")
        assertFalse(alarmResp.isOfflineBlocked)
        assertEquals(OperationalState.CONNECTED, alarmResp.state)
        assertTrue(alarmResp.replyText.contains("8:00 AM"))

        val timerResp = orchestrator.processInput("set a timer for 3 minutes", "Voice")
        assertFalse(timerResp.isOfflineBlocked)
        assertEquals(OperationalState.CONNECTED, timerResp.state)
        assertTrue(timerResp.replyText.contains("3 minutes"))

        val flashResp = orchestrator.processInput("turn on flashlight", "Voice")
        assertFalse(flashResp.isOfflineBlocked)
        assertEquals("Local Flashlight", flashResp.reasoningTier)

        connMonitor.release()
        executor.release()
        db.close()
    }

    @Test
    fun `comma separated timer durations parse accurately and tool tiers hide raw model names`() = runTest {
        val commaTimer = NaturalLanguageCommandRouter.parse("timer for 1 minute, 30 seconds")
        assertTrue(commaTimer is com.example.data.phone.PhoneCommand.SetTimer)
        assertEquals(90, (commaTimer as com.example.data.phone.PhoneCommand.SetTimer).durationSeconds)

        assertTrue(
            CompanionOrchestrator.shouldSkipTtsForAction(
                com.example.data.phone.PhoneCommand.None,
                "Abyss Pro · Tool: ${GeminiAiClient.TOOL_CONTROL_VOLUME}",
            ),
        )
        assertTrue(
            CompanionOrchestrator.shouldSkipTtsForAction(
                com.example.data.phone.PhoneCommand.Flashlight(true),
                "Local Flashlight",
            ),
        )
        assertFalse(
            CompanionOrchestrator.shouldSkipTtsForAction(
                com.example.data.phone.PhoneCommand.None,
                "Abyss Pro",
            ),
        )

        val app = ApplicationProvider.getApplicationContext<Application>()
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = cm.activeNetwork
        val validCaps = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(validCaps).apply {
            addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        Shadows.shadowOf(cm).setNetworkCapabilities(activeNetwork, validCaps)

        val db = Room.inMemoryDatabaseBuilder(app, CompanionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val connMonitor = ConnectivityMonitor(app)
        val executor = PhoneActionExecutor(app)
        val toolGemini = object : GeminiAiClient() {
            override suspend fun chatStream(
                userPrompt: String,
                history: List<ConversationTurn>,
                memoryContext: String,
                onPartialText: (String) -> Unit,
            ): GeminiOutcome = GeminiOutcome.Success(
                text = "",
                modelUsed = PRIMARY_MODEL,
                latencyMs = 12L,
                toolCalls = listOf(com.example.data.ai.AiToolCall(TOOL_CONTROL_MEDIA, mapOf("action" to "pause"))),
            )
        }
        val orchestrator = CompanionOrchestrator(
            messageDao = db.assistantMessageDao(),
            memoryDao = db.memoryDao(),
            notificationDao = db.notificationDao(),
            crypto = KeystoreCryptoManager(),
            settingsStore = SecureSettingsStore(app),
            connectivityMonitor = connMonitor,
            memoryRetriever = LocalMemoryRetriever(db.memoryDao(), KeystoreCryptoManager()),
            geminiClient = toolGemini,
            contactsManager = DeviceContactsManager(app),
            phoneExecutor = executor,
            reminderScheduler = ReminderScheduler(app, db.reminderDao()),
        )

        val toolResp = orchestrator.processInput("could you quiet down my tunes please", "Voice")
        assertTrue(toolResp.reasoningTier.startsWith("Abyss Pro · Tool:"))
        assertFalse(toolResp.reasoningTier.contains("gemini", ignoreCase = true))

        connMonitor.release()
        executor.release()
        db.close()
    }
}
