package com.example.ui.screens.hybrid

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.repository.CompanionRepository
import com.example.domain.model.HybridAiSubsystem
import com.example.domain.model.OperationalState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HybridAiUiState(
    val subsystems: List<HybridAiSubsystem>,
    val aiServiceState: OperationalState,
    val isRefreshing: Boolean,
)

@HiltViewModel
class HybridAiViewModel @Inject constructor(
    private val repository: CompanionRepository,
) : ViewModel() {

    private val isRefreshing = MutableStateFlow(false)

    val uiState: StateFlow<HybridAiUiState> = combine(
        repository.hybridSubsystems,
        repository.aiServiceStatus,
        isRefreshing,
    ) { subsystems, aiStatus, refreshing ->
        HybridAiUiState(
            subsystems = subsystems,
            aiServiceState = aiStatus.state,
            isRefreshing = refreshing,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = HybridAiUiState(
            subsystems = repository.hybridSubsystems.value,
            aiServiceState = repository.aiServiceStatus.value.state,
            isRefreshing = false,
        ),
    )

    init {
        refreshStatus()
    }

    fun refreshStatus() {
        if (isRefreshing.value) return
        viewModelScope.launch {
            isRefreshing.value = true
            try {
                repository.refreshSystemStatus()
            } finally {
                isRefreshing.value = false
            }
        }
    }
}
