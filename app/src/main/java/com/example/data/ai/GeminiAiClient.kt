package com.example.data.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

data class AiToolCall(
    val name: String,
    val args: Map<String, String>,
)

sealed interface GeminiOutcome {
    data class Success(
        val text: String,
        val modelUsed: String,
        val latencyMs: Long,
        val toolCalls: List<AiToolCall> = emptyList(),
    ) : GeminiOutcome

    data class AuthOrAppCheckError(val message: String) : GeminiOutcome
    data class RateLimited(val message: String) : GeminiOutcome
    data class ServiceUnavailable(val message: String) : GeminiOutcome
    data class Timeout(val message: String) : GeminiOutcome
    data class Error(val message: String) : GeminiOutcome
}

data class ConversationTurn(
    val role: String, // "user" or "model"
    val text: String,
)

/**
 * Firebase AI Logic client backed exclusively by Google's Gemini models with App Check.
 * Uses gemini-4-hydrogen (LOW thinking) with automatic transient failover to gemini-3.5-flash-lite (MINIMAL).
 * Zero API keys, zero custom Express backend, zero simulated fallbacks.
 */
@Singleton
open class GeminiAiClient @Inject constructor() {

    private val assistantTools: List<Tool> = listOf(
        Tool.functionDeclarations(
            listOf(
                FunctionDeclaration(
                    name = TOOL_PREPARE_CALL,
                    description = "Look up a contact and prepare a phone call (never places a call without user confirmation).",
                    parameters = mapOf(
                        "contact_name" to Schema.string(description = "Name or phone number of the person to call"),
                    ),
                ),
                FunctionDeclaration(
                    name = TOOL_COMPOSE_MESSAGE,
                    description = "Look up a contact and draft an SMS message to open in the messaging app for user review.",
                    parameters = mapOf(
                        "contact_name" to Schema.string(description = "Recipient contact name or number"),
                        "message_body" to Schema.string(description = "Message text to populate in the composer"),
                    ),
                ),
                FunctionDeclaration(
                    name = TOOL_FIND_CONTACT,
                    description = "Search the user's Android contacts by name.",
                    parameters = mapOf(
                        "query" to Schema.string(description = "Contact name to search for"),
                    ),
                ),
                FunctionDeclaration(
                    name = TOOL_OPEN_APP,
                    description = "Open an installed Android app on the user's phone (e.g., YouTube, Spotify, WhatsApp, Chrome, Maps, Settings).",
                    parameters = mapOf(
                        "app_name" to Schema.string(description = "Name of the app to open"),
                    ),
                ),
                FunctionDeclaration(
                    name = TOOL_SEARCH_APP_OR_WEB,
                    description = "Open Google, YouTube, Spotify, or Play Store and immediately search for the requested topic or query.",
                    parameters = mapOf(
                        "platform" to Schema.enumeration(
                            values = listOf("google", "youtube", "spotify", "play_store"),
                            description = "Target search platform or app",
                        ),
                        "query" to Schema.string(description = "Exact search terms to look up"),
                    ),
                ),
                FunctionDeclaration(
                    name = TOOL_SCHEDULE_REMINDER,
                    description = "Schedule a local device reminder notification after a delay in minutes.",
                    parameters = mapOf(
                        "task" to Schema.string(description = "Short description of what to remind the user about"),
                        "delay_minutes" to Schema.integer(description = "Minutes from now (minimum 1)"),
                    ),
                ),
                FunctionDeclaration(
                    name = TOOL_GET_BATTERY,
                    description = "Read the current Android phone battery percentage and charging state.",
                    parameters = emptyMap(),
                ),
                FunctionDeclaration(
                    name = TOOL_GET_NOTIFICATIONS,
                    description = "Read recent locally stored phone notifications.",
                    parameters = mapOf(
                        "limit" to Schema.integer(description = "Maximum number of notifications to retrieve (1-10)"),
                    ),
                ),
                FunctionDeclaration(
                    name = TOOL_CONTROL_FLASHLIGHT,
                    description = "Turn the phone flashlight (torch) on or off immediately.",
                    parameters = mapOf(
                        "enabled" to Schema.boolean(description = "True to turn flashlight on, false to turn it off"),
                    ),
                ),
                FunctionDeclaration(
                    name = TOOL_CONTROL_VOLUME,
                    description = "Adjust media volume (up, down, mute, unmute, or set to a 0-100 percentage).",
                    parameters = mapOf(
                        "action" to Schema.enumeration(
                            values = listOf("up", "down", "mute", "unmute", "set"),
                            description = "Volume adjustment action",
                        ),
                        "percent" to Schema.integer(description = "Target volume percentage 0-100 when action is 'set'"),
                    ),
                ),
                FunctionDeclaration(
                    name = TOOL_CONTROL_MEDIA,
                    description = "Control active media playback (play, pause, play_pause, next, previous).",
                    parameters = mapOf(
                        "action" to Schema.enumeration(
                            values = listOf("play", "pause", "play_pause", "next", "previous"),
                            description = "Media playback action",
                        ),
                    ),
                ),
                FunctionDeclaration(
                    name = TOOL_SET_ALARM,
                    description = "Set a phone alarm using the Clock app with no confirmation prompt.",
                    parameters = mapOf(
                        "hour_24" to Schema.integer(description = "Hour in 24-hour format (0-23)"),
                        "minute" to Schema.integer(description = "Minute (0-59)"),
                        "label" to Schema.string(description = "Optional label for the alarm"),
                    ),
                ),
                FunctionDeclaration(
                    name = TOOL_SET_TIMER,
                    description = "Start a countdown timer in the Clock app with no confirmation prompt.",
                    parameters = mapOf(
                        "duration_seconds" to Schema.integer(description = "Duration in seconds (minimum 1)"),
                        "label" to Schema.string(description = "Optional label for the timer"),
                    ),
                ),
                FunctionDeclaration(
                    name = TOOL_SAVE_MEMORY,
                    description = "Save a concise personal preference, routine, or fact requested by the user into encrypted local memory.",
                    parameters = mapOf(
                        "category" to Schema.enumeration(
                            values = listOf("PREFERENCE", "ROUTINE", "CONTEXT", "CONTACT"),
                            description = "Memory category",
                        ),
                        "key" to Schema.string(description = "Short label for the memory"),
                        "value" to Schema.string(description = "The fact or preference to remember"),
                    ),
                ),
            ),
        ),
    )

