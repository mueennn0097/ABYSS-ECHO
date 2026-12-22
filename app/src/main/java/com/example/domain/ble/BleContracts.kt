package com.example.domain.ble

import com.example.domain.model.DeviceTelemetry
import com.example.domain.model.OperationalState
import kotlinx.coroutines.flow.StateFlow

data class BleScanSnapshot(
    val state: OperationalState,
    val isBluetoothAvailable: Boolean,
    val isBluetoothEnabled: Boolean,
    val isScanning: Boolean,
    val statusDetail: String,
    val discoveredDevices: List<DeviceTelemetry>,
    val connectedDevice: DeviceTelemetry?,
    val pairedDevices: List<DeviceTelemetry> = emptyList(),
    val connectedBluetoothDevices: List<DeviceTelemetry> = emptyList(),
    val hasBluetoothPermission: Boolean = false,
)

/**
 * Contract for real Android Bluetooth & BLE smartwatch discovery and GATT connection lifecycle.
 * Hardware integration is isolated here so UI and domain layers remain pure and testable.
 */
interface BleDiscoveryService {
    val scanState: StateFlow<BleScanSnapshot>

    fun refreshAdapterState()
    fun startDiscovery(hasRuntimePermission: Boolean)
    fun stopDiscovery()
    fun connectToDevice(address: String, hasRuntimePermission: Boolean)
    fun disconnectCurrent()
    fun release() {}
}
