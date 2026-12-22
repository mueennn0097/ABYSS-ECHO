package com.example.ui.screens.notifications

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.repository.CompanionRepository
import com.example.data.service.CompanionNotificationListenerService
import com.example.domain.model.OperationalState
import com.example.domain.model.WatchNotificationItem
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NotificationUiState(
    val notifications: List<WatchNotificationItem>,
    val aiServiceState: OperationalState,
    val isSyncing: Boolean,
    val isListenerGranted: Boolean,
    val aiSummary: String?,
)

@HiltViewModel
class NotificationViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: CompanionRepository,
) : ViewModel() {

    private val isListenerGranted = MutableStateFlow(
        CompanionNotificationListenerService.isNotificationAccessGranted(context),
    )
    private val aiSummary = MutableStateFlow<String?>(null)
    private val isSyncing = MutableStateFlow(false)

    val uiState: StateFlow<NotificationUiState> = combine(
        repository.notifications,
        repository.aiServiceStatus,
        isListenerGranted,
        aiSummary,
        isSyncing,
    ) { notifications, aiStatus, listenerOk, summary, syncing ->
        NotificationUiState(
            notifications = notifications,
            aiServiceState = aiStatus.state,
            isSyncing = syncing,
            isListenerGranted = listenerOk,
            aiSummary = summary,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = NotificationUiState(
            notifications = emptyList(),
            aiServiceState = repository.aiServiceStatus.value.state,
            isSyncing = false,
            isListenerGranted = CompanionNotificationListenerService.isNotificationAccessGranted(context),
            aiSummary = null,
        ),
    )

    fun refreshListenerStatus() {
        isListenerGranted.value = CompanionNotificationListenerService.isNotificationAccessGranted(context)
    }

    fun syncNotifications() {
        viewModelScope.launch {
            isSyncing.value = true
            refreshListenerStatus()
            repository.refreshSystemStatus()
            isSyncing.value = false
        }
    }

    fun summarizeWithAi() {
        viewModelScope.launch {
            isSyncing.value = true
            aiSummary.value = "Checking internet and generating Abyss summary..."
            val (_, result) = repository.summarizeNotificationsWithGemini()
            aiSummary.value = result
            isSyncing.value = false
        }
    }

    fun dismissAiSummary() {
        aiSummary.value = null
    }

    fun markRead(id: String) {
        viewModelScope.launch {
            repository.markNotificationRead(id)
        }
    }

    fun markAllRead() {
        viewModelScope.launch {
            repository.markAllNotificationsRead()
        }
    }

    fun deleteNotification(id: String) {
        viewModelScope.launch {
            repository.deleteNotification(id)
        }
    }
}
