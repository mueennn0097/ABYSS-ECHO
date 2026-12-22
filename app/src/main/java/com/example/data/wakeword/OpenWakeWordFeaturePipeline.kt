package com.example.data.wakeword

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure Kotlin streaming feature pipeline matching dscripka/openWakeWord v0.5.1:
 * - Audio input: 16 kHz, 16-bit signed mono PCM (cast directly to float32 in [-32768f, 32767f],
 *   NOT divided by 32768 — matches openWakeWord/utils.py `_get_melspectrogram`).
 * - Step chunk: 1280 samples (80 ms), prepended with 480 overlap samples (160 * 3) => 1760 samples.
 * - Mel normalization: `x / 10.0f + 2.0f`.
 * - Mel window for embedding model: [1, 76, 32, 1] advancing by 8 mel frames per 1280-sample chunk.
 * - Embedding output: 96 floats appended to sliding buffer of length [classifierInputFrames] (default 16).
 *
 * Decoupled from Android/LiteRT native handles so the full streaming math and
 * cooldown/threshold logic are deterministically testable on the JVM.
 */
class OpenWakeWordFeaturePipeline(
    private var classifierInputFrames: Int = DEFAULT_CLASSIFIER_FRAMES,
    private val melRunner: (pcmContext: FloatArray) -> Array<FloatArray>,
    private val embeddingRunner: (melWindow: Array<FloatArray>) -> FloatArray,
    private val classifierRunner: (embeddingWindow: Array<FloatArray>) -> Float,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    // Raw audio ring buffer holding at least overlap + incoming chunks
    private val rawSamples = ShortArray(RAW_BUFFER_CAPACITY)
    private var rawCount = 0

    // Remainder samples until we reach a full 1280-sample (80ms) frame step
    private var accumulatedSinceStep = 0

    // Sliding mel-spectrogram buffer: 76 frames x 32 bins (initialized to 1.0f per openWakeWord)
    private val melBuffer = Array(MEL_WINDOW_FRAMES) { FloatArray(MEL_BINS) { 1.0f } }

    // Sliding embedding feature buffer: classifierInputFrames x 96 dims
    private var embeddingBuffer = Array(classifierInputFrames.coerceAtLeast(1)) { FloatArray(EMBEDDING_DIM) }
    private var embeddingsFilled = 0

    // Pre-allocated scratch input for melspectrogram model: 1280 + 480 = 1760 samples
    private val melInputBuffer = FloatArray(STEP_SAMPLES + MEL_OVERLAP_SAMPLES)

    private var lastDetectionEpochMs = Long.MIN_VALUE / 2
    private val detectionCooldownMs = 1800L

    fun getClassifierInputFrames(): Int = classifierInputFrames

    fun getEmbeddingsFilled(): Int = embeddingsFilled

    @Synchronized
    fun configureClassifierFrames(frames: Int) {
        val safeFrames = frames.coerceIn(1, 64)
        if (safeFrames != classifierInputFrames) {
            classifierInputFrames = safeFrames
            embeddingBuffer = Array(safeFrames) { FloatArray(EMBEDDING_DIM) }
            embeddingsFilled = 0
        }
    }

    @Synchronized
    fun resetState() {
        rawCount = 0
        accumulatedSinceStep = 0
        for (i in 0 until MEL_WINDOW_FRAMES) {
            melBuffer[i].fill(1.0f)
        }
        for (i in embeddingBuffer.indices) {
            embeddingBuffer[i].fill(0.0f)
        }
        embeddingsFilled = 0
    }

    /**
     * Feeds 16-bit mono 16 kHz PCM samples through the 3-stage openWakeWord pipeline.
     * Returns the highest confidence observed across any completed 80 ms steps in this call.
     */
    @Synchronized
    fun processSamples(
        samples: ShortArray,
        length: Int,
        keyword: String,
        threshold: Float,
    ): WakeWordInferenceResult {
        val effectiveLength = length.coerceIn(0, samples.size)
        if (effectiveLength == 0) {
            return WakeWordInferenceResult(
                detected = false,
                keyword = keyword,
                confidence = 0f,
                energyLevel = 0f,
                modelAvailable = true,
                threshold = threshold,
            )
        }

        val energyLevel = computeRms(samples, effectiveLength)
        var maxConfidence = 0f

        var readPos = 0
        while (readPos < effectiveLength) {
            val need = STEP_SAMPLES - accumulatedSinceStep
            val take = minOf(need, effectiveLength - readPos)
            appendRawSamples(samples, readPos, take)
            readPos += take
            accumulatedSinceStep += take

            if (accumulatedSinceStep == STEP_SAMPLES) {
                accumulatedSinceStep = 0
                val score = runPipelineStep()
                maxConfidence = max(maxConfidence, score)

                val now = clockMs()
                if (embeddingsFilled >= classifierInputFrames &&
                    score >= threshold &&
                    (now - lastDetectionEpochMs) > detectionCooldownMs
                ) {
                    lastDetectionEpochMs = now
                    resetState()
                    return WakeWordInferenceResult(
                        detected = true,
                        keyword = keyword,
                        confidence = score,
                        energyLevel = energyLevel,
                        modelAvailable = true,
                        threshold = threshold,
                    )
                }
            }
        }

        return WakeWordInferenceResult(
            detected = false,
            keyword = keyword,
            confidence = maxConfidence,
            energyLevel = energyLevel,
            modelAvailable = true,
            threshold = threshold,
        )
    }

    private fun runPipelineStep(): Float {
        // Fill 1760-sample context window (480 overlap + 1280 new), zero-padded at startup
        val contextLen = STEP_SAMPLES + MEL_OVERLAP_SAMPLES
        val available = minOf(rawCount, contextLen)
        val pad = contextLen - available
        for (i in 0 until pad) {
            melInputBuffer[i] = 0f
        }
        val startIdx = rawCount - available
        for (i in 0 until available) {
            // Raw int16 cast directly to float32 matches dscripka/openWakeWord utils.py
            melInputBuffer[pad + i] = rawSamples[startIdx + i].toFloat()
        }

        val rawMelFrames = melRunner(melInputBuffer)
        val newFramesCount = rawMelFrames.size.coerceAtMost(MEL_WINDOW_FRAMES)
        if (newFramesCount > 0) {
            // Shift mel buffer left by newFramesCount and append normalized new frames
            val keep = MEL_WINDOW_FRAMES - newFramesCount
            for (i in 0 until keep) {
                System.arraycopy(melBuffer[i + newFramesCount], 0, melBuffer[i], 0, MEL_BINS)
            }
            for (i in 0 until newFramesCount) {
                val src = rawMelFrames[i]
                val dst = melBuffer[keep + i]
                val bins = minOf(MEL_BINS, src.size)
                for (b in 0 until bins) {
                    dst[b] = (src[b] / 10.0f) + 2.0f
                }
            }
        }

        val embedding = embeddingRunner(melBuffer)
        shiftAndAppendEmbedding(embedding)

        if (embeddingsFilled < classifierInputFrames) {
            return 0f
        }

        val rawScore = classifierRunner(embeddingBuffer)
        return rawScore.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    }

    private fun shiftAndAppendEmbedding(embedding: FloatArray) {
        val last = embeddingBuffer.size - 1
        for (i in 0 until last) {
            System.arraycopy(embeddingBuffer[i + 1], 0, embeddingBuffer[i], 0, EMBEDDING_DIM)
        }
        val dst = embeddingBuffer[last]
        val copyLen = minOf(EMBEDDING_DIM, embedding.size)
        System.arraycopy(embedding, 0, dst, 0, copyLen)
        if (copyLen < EMBEDDING_DIM) {
            dst.fill(0f, copyLen, EMBEDDING_DIM)
        }
        if (embeddingsFilled < classifierInputFrames) {
            embeddingsFilled++
        }
    }

    private fun appendRawSamples(src: ShortArray, offset: Int, count: Int) {
        if (count >= RAW_BUFFER_CAPACITY) {
            System.arraycopy(src, offset + count - RAW_BUFFER_CAPACITY, rawSamples, 0, RAW_BUFFER_CAPACITY)
            rawCount = RAW_BUFFER_CAPACITY
            return
        }
        val overflow = (rawCount + count) - RAW_BUFFER_CAPACITY
        if (overflow > 0) {
            val keep = rawCount - overflow
            System.arraycopy(rawSamples, overflow, rawSamples, 0, keep)
            rawCount = keep
        }
        System.arraycopy(src, offset, rawSamples, rawCount, count)
        rawCount += count
    }

    private fun computeRms(samples: ShortArray, length: Int): Float {
        var sumSq = 0.0
        for (i in 0 until length) {
            val v = samples[i].toDouble()
            sumSq += v * v
        }
        return sqrt(sumSq / length).toFloat()
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16000
        const val STEP_SAMPLES = 1280 // 80 ms @ 16 kHz
        const val MEL_OVERLAP_SAMPLES = 160 * 3 // 30 ms overlap for continuous STFT boundary
        const val MEL_WINDOW_FRAMES = 76
        const val MEL_BINS = 32
        const val EMBEDDING_DIM = 96
        const val DEFAULT_CLASSIFIER_FRAMES = 16
        private const val RAW_BUFFER_CAPACITY = STEP_SAMPLES + MEL_OVERLAP_SAMPLES + STEP_SAMPLES

        /**
         * Maps user sensitivity [0.1f .. 1.0f] to classifier sigmoid threshold [0.845f .. 0.15f].
         * Keeps 0.75f calibrated at 0.4875f and maps higher sensitivity [0.75f..1.0f] down to 0.15f
         * for reliable far-field / handheld mobile microphone detection.
         */
        fun sensitivityToThreshold(sensitivity: Float): Float {
            val s = sensitivity.coerceIn(0.1f, 1.0f)
            return if (s <= 0.75f) {
                (0.90f - (s * 0.55f)).coerceIn(0.4875f, 0.85f)
            } else {
                val t = (s - 0.75f) / 0.25f
                (0.4875f - (t * 0.3375f)).coerceIn(0.15f, 0.4875f)
            }
        }
    }
}
