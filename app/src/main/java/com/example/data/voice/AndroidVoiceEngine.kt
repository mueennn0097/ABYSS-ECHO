package com.example.data.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.data.audio.BluetoothAudioRouter
import com.example.data.local.SecureSettingsStore
import com.example.data.network.ConnectivityMonitor
import com.example.data.phone.NaturalLanguageCommandRouter
import com.example.data.phone.PhoneActionExecutor
import com.example.data.phone.PhoneCommand
import com.example.domain.model.SttEngineMode
import com.example.domain.model.VoiceSessionPhase
import com.example.ui.screens.voice.VoiceAssistantViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidVoiceEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bluetoothAudioRouter: BluetoothAudioRouter,
    private val settingsStore: SecureSettingsStore,
    private val connectivityMonitor: ConnectivityMonitor,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var isTtsInitialized = false

    private val speechSessionSeq = AtomicLong(0L)
    private val pipeAudioSupported = AtomicBoolean(true)
    private var activeAudioPipe: ParcelFileDescriptor? = null
    private var activePipeReleaseCallback: (() -> Unit)? = null
    private var earlyCommitRunnable: Runnable? = null
    private var failsafeCommitRunnable: Runnable? = null
    @Volatile
    private var activeUtteranceId: String? = null
    private var rangeBurstToggle = false

    private val _phase = MutableStateFlow(VoiceSessionPhase.IDLE)
    val phase: StateFlow<VoiceSessionPhase> = _phase.asStateFlow()

    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    private val _ttsSpeechLevel = MutableStateFlow(0f)
    val ttsSpeechLevel: StateFlow<Float> = _ttsSpeechLevel.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _voiceStatus = MutableStateFlow("Ready for speech input.")
    val voiceStatus: StateFlow<String> = _voiceStatus.asStateFlow()

    private val _sttMode = MutableStateFlow(detectSttMode())
    val sttMode: StateFlow<SttEngineMode> = _sttMode.asStateFlow()

    private val _isTtsReady = MutableStateFlow(false)
    val isTtsReady: StateFlow<Boolean> = _isTtsReady.asStateFlow()

    private var pendingSpeakComplete: (() -> Unit)? = null

    init {
        mainHandler.post {
            initTts()
        }
    }

    private fun initTts() {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = tts?.setLanguage(Locale.getDefault())
                val langOk = result != TextToSpeech.LANG_MISSING_DATA &&
                    result != TextToSpeech.LANG_NOT_SUPPORTED
                isTtsInitialized = langOk
                _isTtsReady.value = langOk
                if (langOk) {
                    tts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                } else {
                    _voiceStatus.value = "TTS voice data missing for ${Locale.getDefault().displayLanguage}."
                }
            } else {
                isTtsInitialized = false
                _isTtsReady.value = false
                _voiceStatus.value = "Text-to-speech engine failed to initialize."
            }
        }
    }

    fun detectSttMode(): SttEngineMode {
        val onDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            try {
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            } catch (_: Exception) {
                false
            }
        return when {
            onDevice -> SttEngineMode.ON_DEVICE_AVAILABLE
            SpeechRecognizer.isRecognitionAvailable(context) -> SttEngineMode.SYSTEM_FALLBACK
            else -> SttEngineMode.UNAVAILABLE
        }
    }

    fun isSpeechRecognitionAvailable(): Boolean {
        val mode = detectSttMode()
        _sttMode.value = mode
        return mode != SttEngineMode.UNAVAILABLE
    }

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post { block() }
        }
    }

    fun markWakeWordDetected(keyword: String) {
        runOnMain {
            // Interrupt any playing speech immediately without firing completion side-effects
            stopSpeakingInternal(invokeCallback = false, updatePhaseToIdle = false)
            speechSessionSeq.incrementAndGet()
            speechRecognizer?.cancel()
            _rmsLevel.value = 0f
            _ttsSpeechLevel.value = 0f
            _partialTranscript.value = ""
            _phase.value = VoiceSessionPhase.WAKE_WORD_DETECTED
            _voiceStatus.value = "\"$keyword\" detected — opening microphone..."
        }
    }

    fun canUseAudioSourcePipe(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && pipeAudioSupported.get()
    }

    private fun clearEarlyCommitCallbacks() {
        earlyCommitRunnable?.let { mainHandler.removeCallbacks(it) }
        earlyCommitRunnable = null
        failsafeCommitRunnable?.let { mainHandler.removeCallbacks(it) }
        failsafeCommitRunnable = null
    }

    private fun releaseActivePipe() {
        try {
            activeAudioPipe?.close()
        } catch (_: Exception) {
        }
        activeAudioPipe = null
        val releaseCb = activePipeReleaseCallback
        activePipeReleaseCallback = null
        releaseCb?.invoke()
    }

    fun startListening(
        onFinalResult: (String) -> Unit,
        onError: ((Int, String) -> Unit)? = null,
        fromWakeWord: Boolean = false,
        audioSourcePipe: ParcelFileDescriptor? = null,
        onAudioPipeReleased: (() -> Unit)? = null,
        onAudioPipeUnsupported: (() -> Unit)? = null,
    ) {
        runOnMain {
            val sessionId = speechSessionSeq.incrementAndGet()
            clearEarlyCommitCallbacks()
            releaseActivePipe()
            try {
                // Barge-in / interruption: stop any ongoing TTS immediately before opening mic
                stopSpeakingInternal(invokeCallback = false, updatePhaseToIdle = false)

                val mode = detectSttMode()
                _sttMode.value = mode
                if (mode == SttEngineMode.UNAVAILABLE) {
                    try {
                        audioSourcePipe?.close()
                    } catch (_: Exception) {
                    }
                    onAudioPipeReleased?.invoke()
                    val msg = "Speech recognition service unavailable on this device."
                    _phase.value = VoiceSessionPhase.UNAVAILABLE
                    _rmsLevel.value = 0f
                    _voiceStatus.value = msg
                    onError?.invoke(SpeechRecognizer.ERROR_CLIENT, msg)
                    return@runOnMain
                }

                val pipeForSession = if (audioSourcePipe != null && canUseAudioSourcePipe()) {
                    activeAudioPipe = audioSourcePipe
                    activePipeReleaseCallback = onAudioPipeReleased
                    audioSourcePipe
                } else {
                    try {
                        audioSourcePipe?.close()
                    } catch (_: Exception) {
                    }
                    onAudioPipeReleased?.invoke()
                    null
                }

                val preferBt = settingsStore.settings.value.preferBluetoothAudio
                val preferOffline = settingsStore.settings.value.preferOfflineStt
                val isOnline = connectivityMonitor.state.value.hasUsableInternet
                val btSnapshot = bluetoothAudioRouter.state.value
                val shouldUseBtMic = preferBt && btSnapshot.hasBluetoothMicrophone
                val wasBtCommActive = btSnapshot.isScoOrCommActive

                bluetoothAudioRouter.requestTransientVoiceFocus()
                val btScoNewlyActivated = if (shouldUseBtMic) {
                    val activated = bluetoothAudioRouter.activateBluetoothRoute(true)
                    activated && !wasBtCommActive
                } else {
                    false
                }

                // Only force Android's on-device recognizer when offline or explicitly requested;
                // when online with preferOfflineStt=false, system recognizer yields far higher accuracy.
                val useOfflineRecognizer = (preferOffline || !isOnline) && mode == SttEngineMode.ON_DEVICE_AVAILABLE

                startRecognizerSession(
                    sessionId = sessionId,
                    useOfflineRecognizer = useOfflineRecognizer,
                    isOnline = isOnline,
                    allowOnlineFallback = useOfflineRecognizer && isOnline,
                    fromWakeWord = fromWakeWord,
                    halRetryCount = 0,
                    allowTimeoutRetry = fromWakeWord,
                    startDelayMs = if (btScoNewlyActivated && pipeForSession == null) 240L else 0L,
                    audioSourcePipe = pipeForSession,
                    onAudioPipeUnsupported = onAudioPipeUnsupported,
                    onFinalResult = onFinalResult,
                    onError = onError,
                )
            } catch (ex: Exception) {
                if (speechSessionSeq.get() != sessionId) return@runOnMain
                releaseActivePipe()
                val msg = "Could not start listening: ${ex.message}"
                _rmsLevel.value = 0f
                _phase.value = VoiceSessionPhase.ERROR
                _voiceStatus.value = msg
                bluetoothAudioRouter.deactivateBluetoothRoute()
                bluetoothAudioRouter.abandonVoiceFocus()
                onError?.invoke(SpeechRecognizer.ERROR_CLIENT, msg)
            }
        }
    }

    private fun startRecognizerSession(
        sessionId: Long,
        useOfflineRecognizer: Boolean,
        isOnline: Boolean,
        allowOnlineFallback: Boolean,
        fromWakeWord: Boolean,
        halRetryCount: Int,
        allowTimeoutRetry: Boolean,
        startDelayMs: Long,
        audioSourcePipe: ParcelFileDescriptor? = null,
        onAudioPipeUnsupported: (() -> Unit)? = null,
        onFinalResult: (String) -> Unit,
        onError: ((Int, String) -> Unit)?,
    ) {
        clearEarlyCommitCallbacks()
        speechRecognizer?.destroy()
        val recognizer = if (useOfflineRecognizer && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } catch (ex: Exception) {
                Log.w(TAG, "On-device recognizer creation failed; using system recognizer", ex)
                SpeechRecognizer.createSpeechRecognizer(context)
            }
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
        speechRecognizer = recognizer

        val localeTag = Locale.getDefault().toLanguageTag()
        val minLengthMs = if (fromWakeWord) 950L else 800L
        val completeSilenceMs = if (fromWakeWord) 750L else 650L
        val possibleSilenceMs = if (fromWakeWord) 500L else 450L
        val usingAudioPipe = audioSourcePipe != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, completeSilenceMs)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, possibleSilenceMs)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, minLengthMs)
            if (useOfflineRecognizer || !isOnline) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            if (usingAudioPipe && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, audioSourcePipe)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            }
        }

        _partialTranscript.value = ""
        _phase.value = if (usingAudioPipe) {
            VoiceSessionPhase.LISTENING
        } else if (fromWakeWord) {
            VoiceSessionPhase.WAKE_WORD_DETECTED
        } else {
            VoiceSessionPhase.LISTENING
        }
        _voiceStatus.value = when {
            usingAudioPipe -> "Streaming continuously via ${bluetoothAudioRouter.state.value.activeInputLabel}..."
            fromWakeWord -> "Opening mic (${bluetoothAudioRouter.state.value.activeInputLabel})..."
            else -> "Listening via ${bluetoothAudioRouter.state.value.activeInputLabel}..."
        }

        var speechStarted = false

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (speechSessionSeq.get() != sessionId) return
                _phase.value = VoiceSessionPhase.LISTENING
                val inputSrc = bluetoothAudioRouter.state.value.activeInputLabel
                _voiceStatus.value = "Speak now via $inputSrc..."
            }

            override fun onBeginningOfSpeech() {
                if (speechSessionSeq.get() != sessionId) return
                speechStarted = true
                _voiceStatus.value = "Speech detected..."
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (speechSessionSeq.get() != sessionId) return
                _rmsLevel.value = rmsdB.coerceAtLeast(0f)
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                if (speechSessionSeq.get() != sessionId) return
                releaseActivePipe()
                _rmsLevel.value = 0f
                _phase.value = VoiceSessionPhase.PROCESSING
                _voiceStatus.value = "Processing speech..."
            }

            override fun onError(error: Int) {
                if (speechSessionSeq.get() != sessionId) return
                clearEarlyCommitCallbacks()

                // If Android OEM recognizer rejects EXTRA_AUDIO_SOURCE pipe, permanently switch
                // to mic-owned STT and retry immediately.
                if (usingAudioPipe && !speechStarted) {
                    Log.w(TAG, "Pipe-backed STT unsupported/failed (code $error); switching to direct mic STT")
                    pipeAudioSupported.set(false)
                    onAudioPipeUnsupported?.invoke()
                    releaseActivePipe()
                    startRecognizerSession(
                        sessionId = sessionId,
                        useOfflineRecognizer = useOfflineRecognizer,
                        isOnline = isOnline,
                        allowOnlineFallback = allowOnlineFallback,
                        fromWakeWord = fromWakeWord,
                        halRetryCount = halRetryCount,
                        allowTimeoutRetry = allowTimeoutRetry,
                        startDelayMs = 120L,
                        audioSourcePipe = null,
                        onAudioPipeUnsupported = onAudioPipeUnsupported,
                        onFinalResult = onFinalResult,
                        onError = onError,
                    )
                    return
                }

                releaseActivePipe()

                // Recover automatically when AudioFlinger/HAL is still releasing AudioRecord after wake word
                val isMicBusyOrHalContention =
                    error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                if (isMicBusyOrHalContention && halRetryCount < 2) {
                    Log.w(TAG, "STT hit code $error after mic handoff (attempt ${halRetryCount + 1}); retrying")
                    startRecognizerSession(
                        sessionId = sessionId,
                        useOfflineRecognizer = useOfflineRecognizer,
                        isOnline = isOnline,
                        allowOnlineFallback = allowOnlineFallback,
                        fromWakeWord = fromWakeWord,
                        halRetryCount = halRetryCount + 1,
                        allowTimeoutRetry = allowTimeoutRetry,
                        startDelayMs = 200L,
                        onFinalResult = onFinalResult,
                        onError = onError,
                    )
                    return
                }

                // If wake-word triggered and STT timed out or failed to match (e.g. pause after chime),
                // re-arm listening once automatically so user doesn't have to repeat "Hey Jarvis".
                val shouldRetryWakeTimeout = allowTimeoutRetry &&
                    (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH)
                if (shouldRetryWakeTimeout) {
                    Log.i(TAG, "Wake STT timeout/no-match (code $error); re-arming listening once")
                    startRecognizerSession(
                        sessionId = sessionId,
                        useOfflineRecognizer = useOfflineRecognizer,
                        isOnline = isOnline,
                        allowOnlineFallback = false,
                        fromWakeWord = false,
                        halRetryCount = halRetryCount,
                        allowTimeoutRetry = false,
                        startDelayMs = 80L,
                        onFinalResult = onFinalResult,
                        onError = onError,
                    )
                    return
                }

                val canFallbackToCloud = allowOnlineFallback &&
                    !speechStarted &&
                    (error == SpeechRecognizer.ERROR_CLIENT ||
                        error == SpeechRecognizer.ERROR_NETWORK ||
                        error == 12 /* ERROR_LANGUAGE_NOT_SUPPORTED */ ||
                        error == 13 /* ERROR_LANGUAGE_UNAVAILABLE */)
                if (canFallbackToCloud) {
                    Log.w(TAG, "On-device STT failed (code $error) before speech; falling back to system STT")
                    startRecognizerSession(
                        sessionId = sessionId,
                        useOfflineRecognizer = false,
                        isOnline = isOnline,
                        allowOnlineFallback = false,
                        fromWakeWord = fromWakeWord,
                        halRetryCount = halRetryCount,
                        allowTimeoutRetry = allowTimeoutRetry,
                        startDelayMs = 0L,
                        onFinalResult = onFinalResult,
                        onError = onError,
                    )
                    return
                }

                _rmsLevel.value = 0f
                speechRecognizer?.destroy()
                speechRecognizer = null
                val message = when (error) {
                    SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
                    SpeechRecognizer.ERROR_CLIENT -> "Speech recognition client error."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
                    SpeechRecognizer.ERROR_NETWORK -> "Speech recognition needs network (no offline speech pack available)."
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition network timeout."
                    SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized. Try speaking again."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognition engine busy."
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected (timeout)."
                    else -> "Recognition error code: $error"
                }
                _phase.value = if (error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                ) {
                    VoiceSessionPhase.IDLE
                } else {
                    VoiceSessionPhase.ERROR
                }
                _voiceStatus.value = message
                bluetoothAudioRouter.deactivateBluetoothRoute()
                bluetoothAudioRouter.abandonVoiceFocus()
                onError?.invoke(error, message)
            }

            override fun onResults(results: Bundle?) {
                if (speechSessionSeq.get() != sessionId) return
                clearEarlyCommitCallbacks()
                releaseActivePipe()
                _rmsLevel.value = 0f
                speechRecognizer?.destroy()
                speechRecognizer = null
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                val confidences = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                val wakeKeyword = settingsStore.settings.value.wakeWord
                val text = selectBestTranscript(matches, confidences, wakeKeyword)
                if (text.isNotEmpty()) {
                    _partialTranscript.value = text
                    _voiceStatus.value = "Heard: \"$text\""
                    _phase.value = VoiceSessionPhase.PROCESSING
                    onFinalResult(text)
                } else {
                    val msg = "No speech detected."
                    _phase.value = VoiceSessionPhase.IDLE
                    _voiceStatus.value = msg
                    bluetoothAudioRouter.deactivateBluetoothRoute()
                    bluetoothAudioRouter.abandonVoiceFocus()
                    onError?.invoke(SpeechRecognizer.ERROR_NO_MATCH, msg)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (speechSessionSeq.get() != sessionId) return
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val candidate = matches?.firstOrNull()?.trim().orEmpty()
                if (candidate.isEmpty()) return

                _partialTranscript.value = candidate
                clearEarlyCommitCallbacks()

                val wakeKeyword = settingsStore.settings.value.wakeWord
                if (isKnownInstantPartialCommand(candidate, wakeKeyword)) {
                    val commitAction = Runnable {
                        if (speechSessionSeq.get() != sessionId) return@Runnable
                        _voiceStatus.value = "Executing \"$candidate\"..."
                        releaseActivePipe()
                        try {
                            recognizer.stopListening()
                        } catch (_: Exception) {
                        }
                        val failsafe = Runnable {
                            if (speechSessionSeq.compareAndSet(sessionId, sessionId + 1)) {
                                clearEarlyCommitCallbacks()
                                _rmsLevel.value = 0f
                                speechRecognizer?.destroy()
                                speechRecognizer = null
                                _phase.value = VoiceSessionPhase.PROCESSING
                                _voiceStatus.value = "Heard: \"$candidate\""
                                onFinalResult(candidate)
                            }
                        }
                        failsafeCommitRunnable = failsafe
                        mainHandler.postDelayed(failsafe, 420L)
                    }
                    earlyCommitRunnable = commitAction
                    mainHandler.postDelayed(commitAction, 450L)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        if (startDelayMs > 0L) {
            mainHandler.postDelayed(
                {
                    if (speechSessionSeq.get() == sessionId && speechRecognizer === recognizer) {
                        try {
                            recognizer.startListening(intent)
                        } catch (ex: Exception) {
                            releaseActivePipe()
                            val msg = "Could not start listening: ${ex.message}"
                            _rmsLevel.value = 0f
                            _phase.value = VoiceSessionPhase.ERROR
                            _voiceStatus.value = msg
                            bluetoothAudioRouter.deactivateBluetoothRoute()
                            bluetoothAudioRouter.abandonVoiceFocus()
                            onError?.invoke(SpeechRecognizer.ERROR_CLIENT, msg)
                        }
                    }
                },
                startDelayMs,
            )
        } else {
            try {
                recognizer.startListening(intent)
            } catch (ex: Exception) {
                if (usingAudioPipe) {
                    pipeAudioSupported.set(false)
                    onAudioPipeUnsupported?.invoke()
                    releaseActivePipe()
                    startRecognizerSession(
                        sessionId = sessionId,
                        useOfflineRecognizer = useOfflineRecognizer,
                        isOnline = isOnline,
                        allowOnlineFallback = allowOnlineFallback,
                        fromWakeWord = fromWakeWord,
                        halRetryCount = halRetryCount,
                        allowTimeoutRetry = allowTimeoutRetry,
                        startDelayMs = 120L,
                        audioSourcePipe = null,
                        onAudioPipeUnsupported = onAudioPipeUnsupported,
                        onFinalResult = onFinalResult,
                        onError = onError,
                    )
                } else {
                    releaseActivePipe()
                    throw ex
                }
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            _rmsLevel.value = 0f
            releaseActivePipe()
            speechRecognizer?.stopListening()
        }
    }

    fun cancelListening() {
        mainHandler.post {
            speechSessionSeq.incrementAndGet()
            clearEarlyCommitCallbacks()
            releaseActivePipe()
            _rmsLevel.value = 0f
            speechRecognizer?.cancel()
            _phase.value = VoiceSessionPhase.IDLE
            _voiceStatus.value = "Listening cancelled."
            bluetoothAudioRouter.deactivateBluetoothRoute()
            bluetoothAudioRouter.abandonVoiceFocus()
        }
    }

    fun cancelAllActive(statusMessage: String = "Voice session cancelled.") {
        mainHandler.post {
            speechSessionSeq.incrementAndGet()
            clearEarlyCommitCallbacks()
            releaseActivePipe()
            _rmsLevel.value = 0f
            speechRecognizer?.cancel()
            stopSpeakingInternal(invokeCallback = false, updatePhaseToIdle = true, idleMessage = statusMessage)
        }
    }

    fun setProcessingStatus(message: String) {
        _rmsLevel.value = 0f
        _ttsSpeechLevel.value = 0f
        _phase.value = VoiceSessionPhase.PROCESSING
        _voiceStatus.value = message
    }

    fun setErrorStatus(message: String) {
        _rmsLevel.value = 0f
        _ttsSpeechLevel.value = 0f
        _phase.value = VoiceSessionPhase.ERROR
        _voiceStatus.value = message
    }

    fun setIdleStatus(message: String) {
        _rmsLevel.value = 0f
        _ttsSpeechLevel.value = 0f
        _phase.value = VoiceSessionPhase.IDLE
        _voiceStatus.value = message
    }

    fun speak(text: String, onComplete: () -> Unit = {}) {
        mainHandler.post {
            stopSpeakingInternal(invokeCallback = true, updatePhaseToIdle = false)

            if (tts == null || !isTtsInitialized) {
                _phase.value = VoiceSessionPhase.IDLE
                _ttsSpeechLevel.value = 0f
                _voiceStatus.value = "TTS engine not ready yet."
                bluetoothAudioRouter.deactivateBluetoothRoute()
                bluetoothAudioRouter.abandonVoiceFocus()
                onComplete()
                return@post
            }

            val preferBt = settingsStore.settings.value.preferBluetoothAudio
            bluetoothAudioRouter.requestTransientVoiceFocus()
            if (preferBt) {
                bluetoothAudioRouter.activateBluetoothRoute(true)
            }

            val usage = if (bluetoothAudioRouter.state.value.isScoOrCommActive) {
                AudioAttributes.USAGE_VOICE_COMMUNICATION
            } else {
                AudioAttributes.USAGE_ASSISTANT
            }
            tts?.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )

            val utteranceId = UUID.randomUUID().toString()
            activeUtteranceId = utteranceId
            pendingSpeakComplete = onComplete
            _phase.value = VoiceSessionPhase.SPEAKING
            _ttsSpeechLevel.value = 0.5f
            _voiceStatus.value = "Speaking via ${bluetoothAudioRouter.state.value.activeOutputLabel}..."

            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {
                    if (id != activeUtteranceId) return
                    _phase.value = VoiceSessionPhase.SPEAKING
                    _ttsSpeechLevel.value = 0.72f
                }

                override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) {
                    if (id != activeUtteranceId) return
                    rangeBurstToggle = !rangeBurstToggle
                    val spanFactor = ((end - start).coerceIn(1, 16) / 16f) * 0.28f
                    _ttsSpeechLevel.value = if (rangeBurstToggle) {
                        (0.68f + spanFactor).coerceIn(0.45f, 1.0f)
                    } else {
                        (0.48f + spanFactor * 0.7f).coerceIn(0.35f, 0.90f)
                    }
                }

                override fun onDone(id: String?) {
                    if (id != activeUtteranceId) return
                    activeUtteranceId = null
                    _ttsSpeechLevel.value = 0f
                    _phase.value = VoiceSessionPhase.IDLE
                    _voiceStatus.value = "Response spoken."
                    bluetoothAudioRouter.deactivateBluetoothRoute()
                    bluetoothAudioRouter.abandonVoiceFocus()
                    invokePendingSpeakComplete()
                }

                override fun onStop(id: String?, interrupted: Boolean) {
                    if (id != activeUtteranceId) return
                    activeUtteranceId = null
                    _ttsSpeechLevel.value = 0f
                    _phase.value = VoiceSessionPhase.IDLE
                    _voiceStatus.value = "Speech output stopped."
                    bluetoothAudioRouter.deactivateBluetoothRoute()
                    bluetoothAudioRouter.abandonVoiceFocus()
                    invokePendingSpeakComplete()
                }

                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) {
                    if (id != activeUtteranceId) return
                    activeUtteranceId = null
                    _ttsSpeechLevel.value = 0f
                    _phase.value = VoiceSessionPhase.ERROR
                    _voiceStatus.value = "Speech synthesis error."
                    bluetoothAudioRouter.deactivateBluetoothRoute()
                    bluetoothAudioRouter.abandonVoiceFocus()
                    invokePendingSpeakComplete()
                }

                override fun onError(id: String?, errorCode: Int) {
                    if (id != activeUtteranceId) return
                    activeUtteranceId = null
                    _ttsSpeechLevel.value = 0f
                    _phase.value = VoiceSessionPhase.ERROR
                    _voiceStatus.value = "Speech synthesis error (code $errorCode)."
                    bluetoothAudioRouter.deactivateBluetoothRoute()
                    bluetoothAudioRouter.abandonVoiceFocus()
                    invokePendingSpeakComplete()
                }
            })

            val status = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            if (status != TextToSpeech.SUCCESS) {
                activeUtteranceId = null
                _ttsSpeechLevel.value = 0f
                _phase.value = VoiceSessionPhase.ERROR
                _voiceStatus.value = "TTS queue rejected utterance."
                bluetoothAudioRouter.deactivateBluetoothRoute()
                bluetoothAudioRouter.abandonVoiceFocus()
                invokePendingSpeakComplete()
            }
        }
    }

    fun stopSpeaking() {
        mainHandler.post {
            stopSpeakingInternal(invokeCallback = true, updatePhaseToIdle = true)
        }
    }

    private fun stopSpeakingInternal(
        invokeCallback: Boolean,
        updatePhaseToIdle: Boolean,
        idleMessage: String = "Speech output stopped.",
    ) {
        activeUtteranceId = null
        _ttsSpeechLevel.value = 0f
        tts?.stop()
        if (updatePhaseToIdle) {
            _phase.value = VoiceSessionPhase.IDLE
            _voiceStatus.value = idleMessage
        }
        bluetoothAudioRouter.deactivateBluetoothRoute()
        bluetoothAudioRouter.abandonVoiceFocus()
        if (invokeCallback) {
            invokePendingSpeakComplete()
        } else {
            pendingSpeakComplete = null
        }
    }

    private fun invokePendingSpeakComplete() {
        val cb = pendingSpeakComplete
        pendingSpeakComplete = null
        cb?.invoke()
    }

    fun release() {
        mainHandler.post {
            speechSessionSeq.incrementAndGet()
            clearEarlyCommitCallbacks()
            releaseActivePipe()
            activeUtteranceId = null
            _rmsLevel.value = 0f
            _ttsSpeechLevel.value = 0f
            speechRecognizer?.destroy()
            speechRecognizer = null
            tts?.stop()
            tts?.shutdown()
            tts = null
            isTtsInitialized = false
            _isTtsReady.value = false
            bluetoothAudioRouter.deactivateBluetoothRoute()
            bluetoothAudioRouter.abandonVoiceFocus()
            invokePendingSpeakComplete()
        }
    }

    companion object {
        private const val TAG = "AndroidVoiceEngine"

        fun isKnownInstantPartialCommand(
            partialText: String,
            configuredWakeWord: String = "Hey Jarvis",
        ): Boolean {
            val stripped = VoiceAssistantViewModel.stripWakeWordPrefix(partialText, configuredWakeWord)
            if (stripped.isBlank()) return false
            return when (val cmd = NaturalLanguageCommandRouter.parse(stripped)) {
                is PhoneCommand.OpenApp -> PhoneActionExecutor.isKnownAppOrSystemTarget(cmd.appQuery)
                PhoneCommand.Battery,
                PhoneCommand.DateTime,
                is PhoneCommand.Flashlight,
                is PhoneCommand.Volume,
                is PhoneCommand.Media,
                -> true
                else -> false
            }
        }

        /**
         * Selects the clearest command-ready transcript from Android's N-best recognition alternatives.
         * Keeps the top hypothesis when it already matches an actionable command or no close
         * alternative yields a valid command.
         */
        fun selectBestTranscript(
            matches: List<String>,
            confidences: FloatArray? = null,
            configuredWakeWord: String = "Hey Jarvis",
        ): String {
            val cleaned = matches.map { it.trim() }.filter { it.isNotEmpty() }
            if (cleaned.isEmpty()) return ""
            val topText = cleaned.first()
            val topScore = commandSpecificity(topText, configuredWakeWord)
            if (topScore >= 2) {
                return topText
            }

            val topConf = confidences?.getOrNull(0)?.takeIf { it in 0f..1f }
            var bestCandidate = topText
            var bestScore = topScore

            for (index in 1 until cleaned.size) {
                val candidate = cleaned[index]
                val candidateConf = confidences?.getOrNull(index)?.takeIf { it in 0f..1f }
                val acceptableConfidence = when {
                    candidateConf == null -> index <= 2
                    topConf != null -> candidateConf >= 0.42f || (topConf - candidateConf) <= 0.25f
                    else -> candidateConf >= 0.42f
                }
                if (!acceptableConfidence) continue

                val score = commandSpecificity(candidate, configuredWakeWord)
                if (score > bestScore) {
                    bestScore = score
                    bestCandidate = candidate
                    if (bestScore >= 2) break
                }
            }
            return bestCandidate
        }

        private fun commandSpecificity(text: String, configuredWakeWord: String): Int {
            val stripped = VoiceAssistantViewModel.stripWakeWordPrefix(text, configuredWakeWord)
            if (stripped.isBlank()) return 0
            return when (val cmd = NaturalLanguageCommandRouter.parse(stripped)) {
                PhoneCommand.None -> 0
                is PhoneCommand.OpenApp -> if (PhoneActionExecutor.isKnownAppOrSystemTarget(cmd.appQuery)) 2 else 1
                else -> 2
            }
        }
    }
}
