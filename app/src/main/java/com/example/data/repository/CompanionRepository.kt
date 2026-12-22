package com.example.data.repository

import android.content.Context
import com.example.data.ai.CompanionOrchestrator
import com.example.data.ai.GeminiAiClient
import com.example.data.ai.GeminiOutcome
import com.example.data.ai.OrchestratorResponse
import com.example.data.assistant.AssistantRoleHelper
import com.example.data.audio.BluetoothAudioRouter
import com.example.data.local.AssistantMessageDao
import com.example.data.local.CommsAuditDao
import com.example.data.local.CommsAuditEntity
import com.example.data.local.MemoryDao
import com.example.data.local.MemoryEntryEntity
import com.example.data.local.NotificationDao
import com.example.data.local.ReminderDao
import com.example.data.local.SecureSettingsStore
import com.example.data.network.ConnectivityMonitor
import com.example.data.network.ConnectivitySnapshot
import com.example.data.phone.AppPermissionsHelper
import com.example.data.phone.AppPermissionsSummary
import com.example.data.phone.BatteryInfo
import com.example.data.phone.DeviceContactsManager
import com.example.data.phone.PhoneActionExecutor
import com.example.data.phone.PhoneContact
import com.example.data.reminder.ReminderScheduler
import com.example.data.security.KeystoreCryptoManager
import com.example.data.voice.AndroidVoiceEngine
import com.example.data.wakeword.WakeWordEngine
import com.example.data.wakeword.WakeWordModelState
import com.example.domain.ble.BleDiscoveryService
import com.example.domain.ble.BleScanSnapshot
import com.example.domain.model.AiRoutingTier
import com.example.domain.model.AiServiceStatus
import com.example.domain.model.AssistantMessage
import com.example.domain.model.BluetoothAudioSnapshot
import com.example.domain.model.CommsActionRecord
import com.example.domain.model.CommsChannel
import com.example.domain.model.CompanionSettings
import com.example.domain.model.DeviceTelemetry
import com.example.domain.model.HybridAiSubsystem
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryItem
import com.example.domain.model.OperationalState
import com.example.domain.model.PendingCommsRequest
import com.example.domain.model.ReminderItem
import com.example.domain.model.SttEngineMode
import com.example.domain.model.WatchNotificationItem
import com.example.domain.wear.WearBridgeStatus
import com.example.domain.wear.WearOsDataLayerBridge
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Standalone repository coordinating local Room storage, Keystore encryption, Hey Jarvis wake word,
 * Bluetooth audio routing, connectivity validation, and Firebase AI Logic Gemini reasoning.
 */
