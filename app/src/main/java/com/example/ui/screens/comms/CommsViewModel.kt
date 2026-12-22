package com.example.ui.screens.comms

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.phone.PhoneContact
import com.example.data.repository.CompanionRepository
import com.example.domain.model.CommsActionRecord
import com.example.domain.model.CommsChannel
import com.example.domain.model.OperationalState
import com.example.domain.model.PendingCommsRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class CommsUiState(
    val logs: List<CommsActionRecord>,
    val aiServiceState: OperationalState,
    val requireConfirmation: Boolean,
    val pendingRequest: PendingCommsRequest?,
    val lastOutcomeNote: String?,
    val lastOutcomeState: OperationalState,
    val hasContactsPermission: Boolean,
    val availableContacts: List<PhoneContact>,
)

@HiltViewModel
class CommsViewModel @Inject constructor(
    private val repository: CompanionRepository,
) : ViewModel() {

    private val pendingRequest = MutableStateFlow<PendingCommsRequest?>(null)
    private val lastOutcomeNote = MutableStateFlow<String?>(null)
    private val lastOutcomeState = MutableStateFlow(OperationalState.CONNECTED)
    private val hasContactsPermission = MutableStateFlow(repository.hasContactsPermission())
    private val availableContacts = MutableStateFlow<List<PhoneContact>>(emptyList())

    init {
        if (repository.hasContactsPermission()) {
            loadContacts()
        }
    }

    val uiState: StateFlow<CommsUiState> = combine(
        repository.commsLogs,
        repository.aiServiceStatus,
        repository.settings,
        combine(pendingRequest, lastOutcomeNote, lastOutcomeState) { req, note, st -> Triple(req, note, st) },
        combine(hasContactsPermission, availableContacts) { perm, contacts -> Pair(perm, contacts) },
    ) { logs, aiStatus, settings, outcome, contactsInfo ->
        CommsUiState(
            logs = logs,
            aiServiceState = aiStatus.state,
            requireConfirmation = settings.requireConfirmationForComms,
            pendingRequest = outcome.first,
            lastOutcomeNote = outcome.second,
            lastOutcomeState = outcome.third,
            hasContactsPermission = contactsInfo.first,
            availableContacts = contactsInfo.second,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = CommsUiState(
            logs = emptyList(),
            aiServiceState = repository.aiServiceStatus.value.state,
            requireConfirmation = repository.settings.value.requireConfirmationForComms,
            pendingRequest = null,
            lastOutcomeNote = null,
            lastOutcomeState = OperationalState.CONNECTED,
            hasContactsPermission = repository.hasContactsPermission(),
            availableContacts = emptyList(),
        ),
    )

    fun onContactsPermissionResult(granted: Boolean) {
        hasContactsPermission.value = granted
        if (granted) {
            loadContacts()
        }
    }

    fun loadContacts(query: String = "") {
        viewModelScope.launch {
            availableContacts.value = repository.searchContacts(query)
        }
    }

    fun requestDispatch(channel: CommsChannel, recipient: String, destination: String, body: String) {
        val req = PendingCommsRequest(
            channel = channel,
            recipientName = recipient,
            destination = destination,
            messageBody = body,
        )
        if (uiState.value.requireConfirmation) {
            pendingRequest.value = req
        } else {
            executeDispatch(req)
        }
    }

    fun confirmPendingDispatch() {
        val req = pendingRequest.value ?: return
        pendingRequest.value = null
        executeDispatch(req)
    }

    fun dismissPendingDispatch() {
        pendingRequest.value = null
        lastOutcomeState.value = OperationalState.SIMULATED
        lastOutcomeNote.value = "Action cancelled by user before dispatch."
    }

    private fun executeDispatch(req: PendingCommsRequest) {
        viewModelScope.launch {
            val record = repository.dispatchConfirmedComms(req)
            lastOutcomeState.value = record.outcomeState
            lastOutcomeNote.value = record.statusNote
        }
    }
}
