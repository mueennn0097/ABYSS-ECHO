package com.example.ui.screens.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.repository.CompanionRepository
import com.example.domain.ble.BleScanSnapshot
import com.example.domain.model.BluetoothAudioSnapshot
import com.example.domain.model.DeviceTelemetry
import com.example.domain.model.OperationalState
import com.example.domain.wear.WearBridgeStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DeviceManagerUiState(
    val bleScan: BleScanSnapshot,
    val bluetoothAudio: BluetoothAudioSnapshot,
    val remoteDevice: DeviceTelemetry,
    val wearBridge: WearBridgeStatus,
    val lastCommandMessage: String?,
    val lastCommandState: OperationalState?,
    val hasBlePermission: Boolean,
)

@HiltViewModel
class DeviceManagerViewModel @Inject constructor(
    private val repository: CompanionRepository,
) : ViewModel() {

    private val lastCommandMessage = MutableStateFlow<String?>(null)
    private val lastCommandState = MutableStateFlow<OperationalState?>(null)
    private val hasBlePermission = MutableStateFlow(false)

    val uiState: StateFlow<DeviceManagerUiState> = combine(
        repository.bleScanState,
        repository.bluetoothAudioState,
        repository.remoteDeviceStatus,
        repository.wearBridgeStatus,
        combine(lastCommandMessage, lastCommandState, hasBlePermission) { msg, st, perm ->
            Triple(msg, st, perm)
        },
    ) { ble, btAudio, remote, wear, extra ->
        DeviceManagerUiState(
            bleScan = ble,
            bluetoothAudio = btAudio,
            remoteDevice = remote,
            wearBridge = wear,
            lastCommandMessage = extra.first,
            lastCommandState = extra.second,
            hasBlePermission = extra.third,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DeviceManagerUiState(
            bleScan = repository.bleScanState.value,
            bluetoothAudio = repository.bluetoothAudioState.value,
            remoteDevice = repository.remoteDeviceStatus.value,
            wearBridge = repository.wearBridgeStatus.value,
            lastCommandMessage = null,
            lastCommandState = null,
            hasBlePermission = false,
        ),
    )

    fun onPermissionUpdated(granted: Boolean) {
        hasBlePermission.value = granted
        repository.refreshBleAdapter()
        repository.refreshBluetoothDevices()
        viewModelScope.launch {
            repository.refreshRemoteDeviceStatus()
        }
    }

    fun startScan() {
        repository.startBleScan(hasBlePermission.value)
    }

    fun stopScan() {
        repository.stopBleScan()
    }

    fun connectPeripheral(address: String) {
        repository.connectBleDevice(address, hasBlePermission.value)
    }

    fun disconnectPeripheral() {
        repository.disconnectBleDevice()
    }

    fun refreshRemote() {
        viewModelScope.launch {
            repository.refreshBleAdapter()
            repository.refreshBluetoothDevices()
            repository.refreshRemoteDeviceStatus()
        }
    }

    fun sendWatchCommand(command: String, value: String? = null) {
        viewModelScope.launch {
            val (state, note) = repository.sendDeviceCommand(command, value)
            lastCommandState.value = state
            lastCommandMessage.value = note
        }
    }
}
