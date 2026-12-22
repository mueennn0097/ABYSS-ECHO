package com.example.ui.screens.voice

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.assistant.AssistantRoleHelper
import com.example.data.network.ConnectivitySnapshot
import com.example.data.phone.AppPermissionsSummary
import com.example.data.repository.CompanionRepository
import com.example.data.service.CompanionForegroundService
import com.example.data.voice.AndroidVoiceEngine
import com.example.data.wakeword.WakeWordEngine
import com.example.data.wakeword.WakeWordModelState
import com.example.domain.model.AssistantRoleStatus
import com.example.domain.model.BluetoothAudioSnapshot
import com.example.domain.model.CommsChannel
import com.example.domain.model.ContactOption
import com.example.domain.model.OperationalState
import com.example.domain.model.PendingCommsRequest
import com.example.domain.model.SttEngineMode
import com.example.domain.model.VoiceSessionPhase
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class VoiceUiState(
    val phase: VoiceSessionPhase,
    val aiServiceState: OperationalState,
    val connectivity: ConnectivitySnapshot,
    val bluetoothAudio: BluetoothAudioSnapshot,
    val sttMode: SttEngineMode,
    val isTtsReady: Boolean,
    val assistantRole: AssistantRoleStatus,
    val isBatteryOptimizationIgnored: Boolean,
    val hasMicPermission: Boolean,
    val transcriptDraft: String,
    val partialTranscript: String,
    val rmsLevel: Float,
    val speechEnergy: Float,
    val lastReply: String,
    val lastReplyState: OperationalState,
    val statusNote: String,
    val bluetoothRouteNotice: String?,
    val handsFreeEnabled: Boolean,
    val wakeWordEnabled: Boolean,
    val wakeWord: String,
    val isWakeWordListening: Boolean,
    val wakeWordDetections: Int,
    val wakeWordConfidence: Float,
    val wakeWordEnergy: Float,
    val wakeWordModelState: WakeWordModelState,
    val pendingCallRequest: PendingCommsRequest?,
    val contactChoices: List<ContactOption>,
    val contactChoiceChannel: CommsChannel?,
    val contactChoiceMessage: String,
    val lastBootNotice: String?,
    val permissionsSummary: AppPermissionsSummary,
    val lastCommandForContactsRetry: String?,
)

