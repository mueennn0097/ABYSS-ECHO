package com.example.data.wakeword

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import com.example.data.audio.BluetoothAudioRouter
import com.example.data.local.SecureSettingsStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WakeWordEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val earconPlayer: AcousticEarconPlayer,
    private val settingsStore: SecureSettingsStore,
    private val liteRtEngine: OpenWakeWordLiteRtEngine,
    private val bluetoothAudioRouter: BluetoothAudioRouter,
) {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val recordLock = Any()
    private val pipeLock = Any()

    private var audioRecord: AudioRecord? = null
    private var workerThread: Thread? = null
    private var callbackCollectorJob: Job? = null
    private var resumeJob: Job? = null
    private var activeAudioSource: Int = MediaRecorder.AudioSource.MIC
    private var usedFallbackMicSource: Boolean = false
    private val isRunning = AtomicBoolean(false)
    private val isPausedForCommand = AtomicBoolean(false)
    private val isStreamingPipe = AtomicBoolean(false)
    private val allowAudioPipeHandoff = AtomicBoolean(true)
    private val pauseGeneration = AtomicLong(0L)
    @Volatile
    private var pendingWakeKeyword: String? = null
    @Volatile
    private var pendingWakeEpochMs: Long = 0L

    private var pendingReadPipe: ParcelFileDescriptor? = null
    private var pipeOutputStream: OutputStream? = null
    private var pipeClaimed: Boolean = false
    private var pipeCreatedEpochMs: Long = 0L
    private var pipeDeadlineEpochMs: Long = 0L

    private val sampleRate = OpenWakeWordFeaturePipeline.SAMPLE_RATE_HZ
    private val channelConfig = AudioFormat.CHANNEL_IN_MONO
    private val audioFormat = AudioFormat.ENCODING_PCM_16BIT

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _activeKeyword = MutableStateFlow(settingsStore.settings.value.wakeWord)
    val activeKeyword: StateFlow<String> = _activeKeyword.asStateFlow()

    private val _vadEnergy = MutableStateFlow(0f)
    val vadEnergy: StateFlow<Float> = _vadEnergy.asStateFlow()

    private val _lastConfidence = MutableStateFlow(0f)
    val lastConfidence: StateFlow<Float> = _lastConfidence.asStateFlow()

    private val _lastDetectedEpochMs = MutableStateFlow<Long?>(null)
    val lastDetectedEpochMs: StateFlow<Long?> = _lastDetectedEpochMs.asStateFlow()

    private val _detectionCount = MutableStateFlow(0)
    val detectionCount: StateFlow<Int> = _detectionCount.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    val modelState: StateFlow<WakeWordModelState> = liteRtEngine.modelState

    // Fan-out event stream so both CompanionForegroundService and VoiceAssistantViewModel
    // receive wake-word triggers without overwriting each other's callbacks.
    private val _wakeEvents = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val wakeEvents: SharedFlow<String> = _wakeEvents.asSharedFlow()

    init {
        scope.launch {
            settingsStore.settings.collect { s ->
                val keywordChanged = _activeKeyword.value != s.wakeWord
                _activeKeyword.value = s.wakeWord
                liteRtEngine.setSensitivity(s.wakeWordSensitivity)
                if (keywordChanged) {
                    val state = liteRtEngine.ensureLoaded(s.wakeWord)
                    if (state !is WakeWordModelState.BackboneAndKeywordReady && isRunning.get()) {
                        _lastError.value = describeUnavailableModel(state)
                        stopDetection()
                    }
                }
            }
        }
        // Only bind a Bluetooth headset microphone when SCO/comm audio is genuinely active;
        // binding TYPE_BLUETOOTH_SCO while idle A2DP causes Android HALs to stream silence (0s).
        scope.launch {
            bluetoothAudioRouter.state.collect { btState ->
                if (isRunning.get() && !isPausedForCommand.get() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    synchronized(recordLock) {
                        val btInput = resolvePreferredMicIfActive(btState.isScoOrCommActive)
                        try {
                            audioRecord?.preferredDevice = btInput
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }
    }

    private fun resolvePreferredMicIfActive(isScoOrCommActive: Boolean): android.media.AudioDeviceInfo? {
        if (!settingsStore.settings.value.preferBluetoothAudio || !isScoOrCommActive) return null
        return bluetoothAudioRouter.getPreferredBluetoothInputDevice()
    }

    fun hasRecordPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun ensureModelReady(keyword: String = _activeKeyword.value): WakeWordModelState {
        liteRtEngine.setSensitivity(settingsStore.settings.value.wakeWordSensitivity)
        return liteRtEngine.ensureLoaded(keyword)
    }

    fun importKeywordModel(uri: Uri, keyword: String = _activeKeyword.value): Pair<Boolean, String> {
        val (ok, message) = liteRtEngine.importKeywordModel(uri, keyword)
        if (ok) {
            _lastError.value = null
        } else {
            _lastError.value = message
        }
        return ok to message
    }

    fun removeImportedModel(keyword: String = _activeKeyword.value): Boolean {
        if (isRunning.get()) {
            stopDetection()
        }
        return liteRtEngine.removeImportedModel(keyword)
    }

    @SuppressLint("MissingPermission")
    fun startDetection(onWakeWord: ((String) -> Unit)? = null): Pair<Boolean, String> {
        synchronized(recordLock) {
            if (!hasRecordPermission()) {
                val msg = "Microphone permission required for wake-word detection."
                _lastError.value = msg
                return false to msg
            }

            if (onWakeWord != null) {
                callbackCollectorJob?.cancel()
                callbackCollectorJob = scope.launch {
                    wakeEvents.collect { word -> onWakeWord(word) }
                }
            }

            // Refuse to claim active wake-word listening unless the real LiteRT backbone
            // AND the trained keyword classifier (.tflite) are both loaded.
            val currentModelState = ensureModelReady(_activeKeyword.value)
            if (currentModelState !is WakeWordModelState.BackboneAndKeywordReady) {
                val msg = describeUnavailableModel(currentModelState)
                _lastError.value = msg
                _isListening.value = false
                return false to msg
            }

            if (isRunning.get()) {
                return true to "LiteRT wake-word engine already active for \"${_activeKeyword.value}\"."
            }

            usedFallbackMicSource = false
            activeAudioSource = MediaRecorder.AudioSource.MIC
            val (created, errMsg) = createAndStartAudioRecordLocked(activeAudioSource)
            if (!created) {
                // Retry once with VOICE_RECOGNITION in case MIC is temporarily restricted
                activeAudioSource = MediaRecorder.AudioSource.VOICE_RECOGNITION
                usedFallbackMicSource = true
                val (fallbackOk, fallbackMsg) = createAndStartAudioRecordLocked(activeAudioSource)
                if (!fallbackOk) {
                    cleanupRecordLocked()
                    isRunning.set(false)
                    isPausedForCommand.set(false)
                    _isPaused.value = false
                    _isListening.value = false
                    val finalMsg = fallbackMsg.ifBlank { errMsg }
                    _lastError.value = finalMsg
                    return false to finalMsg
                }
            }

            liteRtEngine.resetState()
            isRunning.set(true)
            isPausedForCommand.set(false)
            _isPaused.value = false
            _isListening.value = true
            _lastError.value = null

            workerThread = Thread(::runAudioLoop, "openwakeword-audio-thread").apply { start() }
            return true to "Offline LiteRT wake-word listening for \"${_activeKeyword.value}\" (${currentModelState.classifierFileName})."
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAndStartAudioRecordLocked(source: Int): Pair<Boolean, String> {
        cleanupRecordLocked()
        return try {
            val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
            val safeBufferSize = maxOf(minBuf, OpenWakeWordFeaturePipeline.STEP_SAMPLES * 4) * 2
            val record = AudioRecord(
                source,
                sampleRate,
                channelConfig,
                audioFormat,
                safeBufferSize,
            )

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                return false to "Failed to initialize AudioRecord for wake word."
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                resolvePreferredMicIfActive(bluetoothAudioRouter.state.value.isScoOrCommActive)?.let { btMic ->
                    try {
                        record.preferredDevice = btMic
                    } catch (_: Exception) {
                    }
                }
            }

            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                record.release()
                return false to "AudioRecord did not enter recording state (microphone may be busy)."
            }

            audioRecord = record
            true to ""
        } catch (ex: Exception) {
            cleanupRecordLocked()
            false to "Could not start wake-word engine: ${ex.message ?: ex::class.simpleName}"
        }
    }

    private fun runAudioLoop() {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
        } catch (_: Exception) {
            // Priority hint may be restricted in test/container runtimes
        }

        // Exact openWakeWord streaming step: 1280 samples = 80 ms @ 16 kHz mono PCM-16
        val buffer = ShortArray(OpenWakeWordFeaturePipeline.STEP_SAMPLES)
        val pipeFrameBytes = ByteArray(OpenWakeWordFeaturePipeline.STEP_SAMPLES * 2)
        val lastChunkBytes = ByteArray(OpenWakeWordFeaturePipeline.STEP_SAMPLES * 2)
        var lastChunkByteLen = 0
        var consecutiveReadErrors = 0
        var consecutiveExactZeroChunks = 0

        while (isRunning.get() && !Thread.currentThread().isInterrupted) {
            if (isPausedForCommand.get()) {
                try {
                    Thread.sleep(80)
                } catch (_: InterruptedException) {
                    break
                }
                continue
            }

            val record = synchronized(recordLock) { audioRecord }
            if (record == null) {
                if (isPausedForCommand.get()) {
                    try {
                        Thread.sleep(80)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }
                break
            }

            val readCount = try {
                record.read(buffer, 0, buffer.size)
            } catch (_: IllegalStateException) {
                if (isPausedForCommand.get()) {
                    continue
                }
                AudioRecord.ERROR_INVALID_OPERATION
            } catch (_: Exception) {
                AudioRecord.ERROR
            }

            if (readCount > 0) {
                consecutiveReadErrors = 0
                if (isStreamingPipe.get()) {
                    val byteLen = encodePcm16Le(buffer, readCount, pipeFrameBytes)
                    var shouldPausePipe = false
                    synchronized(pipeLock) {
                        val now = System.currentTimeMillis()
                        val expiredUnclaimed = !pipeClaimed && (now - pipeCreatedEpochMs > 1600L)
                        val exceededDeadline = now > pipeDeadlineEpochMs
                        val out = pipeOutputStream
                        if (out == null || expiredUnclaimed || exceededDeadline) {
                            shouldPausePipe = true
                        } else {
                            try {
                                out.write(pipeFrameBytes, 0, byteLen)
                                out.flush()
                            } catch (_: IOException) {
                                shouldPausePipe = true
                            }
                        }
                    }
                    if (shouldPausePipe) {
                        pauseForCommand()
                    }
                    continue
                }

                // Compute VAD + run LiteRT classifier; keep a copy of the latest frame as pre-roll
                val result = liteRtEngine.processSamples(buffer, readCount)
                _vadEnergy.value = result.energyLevel
                _lastConfidence.value = result.confidence

                // Detect dead/unrouted digital silence (exact 0.0f across 25+ consecutive 80ms chunks)
                if (result.energyLevel == 0f) {
                    consecutiveExactZeroChunks++
                    if (consecutiveExactZeroChunks == 25 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        synchronized(recordLock) {
                            try {
                                audioRecord?.preferredDevice = null
                            } catch (_: Exception) {
                            }
                        }
                    } else if (consecutiveExactZeroChunks >= 50 && !usedFallbackMicSource) {
                        consecutiveExactZeroChunks = 0
                        usedFallbackMicSource = true
                        val fallbackSource = if (activeAudioSource == MediaRecorder.AudioSource.MIC) {
                            MediaRecorder.AudioSource.VOICE_RECOGNITION
                        } else {
                            MediaRecorder.AudioSource.MIC
                        }
                        activeAudioSource = fallbackSource
                        synchronized(recordLock) {
                            if (isRunning.get() && !isPausedForCommand.get()) {
                                createAndStartAudioRecordLocked(fallbackSource)
                            }
                        }
                    }
                } else {
                    consecutiveExactZeroChunks = 0
                }

                if (!result.modelAvailable) {
                    _lastError.value = result.errorMessage ?: "Wake-word model became unavailable."
                    stopDetection()
                    break
                }

                val currentByteLen = encodePcm16Le(buffer, readCount, pipeFrameBytes)

                if (result.detected) {
                    earconPlayer.playWakeChime()
                    val now = System.currentTimeMillis()
                    _lastDetectedEpochMs.value = now
                    _detectionCount.value += 1
                    pendingWakeKeyword = result.keyword
                    pendingWakeEpochMs = now
                    val pipeStarted = tryStartAudioPipeHandoff(
                        prevChunkBytes = lastChunkBytes,
                        prevChunkLen = lastChunkByteLen,
                        currChunkBytes = pipeFrameBytes,
                        currChunkLen = currentByteLen,
                    )
                    if (!pipeStarted) {
                        pauseForCommand()
                    }
                    lastChunkByteLen = 0
                    _wakeEvents.tryEmit(result.keyword)
                } else {
                    System.arraycopy(pipeFrameBytes, 0, lastChunkBytes, 0, currentByteLen)
                    lastChunkByteLen = currentByteLen
                }
            } else if (readCount == 0) {
                try {
                    Thread.sleep(10)
                } catch (_: InterruptedException) {
                    break
                }
            } else if (isPausedForCommand.get()) {
                // Expected while paused during SpeechRecognizer / TTS
                continue
            } else {
                consecutiveReadErrors++
                val isFatalError = readCount == AudioRecord.ERROR_DEAD_OBJECT ||
                    readCount == AudioRecord.ERROR_INVALID_OPERATION ||
                    readCount == AudioRecord.ERROR_BAD_VALUE ||
                    consecutiveReadErrors >= 5

                if (isFatalError) {
                    _lastError.value = when (readCount) {
                        AudioRecord.ERROR_DEAD_OBJECT -> "Microphone session lost (ERROR_DEAD_OBJECT)."
                        AudioRecord.ERROR_INVALID_OPERATION -> "AudioRecord read invalid operation."
                        AudioRecord.ERROR_BAD_VALUE -> "AudioRecord read bad buffer value."
                        else -> "Microphone read failed repeatedly (code $readCount)."
                    }
                    stopDetection()
                    break
                }

                try {
                    Thread.sleep(25)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
    }

    private fun tryStartAudioPipeHandoff(
        prevChunkBytes: ByteArray,
        prevChunkLen: Int,
        currChunkBytes: ByteArray,
        currChunkLen: Int,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !allowAudioPipeHandoff.get()) {
            return false
        }
        return synchronized(pipeLock) {
            closePipeLocked()
            var readPipe: ParcelFileDescriptor? = null
            var writeOut: OutputStream? = null
            try {
                val pipe = ParcelFileDescriptor.createPipe()
                readPipe = pipe[0]
                writeOut = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
                if (prevChunkLen > 0) {
                    writeOut.write(prevChunkBytes, 0, prevChunkLen)
                }
                if (currChunkLen > 0) {
                    writeOut.write(currChunkBytes, 0, currChunkLen)
                }
                writeOut.flush()
                val now = System.currentTimeMillis()
                pendingReadPipe = readPipe
                pipeOutputStream = writeOut
                pipeClaimed = false
                pipeCreatedEpochMs = now
                pipeDeadlineEpochMs = now + MAX_PIPE_STREAM_MS
                isStreamingPipe.set(true)
                true
            } catch (_: Exception) {
                try {
                    writeOut?.close()
                } catch (_: Exception) {
                }
                try {
                    readPipe?.close()
                } catch (_: Exception) {
                }
                closePipeLocked()
                false
            }
        }
    }

    fun consumeAudioHandoffPipe(): ParcelFileDescriptor? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !allowAudioPipeHandoff.get()) {
            return null
        }
        return synchronized(pipeLock) {
            val readPipe = pendingReadPipe
            pendingReadPipe = null
            if (readPipe != null) {
                pipeClaimed = true
            }
            readPipe
        }
    }

    fun disableAudioPipeHandoff() {
        allowAudioPipeHandoff.set(false)
        synchronized(pipeLock) {
            closePipeLocked()
        }
    }

    private fun closePipeLocked() {
        isStreamingPipe.set(false)
        pipeClaimed = false
        try {
            pipeOutputStream?.close()
        } catch (_: Exception) {
        }
        pipeOutputStream = null
        try {
            pendingReadPipe?.close()
        } catch (_: Exception) {
        }
        pendingReadPipe = null
    }

    fun stopDetection() {
        val threadToJoin: Thread?
        synchronized(recordLock) {
            isRunning.set(false)
            isPausedForCommand.set(false)
            _isPaused.value = false
            _isListening.value = false
            synchronized(pipeLock) {
                closePipeLocked()
            }
            cleanupRecordLocked()
            threadToJoin = workerThread
            workerThread = null
            liteRtEngine.resetState()
        }
        threadToJoin?.interrupt()
    }

    fun consumePendingWakeWord(maxAgeMs: Long = 5_000L): String? {
        val kw = pendingWakeKeyword ?: return null
        val age = System.currentTimeMillis() - pendingWakeEpochMs
        pendingWakeKeyword = null
        pendingWakeEpochMs = 0L
        return if (age in 0..maxAgeMs) kw else null
    }

    /**
     * Releases the native AudioRecord handle while keeping the wake-word loop alive in paused mode,
     * so Android's SpeechRecognizer gets exclusive microphone access without HAL contention.
     */
    fun pauseForCommand() {
        synchronized(recordLock) {
            pauseGeneration.incrementAndGet()
            resumeJob?.cancel()
            resumeJob = null
            synchronized(pipeLock) {
                closePipeLocked()
            }
            if (!isRunning.get()) return
            isPausedForCommand.set(true)
            _isPaused.value = true
            cleanupRecordLocked()
        }
    }

    fun resumeAfterCommand() {
        if (!isRunning.get()) return
        val expectedGen = synchronized(recordLock) {
            if (!isRunning.get() || !isPausedForCommand.get()) return
            pauseGeneration.get()
        }
        resumeJob?.cancel()
        resumeJob = scope.launch(Dispatchers.IO) {
            // Allow Android SpeechRecognizer / AudioFlinger a short window to finish releasing mic HAL
            delay(140L)
            synchronized(recordLock) {
                if (!isRunning.get() ||
                    !isPausedForCommand.get() ||
                    pauseGeneration.get() != expectedGen
                ) {
                    return@launch
                }
                if (!hasRecordPermission()) {
                    _lastError.value = "Microphone permission revoked; wake-word monitoring stopped."
                    isRunning.set(false)
                    isPausedForCommand.set(false)
                    _isPaused.value = false
                    _isListening.value = false
                    cleanupRecordLocked()
                    return@launch
                }

                if (liteRtEngine.modelState.value !is WakeWordModelState.BackboneAndKeywordReady) {
                    _lastError.value = describeUnavailableModel(liteRtEngine.modelState.value)
                    isRunning.set(false)
                    isPausedForCommand.set(false)
                    _isPaused.value = false
                    _isListening.value = false
                    cleanupRecordLocked()
                    return@launch
                }

                val (ok, err) = createAndStartAudioRecordLocked(activeAudioSource)
                if (!ok) {
                    val fallbackSource = if (activeAudioSource == MediaRecorder.AudioSource.MIC) {
                        MediaRecorder.AudioSource.VOICE_RECOGNITION
                    } else {
                        MediaRecorder.AudioSource.MIC
                    }
                    val (retryOk, retryErr) = createAndStartAudioRecordLocked(fallbackSource)
                    if (!retryOk) {
                        _lastError.value = retryErr.ifBlank { err }
                        isRunning.set(false)
                        isPausedForCommand.set(false)
                        _isPaused.value = false
                        _isListening.value = false
                        cleanupRecordLocked()
                        return@launch
                    }
                    activeAudioSource = fallbackSource
                }

                liteRtEngine.resetState()
                isPausedForCommand.set(false)
                _isPaused.value = false
                _lastError.value = null
            }
        }
    }

    private fun cleanupRecordLocked() {
        val record = audioRecord
        audioRecord = null
        if (record != null) {
            try {
                if (record.state == AudioRecord.STATE_INITIALIZED &&
                    record.recordingState == AudioRecord.RECORDSTATE_RECORDING
                ) {
                    record.stop()
                }
            } catch (_: Exception) {
            }
            try {
                record.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun describeUnavailableModel(state: WakeWordModelState): String = when (state) {
        is WakeWordModelState.ImportedNotValidated -> "${state.fileName} is imported but not validated: ${state.reason}"
        is WakeWordModelState.KeywordModelMissing -> state.detail
        is WakeWordModelState.BackboneUnavailable -> state.reason
        is WakeWordModelState.RuntimeError -> state.reason
        is WakeWordModelState.Uninitialized -> "LiteRT wake-word model not initialized."
        is WakeWordModelState.BackboneAndKeywordReady -> "Ready"
    }

    fun release() {
        stopDetection()
        liteRtEngine.release()
        earconPlayer.release()
    }

    companion object {
        private const val MAX_PIPE_STREAM_MS = 9_000L

        fun encodePcm16Le(samples: ShortArray, sampleCount: Int, dest: ByteArray): Int {
            val count = minOf(sampleCount, samples.size, dest.size / 2)
            for (i in 0 until count) {
                val s = samples[i].toInt()
                val idx = i shl 1
                dest[idx] = (s and 0xFF).toByte()
                dest[idx + 1] = ((s ushr 8) and 0xFF).toByte()
            }
            return count shl 1
        }
    }
}
