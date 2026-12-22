package com.example.data.wear

import com.example.domain.model.OperationalState
import com.example.domain.wear.WearBridgeStatus
import com.example.domain.wear.WearMessagePayload
import com.example.domain.wear.WearOsDataLayerBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Interface-ready stub for future Wear OS Data Layer integration.
 * Explicitly reports UNAVAILABLE rather than fabricating connected watch nodes.
 */
@Singleton
class StubWearOsBridge @Inject constructor() : WearOsDataLayerBridge {

    private val _bridgeStatus = MutableStateFlow(
        WearBridgeStatus(
            state = OperationalState.UNAVAILABLE,
            protocolVersion = "wear-datalayer-v1 (contract ready)",
            connectedNodes = emptyList(),
            registeredCapabilities = listOf(
                WearOsDataLayerBridge.CAPABILITY_AI_COMPANION,
                WearOsDataLayerBridge.CAPABILITY_VOICE_RELAY,
            ),
            statusMessage = "Wear OS companion module (:wear) is not attached yet. Contracts and message paths are ready.",
        ),
    )
    override val bridgeStatus: StateFlow<WearBridgeStatus> = _bridgeStatus.asStateFlow()

    override suspend fun probeNodes(): WearBridgeStatus {
        return _bridgeStatus.value
    }

    override suspend fun sendPayload(nodeId: String, payload: WearMessagePayload): Result<Unit> {
        return Result.failure(
            IllegalStateException("Wear OS node $nodeId is UNAVAILABLE; hardware Data Layer transport is not yet linked."),
        )
    }

    override suspend fun pushContextSnapshot(snapshotJson: String): Result<Unit> {
        return Result.failure(
            IllegalStateException("Wear OS context sync is UNAVAILABLE until a :wear module is attached."),
        )
    }
}