@Singleton
class CompanionRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsStore: SecureSettingsStore,
    private val crypto: KeystoreCryptoManager,
    private val memoryDao: MemoryDao,
    private val notificationDao: NotificationDao,
    private val messageDao: AssistantMessageDao,
    private val commsAuditDao: CommsAuditDao,
    private val reminderDao: ReminderDao,
    private val bleService: BleDiscoveryService,
    private val wearBridge: WearOsDataLayerBridge,
    private val contactsManager: DeviceContactsManager,
    private val phoneExecutor: PhoneActionExecutor,
    private val reminderScheduler: ReminderScheduler,
    private val connectivityMonitor: ConnectivityMonitor,
    private val bluetoothAudioRouter: BluetoothAudioRouter,
    private val voiceEngine: AndroidVoiceEngine,
    private val wakeWordEngine: WakeWordEngine,
    private val orchestrator: CompanionOrchestrator,
    private val geminiClient: GeminiAiClient,
) {
    private val repoScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    val settings: StateFlow<CompanionSettings> = settingsStore.settings
    val bleScanState: StateFlow<BleScanSnapshot> = bleService.scanState
    val wearBridgeStatus: StateFlow<WearBridgeStatus> = wearBridge.bridgeStatus
    val connectivityState: StateFlow<ConnectivitySnapshot> = connectivityMonitor.state
    val bluetoothAudioState: StateFlow<BluetoothAudioSnapshot> = bluetoothAudioRouter.state
    val bluetoothDisconnectionEvents: SharedFlow<String> = bluetoothAudioRouter.disconnectionEvents
    val batteryState: StateFlow<BatteryInfo> = phoneExecutor.batteryState
    val sttMode: StateFlow<SttEngineMode> = voiceEngine.sttMode
    val isTtsReady: StateFlow<Boolean> = voiceEngine.isTtsReady

    private val _aiServiceStatus = MutableStateFlow(buildAiStatusSnapshot())
    val aiServiceStatus: StateFlow<AiServiceStatus> = _aiServiceStatus.asStateFlow()

    private val _hybridSubsystems = MutableStateFlow(buildSystemSubsystems())
    val hybridSubsystems: StateFlow<List<HybridAiSubsystem>> = _hybridSubsystems.asStateFlow()

    private val _remoteDeviceStatus = MutableStateFlow(
        DeviceTelemetry(
            deviceName = "AI-Native Watch (Unpaired)",
            address = "Pending BLE / Wear OS",
            rssiDbm = null,
            batteryPercent = null,
            firmwareVersion = null,
            state = OperationalState.UNAVAILABLE,
            transport = "Not linked",
        ),
    )
    val remoteDeviceStatus: StateFlow<DeviceTelemetry> = _remoteDeviceStatus.asStateFlow()

    init {
        repoScope.launch {
            combine(
                connectivityMonitor.state,
                bluetoothAudioRouter.state,
                bleService.scanState,
                wakeWordEngine.isListening,
                wakeWordEngine.modelState,
                voiceEngine.sttMode,
                voiceEngine.isTtsReady,
            ) { _ ->
                Unit
            }.collect {
                _aiServiceStatus.value = buildAiStatusSnapshot()
                _hybridSubsystems.value = buildSystemSubsystems()
                syncRemoteDeviceSnapshot()
            }
        }
    }

    val assistantMessages: Flow<List<AssistantMessage>> = messageDao.observeAll().map { rows ->
        rows.map { row ->
            AssistantMessage(
                id = row.id,
                role = row.role,
                text = row.text,
                timestampMs = row.timestampMs,
                state = parseState(row.state),
                reasoningTier = row.reasoningTier,
                latencyMs = row.latencyMs,
            )
        }
    }

    val notifications: Flow<List<WatchNotificationItem>> = notificationDao.observeAll().map { rows ->
        rows.map { row ->
            WatchNotificationItem(
                id = row.id,
                appName = row.appName,
                title = row.title,
                body = row.body,
                priority = row.priority,
                timestampMs = row.timestampMs,
                isRead = row.isRead,
                forwardedToWatch = row.forwardedToWatch,
                sourceState = parseState(row.sourceState),
            )
        }
    }

    val memoryItems: Flow<List<MemoryItem>> = memoryDao.observeAll().map { rows ->
        rows.map { row ->
            val decrypted = crypto.decryptResult(row.encryptedValue)
            MemoryItem(
                id = row.id,
                category = runCatching { MemoryCategory.valueOf(row.category) }.getOrDefault(MemoryCategory.CONTEXT),
                key = row.key,
                value = decrypted.getOrNull()?.takeIf { it.isNotEmpty() } ?: "[Encrypted value unavailable]",
                pinned = row.pinned,
                sourceState = parseState(row.sourceState),
                updatedAtMs = row.updatedAtMs,
            )
        }
    }

    val reminders: Flow<List<ReminderItem>> = reminderDao.observeAll().map { rows ->
        rows.map { row ->
            ReminderItem(
                id = row.id,
                title = row.title,
                message = row.message,
                triggerAtMs = row.triggerAtMs,
                isActive = row.isActive,
                isTriggered = row.isTriggered,
                createdAtMs = row.createdAtMs,
            )
        }
    }

    val commsLogs: Flow<List<CommsActionRecord>> = commsAuditDao.observeAll().map { rows ->
        rows.map { row ->
            CommsActionRecord(
                id = row.id,
                channel = runCatching { CommsChannel.valueOf(row.channel) }.getOrDefault(CommsChannel.PHONE_DIALER),
                recipientName = row.recipientName,
                destination = row.destination,
                messageBody = row.messageBody,
                confirmedByUser = row.confirmedByUser,
                outcomeState = parseState(row.outcomeState),
                statusNote = row.statusNote,
                timestampMs = row.timestampMs,
            )
        }
    }

    fun isKeystoreReady(): Boolean = crypto.isKeystoreReady()

    fun setRequireConfirmationForComms(required: Boolean) = settingsStore.setRequireConfirmationForComms(required)
    fun setPreferDirectCall(enabled: Boolean) = settingsStore.setPreferDirectCall(enabled)
    fun setShareMemoryWithGemini(enabled: Boolean) = settingsStore.setShareMemoryWithGemini(enabled)
    fun setVoiceHandsFreeEnabled(enabled: Boolean) = settingsStore.setVoiceHandsFreeEnabled(enabled)
    fun setPreferOfflineStt(enabled: Boolean) = settingsStore.setPreferOfflineStt(enabled)
    fun setPreferBluetoothAudio(enabled: Boolean) = settingsStore.setPreferBluetoothAudio(enabled)
    fun updatePairingLabel(label: String) = settingsStore.updatePairingLabel(label)
    fun setWakeWordEnabled(enabled: Boolean) = settingsStore.setWakeWordEnabled(enabled)
    fun setCustomWakeWord(word: String) = settingsStore.setCustomWakeWord(word)
    fun setWakeWordSensitivity(sensitivity: Float) = settingsStore.setWakeWordSensitivity(sensitivity)
    fun dismissBootNotice() = settingsStore.setLastBootNotice(null)

    fun refreshBleAdapter() = bleService.refreshAdapterState()
    fun startBleScan(hasPermission: Boolean) = bleService.startDiscovery(hasPermission)
    fun stopBleScan() = bleService.stopDiscovery()
    fun connectBleDevice(address: String, hasPermission: Boolean) = bleService.connectToDevice(address, hasPermission)
    fun disconnectBleDevice() = bleService.disconnectCurrent()

    suspend fun refreshSystemStatus() {
        connectivityMonitor.verifyUsableInternet()
        bluetoothAudioRouter.refreshDevices()
        voiceEngine.isSpeechRecognitionAvailable()
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            wakeWordEngine.ensureModelReady(settingsStore.settings.value.wakeWord)
        }
        refreshRemoteDeviceStatus()
        _aiServiceStatus.value = buildAiStatusSnapshot()
        _hybridSubsystems.value = buildSystemSubsystems()
    }

    suspend fun refreshRemoteDeviceStatus() {
        bleService.refreshAdapterState()
        bluetoothAudioRouter.refreshDevices()
        wearBridge.probeNodes()
        syncRemoteDeviceSnapshot()
    }

    private fun syncRemoteDeviceSnapshot() {
        val bt = bluetoothAudioRouter.state.value
        val ble = bleService.scanState.value
        val wear = wearBridge.bridgeStatus.value
        val connectedGatt = ble.connectedDevice
        val connectedBt = ble.connectedBluetoothDevices.firstOrNull()

        _remoteDeviceStatus.value = when {
            connectedGatt != null && connectedGatt.state == OperationalState.CONNECTED -> connectedGatt
            connectedBt != null -> connectedBt
            bt.isBluetoothHeadsetConnected -> DeviceTelemetry(
                deviceName = bt.deviceName ?: "Bluetooth Audio Headset",
                address = "Active Audio Route",
                rssiDbm = null,
                batteryPercent = null,
                firmwareVersion = null,
                state = OperationalState.CONNECTED,
                transport = "Bluetooth HFP / Communication Audio",
            )
            wear.connectedNodes.isNotEmpty() -> {
                val node = wear.connectedNodes.first()
                DeviceTelemetry(
                    deviceName = node.displayName,
                    address = node.nodeId,
                    rssiDbm = null,
                    batteryPercent = null,
                    firmwareVersion = wear.protocolVersion,
                    state = wear.state,
                    transport = "Wear OS Data Layer",
                )
            }
            else -> DeviceTelemetry(
                deviceName = "AI-Native Watch / Headset",
                address = when {
                    !ble.isBluetoothAvailable -> "Bluetooth unavailable"
                    !ble.isBluetoothEnabled -> "Bluetooth turned off"
                    ble.pairedDevices.isNotEmpty() -> "${ble.pairedDevices.size} paired · idle"
                    else -> "No Bluetooth peripheral connected"
                },
                rssiDbm = null,
                batteryPercent = null,
                firmwareVersion = null,
                state = OperationalState.UNAVAILABLE,
                transport = if (ble.isBluetoothEnabled) "BLE & BT Audio standby" else "Bluetooth disabled",
            )
        }
    }

    fun release() {
        repoScope.cancel()
        bleService.release()
        bluetoothAudioRouter.release()
        phoneExecutor.release()
        connectivityMonitor.release()
    }

    suspend fun sendDeviceCommand(command: String, value: String? = null): Pair<OperationalState, String> {
        val wear = wearBridge.probeNodes()
        val node = wear.connectedNodes.firstOrNull()
            ?: return OperationalState.UNAVAILABLE to
                "No paired Wear OS node attached to receive '$command'. Use Bluetooth Headphones or BLE scan above."
        val res = wearBridge.sendPayload(
            nodeId = node.nodeId,
            payload = com.example.domain.wear.WearMessagePayload(
                path = com.example.domain.wear.WearOsDataLayerBridge.PATH_ASSISTANT_EVENT,
                jsonBody = """{"command":"$command","value":"${value.orEmpty()}"}""",
            ),
        )
        return if (res.isSuccess) {
            OperationalState.CONNECTED to "Dispatched '$command' to ${node.displayName}."
        } else {
            OperationalState.UNAVAILABLE to (res.exceptionOrNull()?.message ?: "Watch command unavailable.")
        }
    }

    suspend fun sendAssistantPrompt(
        prompt: String,
        sourceLabel: String = "Text Assistant",
        onStreamingText: (String) -> Unit = {},
    ): OrchestratorResponse {
        val resp = orchestrator.processInput(
            rawInput = prompt,
            sourceLabel = sourceLabel,
            onStreamingText = onStreamingText,
        )
        _aiServiceStatus.value = buildAiStatusSnapshot()
        return resp
    }

    suspend fun clearConversation() = messageDao.clearAll()

    suspend fun summarizeNotificationsWithGemini(): Pair<OperationalState, String> {
        val conn = connectivityMonitor.verifyUsableInternet()
        if (!conn.hasUsableInternet) {
            return OperationalState.UNAVAILABLE to ConnectivityMonitor.OFFLINE_AI_MESSAGE
        }
        val notes = notificationDao.getRecentSnapshot()
        if (notes.isEmpty()) {
            return OperationalState.CONNECTED to "No notifications available to summarize."
        }
        val lines = notes.take(10).map { "${it.appName}: ${it.title} — ${it.body}" }
        return when (val outcome = geminiClient.summarizeNotifications(lines)) {
            is GeminiOutcome.Success -> OperationalState.CONNECTED to outcome.text
            is GeminiOutcome.AuthOrAppCheckError -> OperationalState.UNAVAILABLE to outcome.message
            is GeminiOutcome.RateLimited -> OperationalState.UNAVAILABLE to outcome.message
            is GeminiOutcome.ServiceUnavailable -> OperationalState.UNAVAILABLE to outcome.message
            is GeminiOutcome.Timeout -> OperationalState.UNAVAILABLE to outcome.message
            is GeminiOutcome.Error -> OperationalState.UNAVAILABLE to outcome.message
        }
    }

    suspend fun markNotificationRead(id: String) = notificationDao.markRead(id)
    suspend fun markAllNotificationsRead() = notificationDao.markAllRead()
    suspend fun deleteNotification(id: String) = notificationDao.deleteById(id)

    suspend fun saveMemoryEntry(
        category: MemoryCategory,
        key: String,
        value: String,
        pinned: Boolean,
    ): Pair<Boolean, String> {
        val encryptedResult = crypto.encryptResult(value.trim())
        if (encryptedResult.isFailure) {
            return false to "Android Keystore encryption failed; memory was NOT saved."
        }
        val entity = MemoryEntryEntity(
            id = UUID.randomUUID().toString(),
            category = category.name,
            key = key.trim(),
            encryptedValue = encryptedResult.getOrThrow(),
            pinned = pinned,
            sourceState = OperationalState.CONNECTED.name,
            updatedAtMs = System.currentTimeMillis(),
        )
        memoryDao.upsert(entity)
        return true to "Saved encrypted memory locally."
    }

    suspend fun toggleMemoryPinned(id: String, pinned: Boolean) = memoryDao.setPinned(id, pinned)
    suspend fun deleteMemory(id: String) = memoryDao.deleteById(id)

    suspend fun dispatchConfirmedComms(request: PendingCommsRequest): CommsActionRecord {
        val now = System.currentTimeMillis()
        val (ok, note) = when (request.channel) {
            CommsChannel.DIRECT_CALL -> phoneExecutor.placeCallOrDial(request.destination, preferDirectCall = true)
            CommsChannel.PHONE_DIALER -> phoneExecutor.launchDialer(request.destination)
            CommsChannel.SMS_COMPOSER -> phoneExecutor.launchSmsComposer(request.destination, request.messageBody)
            CommsChannel.WHATSAPP -> phoneExecutor.launchWhatsApp(request.destination, request.messageBody)
        }
        val outcomeState = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE

        val entity = CommsAuditEntity(
            id = UUID.randomUUID().toString(),
            channel = request.channel.name,
            recipientName = request.recipientName.trim().ifEmpty { request.destination.trim() },
            destination = request.destination.trim(),
            messageBody = request.messageBody.trim(),
            confirmedByUser = true,
            outcomeState = outcomeState.name,
            statusNote = note,
            timestampMs = now,
        )
        commsAuditDao.insert(entity)

        return CommsActionRecord(
            id = entity.id,
            channel = request.channel,
            recipientName = entity.recipientName,
            destination = entity.destination,
            messageBody = entity.messageBody,
            confirmedByUser = true,
            outcomeState = outcomeState,
            statusNote = note,
            timestampMs = now,
        )
    }

    suspend fun clearAllLocalCaches() {
        memoryDao.clearAll()
        notificationDao.clearAll()
        messageDao.clearAll()
        commsAuditDao.clearAll()
        reminderDao.clearAll()
        settingsStore.wipeAllSensitiveData()
    }

    fun hasContactsPermission(): Boolean = contactsManager.hasContactsPermission()
    fun hasCallPhonePermission(): Boolean = phoneExecutor.hasCallPhonePermission()
    fun getPermissionsSummary(): AppPermissionsSummary = AppPermissionsHelper.getSummary(context)
    fun hasPromptedInitialPermissions(): Boolean = settingsStore.hasPromptedInitialPermissions()
    fun markInitialPermissionsPrompted() = settingsStore.setInitialPermissionsPrompted(true)
    fun openAppDetailsSettings() = AppPermissionsHelper.openAppDetailsSettings(context)
    suspend fun searchContacts(query: String): List<PhoneContact> = contactsManager.searchContacts(query)
    fun getBatteryInfo(): BatteryInfo = phoneExecutor.getBatteryInfo()
    suspend fun scheduleReminder(title: String, message: String, delayMinutes: Long): Pair<Boolean, String> =
        reminderScheduler.scheduleReminder(UUID.randomUUID().toString(), title, message, delayMinutes)
    suspend fun cancelReminder(reminderId: String) = reminderScheduler.cancelReminder(reminderId)
    fun refreshBluetoothDevices() = bluetoothAudioRouter.refreshDevices()

    private fun buildAiStatusSnapshot(): AiServiceStatus {
        val conn = connectivityMonitor.state.value
        return if (conn.hasUsableInternet) {
            AiServiceStatus(
                state = OperationalState.CONNECTED,
                phaseLabel = "Abyss Cloud",
                latencyMs = null,
                activeModelTier = "${GeminiAiClient.displayModelLabel(GeminiAiClient.PRIMARY_MODEL)} → ${GeminiAiClient.displayModelLabel(GeminiAiClient.FALLBACK_MODEL)}",
                lastSyncEpochMs = conn.lastCheckedMs,
                message = "Internet validated via ${conn.transportLabel}. Abyss Cloud AI ready (App Check protected).",
            )
        } else {
            AiServiceStatus(
                state = OperationalState.UNAVAILABLE,
                phaseLabel = "Offline",
                latencyMs = null,
                activeModelTier = "Abyss Cloud (Offline)",
                lastSyncEpochMs = conn.lastCheckedMs,
                message = ConnectivityMonitor.OFFLINE_AI_MESSAGE,
            )
        }
    }

    private fun buildSystemSubsystems(): List<HybridAiSubsystem> {
        val conn = connectivityMonitor.state.value
        val bt = bluetoothAudioRouter.state.value
        val modelState = wakeWordEngine.modelState.value
        val isListening = wakeWordEngine.isListening.value
        val role = AssistantRoleHelper.getStatus(context)
        val stt = voiceEngine.sttMode.value
        val ttsReady = voiceEngine.isTtsReady.value

        val wakeState = when {
            isListening -> OperationalState.CONNECTED
            modelState is WakeWordModelState.BackboneAndKeywordReady -> OperationalState.SIMULATED
            else -> OperationalState.UNAVAILABLE
        }
        val wakeDetail = when {
            isListening -> "Listening locally for \"${settingsStore.settings.value.wakeWord}\" via LiteRT."
            modelState is WakeWordModelState.BackboneAndKeywordReady -> "Hey Jarvis model validated and ready. Toggle listening on to monitor."
            modelState is WakeWordModelState.RuntimeError -> modelState.reason
            modelState is WakeWordModelState.BackboneUnavailable -> modelState.reason
            else -> "Wake-word model not ready."
        }

        return listOf(
            HybridAiSubsystem(
                name = "Hey Jarvis Wake Word",
                tier = AiRoutingTier.ON_DEVICE,
                state = wakeState,
                latencyMs = null,
                detail = wakeDetail,
            ),
            HybridAiSubsystem(
                name = "Abyss Cloud AI",
                tier = AiRoutingTier.CLOUD_REASONING,
                state = if (conn.hasUsableInternet) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                latencyMs = null,
                detail = if (conn.hasUsableInternet) {
                    "Primary: ${GeminiAiClient.displayModelLabel(GeminiAiClient.PRIMARY_MODEL)} · Fallback: ${GeminiAiClient.displayModelLabel(GeminiAiClient.FALLBACK_MODEL)} · App Check active."
                } else {
                    ConnectivityMonitor.OFFLINE_AI_MESSAGE
                },
            ),
            HybridAiSubsystem(
                name = "Internet Connectivity",
                tier = AiRoutingTier.CLOUD_REASONING,
                state = if (conn.hasUsableInternet) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                latencyMs = null,
                detail = "${conn.level.displayLabel} · ${conn.detail}",
            ),
            HybridAiSubsystem(
                name = "Bluetooth Audio Routing",
                tier = AiRoutingTier.ON_DEVICE,
                state = if (bt.isBluetoothHeadsetConnected) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                latencyMs = null,
                detail = "${bt.activeInputLabel} → ${bt.activeOutputLabel}. ${bt.statusDetail}",
            ),
            HybridAiSubsystem(
                name = "Speech Recognition (STT)",
                tier = if (stt == SttEngineMode.ON_DEVICE_AVAILABLE) AiRoutingTier.ON_DEVICE else AiRoutingTier.CLOUD_REASONING,
                state = when (stt) {
                    SttEngineMode.ON_DEVICE_AVAILABLE -> OperationalState.CONNECTED
                    SttEngineMode.SYSTEM_FALLBACK -> OperationalState.SIMULATED
                    SttEngineMode.UNAVAILABLE -> OperationalState.UNAVAILABLE
                },
                latencyMs = null,
                detail = stt.displayLabel,
            ),
            HybridAiSubsystem(
                name = "Text-to-Speech (TTS)",
                tier = AiRoutingTier.ON_DEVICE,
                state = if (ttsReady) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                latencyMs = null,
                detail = if (ttsReady) "Platform TTS initialized and ready." else "TTS unavailable or voice pack missing.",
            ),
            HybridAiSubsystem(
                name = "Default Digital Assistant Role",
                tier = AiRoutingTier.ON_DEVICE,
                state = if (role.isDefaultAssistant) OperationalState.CONNECTED else OperationalState.SIMULATED,
                latencyMs = null,
                detail = role.statusLabel,
            ),
            HybridAiSubsystem(
                name = "Native Actions & Encrypted Memory",
                tier = AiRoutingTier.FALLBACK,
                state = if (crypto.isKeystoreReady()) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                latencyMs = null,
                detail = "Calls, SMS composer, reminders, contacts, and Keystore-encrypted memory remain usable offline.",
            ),
        )
    }

    private fun parseState(raw: String): OperationalState {
        return runCatching { OperationalState.valueOf(raw.uppercase()) }
            .getOrDefault(OperationalState.UNAVAILABLE)
    }
}