@HiltViewModel
class VoiceAssistantViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: CompanionRepository,
    private val voiceEngine: AndroidVoiceEngine,
    private val wakeWordEngine: WakeWordEngine,
) : ViewModel() {

    private val hasMicPermission = MutableStateFlow(wakeWordEngine.hasRecordPermission())
    private val transcriptDraft = MutableStateFlow("")
    private val lastReply = MutableStateFlow(
        "Say \"${repository.settings.value.wakeWord}\" or tap the orb. Calls, messages, alarms, timers, volume, media, and flashlight work offline; AI reasoning uses Abyss over internet.",
    )
    private val lastReplyState = MutableStateFlow(OperationalState.CONNECTED)
    private val bluetoothRouteNotice = MutableStateFlow<String?>(null)
    private val pendingCallRequest = MutableStateFlow<PendingCommsRequest?>(null)
    private val contactChoices = MutableStateFlow<List<ContactOption>>(emptyList())
    private val contactChoiceChannel = MutableStateFlow<CommsChannel?>(null)
    private val contactChoiceMessage = MutableStateFlow("")
    private val assistantRole = MutableStateFlow(AssistantRoleHelper.getStatus(context))
    private val batteryOptIgnored = MutableStateFlow(AssistantRoleHelper.isBatteryOptimizationIgnored(context))
    private val permissionsSummary = MutableStateFlow(repository.getPermissionsSummary())
    private val lastCommandForContactsRetry = MutableStateFlow<String?>(null)

    private var activeCommandJob: Job? = null
    private var wakeTransitionJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            wakeWordEngine.ensureModelReady(repository.settings.value.wakeWord)
            repository.refreshSystemStatus()
        }
        viewModelScope.launch {
            wakeWordEngine.wakeEvents.collect { word ->
                if (CompanionForegroundService.isVoiceUiVisible.get()) {
                    wakeWordEngine.consumePendingWakeWord()
                    onWakeWordTriggered(word)
                }
            }
        }
        viewModelScope.launch {
            repository.bluetoothDisconnectionEvents.collect { notice ->
                bluetoothRouteNotice.value = notice
                val phase = voiceEngine.phase.value
                if (phase == VoiceSessionPhase.WAKE_WORD_DETECTED ||
                    phase == VoiceSessionPhase.LISTENING ||
                    phase == VoiceSessionPhase.SPEAKING
                ) {
                    wakeTransitionJob?.cancel()
                    voiceEngine.cancelAllActive(notice)
                    wakeWordEngine.resumeAfterCommand()
                }
            }
        }
    }

    val uiState: StateFlow<VoiceUiState> = combine(
        combine(
            combine(
                voiceEngine.phase,
                hasMicPermission,
                transcriptDraft,
                voiceEngine.partialTranscript,
                voiceEngine.rmsLevel,
            ) { phase, micOk, draft, partial, rms ->
                VoiceCore(
                    phase = phase,
                    micOk = micOk,
                    draft = draft,
                    partial = partial,
                    rms = rms,
                    speechEnergy = 0f,
                )
            },
            voiceEngine.ttsSpeechLevel,
        ) { core, speechEnergy ->
            core.copy(speechEnergy = speechEnergy)
        },
        combine(
            combine(
                lastReply,
                lastReplyState,
                voiceEngine.voiceStatus,
                voiceEngine.sttMode,
                voiceEngine.isTtsReady,
            ) { reply, replyState, note, stt, ttsOk ->
                VoiceFeedback(
                    reply = reply,
                    replyState = replyState,
                    note = note,
                    stt = stt,
                    ttsOk = ttsOk,
                    btNotice = null,
                )
            },
            bluetoothRouteNotice,
        ) { feedback, btNotice ->
            feedback.copy(btNotice = btNotice)
        },
        combine(
            combine(
                wakeWordEngine.isListening,
                wakeWordEngine.detectionCount,
                wakeWordEngine.lastError,
                wakeWordEngine.modelState,
                wakeWordEngine.lastConfidence,
            ) { listening, detCount, err, modelState, conf ->
                WakeSnapshot(listening, detCount, err, modelState, conf, 0f)
            },
            wakeWordEngine.vadEnergy,
        ) { snap, energy ->
            snap.copy(energy = energy)
        },
        combine(
            pendingCallRequest,
            contactChoices,
            contactChoiceChannel,
            contactChoiceMessage,
            lastCommandForContactsRetry,
        ) { pending, choices, ch, msg, retryCmd ->
            ChoiceSnapshot(pending, choices, ch, msg, retryCmd)
        },
        combine(
            repository.connectivityState,
            repository.bluetoothAudioState,
            repository.settings,
            combine(assistantRole, batteryOptIgnored, permissionsSummary) { role, battOk, perms ->
                Triple(role, battOk, perms)
            },
        ) { conn, bt, settings, roleAndPerms ->
            EnvSnapshot(
                conn = conn,
                bt = bt,
                settings = settings,
                role = roleAndPerms.first,
                batteryOptIgnored = roleAndPerms.second,
                permissions = roleAndPerms.third,
            )
        },
    ) { core, feedback, wake, choices, env ->
        val effectiveStatus = when {
            !wake.error.isNullOrBlank() -> wake.error
            core.phase != VoiceSessionPhase.IDLE -> feedback.note
            wake.isListening && (feedback.note.isBlank() || feedback.note == "Ready for speech input.") ->
                "${env.settings.wakeWord} active · ${env.bt.activeInputLabel}"
            else -> feedback.note
        }
        VoiceUiState(
            phase = core.phase,
            aiServiceState = if (env.conn.hasUsableInternet) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
            connectivity = env.conn,
            bluetoothAudio = env.bt,
            sttMode = feedback.stt,
            isTtsReady = feedback.ttsOk,
            assistantRole = env.role,
            isBatteryOptimizationIgnored = env.batteryOptIgnored,
            hasMicPermission = core.micOk,
            transcriptDraft = core.draft,
            partialTranscript = core.partial,
            rmsLevel = core.rms,
            speechEnergy = core.speechEnergy,
            lastReply = feedback.reply,
            lastReplyState = feedback.replyState,
            statusNote = effectiveStatus,
            bluetoothRouteNotice = if (env.bt.isBluetoothHeadsetConnected) null else (feedback.btNotice ?: env.bt.lastRouteNotice),
            handsFreeEnabled = env.settings.voiceHandsFreeEnabled,
            wakeWordEnabled = env.settings.wakeWordEnabled,
            wakeWord = env.settings.wakeWord,
            isWakeWordListening = wake.isListening,
            wakeWordDetections = wake.detCount,
            wakeWordConfidence = wake.confidence,
            wakeWordEnergy = wake.energy,
            wakeWordModelState = wake.modelState,
            pendingCallRequest = choices.pending,
            contactChoices = choices.choices,
            contactChoiceChannel = choices.channel,
            contactChoiceMessage = choices.message,
            lastBootNotice = env.settings.lastBootNotice,
            permissionsSummary = env.permissions,
            lastCommandForContactsRetry = choices.lastCommandForContactsRetry,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = VoiceUiState(
            phase = VoiceSessionPhase.IDLE,
            aiServiceState = repository.aiServiceStatus.value.state,
            connectivity = repository.connectivityState.value,
            bluetoothAudio = repository.bluetoothAudioState.value,
            sttMode = voiceEngine.sttMode.value,
            isTtsReady = voiceEngine.isTtsReady.value,
            assistantRole = assistantRole.value,
            isBatteryOptimizationIgnored = batteryOptIgnored.value,
            hasMicPermission = wakeWordEngine.hasRecordPermission(),
            transcriptDraft = "",
            partialTranscript = "",
            rmsLevel = 0f,
            speechEnergy = 0f,
            lastReply = lastReply.value,
            lastReplyState = OperationalState.CONNECTED,
            statusNote = "Ready for speech input.",
            bluetoothRouteNotice = null,
            handsFreeEnabled = repository.settings.value.voiceHandsFreeEnabled,
            wakeWordEnabled = repository.settings.value.wakeWordEnabled,
            wakeWord = repository.settings.value.wakeWord,
            isWakeWordListening = wakeWordEngine.isListening.value,
            wakeWordDetections = wakeWordEngine.detectionCount.value,
            wakeWordConfidence = wakeWordEngine.lastConfidence.value,
            wakeWordEnergy = wakeWordEngine.vadEnergy.value,
            wakeWordModelState = wakeWordEngine.modelState.value,
            pendingCallRequest = null,
            contactChoices = emptyList(),
            contactChoiceChannel = null,
            contactChoiceMessage = "",
            lastBootNotice = repository.settings.value.lastBootNotice,
            permissionsSummary = permissionsSummary.value,
            lastCommandForContactsRetry = null,
        ),
    )

    fun setScreenVisible(visible: Boolean) {
        CompanionForegroundService.isVoiceUiVisible.set(visible)
        if (visible) {
            refreshEnvironmentStatus()
            wakeWordEngine.consumePendingWakeWord()?.let { word ->
                onWakeWordTriggered(word)
            }
        }
    }

    fun refreshEnvironmentStatus() {
        hasMicPermission.value = wakeWordEngine.hasRecordPermission()
        assistantRole.value = AssistantRoleHelper.getStatus(context)
        batteryOptIgnored.value = AssistantRoleHelper.isBatteryOptimizationIgnored(context)
        permissionsSummary.value = repository.getPermissionsSummary()
        repository.refreshBluetoothDevices()
        voiceEngine.isSpeechRecognitionAvailable()
    }

    fun dismissBluetoothNotice() {
        bluetoothRouteNotice.value = null
    }

    fun openAssistantSettings() = AssistantRoleHelper.openAssistantSettings(context)
    fun openBatteryOptimizationSettings() = AssistantRoleHelper.openBatteryOptimizationSettings(context)
    fun dismissBootNotice() = repository.dismissBootNotice()

    fun onMicPermissionResult(granted: Boolean) {
        hasMicPermission.value = granted
        if (granted && repository.settings.value.wakeWordEnabled) {
            toggleWakeWordMonitoring(true)
        }
    }

    fun importKeywordModel(uri: Uri) {
        val keyword = repository.settings.value.wakeWord
        viewModelScope.launch {
            lastReply.value = "Validating and importing \"$keyword\" .tflite model..."
            val (_, message) = withContext(Dispatchers.IO) {
                wakeWordEngine.importKeywordModel(uri, keyword)
            }
            lastReply.value = message
        }
    }

    fun toggleWakeWordMonitoring(enabled: Boolean) {
        if (!enabled) {
            repository.setWakeWordEnabled(false)
            wakeWordEngine.stopDetection()
            CompanionForegroundService.stop(context)
            return
        }
        if (!wakeWordEngine.hasRecordPermission()) {
            lastReply.value = "Microphone permission is required before enabling ${repository.settings.value.wakeWord}."
            lastReplyState.value = OperationalState.UNAVAILABLE
            return
        }
        viewModelScope.launch {
            val state = withContext(Dispatchers.IO) {
                wakeWordEngine.ensureModelReady(repository.settings.value.wakeWord)
            }
            if (state !is WakeWordModelState.BackboneAndKeywordReady) {
                repository.setWakeWordEnabled(false)
                lastReplyState.value = OperationalState.UNAVAILABLE
                lastReply.value = when (state) {
                    is WakeWordModelState.ImportedNotValidated -> "${state.fileName} is imported but not validated: ${state.reason}"
                    is WakeWordModelState.KeywordModelMissing -> state.detail
                    is WakeWordModelState.BackboneUnavailable -> state.reason
                    is WakeWordModelState.RuntimeError -> state.reason
                    else -> "${repository.settings.value.wakeWord} wake-word model is not available."
                }
                return@launch
            }
            repository.setWakeWordEnabled(true)
            repository.dismissBootNotice()
            val started = CompanionForegroundService.start(context)
            if (!started) {
                repository.setWakeWordEnabled(false)
                lastReplyState.value = OperationalState.UNAVAILABLE
                lastReply.value = "Android blocked starting the background microphone service from the current state."
            } else {
                lastReplyState.value = OperationalState.CONNECTED
                lastReply.value = "${repository.settings.value.wakeWord} background monitoring started (supports Bluetooth headphones)."
            }
        }
    }

    fun onWakeWordTriggered(keyword: String) {
        // Cancel any in-flight prior command or wake transition so barge-in stays clean.
        activeCommandJob?.cancel()
        wakeTransitionJob?.cancel()
        voiceEngine.markWakeWordDetected(keyword)
        lastReply.value = "\"$keyword\" detected — listening..."
        startListening(fromWakeWord = true, force = true)
    }

    fun startListening(fromWakeWord: Boolean = false, force: Boolean = false) {
        if (!force &&
            (voiceEngine.phase.value == VoiceSessionPhase.LISTENING ||
                voiceEngine.phase.value == VoiceSessionPhase.PROCESSING)
        ) {
            return
        }
        bluetoothRouteNotice.value = null
        val audioPipe = if (fromWakeWord && voiceEngine.canUseAudioSourcePipe()) {
            wakeWordEngine.consumeAudioHandoffPipe()
        } else {
            null
        }
        if (audioPipe == null) {
            wakeWordEngine.pauseForCommand()
        }
        voiceEngine.startListening(
            onFinalResult = { rawTranscript ->
                transcriptDraft.value = rawTranscript
                processVoiceCommand(rawTranscript)
            },
            onError = { _, _ ->
                wakeWordEngine.pauseForCommand()
                wakeWordEngine.resumeAfterCommand()
            },
            fromWakeWord = fromWakeWord,
            audioSourcePipe = audioPipe,
            onAudioPipeReleased = {
                wakeWordEngine.pauseForCommand()
            },
            onAudioPipeUnsupported = {
                wakeWordEngine.disableAudioPipeHandoff()
            },
        )
    }

    fun stopListening() {
        voiceEngine.stopListening()
    }

    fun cancelListening() {
        wakeTransitionJob?.cancel()
        activeCommandJob?.cancel()
        voiceEngine.cancelAllActive("Listening cancelled.")
        wakeWordEngine.pauseForCommand()
        wakeWordEngine.resumeAfterCommand()
    }

    fun cancelActiveSession() {
        wakeTransitionJob?.cancel()
        wakeTransitionJob = null
        activeCommandJob?.cancel()
        activeCommandJob = null
        voiceEngine.cancelAllActive("Voice session stopped.")
        wakeWordEngine.pauseForCommand()
        wakeWordEngine.resumeAfterCommand()
    }

    fun speakLastReply() {
        val text = lastReply.value
        if (text.isNotBlank() && voiceEngine.phase.value != VoiceSessionPhase.PROCESSING) {
            speakWithWakeWordGuard(text)
        }
    }

    fun stopSpeaking() {
        voiceEngine.stopSpeaking()
        wakeWordEngine.resumeAfterCommand()
    }

    fun onTranscriptChanged(text: String) {
        transcriptDraft.value = text
    }

    fun submitTranscript(overrideText: String? = null) {
        val text = (overrideText ?: transcriptDraft.value).trim()
        if (text.isEmpty()) return
        if (activeCommandJob?.isActive == true) {
            // Prevent duplicate concurrent Gemini requests
            return
        }
        processVoiceCommand(text)
    }

    private fun speakWithWakeWordGuard(text: String) {
        wakeWordEngine.pauseForCommand()
        voiceEngine.speak(text) {
            wakeWordEngine.resumeAfterCommand()
        }
    }

    private fun processVoiceCommand(rawText: String) {
        val currentKeyword = repository.settings.value.wakeWord
        val clean = stripWakeWordPrefix(rawText, currentKeyword)

        if (clean.isBlank()) {
            val prompt = "Yes? Listening for your command."
            lastReply.value = prompt
            wakeWordEngine.pauseForCommand()
            voiceEngine.speak("Yes?") {
                startListening(fromWakeWord = true, force = true)
            }
            return
        }

        transcriptDraft.value = clean
        val parsedLocal = com.example.data.phone.NaturalLanguageCommandRouter.parse(clean)
        voiceEngine.setProcessingStatus(
            when (parsedLocal) {
                is com.example.data.phone.PhoneCommand.OpenApp -> "Opening ${parsedLocal.appQuery}..."
                is com.example.data.phone.PhoneCommand.Search -> "Searching ${parsedLocal.platform.displayName} for \"${parsedLocal.query}\"..."
                is com.example.data.phone.PhoneCommand.Flashlight -> if (parsedLocal.enabled) "Turning on flashlight..." else "Turning off flashlight..."
                is com.example.data.phone.PhoneCommand.Volume -> "Adjusting volume..."
                is com.example.data.phone.PhoneCommand.Media -> "Controlling media..."
                is com.example.data.phone.PhoneCommand.SetAlarm -> "Setting alarm..."
                is com.example.data.phone.PhoneCommand.SetTimer -> "Setting timer..."
                else -> "Thinking with Abyss..."
            },
        )

        activeCommandJob?.cancel()
        activeCommandJob = viewModelScope.launch {
            var wakeResumeHandled = false
            try {
                val resp = repository.sendAssistantPrompt(
                    prompt = clean,
                    sourceLabel = "Voice Assistant",
                    onStreamingText = { partial ->
                        lastReply.value = partial
                    },
                )
                lastReplyState.value = resp.state
                lastReply.value = resp.replyText
                lastCommandForContactsRetry.value = if (resp.requiresContactsPermission) clean else null
                contactChoices.value = resp.contactChoices
                contactChoiceChannel.value = resp.contactChoiceChannel
                contactChoiceMessage.value = resp.contactChoiceMessage

                val pending = resp.pendingCommsRequest
                if (pending != null) {
                    if (repository.settings.value.requireConfirmationForComms) {
                        pendingCallRequest.value = pending
                        wakeResumeHandled = true
                        speakWithWakeWordGuard(resp.replyText)
                    } else {
                        val record = repository.dispatchConfirmedComms(pending)
                        refreshEnvironmentStatus()
                        lastReplyState.value = record.outcomeState
                        lastReply.value = record.statusNote
                        wakeResumeHandled = true
                        speakWithWakeWordGuard(record.statusNote)
                    }
                } else if (com.example.data.ai.CompanionOrchestrator.shouldSkipTtsForAction(parsedLocal, resp.reasoningTier) &&
                    resp.state == OperationalState.CONNECTED
                ) {
                    // Do not grab transient audio focus / BT SCO with TTS while launching apps or adjusting media/volume/flashlight
                    voiceEngine.setIdleStatus(resp.replyText)
                    wakeResumeHandled = true
                    wakeWordEngine.pauseForCommand()
                    wakeWordEngine.resumeAfterCommand()
                } else {
                    wakeResumeHandled = true
                    speakWithWakeWordGuard(resp.replyText)
                }
            } catch (_: CancellationException) {
                voiceEngine.setIdleStatus("AI request interrupted.")
                wakeResumeHandled = true
                wakeWordEngine.resumeAfterCommand()
            } catch (t: Throwable) {
                val err = "Could not complete request: ${t.message ?: "unexpected error"}"
                lastReplyState.value = OperationalState.UNAVAILABLE
                lastReply.value = err
                voiceEngine.setErrorStatus(err)
            } finally {
                if (!wakeResumeHandled) {
                    wakeWordEngine.resumeAfterCommand()
                }
                activeCommandJob = null
            }
        }
    }

    fun selectContactChoice(option: ContactOption) {
        val channel = contactChoiceChannel.value ?: return
        val body = contactChoiceMessage.value
        contactChoices.value = emptyList()
        contactChoiceChannel.value = null
        contactChoiceMessage.value = ""
        val req = PendingCommsRequest(
            channel = channel,
            recipientName = option.name,
            destination = option.phoneNumber,
            messageBody = body,
        )
        if (repository.settings.value.requireConfirmationForComms) {
            pendingCallRequest.value = req
            lastReply.value = "Selected ${option.name} (${option.phoneNumber}). Confirm to proceed."
        } else {
            viewModelScope.launch {
                val record = repository.dispatchConfirmedComms(req)
                lastReplyState.value = record.outcomeState
                lastReply.value = record.statusNote
                speakWithWakeWordGuard(record.statusNote)
            }
        }
    }

    fun dismissContactChoices() {
        contactChoices.value = emptyList()
        contactChoiceChannel.value = null
        contactChoiceMessage.value = ""
    }

    fun retryLastCommandWithContacts() {
        refreshEnvironmentStatus()
        val retry = lastCommandForContactsRetry.value ?: return
        lastCommandForContactsRetry.value = null
        processVoiceCommand(retry)
    }

    fun dismissContactsPrompt() {
        lastCommandForContactsRetry.value = null
    }

    fun confirmPendingCall() {
        val req = pendingCallRequest.value ?: return
        pendingCallRequest.value = null
        viewModelScope.launch {
            val record = repository.dispatchConfirmedComms(req)
            refreshEnvironmentStatus()
            lastReplyState.value = record.outcomeState
            lastReply.value = record.statusNote
            speakWithWakeWordGuard(record.statusNote)
        }
    }

    fun dismissPendingCall() {
        if (pendingCallRequest.value == null) return
        pendingCallRequest.value = null
        val reply = "Action cancelled."
        lastReply.value = reply
        speakWithWakeWordGuard(reply)
    }

    override fun onCleared() {
        CompanionForegroundService.isVoiceUiVisible.set(false)
        wakeTransitionJob?.cancel()
        activeCommandJob?.cancel()
        val p = voiceEngine.phase.value
        if (p == VoiceSessionPhase.LISTENING ||
            p == VoiceSessionPhase.WAKE_WORD_DETECTED ||
            p == VoiceSessionPhase.PROCESSING
        ) {
            voiceEngine.cancelAllActive()
            wakeWordEngine.resumeAfterCommand()
        }
        super.onCleared()
    }

    private data class VoiceCore(
        val phase: VoiceSessionPhase,
        val micOk: Boolean,
        val draft: String,
        val partial: String,
        val rms: Float,
        val speechEnergy: Float,
    )

    private data class VoiceFeedback(
        val reply: String,
        val replyState: OperationalState,
        val note: String,
        val stt: SttEngineMode,
        val ttsOk: Boolean,
        val btNotice: String?,
    )

    private data class WakeSnapshot(
        val isListening: Boolean,
        val detCount: Int,
        val error: String?,
        val modelState: WakeWordModelState,
        val confidence: Float,
        val energy: Float,
    )

    private data class ChoiceSnapshot(
        val pending: PendingCommsRequest?,
        val choices: List<ContactOption>,
        val channel: CommsChannel?,
        val message: String,
        val lastCommandForContactsRetry: String?,
    )

    private data class EnvSnapshot(
        val conn: ConnectivitySnapshot,
        val bt: BluetoothAudioSnapshot,
        val settings: com.example.domain.model.CompanionSettings,
        val role: AssistantRoleStatus,
        val batteryOptIgnored: Boolean,
        val permissions: AppPermissionsSummary,
    )

    companion object {
        private val leadingGreetings = listOf("hey ", "okay ", "ok ")
        private val trailingSeparators = charArrayOf(',', ':', '.', ';', '-', '—', ' ')

        fun stripWakeWordPrefix(rawText: String, configuredWakeWord: String = "Hey Jarvis"): String {
            var clean = rawText.trim()
            if (clean.isEmpty()) return ""

            val candidates = linkedSetOf(
                configuredWakeWord.trim(),
                "Hey Jarvis",
                "Jarvis",
            ).filter { it.isNotEmpty() }

            var working = clean
            for (greeting in leadingGreetings) {
                if (working.startsWith(greeting, ignoreCase = true)) {
                    val remainder = working.substring(greeting.length).trimStart()
                    if (candidates.any { startsWithWord(remainder, it) }) {
                        working = remainder
                        break
                    }
                }
            }

            for (candidate in candidates) {
                if (startsWithWord(working, candidate)) {
                    clean = working.substring(candidate.length).trimStart(*trailingSeparators).trim()
                    break
                }
            }

            return clean
        }

        private fun startsWithWord(text: String, prefix: String): Boolean {
            if (!text.startsWith(prefix, ignoreCase = true)) return false
            if (text.length == prefix.length) return true
            val next = text[prefix.length]
            return !next.isLetterOrDigit()
        }
    }
}
