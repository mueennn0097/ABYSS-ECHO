package com.example.data.wakeword

/**
 * User-facing lifecycle status for the offline openWakeWord wake-word classifier.
 */
enum class WakeWordModelStatus(val displayLabel: String) {
    NOT_TRAINED_YET("Model missing"),
    IMPORTED_NOT_VALIDATED("Imported but not validated"),
    ERROR("Runtime error"),
    VALIDATED_READY("Validated and ready"),
    ACTIVE("Active"),
}

/**
 * Honest runtime state of the offline openWakeWord LiteRT neural inference engine.
 * Never reports [BackboneAndKeywordReady] unless all three TFLite models
 * (melspectrogram, embedding backbone, and keyword classifier) are loaded
 * and strictly validated (header, tensor shapes, float32 dtypes, scalar output, dry-run).
 */
sealed class WakeWordModelState {
    data object Uninitialized : WakeWordModelState()

    data class BackboneAndKeywordReady(
        val keyword: String,
        val modelSource: String,
        val classifierFileName: String,
        val classifierInputFrames: Int,
        val modelByteSize: Long = 0L,
        val modelSha256: String? = null,
        val isImported: Boolean = false,
    ) : WakeWordModelState()

    data class ImportedNotValidated(
        val keyword: String,
        val fileName: String,
        val modelSource: String,
        val modelByteSize: Long,
        val reason: String,
    ) : WakeWordModelState()

    data class KeywordModelMissing(
        val keyword: String,
        val expectedAssetPath: String,
        val expectedImportPath: String,
        val backboneReady: Boolean,
        val detail: String,
    ) : WakeWordModelState()

    data class BackboneUnavailable(
        val reason: String,
    ) : WakeWordModelState()

    data class RuntimeError(
        val reason: String,
    ) : WakeWordModelState()
}

fun resolveWakeWordModelStatus(
    state: WakeWordModelState,
    isActivelyListening: Boolean,
): WakeWordModelStatus = when (state) {
    is WakeWordModelState.BackboneAndKeywordReady ->
        if (isActivelyListening) WakeWordModelStatus.ACTIVE else WakeWordModelStatus.VALIDATED_READY
    is WakeWordModelState.ImportedNotValidated -> WakeWordModelStatus.IMPORTED_NOT_VALIDATED
    is WakeWordModelState.BackboneUnavailable,
    is WakeWordModelState.RuntimeError,
    -> WakeWordModelStatus.ERROR
    is WakeWordModelState.KeywordModelMissing,
    is WakeWordModelState.Uninitialized,
    -> WakeWordModelStatus.NOT_TRAINED_YET
}

data class WakeWordInferenceResult(
    val detected: Boolean,
    val keyword: String,
    val confidence: Float,
    val energyLevel: Float,
    val modelAvailable: Boolean,
    val threshold: Float = 0f,
    val errorMessage: String? = null,
)
