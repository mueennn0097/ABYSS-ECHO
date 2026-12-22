package com.example.data.wakeword

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class ResolvedKeywordModel(
    val fileName: String,
    val source: String,
    val buffer: ByteBuffer,
    val byteSize: Long,
    val sha256: String,
    val isImported: Boolean,
)

data class ClassifierContractMetadata(
    val inputFrames: Int,
    val inputShape: IntArray,
    val inputDataType: DataType,
    val outputShape: IntArray,
    val outputDataType: DataType,
    val isFlattened2D: Boolean,
    val dryRunScore: Float? = null,
)

sealed class ClassifierValidationResult {
    data class Valid(val contract: ClassifierContractMetadata) : ClassifierValidationResult()
    data class Invalid(val reason: String) : ClassifierValidationResult()
}

/**
 * Manages verified openWakeWord LiteRT backbone assets and optional custom-trained
 * keyword classifier `.tflite` files (bundled in APK assets or imported locally
 * via Android's zero-permission document picker into app-internal storage).
 */
@Singleton
class WakeWordModelStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val modelsDir: File
        get() = File(context.filesDir, MODELS_DIR_NAME).apply { mkdirs() }

    fun hasBundledBackbone(): Boolean {
        return assetExists(MEL_ASSET_PATH) && assetExists(EMBEDDING_ASSET_PATH)
    }

    fun loadMelBackboneBuffer(): MappedByteBuffer = mapAsset(MEL_ASSET_PATH)

    fun loadEmbeddingBackboneBuffer(): MappedByteBuffer = mapAsset(EMBEDDING_ASSET_PATH)

    fun expectedAssetPath(keyword: String): String =
        "$ASSETS_DIR_NAME/${keywordFileName(keyword)}"

    fun expectedImportPath(keyword: String): String =
        File(modelsDir, keywordFileName(keyword)).absolutePath

    fun hasImportedModelFile(keyword: String): Boolean {
        val imported = File(modelsDir, keywordFileName(keyword))
        return imported.isFile && imported.length() > 0L
    }

    fun resolveKeywordModel(keyword: String): ResolvedKeywordModel? {
        val fileName = keywordFileName(keyword)
        val imported = File(modelsDir, fileName)
        if (imported.isFile && imported.length() > 0L) {
            val bytes = try {
                imported.readBytes()
            } catch (_: Exception) {
                return null
            }
            val direct = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply {
                put(bytes)
                rewind()
            }
            return ResolvedKeywordModel(
                fileName = fileName,
                source = "imported:${imported.absolutePath}",
                buffer = direct,
                byteSize = bytes.size.toLong(),
                sha256 = sha256Hex(bytes),
                isImported = true,
            )
        }

        val assetPath = "$ASSETS_DIR_NAME/$fileName"
        if (assetExists(assetPath)) {
            val mapped = mapAsset(assetPath)
            val assetBytes = ByteArray(mapped.remaining()).also {
                val dup = mapped.duplicate()
                dup.get(it)
            }
            return ResolvedKeywordModel(
                fileName = fileName,
                source = "asset:$assetPath",
                buffer = mapped,
                byteSize = assetBytes.size.toLong(),
                sha256 = sha256Hex(assetBytes),
                isImported = false,
            )
        }

        return null
    }

    /**
     * Validates and imports a user-trained openWakeWord `.tflite` keyword model
     * from a Storage Access Framework document URI without broad storage permissions.
     * Performs bounded read, TFL3 magic verification, LiteRT load check, float32
     * tensor shape/dtype verification, scalar output verification, and a dry-run
     * inference smoke test before saving atomically.
     */
    fun importKeywordModel(uri: Uri, keyword: String): Pair<Boolean, String> {
        val cleanKeyword = keyword.trim().ifEmpty { "Hey Jarvis" }
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                readBytesBounded(stream, MAX_MODEL_BYTES)
                    ?: return false to "Model file exceeds ${MAX_MODEL_BYTES / (1024 * 1024)} MB safety limit."
            } ?: return false to "Could not open selected model file."
        } catch (ex: Exception) {
            return false to "Failed reading model file: ${ex.message ?: ex::class.simpleName}"
        }

        val byteError = validateModelBytesHeader(bytes)
        if (byteError != null) {
            return false to byteError
        }

        val directBuffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply {
            put(bytes)
            rewind()
        }

        val contract = try {
            Interpreter(directBuffer).use { interpreter ->
                when (val result = validateAndSmokeTestClassifier(interpreter)) {
                    is ClassifierValidationResult.Valid -> result.contract
                    is ClassifierValidationResult.Invalid -> return false to result.reason
                }
            }
        } catch (ex: Throwable) {
            return false to "LiteRT rejected model: ${ex.message ?: ex::class.simpleName}"
        }

        val fileName = keywordFileName(cleanKeyword)
        val target = File(modelsDir, fileName)
        val tmp = File(modelsDir, "$fileName.tmp")
        return try {
            tmp.writeBytes(bytes)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            val digestShort = sha256Hex(bytes).take(12)
            true to "Validated & imported \"$cleanKeyword\" ($fileName, ${bytes.size / 1024} KB, " +
                "float32 ${contract.inputShape.contentToString()} -> ${contract.outputShape.contentToString()}, " +
                "sha256=$digestShort...)."
        } catch (ex: Exception) {
            tmp.delete()
            false to "Failed saving imported model: ${ex.message ?: ex::class.simpleName}"
        }
    }

    fun removeImportedModel(keyword: String): Boolean {
        val target = File(modelsDir, keywordFileName(keyword))
        return if (target.exists()) target.delete() else false
    }

    private fun assetExists(path: String): Boolean {
        return try {
            context.assets.openFd(path).use { true }
        } catch (_: Exception) {
            try {
                context.assets.open(path).use { true }
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun mapAsset(path: String): MappedByteBuffer {
        return context.assets.openFd(path).use { afd ->
            FileInputStream(afd.fileDescriptor).use { fis ->
                fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
            }
        }
    }

    companion object {
        const val ASSETS_DIR_NAME = "wakeword"
        const val MODELS_DIR_NAME = "wakeword"
        const val MEL_ASSET_PATH = "$ASSETS_DIR_NAME/melspectrogram.tflite"
        const val EMBEDDING_ASSET_PATH = "$ASSETS_DIR_NAME/embedding_model.tflite"
        const val MIN_MODEL_BYTES = 1024
        const val MAX_MODEL_BYTES = 20 * 1024 * 1024
        const val MAX_CLASSIFIER_FRAMES = 64

        fun keywordSlug(keyword: String): String {
            val cleaned = keyword.trim().lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
            return cleaned.ifEmpty { "hey_jarvis" }
        }

        fun keywordFileName(keyword: String): String = "${keywordSlug(keyword)}.tflite"

        /**
         * Reads at most [maxBytes] from [stream]. Returns null if the stream contains more bytes.
         */
        fun readBytesBounded(stream: InputStream, maxBytes: Int): ByteArray? {
            val buffer = ByteArray(16 * 1024)
            val out = ByteArrayOutputStream()
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read == -1) break
                total += read
                if (total > maxBytes) return null
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }

        /**
         * Checks byte bounds and the standard TFLite FlatBuffer magic bytes ("TFL3") at offset 4..7.
         */
        fun validateModelBytesHeader(bytes: ByteArray): String? {
            if (bytes.size < MIN_MODEL_BYTES) {
                return "Selected file is too small to be a valid TFLite model (${bytes.size} bytes; min $MIN_MODEL_BYTES bytes)."
            }
            if (bytes.size > MAX_MODEL_BYTES) {
                return "Model file exceeds ${MAX_MODEL_BYTES / (1024 * 1024)} MB safety limit."
            }
            if (!isValidTfliteHeader(bytes)) {
                return "Invalid TFLite FlatBuffer header (expected magic 'TFL3' at bytes 4..7)."
            }
            return null
        }

        /**
         * Verifies the standard TFLite FlatBuffer magic bytes ("TFL3") at byte offset 4..7.
         */
        fun isValidTfliteHeader(bytes: ByteArray): Boolean {
            if (bytes.size < 8) return false
            return bytes[4] == 'T'.code.toByte() &&
                bytes[5] == 'F'.code.toByte() &&
                bytes[6] == 'L'.code.toByte() &&
                bytes[7] == '3'.code.toByte()
        }

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append("%02x".format(b))
            }
            return sb.toString()
        }

        /**
         * Pure contract validator checking shapes, FLOAT32 data types, and scalar output.
         */
        fun validateContractSpecs(
            inShape: IntArray,
            inType: DataType,
            outShape: IntArray,
            outType: DataType,
        ): ClassifierValidationResult {
            if (inType != DataType.FLOAT32) {
                return ClassifierValidationResult.Invalid(
                    "Incompatible input data type: $inType (expected FLOAT32 for openWakeWord LiteRT).",
                )
            }
            if (outType != DataType.FLOAT32) {
                return ClassifierValidationResult.Invalid(
                    "Incompatible output data type: $outType (expected FLOAT32 sigmoid probability).",
                )
            }

            val outElements = outShape.fold(1) { acc, d -> acc * d }
            if (outElements != 1 || outShape.size > 2) {
                return ClassifierValidationResult.Invalid(
                    "Incompatible output shape: ${outShape.contentToString()} (expected single sigmoid score [1, 1]).",
                )
            }

            val is3D = inShape.size == 3 &&
                inShape[0] == 1 &&
                inShape[2] == OpenWakeWordFeaturePipeline.EMBEDDING_DIM &&
                inShape[1] in 1..MAX_CLASSIFIER_FRAMES

            val is2D = inShape.size == 2 &&
                inShape[0] == 1 &&
                inShape[1] > 0 &&
                inShape[1] % OpenWakeWordFeaturePipeline.EMBEDDING_DIM == 0 &&
                (inShape[1] / OpenWakeWordFeaturePipeline.EMBEDDING_DIM) in 1..MAX_CLASSIFIER_FRAMES

            if (!is3D && !is2D) {
                return ClassifierValidationResult.Invalid(
                    "Incompatible input shape: ${inShape.contentToString()} " +
                        "(expected [1, N, 96] or flattened [1, 96*N] with 1 <= N <= $MAX_CLASSIFIER_FRAMES).",
                )
            }

            val frames = if (is3D) inShape[1] else inShape[1] / OpenWakeWordFeaturePipeline.EMBEDDING_DIM
            return ClassifierValidationResult.Valid(
                ClassifierContractMetadata(
                    inputFrames = frames,
                    inputShape = inShape.clone(),
                    inputDataType = inType,
                    outputShape = outShape.clone(),
                    outputDataType = outType,
                    isFlattened2D = is2D,
                ),
            )
        }

        /**
         * Validates model output score produced by dry-run inference.
         */
        fun validateDryRunOutput(score: Float): String? {
            if (!score.isFinite()) {
                return "Model dry-run produced non-finite output ($score)."
            }
            if (score < 0f || score > 1f) {
                return "Model dry-run output $score is outside sigmoid range [0.0, 1.0]."
            }
            return null
        }

        /**
         * Validates tensor contract AND executes a zero-input dry-run inference smoke test
         * to confirm the model executes cleanly on LiteRT and emits a valid [0.0, 1.0] score.
         */
        fun validateAndSmokeTestClassifier(interpreter: Interpreter): ClassifierValidationResult {
            if (interpreter.inputTensorCount < 1 || interpreter.outputTensorCount < 1) {
                return ClassifierValidationResult.Invalid(
                    "Model must expose at least 1 input tensor and 1 output tensor.",
                )
            }
            val inTensor = interpreter.getInputTensor(0)
            val outTensor = interpreter.getOutputTensor(0)
            val baseResult = validateContractSpecs(
                inShape = inTensor.shape(),
                inType = inTensor.dataType(),
                outShape = outTensor.shape(),
                outType = outTensor.dataType(),
            )
            val contract = when (baseResult) {
                is ClassifierValidationResult.Invalid -> return baseResult
                is ClassifierValidationResult.Valid -> baseResult.contract
            }

            return try {
                interpreter.allocateTensors()
                val score = if (contract.outputShape.size == 1) {
                    val out1D = FloatArray(1)
                    if (contract.isFlattened2D) {
                        val in2D = Array(1) { FloatArray(contract.inputFrames * OpenWakeWordFeaturePipeline.EMBEDDING_DIM) }
                        interpreter.run(in2D, out1D)
                    } else {
                        val in3D = Array(1) { Array(contract.inputFrames) { FloatArray(OpenWakeWordFeaturePipeline.EMBEDDING_DIM) } }
                        interpreter.run(in3D, out1D)
                    }
                    out1D[0]
                } else {
                    val out2D = Array(1) { FloatArray(1) }
                    if (contract.isFlattened2D) {
                        val in2D = Array(1) { FloatArray(contract.inputFrames * OpenWakeWordFeaturePipeline.EMBEDDING_DIM) }
                        interpreter.run(in2D, out2D)
                    } else {
                        val in3D = Array(1) { Array(contract.inputFrames) { FloatArray(OpenWakeWordFeaturePipeline.EMBEDDING_DIM) } }
                        interpreter.run(in3D, out2D)
                    }
                    out2D[0][0]
                }

                val outErr = validateDryRunOutput(score)
                if (outErr != null) {
                    ClassifierValidationResult.Invalid(outErr)
                } else {
                    ClassifierValidationResult.Valid(contract.copy(dryRunScore = score))
                }
            } catch (ex: Throwable) {
                ClassifierValidationResult.Invalid(
                    "Model dry-run inference failed in LiteRT: ${ex.message ?: ex::class.simpleName}",
                )
            }
        }

        /**
         * Returns the number of embedding frames `N` expected by the classifier model,
         * or null if its input/output tensor shapes or dtypes are incompatible with openWakeWord.
         */
        fun validateClassifierTensorContract(interpreter: Interpreter): Int? {
            return when (val res = validateAndSmokeTestClassifier(interpreter)) {
                is ClassifierValidationResult.Valid -> res.contract.inputFrames
                is ClassifierValidationResult.Invalid -> null
            }
        }
    }
}
