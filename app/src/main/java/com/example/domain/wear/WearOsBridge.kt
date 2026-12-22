package com.example.domain.wear

import com.example.domain.model.OperationalState
import kotlinx.coroutines.flow.StateFlow

data class WearNodeInfo(
    val nodeId: String,
    val displayName: String,
    val isNearby: Boolean,
    val capabilities: Set<String>,
)

data class WearBridgeStatus(
    val state: OperationalState,
    val protocolVersion: String,
    val connectedNodes: List<WearNodeInfo>,
    val registeredCapabilities: List<String>,
    val statusMessage: String,
)

data class WearMessagePayload(
    val path: String,
    val jsonBody: String,
    val requiresAck: Boolean = true,
)

/**
 * Prepared interface for future Wear OS Data Layer integration (:wear module).
 * Keeps capability paths and payload contracts explicit without fabricating hardware links.
 */
interface WearOsDataLayerBridge {
    val bridgeStatus: StateFlow<WearBridgeStatus>

    suspend fun probeNodes(): WearBridgeStatus
    suspend fun sendPayload(nodeId: String, payload: WearMessagePayload): Result<Unit>
    suspend fun pushContextSnapshot(snapshotJson: String): Result<Unit>

    companion object {
        const val CAPABILITY_AI_COMPANION = "smartwatch_ai_companion"
        const val CAPABILITY_VOICE_RELAY = "smartwatch_voice_relay"
        const val PATH_MEMORY_SYNC = "/smartwatch/v1/memory/sync"
        const val PATH_ASSISTANT_EVENT = "/smartwatch/v1/assistant/event"
        const val PATH_NOTIFICATION_MIRROR = "/smartwatch/v1/notifications/mirror"
        const val PATH_COMMS_CONFIRM = "/smartwatch/v1/comms/confirm"
    }
}
