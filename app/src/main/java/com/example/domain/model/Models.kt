package com.example.domain.model

/**
 * Explicitly distinguishes operational source state across all screens and hardware interfaces.
 */
enum class OperationalState(val label: String) {
    CONNECTED("CONNECTED"),
    SIMULATED("LIMITED"),
    UNAVAILABLE("UNAVAILABLE"),
}

enum class VoiceSessionPhase {
    IDLE,
    WAKE_WORD_DETECTED,
    LISTENING,
    PROCESSING,
    SPEAKING,
    ERROR,
    UNAVAILABLE,
}

enum class CommsChannel(val displayName: String) {
    PHONE_DIALER("Phone Dialer"),
    SMS_COMPOSER("SMS Composer"),
    WHATSAPP("WhatsApp Intent"),
    DIRECT_CALL("Direct Call"),
}

enum class MemoryCategory(val displayName: String) {
    PREFERENCE("Preference"),
    ROUTINE("Routine"),
    CONTEXT("Context"),
    CONTACT("Contact"),
}

enum class AiRoutingTier(val displayName: String) {
    ON_DEVICE("On-Device"),
    CLOUD_REASONING("Abyss Cloud"),
    FALLBACK("Local Action / Offline"),
}

enum class ConnectivityLevel(val displayLabel: String) {
    ONLINE_VALIDATED("Internet Connected"),
    CONNECTED_NO_INTERNET("Connected · No Internet"),
    NO_NETWORK("No Network Connection"),
}

enum class SttEngineMode(val displayLabel: String) {
    ON_DEVICE_AVAILABLE("On-device STT available"),
    SYSTEM_FALLBACK("System STT (may require internet)"),
    UNAVAILABLE("Speech recognition unavailable"),
}

data class BluetoothAudioSnapshot(
    val isBluetoothHeadsetConnected: Boolean = false,
    val deviceName: String? = null,
    val hasBluetoothMicrophone: Boolean = false,
    val isScoOrCommActive: Boolean = false,
    val isBluetoothOutputActive: Boolean = false,
    val audioFocusHeld: Boolean = false,
    val hasBluetoothConnectPermission: Boolean = true,
    val activeInputLabel: String = "Phone Microphone",
    val activeOutputLabel: String = "Phone Speaker",
    val statusDetail: String = "No Bluetooth audio headset connected.",
    val lastRouteNotice: String? = null,
)

data class AssistantRoleStatus(
    val isDefaultAssistant: Boolean = false,
    val roleSupported: Boolean = false,
    val statusLabel: String = "Not set as default assistant",
)

data class AiServiceStatus(
    val state: OperationalState,
    val phaseLabel: String,
    val latencyMs: Long?,
    val activeModelTier: String,
    val lastSyncEpochMs: Long?,
    val message: String,
)

data class AssistantMessage(
    val id: String,
    val role: String, // "user" or "assistant" or "system"
    val text: String,
    val timestampMs: Long,
    val state: OperationalState,
    val reasoningTier: String? = null,
    val latencyMs: Long? = null,
)

data class DeviceTelemetry(
    val deviceName: String,
    val address: String,
    val rssiDbm: Int?,
    val batteryPercent: Int?,
    val firmwareVersion: String?,
    val state: OperationalState,
    val transport: String,
)

data class WatchNotificationItem(
    val id: String,
    val appName: String,
    val title: String,
    val body: String,
    val priority: String,
    val timestampMs: Long,
    val isRead: Boolean,
    val forwardedToWatch: Boolean,
    val sourceState: OperationalState,
)

data class CommsActionRecord(
    val id: String,
    val channel: CommsChannel,
    val recipientName: String,
    val destination: String,
    val messageBody: String,
    val confirmedByUser: Boolean,
    val outcomeState: OperationalState,
    val statusNote: String,
    val timestampMs: Long,
)

data class MemoryItem(
    val id: String,
    val category: MemoryCategory,
    val key: String,
    val value: String,
    val pinned: Boolean,
    val sourceState: OperationalState,
    val updatedAtMs: Long,
)

data class ReminderItem(
    val id: String,
    val title: String,
    val message: String,
    val triggerAtMs: Long,
    val isActive: Boolean,
    val isTriggered: Boolean,
    val createdAtMs: Long,
)

data class HybridAiSubsystem(
    val name: String,
    val tier: AiRoutingTier,
    val state: OperationalState,
    val latencyMs: Long?,
    val detail: String,
)

data class CompanionSettings(
    val requireConfirmationForComms: Boolean = false,
    val preferDirectCall: Boolean = true,
    val shareMemoryWithGemini: Boolean = true,
    val voiceHandsFreeEnabled: Boolean = true,
    val preferOfflineStt: Boolean = false,
    val preferBluetoothAudio: Boolean = true,
    val pairingLabel: String = "Unpaired Watch",
    val wakeWordEnabled: Boolean = false,
    val wakeWord: String = "Hey Jarvis",
    val wakeWordSensitivity: Float = 0.88f,
    val lastBootNotice: String? = null,
)

data class PendingCommsRequest(
    val channel: CommsChannel,
    val recipientName: String,
    val destination: String,
    val messageBody: String,
)

data class ContactOption(
    val id: String,
    val name: String,
    val phoneNumber: String,
    val label: String,
)
