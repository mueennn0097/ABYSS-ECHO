package com.example.data.service

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.ai.CompanionOrchestrator
import com.example.data.assistant.SmartCompanionVoiceInteractionService
import com.example.data.assistant.VoiceOverlayController
import com.example.data.local.SecureSettingsStore
import com.example.data.repository.CompanionRepository
import com.example.data.voice.AndroidVoiceEngine
import com.example.domain.model.VoiceSessionPhase
import com.example.data.wakeword.WakeWordEngine
import com.example.ui.screens.voice.VoiceAssistantViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * Persistent foreground microphone service for background "Hey Jarvis" wake-word detection.
 * Coordinates headless voice interactions over Bluetooth headphones when the app UI is closed
 * or swiped away from Recent Apps.
 */
@AndroidEntryPoint
class CompanionForegroundService : Service() {

    @Inject
    lateinit var wakeWordEngine: WakeWordEngine

    @Inject
    lateinit var settingsStore: SecureSettingsStore

    @Inject
    lateinit var voiceEngine: AndroidVoiceEngine

    @Inject
    lateinit var orchestrator: CompanionOrchestrator

    @Inject
    lateinit var repository: CompanionRepository

    @Inject
    lateinit var bluetoothAudioRouter: com.example.data.audio.BluetoothAudioRouter

    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var wakeCollectorJob: Job? = null
    private var btDisconnectJob: Job? = null
    private var headlessSessionJob: Job? = null
    private var startEngineJob: Job? = null
    private var overlaySyncJob: Job? = null
    private var overlayHideJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        if (action == ACTION_STOP) {
            startEngineJob?.cancel()
            headlessSessionJob?.cancel()
            stopOverlaySync(hideOverlay = true)
            wakeWordEngine.stopDetection()
            voiceEngine.cancelAllActive("Background wake-word listener stopped.")
            settingsStore.setWakeWordEnabled(false)
            isServiceRunning.set(false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val hasMicPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPermission) {
            Log.w(TAG, "Cannot start microphone foreground service without RECORD_AUDIO permission.")
            settingsStore.setWakeWordEnabled(false)
            isServiceRunning.set(false)
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()

        val keyword = settingsStore.settings.value.wakeWord
        val stopIntent = Intent(this, CompanionForegroundService::class.java).apply {
            this.action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1001,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val appIntent = Intent(this, MainActivity::class.java).apply {
            this.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val appPendingIntent = PendingIntent.getActivity(
            this,
            1002,
            appIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wake_word_mic)
            .setContentTitle("Abyss Echo — $keyword Active")
            .setContentText("Listening locally on-device (supports Bluetooth headphones)")
            .setOngoing(true)
            .setContentIntent(appPendingIntent)
            .addAction(R.drawable.ic_wake_word_mic, "Stop", stopPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        val foregroundType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }

        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundType)
        } catch (ex: SecurityException) {
            Log.e(TAG, "SecurityException starting microphone FGS", ex)
            settingsStore.setWakeWordEnabled(false)
            isServiceRunning.set(false)
            stopSelf()
            return START_NOT_STICKY
        } catch (ex: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ex is ForegroundServiceStartNotAllowedException) {
                Log.e(TAG, "Background start blocked for microphone FGS on Android 12+/14+", ex)
            } else {
                Log.e(TAG, "Failed to enter foreground state", ex)
            }
            settingsStore.setWakeWordEnabled(false)
            isServiceRunning.set(false)
            stopSelf()
            return START_NOT_STICKY
        }

        isServiceRunning.set(true)
        settingsStore.setLastBootNotice(null)

        // Start AudioRecord + LiteRT on background IO thread so onStartCommand never blocks UI/ANRs.
        startEngineJob?.cancel()
        startEngineJob = serviceScope.launch {
            val (started, message) = withContext(Dispatchers.IO) {
                wakeWordEngine.startDetection()
            }
            if (!started) {
                Log.w(TAG, "Wake-word engine failed to start: $message")
                settingsStore.setWakeWordEnabled(false)
                isServiceRunning.set(false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }

        if (wakeCollectorJob == null || wakeCollectorJob?.isActive != true) {
            wakeCollectorJob = serviceScope.launch {
                wakeWordEngine.wakeEvents.collect { detectedWord ->
                    if (!isVoiceUiVisible.get() && !isAppForeground.get()) {
                        if (settingsStore.settings.value.voiceHandsFreeEnabled) {
                            val overlayShown = startOverlaySync(detectedWord)
                            if (!overlayShown) {
                                postWakeActivationNotification(detectedWord)
                            }
                            handleHeadlessWakeSession(detectedWord, overlayAlreadyStarted = true)
                        } else {
                            postWakeActivationNotification(detectedWord)
                        }
                    }
                }
            }
        }

        if (btDisconnectJob == null || btDisconnectJob?.isActive != true) {
            btDisconnectJob = serviceScope.launch {
                bluetoothAudioRouter.disconnectionEvents.collect { notice ->
                    if (!isVoiceUiVisible.get() && headlessSessionJob?.isActive == true) {
                        Log.w(TAG, "Headless Bluetooth headset disconnected mid-session: $notice")
                        headlessSessionJob?.cancel()
                        stopOverlaySync(hideOverlay = true)
                        voiceEngine.cancelAllActive(notice)
                        wakeWordEngine.resumeAfterCommand()
                    }
                }
            }
        }

        return START_NOT_STICKY
    }

    /**
     * When the app UI is closed / swiped away from Recent Apps, attempts a direct hands-free
     * STT -> connectivity check -> Gemini/offline -> TTS session routed through Bluetooth headphones.
     */
    private fun startOverlaySync(detectedWord: String): Boolean {
        overlayHideJob?.cancel()
        overlayHideJob = null
        VoiceOverlayController.onOrbTapped = {
            headlessSessionJob?.cancel()
            stopOverlaySync(hideOverlay = true)
            voiceEngine.cancelAllActive("Cancelled.")
            wakeWordEngine.resumeAfterCommand()
        }
        VoiceOverlayController.show(
            label = detectedWord,
            caption = "Listening...",
            phase = VoiceSessionPhase.WAKE_WORD_DETECTED,
        )
        val shown = SmartCompanionVoiceInteractionService.tryShowOverlay(detectedWord)

        overlaySyncJob?.cancel()
        overlaySyncJob = serviceScope.launch {
            launch {
                voiceEngine.phase.collect { phase ->
                    val defaultCaption = when (phase) {
                        VoiceSessionPhase.WAKE_WORD_DETECTED,
                        VoiceSessionPhase.LISTENING,
                        -> voiceEngine.partialTranscript.value.ifBlank { "Listening..." }
                        VoiceSessionPhase.PROCESSING -> voiceEngine.partialTranscript.value.ifBlank { "Thinking..." }
                        else -> null
                    }
                    VoiceOverlayController.updatePhase(phase = phase, caption = defaultCaption)
                }
            }
            launch {
                voiceEngine.rmsLevel.collect { rms ->
                    VoiceOverlayController.updateAudioLevels(rms, voiceEngine.ttsSpeechLevel.value)
                }
            }
            launch {
                voiceEngine.ttsSpeechLevel.collect { energy ->
                    VoiceOverlayController.updateAudioLevels(voiceEngine.rmsLevel.value, energy)
                }
            }
            launch {
                voiceEngine.partialTranscript.collect { partial ->
                    if (partial.isNotBlank()) {
                        VoiceOverlayController.updatePhase(
                            phase = voiceEngine.phase.value,
                            caption = partial,
                        )
                    }
                }
            }
        }
        return shown
    }

    private fun stopOverlaySync(hideOverlay: Boolean, delayMs: Long = 0L) {
        overlaySyncJob?.cancel()
        overlaySyncJob = null
        overlayHideJob?.cancel()
        overlayHideJob = null
        if (!hideOverlay) return
        if (delayMs > 0L) {
            overlayHideJob = serviceScope.launch {
                delay(delayMs)
                overlayHideJob = null
                VoiceOverlayController.onOrbTapped = null
                VoiceOverlayController.hide()
            }
        } else {
            VoiceOverlayController.onOrbTapped = null
            VoiceOverlayController.hide()
        }
    }

    private fun handleHeadlessWakeSession(
        detectedWord: String,
        allowBlankFollowUp: Boolean = true,
        overlayAlreadyStarted: Boolean = false,
    ) {
        headlessSessionJob?.cancel()
        if (!overlayAlreadyStarted) {
            startOverlaySync(detectedWord)
        }
        headlessSessionJob = serviceScope.launch {
            val audioPipe = if (voiceEngine.canUseAudioSourcePipe()) {
                wakeWordEngine.consumeAudioHandoffPipe()
            } else {
                null
            }
            if (audioPipe == null) {
                wakeWordEngine.pauseForCommand()
            }
            voiceEngine.markWakeWordDetected(detectedWord)
            voiceEngine.startListening(
                onFinalResult = { rawTranscript ->
                    headlessSessionJob = serviceScope.launch {
                        var speakingWithResume = false
                        try {
                            val clean = VoiceAssistantViewModel.stripWakeWordPrefix(
                                rawTranscript,
                                settingsStore.settings.value.wakeWord,
                            )
                            if (clean.isBlank()) {
                                wakeWordEngine.pauseForCommand()
                                speakingWithResume = true
                                VoiceOverlayController.updatePhase(VoiceSessionPhase.SPEAKING, "Yes?")
                                if (allowBlankFollowUp) {
                                    voiceEngine.speak("Yes?") {
                                        handleHeadlessWakeSession(detectedWord, allowBlankFollowUp = false)
                                    }
                                } else {
                                    val wakePhrase = settingsStore.settings.value.wakeWord
                                    voiceEngine.speak("Say your command after $wakePhrase.") {
                                        stopOverlaySync(hideOverlay = true)
                                        wakeWordEngine.resumeAfterCommand()
                                    }
                                }
                                return@launch
                            }
                            VoiceOverlayController.updatePhase(VoiceSessionPhase.PROCESSING, clean)
                            val parsedLocal = com.example.data.phone.NaturalLanguageCommandRouter.parse(clean)
                            val response = orchestrator.processInput(
                                rawInput = clean,
                                sourceLabel = "Headless Voice ($detectedWord)",
                            )
                            val pending = response.pendingCommsRequest
                            if (pending != null) {
                                val spokenText = if (!settingsStore.settings.value.requireConfirmationForComms) {
                                    val record = withContext(Dispatchers.IO) {
                                        repository.dispatchConfirmedComms(pending)
                                    }
                                    record.statusNote
                                } else {
                                    postActionPendingNotification(response.replyText)
                                    response.replyText
                                }
                                speakingWithResume = true
                                VoiceOverlayController.updatePhase(VoiceSessionPhase.SPEAKING, spokenText.take(120))
                                voiceEngine.speak(spokenText) {
                                    stopOverlaySync(hideOverlay = true)
                                    wakeWordEngine.resumeAfterCommand()
                                }
                            } else if (CompanionOrchestrator.shouldSkipTtsForAction(parsedLocal, response.reasoningTier) &&
                                response.state == com.example.domain.model.OperationalState.CONNECTED
                            ) {
                                // Skip transient audio focus TTS when launching an app or adjusting media/volume/flashlight
                                // so active audio isn't interrupted or hijacked.
                                speakingWithResume = true
                                VoiceOverlayController.updatePhase(VoiceSessionPhase.IDLE, response.replyText.take(90))
                                stopOverlaySync(hideOverlay = true, delayMs = 650L)
                                wakeWordEngine.pauseForCommand()
                                wakeWordEngine.resumeAfterCommand()
                            } else {
                                speakingWithResume = true
                                VoiceOverlayController.updatePhase(VoiceSessionPhase.SPEAKING, response.replyText.take(120))
                                voiceEngine.speak(response.replyText) {
                                    stopOverlaySync(hideOverlay = true)
                                    wakeWordEngine.resumeAfterCommand()
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            Log.w(TAG, "Headless voice command failed: ${t.message}")
                            VoiceOverlayController.updatePhase(VoiceSessionPhase.ERROR, "Something went wrong.")
                            stopOverlaySync(hideOverlay = true, delayMs = 900L)
                        } finally {
                            if (!speakingWithResume) {
                                stopOverlaySync(hideOverlay = true)
                                wakeWordEngine.pauseForCommand()
                                wakeWordEngine.resumeAfterCommand()
                            }
                        }
                    }
                },
                onError = { _, errorMessage ->
                    Log.w(TAG, "Headless STT failed ($errorMessage); keeping notification trigger ready.")
                    stopOverlaySync(hideOverlay = true)
                    wakeWordEngine.pauseForCommand()
                    wakeWordEngine.resumeAfterCommand()
                },
                fromWakeWord = true,
                audioSourcePipe = audioPipe,
                onAudioPipeReleased = {
                    wakeWordEngine.pauseForCommand()
                },
                onAudioPipeUnsupported = {
                    wakeWordEngine.disableAudioPipeHandoff()
                },
            )
        }
    }

    override fun onDestroy() {
        isServiceRunning.set(false)
        startEngineJob?.cancel()
        headlessSessionJob?.cancel()
        stopOverlaySync(hideOverlay = true)
        wakeCollectorJob?.cancel()
        wakeCollectorJob = null
        btDisconnectJob?.cancel()
        btDisconnectJob = null
        serviceScope.cancel()
        wakeWordEngine.stopDetection()
        super.onDestroy()
    }

    private fun postActionPendingNotification(text: String) {
        if (!canPostNotifications()) return
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_WAKE_WORD_ACTIVATED, true)
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            1004,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val alert = NotificationCompat.Builder(this, WAKE_ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wake_word_mic)
            .setContentTitle("Confirm Action")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()
        getSystemService(NotificationManager::class.java)?.notify(WAKE_ACTION_NOTIFICATION_ID, alert)
    }

    private fun postWakeActivationNotification(detectedWord: String) {
        if (!canPostNotifications()) return
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_WAKE_WORD_ACTIVATED, true)
            putExtra(EXTRA_DETECTED_WORD, detectedWord)
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            1003,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val alert = NotificationCompat.Builder(this, WAKE_ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wake_word_mic)
            .setContentTitle("Heard \"$detectedWord\"")
            .setContentText("Listening for your command. Tap to open Voice Assistant.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        getSystemService(NotificationManager::class.java)?.notify(WAKE_ALERT_NOTIFICATION_ID, alert)
    }

    private fun canPostNotifications(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Abyss Echo Wake Word",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Offline on-device wake word microphone monitoring"
            }
            val alertChannel = NotificationChannel(
                WAKE_ALERT_CHANNEL_ID,
                "Wake Word Triggers",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Alerts when the wake word is detected or an action needs confirmation"
            }
            manager?.createNotificationChannel(channel)
            manager?.createNotificationChannel(alertChannel)
        }
    }

    companion object {
        private const val TAG = "CompanionFGS"
        const val CHANNEL_ID = "companion_foreground_channel"
        const val WAKE_ALERT_CHANNEL_ID = "companion_wake_alert_channel"
        const val NOTIFICATION_ID = 4099
        const val WAKE_ALERT_NOTIFICATION_ID = 4100
        const val WAKE_ACTION_NOTIFICATION_ID = 4101
        const val ACTION_START = "com.example.action.START_FOREGROUND"
        const val ACTION_STOP = "com.example.action.STOP_FOREGROUND"
        const val EXTRA_WAKE_WORD_ACTIVATED = "extra_wake_word_activated"
        const val EXTRA_DETECTED_WORD = "extra_detected_word"

        val isServiceRunning = AtomicBoolean(false)
        val isVoiceUiVisible = AtomicBoolean(false)
        val isAppForeground = AtomicBoolean(false)

        fun start(context: Context): Boolean {
            val intent = Intent(context, CompanionForegroundService::class.java).apply {
                action = ACTION_START
            }
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (ex: Exception) {
                Log.w(TAG, "Unable to start CompanionForegroundService: ${ex.message}")
                false
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, CompanionForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (ex: Exception) {
                Log.w(TAG, "Unable to stop CompanionForegroundService: ${ex.message}")
            }
        }
    }
}
