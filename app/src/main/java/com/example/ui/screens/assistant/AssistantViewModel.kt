package com.example.ui.screens.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.network.ConnectivitySnapshot
import com.example.data.phone.AppPermissionsSummary
import com.example.data.repository.CompanionRepository
import com.example.domain.model.AiServiceStatus
import com.example.domain.model.AssistantMessage
import com.example.domain.model.CommsChannel
import com.example.domain.model.ContactOption
import com.example.domain.model.OperationalState
import com.example.domain.model.PendingCommsRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AssistantUiState(
    val messages: List<AssistantMessage>,
    val aiServiceStatus: AiServiceStatus,
    val connectivity: ConnectivitySnapshot,
    val draft: String,
    val streamingReply: String,
    val isSending: Boolean,
    val pendingCommsRequest: PendingCommsRequest?,
    val contactChoices: List<ContactOption>,
    val contactChoiceChannel: CommsChannel?,
    val contactChoiceMessage: String,
    val pendingContactsRetryPrompt: String?,
    val permissionsSummary: AppPermissionsSummary,
    val actionStatusNote: String?,
    val actionStatusIsError: Boolean,
    val promptNotificationForReminder: Boolean,
)

@HiltViewModel
class AssistantViewModel @Inject constructor(
    private val repository: CompanionRepository,
) : ViewModel() {

    private val draft = MutableStateFlow("")
    private val streamingReply = MutableStateFlow("")
    private val isSending = MutableStateFlow(false)
    private val pendingCommsRequest = MutableStateFlow<PendingCommsRequest?>(null)
    private val contactChoices = MutableStateFlow<List<ContactOption>>(emptyList())
    private val contactChoiceChannel = MutableStateFlow<CommsChannel?>(null)
    private val contactChoiceMessage = MutableStateFlow("")
    private val pendingContactsRetryPrompt = MutableStateFlow<String?>(null)
    private val permissionsSummary = MutableStateFlow(repository.getPermissionsSummary())
    private val actionStatusNote = MutableStateFlow<String?>(null)
    private val actionStatusIsError = MutableStateFlow(false)
    private val promptNotificationForReminder = MutableStateFlow(false)
    private var activeSendJob: Job? = null

    val uiState: StateFlow<AssistantUiState> = combine(
        combine(
            repository.assistantMessages,
            repository.aiServiceStatus,
            repository.connectivityState,
        ) { messages, status, conn -> Triple(messages, status, conn) },
        combine(draft, streamingReply, isSending) { d, s, sending -> Triple(d, s, sending) },
        combine(
            pendingCommsRequest,
            contactChoices,
            contactChoiceChannel,
            contactChoiceMessage,
            pendingContactsRetryPrompt,
        ) { pending, choices, channel, msg, retryPrompt ->
            CommsDraftState(pending, choices, channel, msg, retryPrompt)
        },
        combine(
            permissionsSummary,
            actionStatusNote,
            actionStatusIsError,
            promptNotificationForReminder,
        ) { perms, note, isErr, remindNotif ->
            PermissionAndOutcomeState(perms, note, isErr, remindNotif)
        },
    ) { core, input, comms, outcome ->
        AssistantUiState(
            messages = core.first,
            aiServiceStatus = core.second,
            connectivity = core.third,
            draft = input.first,
            streamingReply = input.second,
            isSending = input.third,
            pendingCommsRequest = comms.pending,
            contactChoices = comms.choices,
            contactChoiceChannel = comms.channel,
            contactChoiceMessage = comms.message,
            pendingContactsRetryPrompt = comms.retryPrompt,
            permissionsSummary = outcome.perms,
            actionStatusNote = outcome.note,
            actionStatusIsError = outcome.isError,
            promptNotificationForReminder = outcome.promptNotificationForReminder,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AssistantUiState(
            messages = emptyList(),
            aiServiceStatus = repository.aiServiceStatus.value,
            connectivity = repository.connectivityState.value,
            draft = "",
            streamingReply = "",
            isSending = false,
            pendingCommsRequest = null,
            contactChoices = emptyList(),
            contactChoiceChannel = null,
            contactChoiceMessage = "",
            pendingContactsRetryPrompt = null,
            permissionsSummary = permissionsSummary.value,
            actionStatusNote = null,
            actionStatusIsError = false,
            promptNotificationForReminder = false,
        ),
    )

    fun onDraftChanged(text: String) {
        draft.value = text
    }

    fun refreshPermissions() {
        val summary = repository.getPermissionsSummary()
        permissionsSummary.value = summary
        if (summary.hasNotifications) {
            promptNotificationForReminder.value = false
        }
    }

    fun sendPrompt(overrideText: String? = null) {
        val text = (overrideText ?: draft.value).trim()
        if (text.isEmpty() || isSending.value) return
        if (overrideText == null) draft.value = ""

        activeSendJob?.cancel()
        activeSendJob = viewModelScope.launch {
            isSending.value = true
            streamingReply.value = ""
            pendingContactsRetryPrompt.value = null
            actionStatusNote.value = null
            actionStatusIsError.value = false
            promptNotificationForReminder.value = false
            try {
                val resp = repository.sendAssistantPrompt(
                    prompt = text,
                    sourceLabel = "Text Assistant",
                    onStreamingText = { partial ->
                        streamingReply.value = partial
                    },
                )
                refreshPermissions()

                if (resp.requiresContactsPermission) {
                    pendingContactsRetryPrompt.value = text
                }
                if (resp.reasoningTier == "Reminder" && !permissionsSummary.value.hasNotifications) {
                    promptNotificationForReminder.value = true
                }

                contactChoices.value = resp.contactChoices
                contactChoiceChannel.value = resp.contactChoiceChannel
                contactChoiceMessage.value = resp.contactChoiceMessage

                val pending = resp.pendingCommsRequest
                if (pending != null) {
                    if (repository.settings.value.requireConfirmationForComms) {
                        pendingCommsRequest.value = pending
                    } else {
                        val record = repository.dispatchConfirmedComms(pending)
                        actionStatusNote.value = record.statusNote
                        actionStatusIsError.value = record.outcomeState != OperationalState.CONNECTED
                    }
                }
            } catch (_: CancellationException) {
                // Request cancelled cleanly by user interruption
            } finally {
                streamingReply.value = ""
                isSending.value = false
                activeSendJob = null
            }
        }
    }

    fun retryLastContactsPrompt() {
        val retry = pendingContactsRetryPrompt.value ?: return
        pendingContactsRetryPrompt.value = null
        sendPrompt(retry)
    }

    fun dismissContactsRetry() {
        pendingContactsRetryPrompt.value = null
    }

    fun dismissReminderNotificationPrompt() {
        promptNotificationForReminder.value = false
    }

    fun selectContactChoice(option: ContactOption) {
        val channel = contactChoiceChannel.value ?: return
        val body = contactChoiceMessage.value
        contactChoices.value = emptyList()
        contactChoiceChannel.value = null
        contactChoiceMessage.value = ""
        val req = PendingCommsRequest(
            channel = channel,
            recipientName = option.name,
            destination = option.phoneNumber,
            messageBody = body,
        )
        if (repository.settings.value.requireConfirmationForComms) {
            pendingCommsRequest.value = req
        } else {
            viewModelScope.launch {
                val record = repository.dispatchConfirmedComms(req)
                actionStatusNote.value = record.statusNote
                actionStatusIsError.value = record.outcomeState != OperationalState.CONNECTED
            }
        }
    }

    fun dismissContactChoices() {
        contactChoices.value = emptyList()
        contactChoiceChannel.value = null
        contactChoiceMessage.value = ""
    }

    fun confirmPendingDispatch() {
        val req = pendingCommsRequest.value ?: return
        pendingCommsRequest.value = null
        viewModelScope.launch {
            val record = repository.dispatchConfirmedComms(req)
            refreshPermissions()
            actionStatusNote.value = record.statusNote
            actionStatusIsError.value = record.outcomeState != OperationalState.CONNECTED
        }
    }

    fun dismissPendingDispatch() {
        pendingCommsRequest.value = null
    }

    fun dismissActionStatus() {
        actionStatusNote.value = null
    }

    fun cancelSending() {
        activeSendJob?.cancel()
        activeSendJob = null
        streamingReply.value = ""
        isSending.value = false
    }

    fun refreshConnectivity() {
        viewModelScope.launch {
            repository.refreshSystemStatus()
            refreshPermissions()
        }
    }

    fun clearThread() {
        viewModelScope.launch {
            repository.clearConversation()
        }
    }

    override fun onCleared() {
        activeSendJob?.cancel()
        super.onCleared()
    }

    private data class CommsDraftState(
        val pending: PendingCommsRequest?,
        val choices: List<ContactOption>,
        val channel: CommsChannel?,
        val message: String,
        val retryPrompt: String?,
    )

    private data class PermissionAndOutcomeState(
        val perms: AppPermissionsSummary,
        val note: String?,
        val isError: Boolean,
        val promptNotificationForReminder: Boolean,
    )
}
