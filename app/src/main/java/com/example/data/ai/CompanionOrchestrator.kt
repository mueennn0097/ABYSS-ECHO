package com.example.data.ai

import com.example.data.local.AssistantMessageDao
import com.example.data.local.AssistantMessageEntity
import com.example.data.local.MemoryDao
import com.example.data.local.MemoryEntryEntity
import com.example.data.local.NotificationDao
import com.example.data.local.SecureSettingsStore
import com.example.data.memory.LocalMemoryRetriever
import com.example.data.network.ConnectivityMonitor
import com.example.data.phone.DeviceContactsManager
import com.example.data.phone.MediaControlAction
import com.example.data.phone.NaturalLanguageCommandRouter
import com.example.data.phone.PhoneActionExecutor
import com.example.data.phone.PhoneCommand
import com.example.data.phone.VolumeAction
import com.example.data.reminder.ReminderScheduler
import com.example.data.security.KeystoreCryptoManager
import com.example.domain.model.CommsChannel
import com.example.domain.model.ContactOption
import com.example.domain.model.MemoryCategory
import com.example.domain.model.OperationalState
import com.example.domain.model.PendingCommsRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class OrchestratorResponse(
    val replyText: String,
    val state: OperationalState,
    val reasoningTier: String,
    val latencyMs: Long? = null,
    val pendingCommsRequest: PendingCommsRequest? = null,
    val contactChoices: List<ContactOption> = emptyList(),
    val contactChoiceChannel: CommsChannel? = null,
    val contactChoiceMessage: String = "",
    val isOfflineBlocked: Boolean = false,
    val requiresContactsPermission: Boolean = false,
)

/**
 * Unified brain shared by Text Assistant, Voice Assistant, and background Hey Jarvis sessions.
 * Enforces strict offline connectivity gating: never sends a Gemini request or invents an answer
 * when usable internet is absent; always returns the exact mandatory offline message, including
 * if connectivity drops mid-request.
 */
