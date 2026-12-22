package com.example.data.wakeword

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.tensorflow.lite.Interpreter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Genuine offline neural wake-word inference engine powered by
 * Google AI Edge LiteRT (com.google.ai.edge.litert:litert:1.4.2) and the
 * Apache-2.0 openWakeWord v0.5.1 backbone:
 *
 *   16 kHz PCM -> melspectrogram.tflite -> embedding_model.tflite -> <keyword>.tflite
 *
 * Strictly zero fabricated models and zero hidden heuristic fallback:
 * the official pretrained `hey_jarvis.tflite` model is bundled in APK assets;
 * if an unbundled custom `<keyword>.tflite` is selected without being installed,
 * [modelState] reports [WakeWordModelState.KeywordModelMissing] and
 * [processSamples] returns `modelAvailable = false, detected = false`.
 */
@Singleton
class OpenWakeWordLiteRtEngine @Inject constructor(
    private val modelStore: WakeWordModelStore,
) {
    private val engineLock = Any()

    private var melInterpreter: Interpreter? = null
    private var embeddingInterpreter: Interpreter? = null
    private var classifierInterpreter: Interpreter? = null
    private var classifierIsFlattened2D = false
    private var classifierOutputIs1D = false
    private var loadedKeywordSlug: String? = null
    private var loadedModelSource: String? = null
    private var loadedModelSha256: String? = null
    private var loadedInputFrames: Int = OpenWakeWordFeaturePipeline.DEFAULT_CLASSIFIER_FRAMES

    private var activeKeyword: String = "Hey Jarvis"
    private var activeSensitivity: Float = 0.88f

    private val _modelState = MutableStateFlow<WakeWordModelState>(WakeWordModelState.Uninitialized)
    val modelState: StateFlow<WakeWordModelState> = _modelState.asStateFlow()

    // Reusable buffers for zero-allocation inference loop
    private val melInput2D = Array(1) { FloatArray(OpenWakeWordFeaturePipeline.STEP_SAMPLES + OpenWakeWordFeaturePipeline.MEL_OVERLAP_SAMPLES) }
    private var melOutputFrames: Int = 8
    private var melOutputBuffer: Array<Array<Array<FloatArray>>> = Array(1) {
        Array(1) { Array(melOutputFrames) { FloatArray(OpenWakeWordFeaturePipeline.MEL_BINS) } }
    }
    private var melOutputBuffer3D: Array<Array<FloatArray>> = Array(1) {
        Array(melOutputFrames) { FloatArray(OpenWakeWordFeaturePipeline.MEL_BINS) }
    }
    private var melOut2D = Array(melOutputFrames) { FloatArray(OpenWakeWordFeaturePipeline.MEL_BINS) }

    private val embeddingInput4D = Array(1) {
        Array(OpenWakeWordFeaturePipeline.MEL_WINDOW_FRAMES) {
            Array(OpenWakeWordFeaturePipeline.MEL_BINS) { FloatArray(1) }
        }
    }
    private val embeddingOutput4D = Array(1) {
        Array(1) { Array(1) { FloatArray(OpenWakeWordFeaturePipeline.EMBEDDING_DIM) } }
    }
    private val embeddingOut1D = FloatArray(OpenWakeWordFeaturePipeline.EMBEDDING_DIM)

    private var classifierInput3D: Array<Array<FloatArray>> = Array(1) {
        Array(OpenWakeWordFeaturePipeline.DEFAULT_CLASSIFIER_FRAMES) { FloatArray(OpenWakeWordFeaturePipeline.EMBEDDING_DIM) }
    }
    private var classifierInput2D: Array<FloatArray> = Array(1) {
        FloatArray(OpenWakeWordFeaturePipeline.DEFAULT_CLASSIFIER_FRAMES * OpenWakeWordFeaturePipeline.EMBEDDING_DIM)
    }
    private val classifierOutput2D = Array(1) { FloatArray(1) }
    private val classifierOutput1D = FloatArray(1)

    private val pipeline = OpenWakeWordFeaturePipeline(
        classifierInputFrames = OpenWakeWordFeaturePipeline.DEFAULT_CLASSIFIER_FRAMES,
        melRunner = ::runMelSpectrogram,
        embeddingRunner = ::runEmbeddingModel,
        classifierRunner = ::runClassifier,
    )

    fun setSensitivity(sensitivity: Float) {
        synchronized(engineLock) {
            activeSensitivity = sensitivity.coerceIn(0.1f, 1.0f)
        }
    }

    fun getCurrentThreshold(): Float =
        OpenWakeWordFeaturePipeline.sensitivityToThreshold(activeSensitivity)

    fun ensureLoaded(keyword: String): WakeWordModelState {
        synchronized(engineLock) {
            val clean = keyword.trim().ifEmpty { "Hey Jarvis" }
            val slug = WakeWordModelStore.keywordSlug(clean)
            activeKeyword = clean

            val resolved = modelStore.resolveKeywordModel(clean)

            // Ensure real openWakeWord neural backbone is loaded first
            val backboneReady = ensureBackboneLoadedLocked()
            if (!backboneReady) {
                if (resolved != null) {
                    val unvalidated = WakeWordModelState.ImportedNotValidated(
                        keyword = clean,
                        fileName = resolved.fileName,
                        modelSource = resolved.source,
                        modelByteSize = resolved.byteSize,
                        reason = "Model file is present, but LiteRT backbone could not validate it in this runtime.",
                    )
                    _modelState.value = unvalidated
                    return unvalidated
                }
                return _modelState.value
            }

            // No model installed in internal storage or assets
            if (resolved == null) {
                closeClassifierLocked()
                loadedKeywordSlug = null
                loadedModelSource = null
                loadedModelSha256 = null
                val missing = WakeWordModelState.KeywordModelMissing(
                    keyword = clean,
                    expectedAssetPath = modelStore.expectedAssetPath(clean),
                    expectedImportPath = modelStore.expectedImportPath(clean),
                    backboneReady = true,
                    detail = "openWakeWord LiteRT backbone is ready, but no classifier (${WakeWordModelStore.keywordFileName(clean)}) is installed for \"$clean\". Switch back to \"Hey Jarvis\" (bundled pretrained) or import a compatible .tflite model. No heuristic fallback is used.",
                )
                _modelState.value = missing
                return missing
            }

            if (classifierInterpreter != null &&
                loadedKeywordSlug == slug &&
                loadedModelSource == resolved.source &&
                loadedModelSha256 == resolved.sha256
            ) {
                return _modelState.value
            }

            // Verify raw header magic & size before creating native LiteRT interpreter
            val headerBytes = ByteArray(minOf(resolved.buffer.remaining(), 8)).also {
                val dup = resolved.buffer.duplicate()
                dup.get(it)
            }
            val headerErr = when {
                resolved.byteSize < WakeWordModelStore.MIN_MODEL_BYTES ->
                    "File is too small (${resolved.byteSize} bytes; min ${WakeWordModelStore.MIN_MODEL_BYTES})."
                resolved.byteSize > WakeWordModelStore.MAX_MODEL_BYTES ->
                    "File exceeds ${WakeWordModelStore.MAX_MODEL_BYTES / (1024 * 1024)} MB safety limit."
                !WakeWordModelStore.isValidTfliteHeader(headerBytes) ->
                    "Invalid TFLite header (expected magic 'TFL3' at bytes 4..7)."
                else -> null
            }
            if (headerErr != null) {
                closeClassifierLocked()
                val unvalidated = WakeWordModelState.ImportedNotValidated(
                    keyword = clean,
                    fileName = resolved.fileName,
                    modelSource = resolved.source,
                    modelByteSize = resolved.byteSize,
                    reason = headerErr,
                )
                _modelState.value = unvalidated
                return unvalidated
            }

            return try {
                closeClassifierLocked()
                val options = Interpreter.Options().apply {
                    setNumThreads(1)
                    setUseXNNPACK(true)
                }
                val interpreter = Interpreter(resolved.buffer, options)
                val contract = when (val validation = WakeWordModelStore.validateAndSmokeTestClassifier(interpreter)) {
                    is ClassifierValidationResult.Valid -> validation.contract
                    is ClassifierValidationResult.Invalid -> {
                        interpreter.close()
                        val unvalidated = WakeWordModelState.ImportedNotValidated(
                            keyword = clean,
                            fileName = resolved.fileName,
                            modelSource = resolved.source,
                            modelByteSize = resolved.byteSize,
                            reason = validation.reason,
                        )
                        _modelState.value = unvalidated
                        return unvalidated
                    }
                }

                classifierIsFlattened2D = contract.isFlattened2D
                classifierOutputIs1D = (contract.outputShape.size == 1)
                loadedInputFrames = contract.inputFrames
                classifierInput3D = Array(1) { Array(contract.inputFrames) { FloatArray(OpenWakeWordFeaturePipeline.EMBEDDING_DIM) } }
                classifierInput2D = Array(1) { FloatArray(contract.inputFrames * OpenWakeWordFeaturePipeline.EMBEDDING_DIM) }
                pipeline.configureClassifierFrames(contract.inputFrames)
                pipeline.resetState()

                classifierInterpreter = interpreter
                loadedKeywordSlug = slug
                loadedModelSource = resolved.source
                loadedModelSha256 = resolved.sha256

                val ready = WakeWordModelState.BackboneAndKeywordReady(
                    keyword = clean,
                    modelSource = resolved.source,
                    classifierFileName = resolved.fileName,
                    classifierInputFrames = contract.inputFrames,
                    modelByteSize = resolved.byteSize,
                    modelSha256 = resolved.sha256,
                    isImported = resolved.isImported,
                )
                _modelState.value = ready
                ready
            } catch (ex: Throwable) {
                closeClassifierLocked()
                val unvalidated = WakeWordModelState.ImportedNotValidated(
                    keyword = clean,
                    fileName = resolved.fileName,
                    modelSource = resolved.source,
                    modelByteSize = resolved.byteSize,
                    reason = "Failed validating ${resolved.fileName} with LiteRT: ${ex.message ?: ex::class.simpleName}",
                )
                _modelState.value = unvalidated
                unvalidated
            }
        }
    }

    fun importKeywordModel(uri: Uri, keyword: String): Pair<Boolean, String> {
        synchronized(engineLock) {
            val result = modelStore.importKeywordModel(uri, keyword)
            if (result.first) {
                // Force reload from newly imported & validated file
                loadedModelSource = null
                loadedModelSha256 = null
                ensureLoaded(keyword)
            }
            return result
        }
    }

    fun removeImportedModel(keyword: String): Boolean {
        synchronized(engineLock) {
            val deleted = modelStore.removeImportedModel(keyword)
            loadedModelSource = null
            loadedModelSha256 = null
            closeClassifierLocked()
            ensureLoaded(keyword)
            return deleted
        }
    }

    fun processSamples(samples: ShortArray, length: Int): WakeWordInferenceResult {
        synchronized(engineLock) {
            val state = _modelState.value
            if (state !is WakeWordModelState.BackboneAndKeywordReady ||
                melInterpreter == null ||
                embeddingInterpreter == null ||
                classifierInterpreter == null
            ) {
                val reason = when (state) {
                    is WakeWordModelState.ImportedNotValidated -> "${state.fileName} is imported but not validated: ${state.reason}"
                    is WakeWordModelState.KeywordModelMissing -> state.detail
                    is WakeWordModelState.BackboneUnavailable -> state.reason
                    is WakeWordModelState.RuntimeError -> state.reason
                    else -> "Wake-word LiteRT engine not initialized."
                }
                return WakeWordInferenceResult(
                    detected = false,
                    keyword = activeKeyword,
                    confidence = 0f,
                    energyLevel = 0f,
                    modelAvailable = false,
                    errorMessage = reason,
                )
            }

            return try {
                pipeline.processSamples(
                    samples = samples,
                    length = length,
                    keyword = activeKeyword,
                    threshold = getCurrentThreshold(),
                )
            } catch (ex: Throwable) {
                val msg = "LiteRT inference error: ${ex.message ?: ex::class.simpleName}"
                _modelState.value = WakeWordModelState.RuntimeError(msg)
                WakeWordInferenceResult(
                    detected = false,
                    keyword = activeKeyword,
                    confidence = 0f,
                    energyLevel = 0f,
                    modelAvailable = false,
                    errorMessage = msg,
                )
            }
        }
    }

    fun resetState() {
        synchronized(engineLock) {
            pipeline.resetState()
        }
    }

    fun release() {
        synchronized(engineLock) {
            closeClassifierLocked()
            try {
                melInterpreter?.close()
            } catch (_: Exception) {
            }
            melInterpreter = null
            try {
                embeddingInterpreter?.close()
            } catch (_: Exception) {
            }
            embeddingInterpreter = null
            loadedKeywordSlug = null
            loadedModelSource = null
            loadedModelSha256 = null
            pipeline.resetState()
            _modelState.value = WakeWordModelState.Uninitialized
        }
    }

    private fun ensureBackboneLoadedLocked(): Boolean {
        if (melInterpreter != null && embeddingInterpreter != null) return true

        if (!modelStore.hasBundledBackbone()) {
            _modelState.value = WakeWordModelState.BackboneUnavailable(
                "Bundled openWakeWord backbone models (melspectrogram.tflite / embedding_model.tflite) are missing from APK assets.",
            )
            return false
        }

        return try {
            val options = Interpreter.Options().apply {
                setNumThreads(1)
                setUseXNNPACK(true)
            }
            val mel = Interpreter(modelStore.loadMelBackboneBuffer(), options)
            // Resize mel input to [1, 1760] (1280 step + 480 overlap samples)
            mel.resizeInput(
                0,
                intArrayOf(1, OpenWakeWordFeaturePipeline.STEP_SAMPLES + OpenWakeWordFeaturePipeline.MEL_OVERLAP_SAMPLES),
            )
            mel.allocateTensors()
            val melOutShape = mel.getOutputTensor(0).shape()
            // Typical openWakeWord output is [1, 1, 8, 32] or [1, 8, 32]
            melOutputFrames = when {
                melOutShape.size >= 4 -> melOutShape[2].coerceAtLeast(1)
                melOutShape.size == 3 -> melOutShape[1].coerceAtLeast(1)
                else -> 8
            }
            melOutputBuffer = Array(1) { Array(1) { Array(melOutputFrames) { FloatArray(OpenWakeWordFeaturePipeline.MEL_BINS) } } }
            melOutputBuffer3D = Array(1) { Array(melOutputFrames) { FloatArray(OpenWakeWordFeaturePipeline.MEL_BINS) } }
            melOut2D = Array(melOutputFrames) { FloatArray(OpenWakeWordFeaturePipeline.MEL_BINS) }

            val emb = Interpreter(modelStore.loadEmbeddingBackboneBuffer(), options)
            emb.allocateTensors()

            melInterpreter = mel
            embeddingInterpreter = emb
            true
        } catch (ex: Throwable) {
            try {
                melInterpreter?.close()
            } catch (_: Exception) {
            }
            melInterpreter = null
            try {
                embeddingInterpreter?.close()
            } catch (_: Exception) {
            }
            embeddingInterpreter = null
            _modelState.value = WakeWordModelState.BackboneUnavailable(
                "Could not initialize LiteRT openWakeWord backbone: ${ex.message ?: ex::class.simpleName}",
            )
            false
        }
    }

    private fun runMelSpectrogram(pcmContext: FloatArray): Array<FloatArray> {
        val interpreter = melInterpreter ?: error("Mel interpreter not loaded")
        System.arraycopy(pcmContext, 0, melInput2D[0], 0, minOf(pcmContext.size, melInput2D[0].size))
        val outShape = interpreter.getOutputTensor(0).shape()
        if (outShape.size == 4) {
            interpreter.run(melInput2D, melOutputBuffer)
            val frames = minOf(melOutputFrames, melOut2D.size)
            for (f in 0 until frames) {
                System.arraycopy(melOutputBuffer[0][0][f], 0, melOut2D[f], 0, OpenWakeWordFeaturePipeline.MEL_BINS)
            }
        } else {
            interpreter.run(melInput2D, melOutputBuffer3D)
            val frames = minOf(melOutputFrames, melOut2D.size)
            for (f in 0 until frames) {
                System.arraycopy(melOutputBuffer3D[0][f], 0, melOut2D[f], 0, OpenWakeWordFeaturePipeline.MEL_BINS)
            }
        }
        return melOut2D
    }

    private fun runEmbeddingModel(melWindow: Array<FloatArray>): FloatArray {
        val interpreter = embeddingInterpreter ?: error("Embedding interpreter not loaded")
        for (f in 0 until OpenWakeWordFeaturePipeline.MEL_WINDOW_FRAMES) {
            val row = melWindow[f]
            for (b in 0 until OpenWakeWordFeaturePipeline.MEL_BINS) {
                embeddingInput4D[0][f][b][0] = row[b]
            }
        }
        interpreter.run(embeddingInput4D, embeddingOutput4D)
        System.arraycopy(embeddingOutput4D[0][0][0], 0, embeddingOut1D, 0, OpenWakeWordFeaturePipeline.EMBEDDING_DIM)
        return embeddingOut1D
    }

    private fun runClassifier(embeddingWindow: Array<FloatArray>): Float {
        val interpreter = classifierInterpreter ?: error("Classifier interpreter not loaded")
        val inputObj: Any = if (classifierIsFlattened2D) {
            var k = 0
            for (i in 0 until loadedInputFrames) {
                val row = embeddingWindow[i]
                System.arraycopy(row, 0, classifierInput2D[0], k, OpenWakeWordFeaturePipeline.EMBEDDING_DIM)
                k += OpenWakeWordFeaturePipeline.EMBEDDING_DIM
            }
            classifierInput2D
        } else {
            for (i in 0 until loadedInputFrames) {
                System.arraycopy(embeddingWindow[i], 0, classifierInput3D[0][i], 0, OpenWakeWordFeaturePipeline.EMBEDDING_DIM)
            }
            classifierInput3D
        }
        return if (classifierOutputIs1D) {
            interpreter.run(inputObj, classifierOutput1D)
            classifierOutput1D[0]
        } else {
            interpreter.run(inputObj, classifierOutput2D)
            classifierOutput2D[0][0]
        }
    }

    private fun closeClassifierLocked() {
        try {
            classifierInterpreter?.close()
        } catch (_: Exception) {
        }
        classifierInterpreter = null
    }
}
