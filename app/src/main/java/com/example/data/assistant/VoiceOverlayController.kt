package com.example.data.assistant

import com.example.domain.model.VoiceSessionPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class VoiceOverlayState(
    val isVisible: Boolean = false,
    val phase: VoiceSessionPhase = VoiceSessionPhase.IDLE,
    val rmsLevel: Float = 0f,
    val speechEnergy: Float = 0f,
    val caption: String = "",
    val label: String = "",
)

/**
 * Shared real-time state bridge between background voice sessions and the
 * floating bottom circular voice overlay rendered by [SmartCompanionVoiceInteractionService].
 */
object VoiceOverlayController {
    private val _state = MutableStateFlow(VoiceOverlayState())
    val state: StateFlow<VoiceOverlayState> = _state.asStateFlow()

    @Volatile
    var onOrbTapped: (() -> Unit)? = null

    fun show(
        label: String,
        caption: String = "",
        phase: VoiceSessionPhase = VoiceSessionPhase.WAKE_WORD_DETECTED,
    ) {
        _state.value = VoiceOverlayState(
            isVisible = true,
            phase = phase,
            rmsLevel = 0f,
            speechEnergy = 0f,
            caption = caption,
            label = label,
        )
    }

    fun updatePhase(
        phase: VoiceSessionPhase,
        caption: String? = null,
        label: String? = null,
    ) {
        val current = _state.value
        if (!current.isVisible) return
        _state.value = current.copy(
            phase = phase,
            caption = caption ?: current.caption,
            label = label ?: current.label,
        )
    }

    fun updateAudioLevels(rmsLevel: Float, speechEnergy: Float) {
        val current = _state.value
        if (!current.isVisible) return
        _state.value = current.copy(
            rmsLevel = rmsLevel,
            speechEnergy = speechEnergy,
        )
    }

    fun hide() {
        _state.value = VoiceOverlayState(isVisible = false)
    }
}
