package com.example

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SecureSettingsStore
import com.example.data.security.KeystoreCryptoManager
import com.example.data.wakeword.AcousticEarconPlayer
import com.example.data.wakeword.OpenWakeWordFeaturePipeline
import com.example.data.wakeword.OpenWakeWordLiteRtEngine
import com.example.data.wakeword.WakeWordEngine
import com.example.data.wakeword.WakeWordModelState
import com.example.data.wakeword.WakeWordModelStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

/**
 * Phase 11.3 JVM / Robolectric tests for the openWakeWord + LiteRT architecture.
 *
 * NOTE: Passing these tests verifies asset integrity, streaming tensor math,
 * header validation, cooldown gating, and honest model-missing error handling.
 * It does NOT prove human-speech wake-word accuracy on a physical phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OpenWakeWordEngineTest {

    @Test
    fun `bundled openWakeWord backbone models exist with valid TFL3 headers`() {
        val assetsDir = File("src/main/assets/wakeword")
        val mel = File(assetsDir, "melspectrogram.tflite")
        val emb = File(assetsDir, "embedding_model.tflite")

        assertTrue("melspectrogram.tflite must be bundled", mel.isFile)
        assertTrue("embedding_model.tflite must be bundled", emb.isFile)
        assertEquals(1_092_516L, mel.length())
        assertEquals(1_330_312L, emb.length())
        assertTrue("melspectrogram.tflite must have TFL3 magic", WakeWordModelStore.isValidTfliteHeader(mel.readBytes()))
        assertTrue("embedding_model.tflite must have TFL3 magic", WakeWordModelStore.isValidTfliteHeader(emb.readBytes()))

        // Verify official Apache-2.0 pretrained hey_jarvis.tflite classifier IS bundled
        val heyJarvis = File(assetsDir, "hey_jarvis.tflite")
        assertTrue("hey_jarvis.tflite must be bundled", heyJarvis.isFile)
        assertEquals(1_278_912L, heyJarvis.length())
        val jarvisBytes = heyJarvis.readBytes()
        assertTrue("hey_jarvis.tflite must have TFL3 magic", WakeWordModelStore.isValidTfliteHeader(jarvisBytes))
        assertEquals(
            "14bff778604985e1b5c19f0f7bbe477a69cf281d8db34b232b3b972411f710e2",
            WakeWordModelStore.sha256Hex(jarvisBytes),
        )
    }

    @Test
    fun `model store validates keyword slug and TFLite header magic bytes`() {
        assertEquals("hey_jarvis", WakeWordModelStore.keywordSlug("Hey Jarvis"))
        assertEquals("hey_jarvis", WakeWordModelStore.keywordSlug("  Hey Jarvis!  "))
        assertEquals("hey_companion", WakeWordModelStore.keywordSlug("Hey Companion"))
        assertEquals("hey_jarvis", WakeWordModelStore.keywordSlug("   "))

        val valid = byteArrayOf(0x1C, 0x00, 0x00, 0x00, 'T'.code.toByte(), 'F'.code.toByte(), 'L'.code.toByte(), '3'.code.toByte())
        val invalid = byteArrayOf(0x00, 0x01, 0x02, 0x03, 'F'.code.toByte(), 'A'.code.toByte(), 'K'.code.toByte(), 'E'.code.toByte())
        assertTrue(WakeWordModelStore.isValidTfliteHeader(valid))
        assertFalse(WakeWordModelStore.isValidTfliteHeader(invalid))
        assertFalse(WakeWordModelStore.isValidTfliteHeader(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun `model store resolves bundled hey_jarvis classifier and reports missing custom words honestly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = WakeWordModelStore(context)

        val resolved = store.resolveKeywordModel("Hey Jarvis")
        assertTrue("Bundled hey_jarvis.tflite must resolve", resolved != null)
        assertEquals("hey_jarvis.tflite", resolved!!.fileName)
        assertEquals(1_278_912L, resolved.byteSize)
        assertFalse("Bundled asset must report isImported = false", resolved.isImported)
        assertEquals("wakeword/hey_jarvis.tflite", store.expectedAssetPath("Hey Jarvis"))

        assertNull("Uninstalled custom_word.tflite must resolve to null", store.resolveKeywordModel("Custom Word"))
        assertEquals("wakeword/custom_word.tflite", store.expectedAssetPath("Custom Word"))
        assertTrue(store.expectedImportPath("Custom Word").endsWith("wakeword/custom_word.tflite"))
    }

    @Test
    fun `feature pipeline preserves raw int16 range and applies x div 10 plus 2 normalization`() {
        var lastMelInputFirstSample = 0f
        var lastMelWindowSample = 0f

        val pipeline = OpenWakeWordFeaturePipeline(
            classifierInputFrames = 2,
            melRunner = { pcm ->
                // Check raw int16 scale (12000f, NOT 12000/32768)
                lastMelInputFirstSample = pcm[OpenWakeWordFeaturePipeline.MEL_OVERLAP_SAMPLES]
                Array(8) { FloatArray(OpenWakeWordFeaturePipeline.MEL_BINS) { 20.0f } }
            },
            embeddingRunner = { melWindow ->
                // Last row must equal (20 / 10) + 2 = 4.0f
                lastMelWindowSample = melWindow[OpenWakeWordFeaturePipeline.MEL_WINDOW_FRAMES - 1][0]
                FloatArray(OpenWakeWordFeaturePipeline.EMBEDDING_DIM) { 0.5f }
            },
            classifierRunner = { 0.1f },
        )

        val pcm = ShortArray(OpenWakeWordFeaturePipeline.STEP_SAMPLES) { 12000 }
        val result = pipeline.processSamples(pcm, pcm.size, "Hey Jarvis", 0.5f)
        assertFalse(result.detected)
        assertEquals(12000f, lastMelInputFirstSample, 0.01f)
        assertEquals(4.0f, lastMelWindowSample, 0.001f)
    }

    @Test
    fun `feature pipeline gates warmup triggers above threshold rejects below and enforces cooldown`() {
        var fakeTime = 50_000L
        var mockScore = 0.92f
        var classifierCalls = 0

        val pipeline = OpenWakeWordFeaturePipeline(
            classifierInputFrames = 3,
            melRunner = { Array(8) { FloatArray(OpenWakeWordFeaturePipeline.MEL_BINS) { 1.0f } } },
            embeddingRunner = { FloatArray(OpenWakeWordFeaturePipeline.EMBEDDING_DIM) { 1.0f } },
            classifierRunner = {
                classifierCalls++
                mockScore
            },
            clockMs = { fakeTime },
        )

        val chunk = ShortArray(OpenWakeWordFeaturePipeline.STEP_SAMPLES) { 500 }

        // First 2 chunks warm up embedding buffer (need 3 frames) — must not call classifier or trigger
        val r1 = pipeline.processSamples(chunk, chunk.size, "Hey Jarvis", 0.5f)
        val r2 = pipeline.processSamples(chunk, chunk.size, "Hey Jarvis", 0.5f)
        assertFalse(r1.detected)
        assertFalse(r2.detected)
        assertEquals(0, classifierCalls)

        // 3rd chunk completes window with score 0.92 >= 0.50 -> triggers
        fakeTime += 80L
        val r3 = pipeline.processSamples(chunk, chunk.size, "Hey Jarvis", 0.5f)
        assertTrue(r3.detected)
        assertEquals(0.92f, r3.confidence, 0.001f)
        assertEquals(1, classifierCalls)

        // Immediately feed 3 more chunks inside 1800ms cooldown -> must NOT re-trigger
        fakeTime += 240L
        assertFalse(pipeline.processSamples(chunk, chunk.size, "Hey Jarvis", 0.5f).detected)
        assertFalse(pipeline.processSamples(chunk, chunk.size, "Hey Jarvis", 0.5f).detected)
        assertFalse(pipeline.processSamples(chunk, chunk.size, "Hey Jarvis", 0.5f).detected)

        // Advance past cooldown with low confidence (false-positive handling) -> must NOT trigger
        fakeTime += 2500L
        mockScore = 0.25f
        pipeline.resetState()
        assertFalse(pipeline.processSamples(chunk, chunk.size, "Hey Jarvis", 0.5f).detected)
        assertFalse(pipeline.processSamples(chunk, chunk.size, "Hey Jarvis", 0.5f).detected)
        val lowRes = pipeline.processSamples(chunk, chunk.size, "Hey Jarvis", 0.5f)
        assertFalse(lowRes.detected)
        assertEquals(0.25f, lowRes.confidence, 0.001f)
    }

    @Test
    fun `feature pipeline handles partial chunks and NaN model outputs safely`() {
        val pipeline = OpenWakeWordFeaturePipeline(
            classifierInputFrames = 1,
            melRunner = { Array(8) { FloatArray(OpenWakeWordFeaturePipeline.MEL_BINS) { 0f } } },
            embeddingRunner = { FloatArray(OpenWakeWordFeaturePipeline.EMBEDDING_DIM) { 0f } },
            classifierRunner = { Float.NaN },
        )

        // Feed 1280 samples as two 640-sample halves
        val half = ShortArray(640) { 200 }
        assertFalse(pipeline.processSamples(half, half.size, "Hey Jarvis", 0.5f).detected)
        val second = pipeline.processSamples(half, half.size, "Hey Jarvis", 0.5f)
        assertFalse(second.detected)
        assertEquals(0f, second.confidence, 0.001f)
    }

    @Test
    fun `sensitivity maps monotonically to openWakeWord sigmoid threshold`() {
        val lowSens = OpenWakeWordFeaturePipeline.sensitivityToThreshold(0.1f)
        val calSens = OpenWakeWordFeaturePipeline.sensitivityToThreshold(0.75f)
        val defaultSens = OpenWakeWordFeaturePipeline.sensitivityToThreshold(0.88f)
        val highSens = OpenWakeWordFeaturePipeline.sensitivityToThreshold(1.0f)

        assertTrue(lowSens > calSens)
        assertTrue(calSens > defaultSens)
        assertTrue(defaultSens > highSens)
        assertEquals(0.4875f, calSens, 0.001f)
        assertEquals(0.312f, defaultSens, 0.002f)
        assertEquals(0.15f, highSens, 0.001f)
    }

    @Test
    fun `liteRt engine and WakeWordEngine report unavailable state honestly without fabricating detections`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = WakeWordModelStore(context)
        val liteRtEngine = OpenWakeWordLiteRtEngine(store)

        val state = liteRtEngine.ensureLoaded("Custom Word")
        // In Robolectric JVM, either native LiteRT loads and reports KeywordModelMissing,
        // or native .so is unavailable and reports BackboneUnavailable. Either way, NEVER Ready!
        assertFalse(
            "Must never claim BackboneAndKeywordReady for uninstalled custom keyword",
            state is WakeWordModelState.BackboneAndKeywordReady,
        )

        val res = liteRtEngine.processSamples(ShortArray(1280) { 1000 }, 1280)
        assertFalse(res.detected)
        assertFalse(res.modelAvailable)

        val settings = SecureSettingsStore(context)
        val btRouter = com.example.data.audio.BluetoothAudioRouter(context)
        val engine = WakeWordEngine(context, AcousticEarconPlayer(), settings, liteRtEngine, btRouter)
        assertFalse(engine.isListening.value)
        engine.release()
        btRouter.release()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `strict contract validation enforces FLOAT32 dtypes, embedding dims, and scalar output`() {
        // Valid 3D [1, 16, 96] -> [1, 1] FLOAT32
        val ok3d = WakeWordModelStore.validateContractSpecs(
            inShape = intArrayOf(1, 16, 96),
            inType = org.tensorflow.lite.DataType.FLOAT32,
            outShape = intArrayOf(1, 1),
            outType = org.tensorflow.lite.DataType.FLOAT32,
        )
        assertTrue(ok3d is com.example.data.wakeword.ClassifierValidationResult.Valid)
        val ok3dContract = (ok3d as com.example.data.wakeword.ClassifierValidationResult.Valid).contract
        assertEquals(16, ok3dContract.inputFrames)
        assertFalse(ok3dContract.isFlattened2D)

        // Valid flattened 2D [1, 1536] -> [1] FLOAT32
        val ok2d = WakeWordModelStore.validateContractSpecs(
            inShape = intArrayOf(1, 1536),
            inType = org.tensorflow.lite.DataType.FLOAT32,
            outShape = intArrayOf(1),
            outType = org.tensorflow.lite.DataType.FLOAT32,
        )
        assertTrue(ok2d is com.example.data.wakeword.ClassifierValidationResult.Valid)
        val ok2dContract = (ok2d as com.example.data.wakeword.ClassifierValidationResult.Valid).contract
        assertEquals(16, ok2dContract.inputFrames)
        assertTrue(ok2dContract.isFlattened2D)

        // Reject INT8 input dtype
        assertTrue(
            WakeWordModelStore.validateContractSpecs(
                inShape = intArrayOf(1, 16, 96),
                inType = org.tensorflow.lite.DataType.INT8,
                outShape = intArrayOf(1, 1),
                outType = org.tensorflow.lite.DataType.FLOAT32,
            ) is com.example.data.wakeword.ClassifierValidationResult.Invalid,
        )

        // Reject UINT8 output dtype
        assertTrue(
            WakeWordModelStore.validateContractSpecs(
                inShape = intArrayOf(1, 16, 96),
                inType = org.tensorflow.lite.DataType.FLOAT32,
                outShape = intArrayOf(1, 1),
                outType = org.tensorflow.lite.DataType.UINT8,
            ) is com.example.data.wakeword.ClassifierValidationResult.Invalid,
        )

        // Reject multi-element output [1, 2]
        assertTrue(
            WakeWordModelStore.validateContractSpecs(
                inShape = intArrayOf(1, 16, 96),
                inType = org.tensorflow.lite.DataType.FLOAT32,
                outShape = intArrayOf(1, 2),
                outType = org.tensorflow.lite.DataType.FLOAT32,
            ) is com.example.data.wakeword.ClassifierValidationResult.Invalid,
        )

        // Reject microWakeWord-style wrong embedding dim [1, 16, 40]
        assertTrue(
            WakeWordModelStore.validateContractSpecs(
                inShape = intArrayOf(1, 16, 40),
                inType = org.tensorflow.lite.DataType.FLOAT32,
                outShape = intArrayOf(1, 1),
                outType = org.tensorflow.lite.DataType.FLOAT32,
            ) is com.example.data.wakeword.ClassifierValidationResult.Invalid,
        )

        // Reject excessive window frame count [1, 128, 96]
        assertTrue(
            WakeWordModelStore.validateContractSpecs(
                inShape = intArrayOf(1, 128, 96),
                inType = org.tensorflow.lite.DataType.FLOAT32,
                outShape = intArrayOf(1, 1),
                outType = org.tensorflow.lite.DataType.FLOAT32,
            ) is com.example.data.wakeword.ClassifierValidationResult.Invalid,
        )
    }

    @Test
    fun `dry run output validation and bounded stream header checks reject invalid models`() {
        assertNull(WakeWordModelStore.validateDryRunOutput(0.0f))
        assertNull(WakeWordModelStore.validateDryRunOutput(0.4875f))
        assertNull(WakeWordModelStore.validateDryRunOutput(1.0f))
        assertTrue(WakeWordModelStore.validateDryRunOutput(Float.NaN) != null)
        assertTrue(WakeWordModelStore.validateDryRunOutput(Float.POSITIVE_INFINITY) != null)
        assertTrue(WakeWordModelStore.validateDryRunOutput(-0.05f) != null)
        assertTrue(WakeWordModelStore.validateDryRunOutput(1.2f) != null)

        // Bounded stream read rejects streams over limit
        val oversized = java.io.ByteArrayInputStream(ByteArray(2048))
        assertNull(WakeWordModelStore.readBytesBounded(oversized, 1024))
        val exact = java.io.ByteArrayInputStream(ByteArray(1024))
        assertEquals(1024, WakeWordModelStore.readBytesBounded(exact, 1024)?.size)

        // Header checks
        assertTrue(WakeWordModelStore.validateModelBytesHeader(ByteArray(128)) != null)
        val badMagic = ByteArray(2048) { 0x11 }
        assertTrue(WakeWordModelStore.validateModelBytesHeader(badMagic) != null)
        val goodHeader = ByteArray(2048).apply {
            this[4] = 'T'.code.toByte()
            this[5] = 'F'.code.toByte()
            this[6] = 'L'.code.toByte()
            this[7] = '3'.code.toByte()
        }
        assertNull(WakeWordModelStore.validateModelBytesHeader(goodHeader))
    }

    @Test
    fun `import rejects invalid model file without persisting it and unvalidated file reports ImportedNotValidated`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = WakeWordModelStore(context)
        val tempBad = File(context.cacheDir, "bad_hey_jarvis.tflite")
        tempBad.writeBytes(ByteArray(2048) { 0x42 })

        val (ok, msg) = store.importKeywordModel(android.net.Uri.fromFile(tempBad), "Hey Jarvis")
        assertFalse("Invalid header file must be rejected", ok)
        assertTrue(msg.contains("TFL3", ignoreCase = true))
        assertFalse(store.hasImportedModelFile("Hey Jarvis"))
        tempBad.delete()

        // Simulate a file placed directly into internal storage that has NOT been validated
        val targetFile = File(store.expectedImportPath("Hey Jarvis"))
        targetFile.parentFile?.mkdirs()
        targetFile.writeBytes(ByteArray(2048) { 0x55 })
        try {
            val engine = OpenWakeWordLiteRtEngine(store)
            val state = engine.ensureLoaded("Hey Jarvis")
            assertTrue(
                "Unvalidated file on disk must report ImportedNotValidated, got $state",
                state is WakeWordModelState.ImportedNotValidated,
            )
            assertEquals(
                com.example.data.wakeword.WakeWordModelStatus.IMPORTED_NOT_VALIDATED,
                com.example.data.wakeword.resolveWakeWordModelStatus(state, isActivelyListening = false),
            )
            val inferRes = engine.processSamples(ShortArray(1280) { 800 }, 1280)
            assertFalse(inferRes.detected)
            assertFalse(inferRes.modelAvailable)

            assertTrue(engine.removeImportedModel("Hey Jarvis"))
            assertFalse(store.hasImportedModelFile("Hey Jarvis"))
            engine.release()
        } finally {
            targetFile.delete()
        }
    }

    @Test
    fun `four-state wake-word model status labels match completion criteria exactly`() {
        val missing = WakeWordModelState.KeywordModelMissing(
            keyword = "Custom Word",
            expectedAssetPath = "wakeword/custom_word.tflite",
            expectedImportPath = "/files/wakeword/custom_word.tflite",
            backboneReady = true,
            detail = "missing",
        )
        assertEquals(
            "Model missing",
            com.example.data.wakeword.resolveWakeWordModelStatus(missing, false).displayLabel,
        )

        val unvalidated = WakeWordModelState.ImportedNotValidated(
            keyword = "Hey Jarvis",
            fileName = "hey_jarvis.tflite",
            modelSource = "imported:/files/wakeword/hey_jarvis.tflite",
            modelByteSize = 2048L,
            reason = "invalid",
        )
        assertEquals(
            "Imported but not validated",
            com.example.data.wakeword.resolveWakeWordModelStatus(unvalidated, false).displayLabel,
        )

        val ready = WakeWordModelState.BackboneAndKeywordReady(
            keyword = "Hey Jarvis",
            modelSource = "asset:wakeword/hey_jarvis.tflite",
            classifierFileName = "hey_jarvis.tflite",
            classifierInputFrames = 16,
            modelByteSize = 1_278_912L,
            modelSha256 = "14bff778604985e1",
            isImported = false,
        )
        assertEquals(
            "Validated and ready",
            com.example.data.wakeword.resolveWakeWordModelStatus(ready, isActivelyListening = false).displayLabel,
        )
        assertEquals(
            "Active",
            com.example.data.wakeword.resolveWakeWordModelStatus(ready, isActivelyListening = true).displayLabel,
        )
    }
}
