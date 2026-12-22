package com.example.ui.screens.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.repository.CompanionRepository
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryItem
import com.example.domain.model.OperationalState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MemoryUiState(
    val memoryItems: List<MemoryItem>,
    val aiServiceState: OperationalState,
    val isSyncing: Boolean,
    val shareWithGemini: Boolean,
    val feedbackMessage: String?,
)

@HiltViewModel
class MemoryViewModel @Inject constructor(
    private val repository: CompanionRepository,
) : ViewModel() {

    private val isSyncing = MutableStateFlow(false)
    private val feedbackMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<MemoryUiState> = combine(
        repository.memoryItems,
        repository.aiServiceStatus,
        repository.settings,
        isSyncing,
        feedbackMessage,
    ) { items, aiStatus, settings, syncing, feedback ->
        MemoryUiState(
            memoryItems = items,
            aiServiceState = aiStatus.state,
            isSyncing = syncing,
            shareWithGemini = settings.shareMemoryWithGemini,
            feedbackMessage = feedback,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = MemoryUiState(
            memoryItems = emptyList(),
            aiServiceState = repository.aiServiceStatus.value.state,
            isSyncing = false,
            shareWithGemini = repository.settings.value.shareMemoryWithGemini,
            feedbackMessage = null,
        ),
    )

    fun syncMemory() {
        viewModelScope.launch {
            isSyncing.value = true
            repository.refreshSystemStatus()
            isSyncing.value = false
        }
    }

    fun setShareWithGemini(enabled: Boolean) {
        repository.setShareMemoryWithGemini(enabled)
    }

    fun addMemory(category: MemoryCategory, key: String, value: String, pinned: Boolean) {
        viewModelScope.launch {
            val (_, msg) = repository.saveMemoryEntry(category, key, value, pinned)
            feedbackMessage.value = msg
        }
    }

    fun clearFeedback() {
        feedbackMessage.value = null
    }

    fun togglePinned(id: String, pinned: Boolean) {
        viewModelScope.launch {
            repository.toggleMemoryPinned(id, !pinned)
        }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch {
            repository.deleteMemory(id)
        }
    }
}
