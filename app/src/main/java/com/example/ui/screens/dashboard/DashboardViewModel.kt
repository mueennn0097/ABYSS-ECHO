package com.example.ui.screens.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.network.ConnectivitySnapshot
import com.example.data.phone.AppPermissionsSummary
import com.example.data.phone.BatteryInfo
import com.example.data.repository.CompanionRepository
import com.example.data.voice.AndroidVoiceEngine
import com.example.data.wakeword.WakeWordEngine
import com.example.data.wakeword.WakeWordModelState
import com.example.domain.ble.BleScanSnapshot
import com.example.domain.model.AiServiceStatus
import com.example.domain.model.BluetoothAudioSnapshot
import com.example.domain.model.CompanionSettings
import com.example.domain.model.DeviceTelemetry
import com.example.domain.model.VoiceSessionPhase
import com.example.domain.wear.WearBridgeStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DashboardUiState(
    val aiServiceStatus: AiServiceStatus,
    val connectivity: ConnectivitySnapshot,
    val bluetoothAudio: BluetoothAudioSnapshot,
    val bleScan: BleScanSnapshot,
    val wearStatus: WearBridgeStatus,
    val remoteDevice: DeviceTelemetry,
    val settings: CompanionSettings,
    val isWakeWordListening: Boolean,
    val wakeWordModelState: WakeWordModelState,
    val voicePhase: VoiceSessionPhase,
    val rmsLevel: Float,
    val speechEnergy: Float,
    val memoryCount: Int,
    val unreadNotifications: Int,
    val commsCount: Int,
    val activeReminderCount: Int,
    val isRefreshing: Boolean,
    val phoneBattery: BatteryInfo,
    val permissionsSummary: AppPermissionsSummary,
    val permissionsBannerDismissed: Boolean,
    val shouldAutoPromptPermissions: Boolean,
)

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val repository: CompanionRepository,
    private val wakeWordEngine: WakeWordEngine,
    private val voiceEngine: AndroidVoiceEngine,
) : ViewModel() {

    private val isRefreshing = MutableStateFlow(false)
    private val permissionsSummary = MutableStateFlow(repository.getPermissionsSummary())
    private val permissionsBannerDismissed = MutableStateFlow(false)
    private val shouldAutoPromptPermissions = MutableStateFlow(
        !repository.getPermissionsSummary().allCoreGranted && !repository.hasPromptedInitialPermissions(),
    )

    init {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            wakeWordEngine.ensureModelReady(repository.settings.value.wakeWord)
            repository.refreshSystemStatus()
        }
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        combine(
            repository.aiServiceStatus,
            repository.connectivityState,
            repository.bluetoothAudioState,
            repository.bleScanState,
            repository.settings,
        ) { aiStatus, conn, bt, ble, settings ->
            CoreStatus(aiStatus, conn, bt, ble, settings)
        },
        combine(
            repository.wearBridgeStatus,
            repository.remoteDeviceStatus,
            wakeWordEngine.isListening,
            wakeWordEngine.modelState,
            isRefreshing,
        ) { wear, remote, wwListening, wwModel, refreshing ->
            LiveStatus(wear, remote, wwListening, wwModel, refreshing)
        },
        combine(
            repository.batteryState,
            voiceEngine.phase,
            voiceEngine.rmsLevel,
            voiceEngine.ttsSpeechLevel,
            combine(permissionsSummary, permissionsBannerDismissed) { perms, dismissed -> perms to dismissed },
        ) { battery, phase, rms, ttsEnergy, permsPair ->
            TelemetryAndVoice(battery, phase, rms, ttsEnergy, permsPair.first, permsPair.second)
        },
        combine(
            repository.memoryItems,
            repository.notifications,
            repository.commsLogs,
            repository.reminders,
        ) { memory, notifications, comms, reminders ->
            Counts(
                memory.size,
                notifications.count { !it.isRead },
                comms.size,
                reminders.count { it.isActive && !it.isTriggered },
            )
        },
    ) { core, live, teleVoice, counts ->
        DashboardUiState(
            aiServiceStatus = core.aiStatus,
            connectivity = core.conn,
            bluetoothAudio = core.bt,
            bleScan = core.ble,
            wearStatus = live.wear,
            remoteDevice = live.remote,
            settings = core.settings,
            isWakeWordListening = live.wwListening,
            wakeWordModelState = live.wwModel,
            voicePhase = teleVoice.phase,
            rmsLevel = teleVoice.rms,
            speechEnergy = teleVoice.speechEnergy,
            memoryCount = counts.memory,
            unreadNotifications = counts.unreadNotes,
            commsCount = counts.comms,
            activeReminderCount = counts.activeReminders,
            isRefreshing = live.refreshing,
            phoneBattery = teleVoice.battery,
            permissionsSummary = teleVoice.permissionsSummary,
            permissionsBannerDismissed = teleVoice.permissionsBannerDismissed,
            shouldAutoPromptPermissions = shouldAutoPromptPermissions.value && !teleVoice.permissionsSummary.allCoreGranted,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DashboardUiState(
            aiServiceStatus = repository.aiServiceStatus.value,
            connectivity = repository.connectivityState.value,
            bluetoothAudio = repository.bluetoothAudioState.value,
            bleScan = repository.bleScanState.value,
            wearStatus = repository.wearBridgeStatus.value,
            remoteDevice = repository.remoteDeviceStatus.value,
            settings = repository.settings.value,
            isWakeWordListening = wakeWordEngine.isListening.value,
            wakeWordModelState = wakeWordEngine.modelState.value,
            voicePhase = voiceEngine.phase.value,
            rmsLevel = voiceEngine.rmsLevel.value,
            speechEnergy = voiceEngine.ttsSpeechLevel.value,
            memoryCount = 0,
            unreadNotifications = 0,
            commsCount = 0,
            activeReminderCount = 0,
            isRefreshing = false,
            phoneBattery = repository.batteryState.value,
            permissionsSummary = permissionsSummary.value,
            permissionsBannerDismissed = false,
            shouldAutoPromptPermissions = shouldAutoPromptPermissions.value,
        ),
    )

    fun refreshPermissions() {
        permissionsSummary.value = repository.getPermissionsSummary()
        if (permissionsSummary.value.allCoreGranted) {
            shouldAutoPromptPermissions.value = false
        }
    }

    fun consumeAutoPromptPermissions() {
        shouldAutoPromptPermissions.value = false
        repository.markInitialPermissionsPrompted()
    }

    fun dismissPermissionsBanner() {
        permissionsBannerDismissed.value = true
    }

    fun refreshOnResume() {
        refreshPermissions()
        viewModelScope.launch {
            repository.refreshBleAdapter()
            repository.refreshBluetoothDevices()
            repository.refreshRemoteDeviceStatus()
        }
    }

    fun refreshStatus() {
        if (isRefreshing.value) return
        refreshPermissions()
        viewModelScope.launch {
            isRefreshing.value = true
            try {
                repository.refreshBleAdapter()
                repository.refreshSystemStatus()
            } finally {
                isRefreshing.value = false
            }
        }
    }

    private data class CoreStatus(
        val aiStatus: AiServiceStatus,
        val conn: ConnectivitySnapshot,
        val bt: BluetoothAudioSnapshot,
        val ble: BleScanSnapshot,
        val settings: CompanionSettings,
    )

    private data class LiveStatus(
        val wear: WearBridgeStatus,
        val remote: DeviceTelemetry,
        val wwListening: Boolean,
        val wwModel: WakeWordModelState,
        val refreshing: Boolean,
    )

    private data class TelemetryAndVoice(
        val battery: BatteryInfo,
        val phase: VoiceSessionPhase,
        val rms: Float,
        val speechEnergy: Float,
        val permissionsSummary: AppPermissionsSummary,
        val permissionsBannerDismissed: Boolean,
    )

    private data class Counts(
        val memory: Int,
        val unreadNotes: Int,
        val comms: Int,
        val activeReminders: Int,
    )
}