@Singleton
class CompanionOrchestrator @Inject constructor(
    private val messageDao: AssistantMessageDao,
    private val memoryDao: MemoryDao,
    private val notificationDao: NotificationDao,
    private val crypto: KeystoreCryptoManager,
    private val settingsStore: SecureSettingsStore,
    private val connectivityMonitor: ConnectivityMonitor,
    private val memoryRetriever: LocalMemoryRetriever,
    private val geminiClient: GeminiAiClient,
    private val contactsManager: DeviceContactsManager,
    private val phoneExecutor: PhoneActionExecutor,
    private val reminderScheduler: ReminderScheduler,
) {
    suspend fun processInput(
        rawInput: String,
        sourceLabel: String = "Assistant",
        onStreamingText: (String) -> Unit = {},
    ): OrchestratorResponse {
        val clean = rawInput.trim()
        if (clean.isEmpty()) {
            return OrchestratorResponse(
                replyText = "I'm listening. How can I help?",
                state = OperationalState.CONNECTED,
                reasoningTier = sourceLabel,
            )
        }

        // Persist user prompt/transcript into unified Room conversation history.
        messageDao.insert(
            AssistantMessageEntity(
                id = UUID.randomUUID().toString(),
                role = "user",
                text = clean,
                timestampMs = System.currentTimeMillis(),
                state = OperationalState.CONNECTED.name,
                reasoningTier = sourceLabel,
                latencyMs = null,
            ),
        )

        // 1. Offline-capable deterministic native command fast-path.
        val localCmd = NaturalLanguageCommandRouter.parse(clean)
        if (localCmd !is PhoneCommand.None && localCmd !is PhoneCommand.SummarizeNotifications) {
            val localResp = executeLocalCommand(localCmd)
            persistAssistantMessage(localResp)
            return localResp
        }

        // Handle "summarize notifications" with real Gemini when online, or exact offline message when offline.
        if (localCmd is PhoneCommand.SummarizeNotifications) {
            val conn = connectivityMonitor.verifyUsableInternet()
            if (!conn.hasUsableInternet) {
                val offlineResp = buildOfflineResponse()
                persistAssistantMessage(offlineResp)
                return offlineResp
            }
            val notes = notificationDao.getRecentSnapshot()
            if (notes.isEmpty()) {
                val emptyResp = OrchestratorResponse(
                    replyText = "You have no mirrored notifications stored right now.",
                    state = OperationalState.CONNECTED,
                    reasoningTier = "Notifications",
                    latencyMs = 4L,
                )
                persistAssistantMessage(emptyResp)
                return emptyResp
            }
            val lines = notes.take(10).map { "${it.appName}: ${it.title} — ${it.body}" }
            val outcome = runWithMidFlightConnectivityGuard {
                geminiClient.summarizeNotifications(lines)
            }
            val resp = if (outcome == null || !connectivityMonitor.state.value.hasUsableInternet && outcome !is GeminiOutcome.Success) {
                buildOfflineResponse()
            } else {
                mapGeminiOutcome(outcome)
            }
            persistAssistantMessage(resp)
            return resp
        }

        // 2. STRICT INTERNET CONNECTIVITY GATE for all cloud AI questions.
        val conn = connectivityMonitor.verifyUsableInternet()
        if (!conn.hasUsableInternet) {
            val offlineResp = buildOfflineResponse()
            persistAssistantMessage(offlineResp)
            return offlineResp
        }

        // 3. Minimal relevant memory injection (user-controlled privacy toggle) + live device telemetry.
        val memoryContext = if (settingsStore.settings.value.shareMemoryWithGemini) {
            val relevant = memoryRetriever.retrieveRelevantMemories(clean)
            memoryRetriever.formatForSystemContext(relevant)
        } else {
            ""
        }
        val liveContext = buildLiveDeviceContext()
        val combinedContext = listOf(memoryContext, liveContext)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")

        // 4. Bounded multi-turn conversation history (excluding just-inserted user message).
        val recentDesc = messageDao.getRecentMessagesDesc(MAX_HISTORY_TURNS + 1)
        val historyTurns = recentDesc
            .drop(1) // Drop the current prompt just inserted
            .reversed()
            .filter { it.role == "user" || it.role == "assistant" }
            .filter { it.text != ConnectivityMonitor.OFFLINE_AI_MESSAGE }
            .map {
                ConversationTurn(
                    role = if (it.role == "assistant") "model" else "user",
                    text = it.text,
                )
            }

        // 5. Real Firebase AI Logic Gemini streaming request with mid-flight offline guard.
        val outcome = runWithMidFlightConnectivityGuard {
            geminiClient.chatStream(
                userPrompt = clean,
                history = historyTurns,
                memoryContext = combinedContext,
                onPartialText = onStreamingText,
            )
        }

        val finalResp = when {
            outcome == null -> buildOfflineResponse()
            outcome is GeminiOutcome.Success -> {
                if (outcome.toolCalls.isNotEmpty()) {
                    executeAiToolCall(outcome.toolCalls.first(), outcome.modelUsed, outcome.latencyMs)
                } else {
                    OrchestratorResponse(
                        replyText = outcome.text,
                        state = OperationalState.CONNECTED,
                        reasoningTier = outcome.modelUsed,
                        latencyMs = outcome.latencyMs,
                    )
                }
            }
            !connectivityMonitor.verifyUsableInternet().hasUsableInternet -> buildOfflineResponse()
            else -> mapGeminiOutcome(outcome)
        }

        persistAssistantMessage(finalResp)
        return finalResp
    }

    /**
     * Runs [block] while watching [connectivityMonitor.state]. If connectivity drops mid-flight,
     * cancels the active cloud call immediately and returns null so the caller returns [buildOfflineResponse].
     */
    private suspend fun runWithMidFlightConnectivityGuard(
        block: suspend () -> GeminiOutcome,
    ): GeminiOutcome? = coroutineScope {
        val aiJob = async {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                GeminiOutcome.Error("Abyss request failed: ${t.message ?: t::class.simpleName}")
            }
        }
        val offlineWatcher = async {
            connectivityMonitor.state
                .filter { !it.hasUsableInternet }
                .first()
        }
        val result = select<GeminiOutcome?> {
            aiJob.onAwait { res ->
                offlineWatcher.cancel()
                res
            }
            offlineWatcher.onAwait {
                aiJob.cancel()
                null
            }
        }
        result
    }

    private suspend fun executeAiToolCall(
        call: AiToolCall,
        modelUsed: String,
        latencyMs: Long,
    ): OrchestratorResponse {
        val tier = "${GeminiAiClient.displayModelLabel(modelUsed)} · Tool: ${call.name}"
        return when (call.name) {
            GeminiAiClient.TOOL_PREPARE_CALL -> {
                val target = call.args["contact_name"].orEmpty()
                handleCallCommand(target, tier, latencyMs)
            }
            GeminiAiClient.TOOL_COMPOSE_MESSAGE -> {
                val target = call.args["contact_name"].orEmpty()
                val body = call.args["message_body"].orEmpty()
                handleSmsCommand(target, body, tier, latencyMs)
            }
            GeminiAiClient.TOOL_FIND_CONTACT -> {
                val q = call.args["query"].orEmpty()
                handleFindContact(q, tier, latencyMs)
            }
            GeminiAiClient.TOOL_OPEN_APP -> {
                val appName = call.args["app_name"].orEmpty()
                val (ok, msg) = phoneExecutor.launchApp(appName)
                OrchestratorResponse(
                    replyText = msg,
                    state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    reasoningTier = tier,
                    latencyMs = latencyMs,
                )
            }
            GeminiAiClient.TOOL_SEARCH_APP_OR_WEB -> {
                val platformRaw = call.args["platform"].orEmpty().lowercase()
                val platform = when (platformRaw) {
                    "youtube" -> com.example.data.phone.SearchPlatform.YOUTUBE
                    "spotify" -> com.example.data.phone.SearchPlatform.SPOTIFY
                    "play_store" -> com.example.data.phone.SearchPlatform.PLAY_STORE
                    else -> com.example.data.phone.SearchPlatform.GOOGLE
                }
                val query = call.args["query"].orEmpty()
                val (ok, msg) = phoneExecutor.executeSearch(platform, query)
                OrchestratorResponse(
                    replyText = msg,
                    state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    reasoningTier = tier,
                    latencyMs = latencyMs,
                )
            }
            GeminiAiClient.TOOL_SCHEDULE_REMINDER -> {
                val task = call.args["task"].orEmpty().ifBlank { "Reminder" }
                val delayMins = call.args["delay_minutes"]?.toLongOrNull()?.coerceAtLeast(1L) ?: 10L
                val (ok, status) = reminderScheduler.scheduleReminder(
                    reminderId = UUID.randomUUID().toString(),
                    title = "Reminder: $task",
                    message = task,
                    delayMinutes = delayMins,
                )
                OrchestratorResponse(
                    replyText = status,
                    state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    reasoningTier = tier,
                    latencyMs = latencyMs,
                )
            }
            GeminiAiClient.TOOL_GET_BATTERY -> {
                val info = phoneExecutor.getBatteryInfo()
                OrchestratorResponse(
                    replyText = if (info.levelPercent != null) {
                        "Phone battery is at ${info.levelPercent}%, ${info.chargingSource}."
                    } else {
                        "Phone battery level is currently unavailable."
                    },
                    state = if (info.levelPercent != null) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    reasoningTier = tier,
                    latencyMs = latencyMs,
                )
            }
            GeminiAiClient.TOOL_GET_NOTIFICATIONS -> {
                val limit = call.args["limit"]?.toIntOrNull()?.coerceIn(1, 10) ?: 5
                val notes = notificationDao.getRecentSnapshot()
                val reply = if (notes.isEmpty()) {
                    "No mirrored notifications currently stored on your device."
                } else {
                    "Recent notifications:\n" + notes.take(limit).joinToString("\n") {
                        "• ${it.appName}: ${it.title} (${it.body})"
                    }
                }
                OrchestratorResponse(
                    replyText = reply,
                    state = OperationalState.CONNECTED,
                    reasoningTier = tier,
                    latencyMs = latencyMs,
                )
            }
            GeminiAiClient.TOOL_CONTROL_FLASHLIGHT -> {
                val enabled = call.args["enabled"].equals("true", ignoreCase = true)
                val (ok, msg) = phoneExecutor.setFlashlight(enabled)
                OrchestratorResponse(
                    replyText = msg,
                    state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    reasoningTier = tier,
                    latencyMs = latencyMs,
                )
            }
            GeminiAiClient.TOOL_CONTROL_VOLUME -> {
                val action = when (call.args["action"]?.lowercase()) {
                    "up" -> VolumeAction.Up
                    "down" -> VolumeAction.Down
                    "mute" -> VolumeAction.Mute
                    "unmute" -> VolumeAction.Unmute
                    "set" -> VolumeAction.SetPercent(call.args["percent"]?.toIntOrNull() ?: 50)
                    else -> null
                }
                if (action == null) {
                    OrchestratorResponse(
                        replyText = "Tell me whether to turn volume up, down, mute, unmute, or set a percentage.",
                        state = OperationalState.UNAVAILABLE,
                        reasoningTier = tier,
                        latencyMs = latencyMs,
                    )
                } else {
                    val (ok, msg) = phoneExecutor.adjustVolume(action)
                    OrchestratorResponse(
                        replyText = msg,
                        state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                        reasoningTier = tier,
                        latencyMs = latencyMs,
                    )
                }
            }
            GeminiAiClient.TOOL_CONTROL_MEDIA -> {
                val action = when (call.args["action"]?.lowercase()) {
                    "play" -> MediaControlAction.PLAY
                    "pause" -> MediaControlAction.PAUSE
                    "play_pause" -> MediaControlAction.PLAY_PAUSE
                    "next" -> MediaControlAction.NEXT
                    "previous" -> MediaControlAction.PREVIOUS
                    else -> null
                }
                if (action == null) {
                    OrchestratorResponse(
                        replyText = "Tell me whether to play, pause, skip next, or go back.",
                        state = OperationalState.UNAVAILABLE,
                        reasoningTier = tier,
                        latencyMs = latencyMs,
                    )
                } else {
                    val (ok, msg) = phoneExecutor.sendMediaCommand(action)
                    OrchestratorResponse(
                        replyText = msg,
                        state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                        reasoningTier = tier,
                        latencyMs = latencyMs,
                    )
                }
            }
            GeminiAiClient.TOOL_SET_ALARM -> {
                val hour = call.args["hour_24"]?.toIntOrNull()
                val minute = call.args["minute"]?.toIntOrNull() ?: 0
                val label = call.args["label"].orEmpty()
                if (hour == null || hour !in 0..23 || minute !in 0..59) {
                    OrchestratorResponse(
                        replyText = "Tell me a valid time to set the alarm.",
                        state = OperationalState.UNAVAILABLE,
                        reasoningTier = tier,
                        latencyMs = latencyMs,
                    )
                } else {
                    val (ok, msg) = phoneExecutor.setAlarm(hour, minute, label)
                    OrchestratorResponse(
                        replyText = msg,
                        state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                        reasoningTier = tier,
                        latencyMs = latencyMs,
                    )
                }
            }
            GeminiAiClient.TOOL_SET_TIMER -> {
                val seconds = call.args["duration_seconds"]?.toIntOrNull()
                val label = call.args["label"].orEmpty()
                if (seconds == null || seconds <= 0) {
                    OrchestratorResponse(
                        replyText = "Tell me how long to set the timer for.",
                        state = OperationalState.UNAVAILABLE,
                        reasoningTier = tier,
                        latencyMs = latencyMs,
                    )
                } else {
                    val (ok, msg) = phoneExecutor.setTimer(seconds, label)
                    OrchestratorResponse(
                        replyText = msg,
                        state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                        reasoningTier = tier,
                        latencyMs = latencyMs,
                    )
                }
            }
            GeminiAiClient.TOOL_SAVE_MEMORY -> {
                val key = call.args["key"].orEmpty().trim()
                val value = call.args["value"].orEmpty().trim()
                val catRaw = call.args["category"].orEmpty()
                val cat = runCatching { MemoryCategory.valueOf(catRaw.uppercase()) }
                    .getOrDefault(MemoryCategory.CONTEXT)
                if (key.isEmpty() || value.isEmpty()) {
                    OrchestratorResponse(
                        replyText = "I need both a label and value to save a memory.",
                        state = OperationalState.UNAVAILABLE,
                        reasoningTier = tier,
                        latencyMs = latencyMs,
                    )
                } else {
                    val encryptedResult = crypto.encryptResult(value)
                    if (encryptedResult.isFailure) {
                        OrchestratorResponse(
                            replyText = "Unable to encrypt this memory with Android Keystore. Nothing was saved.",
                            state = OperationalState.UNAVAILABLE,
                            reasoningTier = tier,
                            latencyMs = latencyMs,
                        )
                    } else {
                        memoryDao.upsert(
                            MemoryEntryEntity(
                                id = UUID.randomUUID().toString(),
                                category = cat.name,
                                key = key,
                                encryptedValue = encryptedResult.getOrThrow(),
                                pinned = false,
                                sourceState = OperationalState.CONNECTED.name,
                                updatedAtMs = System.currentTimeMillis(),
                            ),
                        )
                        OrchestratorResponse(
                            replyText = "Saved to encrypted local memory under ${cat.displayName}: \"$key\".",
                            state = OperationalState.CONNECTED,
                            reasoningTier = tier,
                            latencyMs = latencyMs,
                        )
                    }
                }
            }
            else -> OrchestratorResponse(
                replyText = "Requested action '${call.name}' is not permitted by the local tool registry.",
                state = OperationalState.UNAVAILABLE,
                reasoningTier = "Tool Registry Guard",
                latencyMs = latencyMs,
            )
        }
    }

    private suspend fun executeLocalCommand(cmd: PhoneCommand): OrchestratorResponse {
        val start = System.currentTimeMillis()
        return when (cmd) {
            is PhoneCommand.Battery -> {
                val info = phoneExecutor.getBatteryInfo()
                OrchestratorResponse(
                    replyText = if (info.levelPercent != null) {
                        "Phone battery is at ${info.levelPercent}%, ${info.chargingSource}."
                    } else {
                        "Phone battery status is currently unavailable."
                    },
                    state = if (info.levelPercent != null) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    reasoningTier = "Local Battery Telemetry",
                    latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                )
            }
            is PhoneCommand.FindContact -> handleFindContact(
                cmd.query,
                "Local Contacts",
                (System.currentTimeMillis() - start).coerceAtLeast(1L),
            )
            is PhoneCommand.Call -> handleCallCommand(
                cmd.contactQuery,
                "Local Call Tool",
                (System.currentTimeMillis() - start).coerceAtLeast(1L),
            )
            is PhoneCommand.Sms -> handleSmsCommand(
                cmd.contactQuery,
                cmd.message,
                "Local Message Tool",
                (System.currentTimeMillis() - start).coerceAtLeast(1L),
            )
            is PhoneCommand.Remind -> {
                val (ok, status) = reminderScheduler.scheduleReminder(
                    reminderId = UUID.randomUUID().toString(),
                    title = "Reminder: ${cmd.task}",
                    message = cmd.task,
                    delayMinutes = cmd.delayMinutes,
                )
                OrchestratorResponse(
                    replyText = status,
                    state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    reasoningTier = "Local AlarmManager",
                    latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                )
            }
            is PhoneCommand.OpenApp -> {
                val (ok, msg) = phoneExecutor.launchApp(cmd.appQuery)
                OrchestratorResponse(
                    replyText = msg,
                    state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    reasoningTier = "Local App Launcher",
                    latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                )
            }
            is PhoneCommand.Search -> {
                val (ok, msg) = phoneExecutor.executeSearch(cmd.platform, cmd.query)
                OrchestratorResponse(
                    replyText = msg,
                    state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    reasoningTier = "Local ${cmd.platform.displayName} Search",
                    latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                )
            }
            is PhoneCommand.DateTime -> {
                val formatted = SimpleDateFormat("h:mm a 'on' EEEE, MMMM d", Locale.getDefault()).format(Date())
                OrchestratorResponse(
                    replyText = "It's $formatted.",
                    state = OperationalState.CONNECTED,
                    reasoningTier = "Local Clock",
                    latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                )
            }
            is PhoneCommand.ReadNotifications -> handleReadNotifications(
                cmd = cmd,
                latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
            )
            is PhoneCommand.Flashlight -> {
                val (ok, msg) = phoneExecutor.setFlashlight(cmd.enabled)
                OrchestratorResponse(
                    replyText = msg,
                    state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    reasoningTier = "Local Flashlight",
                    latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                )
            }
            is PhoneCommand.Volume -> {
                val (ok, msg) = phoneExecutor.adjustVolume(cmd.action)
                OrchestratorResponse(
                    replyText = msg,
                    state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    reasoningTier = "Local Volume",
                    latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                )
            }
            is PhoneCommand.Media -> {
                val (ok, msg) = phoneExecutor.sendMediaCommand(cmd.action)
                OrchestratorResponse(
                    replyText = msg,
                    state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    reasoningTier = "Local Media Control",
                    latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                )
            }
            is PhoneCommand.SetAlarm -> {
                val (ok, msg) = phoneExecutor.setAlarm(cmd.hour24, cmd.minute, cmd.label)
                OrchestratorResponse(
                    replyText = msg,
                    state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    reasoningTier = "Local Alarm",
                    latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                )
            }
            is PhoneCommand.SetTimer -> {
                val (ok, msg) = phoneExecutor.setTimer(cmd.durationSeconds, cmd.label)
                OrchestratorResponse(
                    replyText = msg,
                    state = if (ok) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    reasoningTier = "Local Timer",
                    latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                )
            }
            is PhoneCommand.StartVoice -> OrchestratorResponse(
                replyText = "Voice mode is ready. Tap the Abyss orb or say \"${settingsStore.settings.value.wakeWord}\".",
                state = OperationalState.CONNECTED,
                reasoningTier = "Local Voice Control",
                latencyMs = 1L,
            )
            else -> OrchestratorResponse(
                replyText = "Command not recognized locally.",
                state = OperationalState.UNAVAILABLE,
                reasoningTier = "Local Router",
            )
        }
    }

    private suspend fun handleReadNotifications(
        cmd: PhoneCommand.ReadNotifications,
        latencyMs: Long,
    ): OrchestratorResponse {
        val allNotes = notificationDao.getRecentSnapshot()
        val hasAccess = phoneExecutor.isNotificationAccessGranted()

        if (allNotes.isEmpty() && !hasAccess) {
            return OrchestratorResponse(
                replyText = "Notification access is turned off for Abyss. Enable Notification Access in Android Settings so I can read live alerts.",
                state = OperationalState.UNAVAILABLE,
                reasoningTier = "Notifications · Access Required",
                latencyMs = latencyMs,
            )
        }

        val appFiltered = if (!cmd.appFilter.isNullOrBlank()) {
            allNotes.filter {
                it.appName.contains(cmd.appFilter, ignoreCase = true) ||
                    it.title.contains(cmd.appFilter, ignoreCase = true) ||
                    it.body.contains(cmd.appFilter, ignoreCase = true)
            }
        } else {
            allNotes
        }

        val finalNotes = if (cmd.unreadOnly) {
            appFiltered.filter { !it.isRead }
        } else {
            appFiltered
        }

        if (finalNotes.isEmpty()) {
            val emptyMsg = when {
                !hasAccess && !cmd.appFilter.isNullOrBlank() ->
                    "No stored alerts from ${cmd.appFilter}, and Notification Access is currently off."
                !cmd.appFilter.isNullOrBlank() ->
                    "You have no recent notifications from ${cmd.appFilter}."
                cmd.unreadOnly && allNotes.isNotEmpty() ->
                    "You have no unread notifications right now. Your latest alert was from ${allNotes.first().appName}: ${allNotes.first().title}."
                else ->
                    "You have no recent notifications right now."
            }
            return OrchestratorResponse(
                replyText = emptyMsg,
                state = OperationalState.CONNECTED,
                reasoningTier = "Local Live Notifications",
                latencyMs = latencyMs,
            )
        }

        val toRead = finalNotes.take(4)
        val unreadCount = appFiltered.count { !it.isRead }
        val header = buildString {
            if (unreadCount > 0) {
                append("You have $unreadCount unread notification")
                if (unreadCount > 1) append("s")
            } else {
                append("Here are your latest ${toRead.size} notification")
                if (toRead.size > 1) append("s")
            }
            if (!cmd.appFilter.isNullOrBlank()) {
                append(" for ${cmd.appFilter}")
            }
        }
        val lines = toRead.joinToString("\n") { item ->
            val age = formatRelativeAge(item.timestampMs)
            val bodySnippet = item.body.take(140)
            "• ${item.appName} ($age): ${item.title} — $bodySnippet"
        }
        return OrchestratorResponse(
            replyText = "$header:\n$lines",
            state = OperationalState.CONNECTED,
            reasoningTier = "Local Live Notifications",
            latencyMs = latencyMs,
        )
    }

    private suspend fun buildLiveDeviceContext(): String {
        val nowFormatted = SimpleDateFormat("EEE, MMM d, yyyy 'at' h:mm a", Locale.getDefault()).format(Date())
        val battery = phoneExecutor.getBatteryInfo().formatSummary()
        val hasNotifAccess = phoneExecutor.isNotificationAccessGranted()
        val notes = notificationDao.getRecentSnapshot()
        val unreadCount = notes.count { !it.isRead }

        return buildString {
            appendLine("[Live Device Telemetry]")
            appendLine("- Current local time: $nowFormatted")
            appendLine("- Phone battery: $battery")
            appendLine("- Notification listener permission: ${if (hasNotifAccess) "Granted" else "Not granted"} ($unreadCount unread / ${notes.size} recent stored)")
            if (notes.isNotEmpty()) {
                appendLine("- Latest notifications:")
                notes.take(5).forEach { note ->
                    val statusTag = if (note.isRead) "Read" else "Unread"
                    val age = formatRelativeAge(note.timestampMs)
                    appendLine("  * [$statusTag, $age] ${note.appName} | ${note.title}: ${note.body.take(120)}")
                }
            }
        }.trim()
    }

    private fun formatRelativeAge(timestampMs: Long): String {
        val diffMs = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
        val mins = diffMs / 60_000L
        return when {
            mins < 1L -> "just now"
            mins < 60L -> "${mins}m ago"
            mins < 1440L -> "${mins / 60L}h ago"
            else -> "${mins / 1440L}d ago"
        }
    }

    private suspend fun handleFindContact(query: String, tier: String, latencyMs: Long): OrchestratorResponse {
        if (!contactsManager.hasContactsPermission()) {
            return OrchestratorResponse(
                replyText = "Contacts permission is required to search your phonebook.",
                state = OperationalState.UNAVAILABLE,
                reasoningTier = tier,
                latencyMs = latencyMs,
                requiresContactsPermission = true,
            )
        }
        val matches = contactsManager.searchContacts(query)
        val reply = if (matches.isEmpty()) {
            "No contacts found matching \"$query\"."
        } else {
            "Found ${matches.size} contact(s):\n" + matches.take(5).joinToString("\n") {
                "• ${it.name} (${it.label}): ${it.phoneNumber}"
            }
        }
        return OrchestratorResponse(
            replyText = reply,
            state = OperationalState.CONNECTED,
            reasoningTier = tier,
            latencyMs = latencyMs,
        )
    }

    private suspend fun handleCallCommand(query: String, tier: String, latencyMs: Long): OrchestratorResponse {
        val cleaned = query.trim()
        val isPhoneNumber = cleaned.matches(Regex("^[+]?[0-9\\-()\\s]{3,24}$"))
        val preferDirect = settingsStore.settings.value.preferDirectCall
        val requireConfirm = settingsStore.settings.value.requireConfirmationForComms
        val channel = if (preferDirect) {
            CommsChannel.DIRECT_CALL
        } else {
            CommsChannel.PHONE_DIALER
        }

        if (isPhoneNumber) {
            val reply = if (requireConfirm) {
                "Ready to call $cleaned. Please confirm."
            } else {
                "Calling $cleaned..."
            }
            return OrchestratorResponse(
                replyText = reply,
                state = OperationalState.CONNECTED,
                reasoningTier = tier,
                latencyMs = latencyMs,
                pendingCommsRequest = PendingCommsRequest(
                    channel = channel,
                    recipientName = cleaned,
                    destination = cleaned,
                    messageBody = "Confirmed call request",
                ),
            )
        }

        if (!contactsManager.hasContactsPermission()) {
            return OrchestratorResponse(
                replyText = "Contacts permission is required to find \"$cleaned\" before calling.",
                state = OperationalState.UNAVAILABLE,
                reasoningTier = tier,
                latencyMs = latencyMs,
                requiresContactsPermission = true,
            )
        }

        val matches = contactsManager.searchContacts(cleaned)
        return when {
            matches.isEmpty() -> OrchestratorResponse(
                replyText = "I couldn't find any contact matching \"$cleaned\".",
                state = OperationalState.UNAVAILABLE,
                reasoningTier = tier,
                latencyMs = latencyMs,
            )
            matches.size == 1 -> {
                val c = matches.first()
                val req = PendingCommsRequest(
                    channel = channel,
                    recipientName = c.name,
                    destination = c.phoneNumber,
                    messageBody = "Confirmed call request",
                )
                val reply = if (requireConfirm) {
                    "Found ${c.name} (${c.label}) at ${c.phoneNumber}. Confirm to ${if (channel == CommsChannel.DIRECT_CALL) "place the call" else "open the dialer"}."
                } else {
                    "Calling ${c.name}..."
                }
                OrchestratorResponse(
                    replyText = reply,
                    state = OperationalState.CONNECTED,
                    reasoningTier = tier,
                    latencyMs = latencyMs,
                    pendingCommsRequest = req,
                )
            }
            else -> {
                val options = matches.take(5).map { ContactOption(it.id, it.name, it.phoneNumber, it.label) }
                val listText = options.mapIndexed { idx, opt ->
                    "${idx + 1}. ${opt.name} (${opt.label}) — ${opt.phoneNumber}"
                }.joinToString("\n")
                OrchestratorResponse(
                    replyText = "I found ${options.size} matches for \"$cleaned\". Please choose which one to call:\n$listText",
                    state = OperationalState.CONNECTED,
                    reasoningTier = tier,
                    latencyMs = latencyMs,
                    contactChoices = options,
                    contactChoiceChannel = channel,
                )
            }
        }
    }

    private suspend fun handleSmsCommand(
        query: String,
        body: String,
        tier: String,
        latencyMs: Long,
    ): OrchestratorResponse {
        val cleaned = query.trim()
        val isPhoneNumber = cleaned.matches(Regex("^[+]?[0-9\\-()\\s]{3,24}$"))
        val safeBody = body.trim()

        if (isPhoneNumber) {
            return OrchestratorResponse(
                replyText = "Drafted message for $cleaned${if (safeBody.isNotEmpty()) ": \"$safeBody\"" else ""}. Confirm to open your messaging app.",
                state = OperationalState.CONNECTED,
                reasoningTier = tier,
                latencyMs = latencyMs,
                pendingCommsRequest = PendingCommsRequest(
                    channel = CommsChannel.SMS_COMPOSER,
                    recipientName = cleaned,
                    destination = cleaned,
                    messageBody = safeBody,
                ),
            )
        }

        if (!contactsManager.hasContactsPermission()) {
            return OrchestratorResponse(
                replyText = "Contacts permission is required to find \"$cleaned\" before composing a message.",
                state = OperationalState.UNAVAILABLE,
                reasoningTier = tier,
                latencyMs = latencyMs,
                requiresContactsPermission = true,
            )
        }

        val matches = contactsManager.searchContacts(cleaned)
        return when {
            matches.isEmpty() -> OrchestratorResponse(
                replyText = "I couldn't find any contact matching \"$cleaned\".",
                state = OperationalState.UNAVAILABLE,
                reasoningTier = tier,
                latencyMs = latencyMs,
            )
            matches.size == 1 -> {
                val c = matches.first()
                val req = PendingCommsRequest(
                    channel = CommsChannel.SMS_COMPOSER,
                    recipientName = c.name,
                    destination = c.phoneNumber,
                    messageBody = safeBody,
                )
                val preview = if (safeBody.isNotEmpty()) "\"$safeBody\"" else "(blank message ready to dictate)"
                OrchestratorResponse(
                    replyText = "Prepared message to ${c.name} (${c.label}, ${c.phoneNumber}): $preview. Confirm to open your messaging app (not sent automatically).",
                    state = OperationalState.CONNECTED,
                    reasoningTier = tier,
                    latencyMs = latencyMs,
                    pendingCommsRequest = req,
                )
            }
            else -> {
                val options = matches.take(5).map { ContactOption(it.id, it.name, it.phoneNumber, it.label) }
                val listText = options.mapIndexed { idx, opt ->
                    "${idx + 1}. ${opt.name} (${opt.label}) — ${opt.phoneNumber}"
                }.joinToString("\n")
                OrchestratorResponse(
                    replyText = "I found ${options.size} matches for \"$cleaned\". Choose which one to message:\n$listText",
                    state = OperationalState.CONNECTED,
                    reasoningTier = tier,
                    latencyMs = latencyMs,
                    contactChoices = options,
                    contactChoiceChannel = CommsChannel.SMS_COMPOSER,
                    contactChoiceMessage = safeBody,
                )
            }
        }
    }

    private fun buildOfflineResponse(): OrchestratorResponse = OrchestratorResponse(
        replyText = ConnectivityMonitor.OFFLINE_AI_MESSAGE,
        state = OperationalState.UNAVAILABLE,
        reasoningTier = "Offline · Internet Off",
        latencyMs = null,
        isOfflineBlocked = true,
    )

    private fun mapGeminiOutcome(outcome: GeminiOutcome): OrchestratorResponse = when (outcome) {
        is GeminiOutcome.Success -> OrchestratorResponse(
            replyText = outcome.text,
            state = OperationalState.CONNECTED,
            reasoningTier = GeminiAiClient.displayModelLabel(outcome.modelUsed),
            latencyMs = outcome.latencyMs,
        )
        is GeminiOutcome.AuthOrAppCheckError -> OrchestratorResponse(
            replyText = outcome.message,
            state = OperationalState.UNAVAILABLE,
            reasoningTier = "Auth / App Check Error",
        )
        is GeminiOutcome.RateLimited -> OrchestratorResponse(
            replyText = outcome.message,
            state = OperationalState.UNAVAILABLE,
            reasoningTier = "Rate Limited",
        )
        is GeminiOutcome.ServiceUnavailable -> OrchestratorResponse(
            replyText = outcome.message,
            state = OperationalState.UNAVAILABLE,
            reasoningTier = "Abyss Unavailable",
        )
        is GeminiOutcome.Timeout -> OrchestratorResponse(
            replyText = outcome.message,
            state = OperationalState.UNAVAILABLE,
            reasoningTier = "Abyss Timeout",
        )
        is GeminiOutcome.Error -> OrchestratorResponse(
            replyText = outcome.message,
            state = OperationalState.UNAVAILABLE,
            reasoningTier = "Abyss Error",
        )
    }

    private suspend fun persistAssistantMessage(response: OrchestratorResponse) {
        messageDao.insert(
            AssistantMessageEntity(
                id = UUID.randomUUID().toString(),
                role = "assistant",
                text = response.replyText,
                timestampMs = System.currentTimeMillis(),
                state = response.state.name,
                reasoningTier = response.reasoningTier,
                latencyMs = response.latencyMs,
            ),
        )
    }

    companion object {
        const val MAX_HISTORY_TURNS = 10

        fun shouldSkipTtsForAction(
            parsedLocal: PhoneCommand,
            reasoningTier: String,
        ): Boolean {
            if (parsedLocal is PhoneCommand.OpenApp ||
                parsedLocal is PhoneCommand.Search ||
                parsedLocal is PhoneCommand.Flashlight ||
                parsedLocal is PhoneCommand.Volume ||
                parsedLocal is PhoneCommand.Media
            ) {
                return true
            }
            return reasoningTier.endsWith("Tool: ${GeminiAiClient.TOOL_OPEN_APP}") ||
                reasoningTier.endsWith("Tool: ${GeminiAiClient.TOOL_SEARCH_APP_OR_WEB}") ||
                reasoningTier.endsWith("Tool: ${GeminiAiClient.TOOL_CONTROL_FLASHLIGHT}") ||
                reasoningTier.endsWith("Tool: ${GeminiAiClient.TOOL_CONTROL_VOLUME}") ||
                reasoningTier.endsWith("Tool: ${GeminiAiClient.TOOL_CONTROL_MEDIA}")
        }
    }
}
