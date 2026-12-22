package com.example.ui.screens.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.assistant.AssistantRoleHelper
import com.example.data.network.ConnectivitySnapshot
import com.example.data.phone.AppPermissionsSummary
import com.example.data.repository.CompanionRepository
import com.example.data.service.CompanionForegroundService
import com.example.data.service.CompanionNotificationListenerService
import com.example.data.wakeword.WakeWordEngine
import com.example.data.wakeword.WakeWordModelState
import com.example.data.wakeword.WakeWordModelStatus
import com.example.data.wakeword.resolveWakeWordModelStatus
import com.example.domain.model.AiServiceStatus
import com.example.domain.model.AssistantRoleStatus
import com.example.domain.model.BluetoothAudioSnapshot
import com.example.domain.model.CompanionSettings
import com.example.domain.model.ReminderItem
import com.example.domain.model.SttEngineMode
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class SettingsUiState(
    val settings: CompanionSettings,
    val aiServiceStatus: AiServiceStatus,
    val connectivity: ConnectivitySnapshot,
    val bluetoothAudio: BluetoothAudioSnapshot,
    val sttMode: SttEngineMode,
    val assistantRole: AssistantRoleStatus,
    val isBatteryOptimizationIgnored: Boolean,
    val reminders: List<ReminderItem>,
    val labelDraft: String,
    val wakeWordDraft: String,
    val feedbackMessage: String?,
    val feedbackIsError: Boolean,
    val keystoreReady: Boolean,
    val isTesting: Boolean,
    val isImportingModel: Boolean,
    val isWakeWordListening: Boolean,
    val wakeWordModelState: WakeWordModelState,
    val wakeWordModelStatus: WakeWordModelStatus,
    val permissionsSummary: AppPermissionsSummary,
    val isNotificationAccessGranted: Boolean,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: CompanionRepository,
    private val wakeWordEngine: WakeWordEngine,
) : ViewModel() {

    private val initial = repository.settings.value
    private val labelDraft = MutableStateFlow(initial.pairingLabel)
    private val wakeWordDraft = MutableStateFlow(initial.wakeWord)
    private val feedbackMessage = MutableStateFlow<String?>(null)
    private val feedbackIsError = MutableStateFlow(false)
    private val isTesting = MutableStateFlow(false)
    private val isImportingModel = MutableStateFlow(false)
    private val assistantRole = MutableStateFlow(AssistantRoleHelper.getStatus(context))
    private val batteryOptIgnored = MutableStateFlow(AssistantRoleHelper.isBatteryOptimizationIgnored(context))
    private val permissionsSummary = MutableStateFlow(repository.getPermissionsSummary())
    private val notificationAccessGranted = MutableStateFlow(
        CompanionNotificationListenerService.isNotificationAccessGranted(context),
    )

    val uiState: StateFlow<SettingsUiState> = combine(
        combine(
            repository.settings,
            repository.aiServiceStatus,
            repository.connectivityState,
            repository.bluetoothAudioState,
            repository.sttMode,
        ) { settings, aiStatus, conn, bt, stt ->
            CoreEnv(settings, aiStatus, conn, bt, stt)
        },
        combine(
            labelDraft,
            wakeWordDraft,
            assistantRole,
            batteryOptIgnored,
            repository.reminders,
        ) { lbl, ww, role, battOk, reminders ->
            DraftAndRole(lbl, ww, role, battOk, reminders)
        },
        combine(feedbackMessage, feedbackIsError, isTesting, isImportingModel) { msg, err, testing, importing ->
            Status(msg, err, testing, importing)
        },
        combine(
            wakeWordEngine.modelState,
            wakeWordEngine.isListening,
            permissionsSummary,
            notificationAccessGranted,
        ) { modelState, isListening, perms, notifAccess ->
            WakeAndAccess(modelState, isListening, perms, notifAccess)
        },
    ) { env, draftRole, status, access ->
        SettingsUiState(
            settings = env.settings,
            aiServiceStatus = env.aiStatus,
            connectivity = env.conn,
            bluetoothAudio = env.bt,
            sttMode = env.stt,
            assistantRole = draftRole.role,
            isBatteryOptimizationIgnored = draftRole.batteryOptIgnored,
            reminders = draftRole.reminders,
            labelDraft = draftRole.label,
            wakeWordDraft = draftRole.wakeWord,
            feedbackMessage = status.message,
            feedbackIsError = status.isError,
            keystoreReady = repository.isKeystoreReady(),
            isTesting = status.isTesting,
            isImportingModel = status.isImporting,
            isWakeWordListening = access.isListening,
            wakeWordModelState = access.modelState,
            wakeWordModelStatus = resolveWakeWordModelStatus(access.modelState, access.isListening),
            permissionsSummary = access.permissions,
            isNotificationAccessGranted = access.notificationAccessGranted,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SettingsUiState(
            settings = initial,
            aiServiceStatus = repository.aiServiceStatus.value,
            connectivity = repository.connectivityState.value,
            bluetoothAudio = repository.bluetoothAudioState.value,
            sttMode = repository.sttMode.value,
            assistantRole = assistantRole.value,
            isBatteryOptimizationIgnored = batteryOptIgnored.value,
            reminders = emptyList(),
            labelDraft = initial.pairingLabel,
            wakeWordDraft = initial.wakeWord,
            feedbackMessage = null,
            feedbackIsError = false,
            keystoreReady = repository.isKeystoreReady(),
            isTesting = false,
            isImportingModel = false,
            isWakeWordListening = wakeWordEngine.isListening.value,
            wakeWordModelState = wakeWordEngine.modelState.value,
            wakeWordModelStatus = resolveWakeWordModelStatus(
                wakeWordEngine.modelState.value,
                wakeWordEngine.isListening.value,
            ),
            permissionsSummary = permissionsSummary.value,
            isNotificationAccessGranted = notificationAccessGranted.value,
        ),
    )

    init {
        viewModelScope.launch(Dispatchers.IO) {
            wakeWordEngine.ensureModelReady(initial.wakeWord)
            repository.refreshSystemStatus()
        }
    }

    fun refreshPermissions() {
        permissionsSummary.value = repository.getPermissionsSummary()
        assistantRole.value = AssistantRoleHelper.getStatus(context)
        batteryOptIgnored.value = AssistantRoleHelper.isBatteryOptimizationIgnored(context)
        notificationAccessGranted.value = CompanionNotificationListenerService.isNotificationAccessGranted(context)
    }

    fun refreshEnvironment() {
        refreshPermissions()
        viewModelScope.launch {
            isTesting.value = true
            repository.refreshSystemStatus()
            isTesting.value = false
            feedbackIsError.value = !repository.connectivityState.value.hasUsableInternet
            feedbackMessage.value = if (repository.connectivityState.value.hasUsableInternet) {
                "You're online and ready."
            } else {
                "You're offline. Calls, reminders, time, and notifications still work."
            }
        }
    }

    fun openAssistantSettings() = AssistantRoleHelper.openAssistantSettings(context)
    fun openBatteryOptimizationSettings() = AssistantRoleHelper.openBatteryOptimizationSettings(context)
    fun openNotificationAccessSettings() {
        runCatching {
            context.startActivity(CompanionNotificationListenerService.getSettingsIntent(context))
        }
    }
    fun openAppDetailsSettings() = repository.openAppDetailsSettings()

    fun onLabelDraftChanged(value: String) {
        labelDraft.value = value
    }

    fun onWakeWordDraftChanged(value: String) {
        wakeWordDraft.value = value
    }

    fun saveWakeWord() {
        val word = wakeWordDraft.value.trim().ifEmpty { "Hey Jarvis" }
        repository.setCustomWakeWord(word)
        wakeWordDraft.value = word
        feedbackIsError.value = false
        feedbackMessage.value = "Wake word phrase set to \"$word\"."
    }

    fun importWakeWordModel(uri: Uri) {
        val keyword = repository.settings.value.wakeWord
        viewModelScope.launch {
            isImportingModel.value = true
            feedbackIsError.value = false
            feedbackMessage.value = "Validating and importing model for \"$keyword\"..."
            val (ok, message) = withContext(Dispatchers.IO) {
                wakeWordEngine.importKeywordModel(uri, keyword)
            }
            isImportingModel.value = false
            feedbackIsError.value = !ok
            feedbackMessage.value = message
        }
    }

    fun removeImportedWakeWordModel() {
        val keyword = repository.settings.value.wakeWord
        repository.setWakeWordEnabled(false)
        CompanionForegroundService.stop(context)
        val deleted = wakeWordEngine.removeImportedModel(keyword)
        feedbackIsError.value = false
        feedbackMessage.value = if (deleted) {
            "Removed imported model for \"$keyword\"."
        } else {
            "No imported model file was found for \"$keyword\"."
        }
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        if (!enabled) {
            repository.setWakeWordEnabled(false)
            wakeWordEngine.stopDetection()
            CompanionForegroundService.stop(context)
            feedbackIsError.value = false
            feedbackMessage.value = "\"${repository.settings.value.wakeWord}\" listening turned off."
            return
        }

        if (!wakeWordEngine.hasRecordPermission()) {
            repository.setWakeWordEnabled(false)
            feedbackIsError.value = true
            feedbackMessage.value = "Allow Microphone access to turn on \"${repository.settings.value.wakeWord}\"."
            return
        }

        viewModelScope.launch {
            val modelState = withContext(Dispatchers.IO) {
                wakeWordEngine.ensureModelReady(repository.settings.value.wakeWord)
            }
            if (modelState !is WakeWordModelState.BackboneAndKeywordReady) {
                repository.setWakeWordEnabled(false)
                feedbackIsError.value = true
                feedbackMessage.value = "Voice wake isn't ready right now. Please try again."
                return@launch
            }

            repository.setWakeWordEnabled(true)
            val started = CompanionForegroundService.start(context)
            if (!started) {
                repository.setWakeWordEnabled(false)
                feedbackIsError.value = true
                feedbackMessage.value = "Couldn't start listening from the background. Open the app and try again."
            } else {
                feedbackIsError.value = false
                feedbackMessage.value = "\"${repository.settings.value.wakeWord}\" is now listening."
            }
        }
    }

    fun setWakeWordSensitivity(sens: Float) = repository.setWakeWordSensitivity(sens)
    fun savePairingLabel() {
        repository.updatePairingLabel(labelDraft.value)
        feedbackIsError.value = false
        feedbackMessage.value = "Watch display label updated."
    }

    fun setConfirmComms(required: Boolean) = repository.setRequireConfirmationForComms(required)
    fun setPreferDirectCall(enabled: Boolean) = repository.setPreferDirectCall(enabled)
    fun setShareMemoryWithGemini(enabled: Boolean) = repository.setShareMemoryWithGemini(enabled)
    fun setHandsFreeVoice(enabled: Boolean) = repository.setVoiceHandsFreeEnabled(enabled)
    fun setPreferOfflineStt(enabled: Boolean) = repository.setPreferOfflineStt(enabled)
    fun setPreferBluetoothAudio(enabled: Boolean) = repository.setPreferBluetoothAudio(enabled)
    fun dismissBootNotice() = repository.dismissBootNotice()

    fun cancelReminder(reminderId: String) {
        viewModelScope.launch {
            repository.cancelReminder(reminderId)
            feedbackIsError.value = false
            feedbackMessage.value = "Reminder cancelled and removed."
        }
    }

    fun wipeAllLocalData() {
        viewModelScope.launch {
            repository.clearAllLocalCaches()
            feedbackIsError.value = false
            feedbackMessage.value = "All cached records, reminders, and conversations cleared."
        }
    }

    private data class CoreEnv(
        val settings: CompanionSettings,
        val aiStatus: AiServiceStatus,
        val conn: ConnectivitySnapshot,
        val bt: BluetoothAudioSnapshot,
        val stt: SttEngineMode,
    )

    private data class DraftAndRole(
        val label: String,
        val wakeWord: String,
        val role: AssistantRoleStatus,
        val batteryOptIgnored: Boolean,
        val reminders: List<ReminderItem>,
    )

    private data class Status(
        val message: String?,
        val isError: Boolean,
        val isTesting: Boolean,
        val isImporting: Boolean,
    )

    private data class WakeAndAccess(
        val modelState: WakeWordModelState,
        val isListening: Boolean,
        val permissions: AppPermissionsSummary,
        val notificationAccessGranted: Boolean,
    )
}