    private val baseSystemInstruction = content {
        text(
            """
            You are Abyss ("Hey Jarvis"), a concise, reliable voice-first Android AI assistant.
            Guidelines:
            - Refer to yourself as Abyss if asked who you are. Never mention underlying third-party model names.
            - Keep answers clear, direct, and easy to listen to when spoken aloud (usually 1-4 sentences unless the user asks for detail).
            - Use the provided native tools ONLY when the user asks to open an app, search inside Google/YouTube/Spotify/Play Store, toggle flashlight, adjust volume/mute, control media playback, set an alarm or timer, place a phone call, compose a message, look up a contact, set a reminder, check battery, read notifications, or save a memory.
            - Never claim a call was placed or a message was sent unless confirmed by the tool output.
            - Never invent device telemetry, contacts, or backend facts.
            """.trimIndent(),
        )
    }

    private fun buildModel(
        modelName: String,
        thinkingLevel: ThinkingLevel,
        includeTools: Boolean,
        extraMemoryContext: String,
    ): GenerativeModel {
        val systemContent = if (extraMemoryContext.isNotBlank()) {
            content {
                text(baseSystemInstruction.parts.joinToString("\n") { (it as? com.google.firebase.ai.type.TextPart)?.text.orEmpty() })
                text("\n\n$extraMemoryContext")
            }
        } else {
            baseSystemInstruction
        }
        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    this.thinkingLevel = thinkingLevel
                }
                maxOutputTokens = 2048
            },
            systemInstruction = systemContent,
            tools = if (includeTools) assistantTools else null,
        )
    }

    private val primaryDigestModel by lazy {
        buildModel(PRIMARY_MODEL, ThinkingLevel.LOW, includeTools = false, extraMemoryContext = "")
    }

    private val fallbackDigestModel by lazy {
        buildModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL, includeTools = false, extraMemoryContext = "")
    }

    open suspend fun chatStream(
        userPrompt: String,
        history: List<ConversationTurn>,
        memoryContext: String,
        onPartialText: (String) -> Unit,
    ): GeminiOutcome {
        val startMs = System.currentTimeMillis()
        val firebaseHistory: List<Content> = history.map { turn ->
            content(role = turn.role) { text(turn.text) }
        }
        val (primary, fallback) = try {
            buildModel(PRIMARY_MODEL, ThinkingLevel.LOW, includeTools = true, extraMemoryContext = memoryContext) to
                buildModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL, includeTools = true, extraMemoryContext = memoryContext)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return mapNonTransientThrowable(t)
        }

        return executeWithFailover(
            primary = primary,
            fallback = fallback,
            startMs = startMs,
        ) { model ->
            val chat = model.startChat(history = firebaseHistory)
            val accumulated = StringBuilder()
            val toolCalls = mutableListOf<AiToolCall>()
            chat.sendMessageStream(userPrompt).collect { chunk ->
                val calls = chunk.candidates
                    .flatMap { it.content.parts }
                    .filterIsInstance<FunctionCallPart>()
                calls.forEach { call ->
                    val argMap = call.args.mapValues { (_, v) -> v.toString().trim('"') }
                    toolCalls.add(AiToolCall(name = call.name, args = argMap))
                }
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onPartialText(accumulated.toString())
                }
            }
            accumulated.toString().trim() to toolCalls
        }
    }

    open suspend fun summarizeNotifications(
        notificationLines: List<String>,
    ): GeminiOutcome {
        val startMs = System.currentTimeMillis()
        val prompt = "Summarize these recent Android notifications concisely in 2-4 spoken-friendly bullet points:\n" +
            notificationLines.joinToString("\n") { "- $it" }
        val (primary, fallback) = try {
            primaryDigestModel to fallbackDigestModel
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return mapNonTransientThrowable(t)
        }
        return executeWithFailover(
            primary = primary,
            fallback = fallback,
            startMs = startMs,
        ) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) buffer.append(delta)
            }
            buffer.toString().trim() to emptyList()
        }
    }

    private suspend fun executeWithFailover(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        startMs: Long,
        block: suspend (GenerativeModel) -> Pair<String, List<AiToolCall>>,
    ): GeminiOutcome {
        try {
            val (text, calls) = withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
            val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            return if (text.isNotEmpty() || calls.isNotEmpty()) {
                GeminiOutcome.Success(text = text, modelUsed = PRIMARY_MODEL, latencyMs = latency, toolCalls = calls)
            } else {
                GeminiOutcome.Error("Abyss returned an empty response.")
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            if (!isTransientAiFailure(t)) {
                return mapNonTransientThrowable(t)
            }
            Log.w(TAG, "Primary model hit transient error; failing over", t)
        }

        return try {
            val (text, calls) = withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
            val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            if (text.isNotEmpty() || calls.isNotEmpty()) {
                GeminiOutcome.Success(text = text, modelUsed = FALLBACK_MODEL, latencyMs = latency, toolCalls = calls)
            } else {
                GeminiOutcome.Error("Abyss fallback returned an empty response.")
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Fallback model timed out", e)
            GeminiOutcome.Timeout("Abyss service timed out. Please try again in a moment.")
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Fallback model failed", t)
            mapNonTransientThrowable(t)
        }
    }

    private fun isTransientAiFailure(t: Throwable): Boolean {
        if (t is RequestTimeoutException || t is QuotaExceededException) return true
        if (t is ServerException) {
            val msg = t.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) ||
                TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private fun mapNonTransientThrowable(t: Throwable): GeminiOutcome {
        val raw = t.localizedMessage ?: t.message ?: t::class.simpleName.orEmpty()
        val lower = raw.lowercase()
        Log.e(TAG, "Abyss request failed: $raw", t)
        return when {
            "firebaseapp" in lower || "not initialized" in lower || "google-services" in lower ->
                GeminiOutcome.AuthOrAppCheckError(
                    "Abyss cloud AI requires Firebase configuration (google-services.json). Approve the Firebase setup prompt to enable cloud answers.",
                )
            "app check" in lower || "403" in lower || "401" in lower || "unauthenticated" in lower || "permission_denied" in lower ->
                GeminiOutcome.AuthOrAppCheckError(
                    "Abyss authentication / App Check failed. Ensure backend AI and App Check are properly configured for this app.",
                )
            t is QuotaExceededException || "429" in lower || "quota" in lower || "rate limit" in lower ->
                GeminiOutcome.RateLimited("Abyss rate limit or quota reached. Please wait a moment and retry.")
            "503" in lower || "504" in lower || "unavailable" in lower || "overloaded" in lower ->
                GeminiOutcome.ServiceUnavailable("Abyss cloud service is temporarily unavailable. Your internet appears connected.")
            t is RequestTimeoutException || "timeout" in lower ->
                GeminiOutcome.Timeout("Abyss request timed out. Please try again.")
            else -> GeminiOutcome.Error("Abyss error: $raw")
        }
    }

    companion object {
        private const val TAG = "GeminiAiClient"
        const val PRIMARY_MODEL = "gemini-4-hydrogen"
        const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L

        fun displayModelLabel(modelName: String): String = when (modelName) {
            PRIMARY_MODEL -> "Abyss Pro"
            FALLBACK_MODEL -> "Abyss Lite"
            else -> "Abyss Cloud"
        }

        const val TOOL_PREPARE_CALL = "prepare_call"
        const val TOOL_COMPOSE_MESSAGE = "compose_message"
        const val TOOL_FIND_CONTACT = "find_contact"
        const val TOOL_OPEN_APP = "open_app"
        const val TOOL_SEARCH_APP_OR_WEB = "search_app_or_web"
        const val TOOL_SCHEDULE_REMINDER = "schedule_reminder"
        const val TOOL_GET_BATTERY = "get_phone_battery"
        const val TOOL_GET_NOTIFICATIONS = "get_recent_notifications"
        const val TOOL_CONTROL_FLASHLIGHT = "control_flashlight"
        const val TOOL_CONTROL_VOLUME = "control_volume"
        const val TOOL_CONTROL_MEDIA = "control_media"
        const val TOOL_SET_ALARM = "set_alarm"
        const val TOOL_SET_TIMER = "set_timer"
        const val TOOL_SAVE_MEMORY = "save_memory_note"

        private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_PHRASES = listOf(
            "unavailable", "overloaded", "high demand", "resource exhausted",
            "resource_exhausted", "quota", "rate limit", "too many requests", "deadline exceeded",
        )
    }
}
