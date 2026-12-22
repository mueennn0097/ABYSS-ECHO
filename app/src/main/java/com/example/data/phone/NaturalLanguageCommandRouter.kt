package com.example.data.phone

enum class SearchPlatform(val displayName: String) {
    GOOGLE("Google"),
    YOUTUBE("YouTube"),
    SPOTIFY("Spotify"),
    PLAY_STORE("Play Store"),
}

sealed class PhoneCommand {
    data class Call(val contactQuery: String) : PhoneCommand()
    data class Sms(val contactQuery: String, val message: String) : PhoneCommand()
    data class FindContact(val query: String) : PhoneCommand()
    data class OpenApp(val appQuery: String) : PhoneCommand()
    data class Search(val platform: SearchPlatform, val query: String) : PhoneCommand()
    data class ReadNotifications(val appFilter: String? = null, val unreadOnly: Boolean = false) : PhoneCommand()
    object SummarizeNotifications : PhoneCommand()
    object DateTime : PhoneCommand()
    data class Remind(val delayMinutes: Long, val task: String) : PhoneCommand()
    data class Flashlight(val enabled: Boolean) : PhoneCommand()
    data class Volume(val action: VolumeAction) : PhoneCommand()
    data class Media(val action: MediaControlAction) : PhoneCommand()
    data class SetAlarm(val hour24: Int, val minute: Int, val label: String = "") : PhoneCommand()
    data class SetTimer(val durationSeconds: Int, val label: String = "") : PhoneCommand()
    object Battery : PhoneCommand()
    object StartVoice : PhoneCommand()
    object None : PhoneCommand()
}

object NaturalLanguageCommandRouter {

    private fun resolveSearchPlatform(rawTarget: String): SearchPlatform? {
        return when (rawTarget.trim().lowercase().removeSuffix(" app").trim()) {
            "google", "google search", "chrome", "google chrome", "browser", "web" -> SearchPlatform.GOOGLE
            "youtube", "you tube", "u tube", "u2", "yt", "youtube music", "yt music" -> SearchPlatform.YOUTUBE
            "spotify" -> SearchPlatform.SPOTIFY
            "play store", "google play", "google play store" -> SearchPlatform.PLAY_STORE
            else -> null
        }
    }

    private fun cleanSearchQuery(rawQuery: String): String {
        return rawQuery
            .trim()
            .trimStart(',', ':', '-')
            .trimEnd('.', '!', '?')
            .trim()
    }

    fun parse(input: String): PhoneCommand {
        val rawTrimmed = input.trim().trimEnd('.', '!', '?').trim()
        val trimmed = rawTrimmed
            .replace(Regex("^(?:please|can you|could you|would you)\\s+", RegexOption.IGNORE_CASE), "")
            .trim()
        val lower = trimmed.lowercase()

        // Battery Status
        if (lower.contains("battery") && (lower.contains("status") || lower.contains("level") || lower.contains("percentage") || lower.contains("phone"))) {
            return PhoneCommand.Battery
        }

        // Real-time local clock & date queries
        if (Regex(
                "^(?:what(?:'s|\\s+is)?\\s+(?:the\\s+)?(?:current\\s+)?time|tell\\s+me\\s+the\\s+time|time\\s+now|what\\s+time\\s+is\\s+it|what(?:'s|\\s+is)?\\s+(?:today'?s\\s+)?date|what\\s+day\\s+is\\s+(?:it|today)|current\\s+date\\s+and\\s+time)$",
                RegexOption.IGNORE_CASE,
            ).matches(trimmed)
        ) {
            return PhoneCommand.DateTime
        }

        // AI-powered notification summary (uses Abyss cloud AI when online)
        if (lower.contains("notification") && (lower.contains("summarize") || lower.contains("summary"))) {
            return PhoneCommand.SummarizeNotifications
        }

        // Real-time local notification reading (works offline and online, optional app filter)
        if (Regex(
                "^(?:read|check|show|get|what\\s+are|what's|any|do\\s+i\\s+have\\s+any|did\\s+i\\s+get\\s+any|latest|recent|unread|new)\\b.*\\b(?:notifications?|alerts?|unread\\s+messages?)\\b.*$",
                RegexOption.IGNORE_CASE,
            ).matches(trimmed) ||
            lower == "notifications" ||
            lower == "any new messages" ||
            lower == "did anyone message me"
        ) {
            val unreadOnly = lower.contains("unread") || lower.contains("new")
            val appFilterRegex = Regex(
                "\\b(?:from|on|in|for)\\s+([a-zA-Z0-9\\s]+?)\\s*(?:notifications?|alerts?|messages?)?$|\\b(?:read|check|show|any|latest|recent|unread|new)\\s+(?:my\\s+)?([a-zA-Z0-9]+)\\s+(?:notifications?|alerts?)\\b",
                RegexOption.IGNORE_CASE,
            )
            val appCandidate = appFilterRegex.find(trimmed)?.let { m ->
                (m.groupValues[1].ifBlank { m.groupValues[2] }).trim().lowercase()
            }?.takeIf { cand ->
                cand.isNotBlank() && cand !in setOf(
                    "my", "the", "recent", "latest", "new", "unread", "all", "any", "phone", "me", "real", "realtime", "real-time",
                )
            }
            return PhoneCommand.ReadNotifications(appFilter = appCandidate, unreadOnly = unreadOnly)
        }

        // Start voice
        if (lower == "start voice conversation" || lower == "voice mode" || lower == "open voice assistant") {
            return PhoneCommand.StartVoice
        }

        // Instant zero-prompt controls: Flashlight, Volume/Mute, Media, Alarms, Timers
        parseFlashlightCommand(trimmed)?.let { return it }
        parseVolumeCommand(trimmed)?.let { return it }
        parseMediaCommand(trimmed)?.let { return it }
        parseAlarmCommand(trimmed)?.let { return it }
        parseTimerCommand(trimmed)?.let { return it }

        // 1. Multi-step: "open <google/youtube/spotify/play store> and search [for] <query>"
        // Must run BEFORE generic openAppRegex so "open youtube and search lo-fi" is not treated as OpenApp.
        val openAndSearchRegex = Regex(
            "^(?:open|launch|start)\\s+(?:the\\s+)?(google\\s+play\\s+store|google\\s+play|play\\s+store|google\\s+search|google\\s+chrome|youtube\\s+music|you\\s+tube|u\\s+tube|yt\\s+music|google|chrome|browser|youtube|spotify|u2|yt)(?:\\s+app)?(?:\\s*,?\\s*(?:and|then|to)?\\s*(?:search(?:\\s+(?:for|about))?|find|look\\s+up|watch|play)\\s+)(.+)$",
            RegexOption.IGNORE_CASE,
        )
        openAndSearchRegex.find(trimmed)?.let { m ->
            val platform = resolveSearchPlatform(m.groupValues[1])
            val query = cleanSearchQuery(m.groupValues[2])
            if (platform != null && query.isNotEmpty()) {
                return PhoneCommand.Search(platform, query)
            }
        }

        // 2. "search <query> on|in <platform>"
        val searchOnPlatformRegex = Regex(
            "^(?:search(?:\\s+(?:for|about))?|look\\s+up|find)\\s+(.+?)\\s+(?:on|in)\\s+(google\\s+play\\s+store|google\\s+play|play\\s+store|google\\s+search|google\\s+chrome|youtube\\s+music|you\\s+tube|u\\s+tube|yt\\s+music|google|chrome|browser|youtube|spotify|u2|yt)(?:\\s+app)?$",
            RegexOption.IGNORE_CASE,
        )
        searchOnPlatformRegex.find(trimmed)?.let { m ->
            val query = cleanSearchQuery(m.groupValues[1])
            val platform = resolveSearchPlatform(m.groupValues[2])
            if (platform != null && query.isNotEmpty()) {
                return PhoneCommand.Search(platform, query)
            }
        }

        // 3. "search on|in <platform> [for] <query>" or "search <platform> [for] <query>"
        val searchPlatformFirstRegex = Regex(
            "^(?:search|look\\s+up)(?:\\s+(?:on|in))?\\s+(google\\s+play\\s+store|google\\s+play|play\\s+store|google\\s+search|google\\s+chrome|youtube\\s+music|you\\s+tube|u\\s+tube|yt\\s+music|google|chrome|browser|youtube|spotify|u2|yt)(?:\\s+(?:for|about))?\\s+(.+)$",
            RegexOption.IGNORE_CASE,
        )
        searchPlatformFirstRegex.find(trimmed)?.let { m ->
            val platform = resolveSearchPlatform(m.groupValues[1])
            val query = cleanSearchQuery(m.groupValues[2])
            if (platform != null && query.isNotEmpty()) {
                return PhoneCommand.Search(platform, query)
            }
        }

        // 4. Direct shorthand: "google <query>", "youtube <query>", or "search [for] <query>"
        val directPlatformSearchRegex = Regex(
            "^(google|youtube|you\\s+tube)\\s+(?:for\\s+|about\\s+)?(.+)$",
            RegexOption.IGNORE_CASE,
        )
        directPlatformSearchRegex.find(trimmed)?.let { m ->
            val platform = resolveSearchPlatform(m.groupValues[1])
            val query = cleanSearchQuery(m.groupValues[2])
            if (platform != null && query.isNotEmpty() && !query.equals("app", ignoreCase = true)) {
                return PhoneCommand.Search(platform, query)
            }
        }

        val genericSearchRegex = Regex(
            "^(?:search|web\\s+search|look\\s+up\\s+online)(?:\\s+(?:for|about))?\\s+(.+)$",
            RegexOption.IGNORE_CASE,
        )
        genericSearchRegex.find(trimmed)?.let { m ->
            val query = cleanSearchQuery(m.groupValues[1])
            if (query.isNotEmpty() &&
                !query.startsWith("contact ", ignoreCase = true) &&
                !query.equals("contact", ignoreCase = true)
            ) {
                return PhoneCommand.Search(SearchPlatform.GOOGLE, query)
            }
        }

        // Open/launch installed app or system screen: "open youtube", "launch spotify", "open settings"
        val openAppRegex = Regex(
            "^(?:open|launch|start)\\s+(?:the\\s+)?(.+?)(?:\\s+app)?$",
            RegexOption.IGNORE_CASE,
        )
        val openMatch = openAppRegex.find(trimmed)
        if (openMatch != null) {
            val target = openMatch.groupValues[1].trim()
            if (target.isNotEmpty() &&
                !target.equals("voice assistant", ignoreCase = true) &&
                !target.equals("voice mode", ignoreCase = true) &&
                !target.equals("voice conversation", ignoreCase = true)
            ) {
                return PhoneCommand.OpenApp(target)
            }
        }

        // Call command: "call rahul", "call +1234567890", "make a call to alex"
        val callRegex = Regex("^(?:call|dial|make a call to|phone)\\s+([a-zA-Z0-9+\\s\\-()]+)$", RegexOption.IGNORE_CASE)
        val callMatch = callRegex.find(trimmed)
        if (callMatch != null) {
            val contact = callMatch.groupValues[1].trim()
            if (contact.isNotEmpty()) {
                return PhoneCommand.Call(contact)
            }
        }

        // SMS/message command WITH explicit connector (supports multi-word contact names)
        // e.g. "message Alex Morgan saying running late", "send sms to Rahul that I'll be there"
        val smsExplicitRegex = Regex(
            "^(?:send an? (?:sms|message|text) to|send (?:sms|message|text) to|message|text|sms)\\s+([a-zA-Z0-9+\\s\\-()]+?)(?:\\s+(?:saying|that|with message)|\\s*:)\\s+(.+)$",
            RegexOption.IGNORE_CASE,
        )
        val smsExplicitMatch = smsExplicitRegex.find(trimmed)
        if (smsExplicitMatch != null) {
            val contact = smsExplicitMatch.groupValues[1].trim()
            val msg = smsExplicitMatch.groupValues[2].trim()
            if (contact.isNotEmpty()) {
                return PhoneCommand.Sms(contact, msg)
            }
        }

        // SMS/message command without connector for single-word contact: "text Rahul running late"
        val smsShortRegex = Regex(
            "^(?:send an? (?:sms|message|text) to|send (?:sms|message|text) to|message|text|sms)\\s+([a-zA-Z0-9+\\-()]+)\\s+(.+)$",
            RegexOption.IGNORE_CASE,
        )
        val smsShortMatch = smsShortRegex.find(trimmed)
        if (smsShortMatch != null) {
            val contact = smsShortMatch.groupValues[1].trim()
            val msg = smsShortMatch.groupValues[2].trim()
            if (contact.isNotEmpty()) {
                return PhoneCommand.Sms(contact, msg)
            }
        }

        // Compose-only message request: "message Rahul"
        val smsOnlyRecipientRegex = Regex(
            "^(?:send an? (?:sms|message|text) to|send (?:sms|message|text) to|message|text|sms)\\s+([a-zA-Z0-9+\\s\\-()]+)$",
            RegexOption.IGNORE_CASE,
        )
        val smsRecipientMatch = smsOnlyRecipientRegex.find(trimmed)
        if (smsRecipientMatch != null) {
            val contact = smsRecipientMatch.groupValues[1].trim()
            if (contact.isNotEmpty()) {
                return PhoneCommand.Sms(contact, "")
            }
        }

        // Find contact command: "find contact rahul", "search contact alex", "look up sarah"
        val findRegex = Regex("^(?:find contact|search contact|look up contact|look up)\\s+([a-zA-Z0-9+\\s\\-()]+)$", RegexOption.IGNORE_CASE)
        val findMatch = findRegex.find(trimmed)
        if (findMatch != null) {
            val query = findMatch.groupValues[1].trim()
            if (query.isNotEmpty()) {
                return PhoneCommand.FindContact(query)
            }
        }

        // Remind command: "remind me in 10 minutes to buy milk"
        val remindRegex = Regex("^(?:remind me in|set a reminder for)\\s+(\\d+)\\s*(?:minutes|minute|mins|min|hours|hour|hrs|hr)?\\s*(?:to|for)?\\s*(.+)$", RegexOption.IGNORE_CASE)
        val remindMatch = remindRegex.find(trimmed)
        if (remindMatch != null) {
            val value = remindMatch.groupValues[1].toLongOrNull() ?: 5L
            val isHours = Regex("\\b(?:hours|hour|hrs|hr)\\b", RegexOption.IGNORE_CASE).containsMatchIn(remindMatch.value)
            val mins = if (isHours) (value * 60L) else value
            val rawTask = remindMatch.groupValues[2].trim()
            val task = when {
                rawTask.startsWith("to ", ignoreCase = true) -> rawTask.substring(3).trim()
                rawTask.startsWith("for ", ignoreCase = true) -> rawTask.substring(4).trim()
                else -> rawTask
            }
            return PhoneCommand.Remind(mins.coerceAtLeast(1L), task.ifEmpty { "Reminder" })
        }

        val remindLaterRegex = Regex("^remind me(?:\\s+later)?\\s+to\\s+(.+)$", RegexOption.IGNORE_CASE)
        val remindLaterMatch = remindLaterRegex.find(trimmed)
        if (remindLaterMatch != null) {
            val task = remindLaterMatch.groupValues[1].trim()
            return PhoneCommand.Remind(15L, task.ifEmpty { "Reminder" })
        }

        return PhoneCommand.None
    }

    private fun parseFlashlightCommand(trimmed: String): PhoneCommand.Flashlight? {
        val lower = trimmed.lowercase()
        val onRegex = Regex(
            "^(?:turn\\s+on|switch\\s+on|enable|activate|open|start)\\s+(?:the\\s+)?(?:flashlight|torch|flash\\s+light)$|^(?:flashlight|torch|flash\\s+light)\\s+on$",
        )
        if (onRegex.matches(lower)) {
            return PhoneCommand.Flashlight(enabled = true)
        }
        val offRegex = Regex(
            "^(?:turn\\s+off|switch\\s+off|disable|deactivate|close|stop|shut\\s+off)\\s+(?:the\\s+)?(?:flashlight|torch|flash\\s+light)$|^(?:flashlight|torch|flash\\s+light)\\s+off$",
        )
        if (offRegex.matches(lower)) {
            return PhoneCommand.Flashlight(enabled = false)
        }
        return null
    }

    private fun parseVolumeCommand(trimmed: String): PhoneCommand.Volume? {
        val lower = trimmed.lowercase()
        val muteRegex = Regex(
            "^(?:mute|mute\\s+(?:the\\s+)?(?:volume|media|audio|sound|music|phone)|silence(?:\\s+(?:the\\s+)?(?:media|audio|sound|volume))?|turn\\s+off\\s+(?:the\\s+)?sound)$",
        )
        if (muteRegex.matches(lower)) {
            return PhoneCommand.Volume(VolumeAction.Mute)
        }
        val unmuteRegex = Regex(
            "^(?:unmute|unmute\\s+(?:the\\s+)?(?:volume|media|audio|sound|music|phone)|turn\\s+(?:the\\s+)?sound\\s+(?:back\\s+)?on|restore\\s+(?:the\\s+)?(?:volume|sound))$",
        )
        if (unmuteRegex.matches(lower)) {
            return PhoneCommand.Volume(VolumeAction.Unmute)
        }
        val maxVolRegex = Regex(
            "^(?:max|maximum|full)\\s+volume$|^set\\s+(?:the\\s+)?volume\\s+(?:to\\s+)?(?:max|maximum|full)$|^turn\\s+(?:the\\s+)?volume\\s+(?:all\\s+the\\s+way\\s+)?up\\s+to\\s+max$",
        )
        if (maxVolRegex.matches(lower)) {
            return PhoneCommand.Volume(VolumeAction.SetPercent(100))
        }
        val setPercentRegex = Regex(
            "^(?:set|change|put|turn)?\\s*(?:the\\s+)?(?:media\\s+)?volume\\s+(?:to|at)?\\s*(\\d{1,3})\\s*(?:%|percent|per\\s+cent)?$",
        )
        setPercentRegex.find(lower)?.let { m ->
            val pct = m.groupValues[1].toIntOrNull()
            if (pct != null && pct in 0..100) {
                return PhoneCommand.Volume(VolumeAction.SetPercent(pct))
            }
        }
        val upRegex = Regex(
            "^(?:volume\\s+up|turn\\s+up\\s+(?:the\\s+)?(?:volume|sound|music|media)|turn\\s+(?:the\\s+)?(?:volume|sound|music|media)\\s+up|increase\\s+(?:the\\s+)?volume|raise\\s+(?:the\\s+)?volume|louder|make\\s+it\\s+louder)$",
        )
        if (upRegex.matches(lower)) {
            return PhoneCommand.Volume(VolumeAction.Up)
        }
        val downRegex = Regex(
            "^(?:volume\\s+down|turn\\s+down\\s+(?:the\\s+)?(?:volume|sound|music|media)|turn\\s+(?:the\\s+)?(?:volume|sound|music|media)\\s+down|decrease\\s+(?:the\\s+)?volume|lower\\s+(?:the\\s+)?volume|quieter|softer|make\\s+it\\s+(?:quieter|softer))$",
        )
        if (downRegex.matches(lower)) {
            return PhoneCommand.Volume(VolumeAction.Down)
        }
        return null
    }

    private fun parseMediaCommand(trimmed: String): PhoneCommand.Media? {
        val lower = trimmed.lowercase()
        val playRegex = Regex(
            "^(?:play|resume|continue)(?:\\s+(?:the\\s+)?(?:music|song|track|audio|media|playback|video))?$|^unpause(?:\\s+(?:the\\s+)?(?:music|song|track|audio|media|video))?$",
        )
        if (playRegex.matches(lower)) {
            return PhoneCommand.Media(MediaControlAction.PLAY)
        }
        val pauseRegex = Regex(
            "^(?:pause|stop)(?:\\s+(?:the\\s+)?(?:music|song|track|audio|media|playback|video))?$",
        )
        if (pauseRegex.matches(lower) && lower != "stop") {
            return PhoneCommand.Media(MediaControlAction.PAUSE)
        }
        val toggleRegex = Regex("^(?:play\\s*/?\\s*pause|toggle\\s+(?:the\\s+)?(?:music|media|playback))$")
        if (toggleRegex.matches(lower)) {
            return PhoneCommand.Media(MediaControlAction.PLAY_PAUSE)
        }
        val nextRegex = Regex(
            "^(?:next(?:\\s+(?:song|track|music|video))?|skip(?:\\s+(?:this\\s+)?(?:song|track|music|video))?|play\\s+(?:the\\s+)?next\\s+(?:song|track|video))$",
        )
        if (nextRegex.matches(lower)) {
            return PhoneCommand.Media(MediaControlAction.NEXT)
        }
        val prevRegex = Regex(
            "^(?:previous|prev)(?:\\s+(?:song|track|music|video))?$|^last\\s+(?:song|track)$|^go\\s+back\\s+(?:a\\s+)?(?:song|track)$|^play\\s+(?:the\\s+)?(?:previous|last)\\s+(?:song|track|video)$",
        )
        if (prevRegex.matches(lower)) {
            return PhoneCommand.Media(MediaControlAction.PREVIOUS)
        }
        return null
    }

    private fun parseAlarmCommand(trimmed: String): PhoneCommand.SetAlarm? {
        val regex = Regex(
            "^(?:set\\s+(?:an?\\s+)?alarm(?:\\s+(?:for|at))?|alarm(?:\\s+(?:for|at))?|wake\\s+me\\s+up(?:\\s+at|\\s+for)?)\\s+(\\d{1,2})(?:(?::|\\s+)(\\d{2}))?\\s*(a\\.?m\\.?|p\\.?m\\.?)?(?:\\s+(?:called|named|labeled|labelled|for)\\s+(.+))?$",
            RegexOption.IGNORE_CASE,
        )
        val m = regex.find(trimmed) ?: return null
        val rawHour = m.groupValues[1].toIntOrNull() ?: return null
        val minute = m.groupValues[2].takeIf { it.isNotBlank() }?.toIntOrNull() ?: 0
        val meridiem = m.groupValues[3].lowercase().replace(".", "")
        val label = m.groupValues[4].trim().trimEnd('.', '!', '?')

        if (minute !in 0..59) return null
        val hour24 = when (meridiem) {
            "am" -> {
                if (rawHour !in 1..12) return null
                if (rawHour == 12) 0 else rawHour
            }
            "pm" -> {
                if (rawHour !in 1..12) return null
                if (rawHour == 12) 12 else rawHour + 12
            }
            else -> {
                if (rawHour !in 0..23) return null
                rawHour
            }
        }
        return PhoneCommand.SetAlarm(hour24 = hour24, minute = minute, label = label)
    }

    private fun parseTimerCommand(trimmed: String): PhoneCommand.SetTimer? {
        val timerPrefix = Regex(
            "^(?:set|start|create)?\\s*(?:a\\s+)?timer(?:\\s+for)?\\s+(.+)$|^countdown(?:\\s+for)?\\s+(.+)$",
            RegexOption.IGNORE_CASE,
        )
        val reversedTimer = Regex(
            "^(?:(?:set|start)\\s+)?(?:a\\s+)?(\\d+\\s*(?:hours?|hrs?|hr|h|minutes?|mins?|min|m|seconds?|secs?|sec|s)(?:\\s+(?:and\\s+)?\\d+\\s*(?:minutes?|mins?|min|m|seconds?|secs?|sec|s))*)\\s+timer(?:\\s+(?:for|called|named|labeled|labelled)\\s+(.+))?$",
            RegexOption.IGNORE_CASE,
        )

        val (durationChunk, trailingLabel) = when {
            reversedTimer.find(trimmed) != null -> {
                val m = reversedTimer.find(trimmed)!!
                m.groupValues[1] to m.groupValues[2].trim()
            }
            timerPrefix.find(trimmed) != null -> {
                val m = timerPrefix.find(trimmed)!!
                val body = m.groupValues[1].ifBlank { m.groupValues[2] }.trim()
                val labelSplit = Regex(
                    "^(.+?)\\s+(?:called|named|labeled|labelled|for)\\s+(.+)$",
                    RegexOption.IGNORE_CASE,
                ).find(body)
                if (labelSplit != null) {
                    labelSplit.groupValues[1].trim() to labelSplit.groupValues[2].trim()
                } else {
                    body to ""
                }
            }
            else -> return null
        }

        val totalSeconds = parseDurationSeconds(durationChunk)
        if (totalSeconds <= 0) return null
        return PhoneCommand.SetTimer(
            durationSeconds = totalSeconds,
            label = trailingLabel.trimEnd('.', '!', '?').trim(),
        )
    }

    private fun parseDurationSeconds(input: String): Int {
        val lower = input.trim().lowercase()
        if (lower == "half an hour" || lower == "half hour") return 1800
        if (lower == "a minute" || lower == "one minute") return 60
        if (lower == "an hour" || lower == "one hour") return 3600

        val unitRegex = Regex(
            "(\\d+)\\s*(hours?|hrs?|hr|h|minutes?|mins?|min|m|seconds?|secs?|sec|s)\\b",
        )
        val matches = unitRegex.findAll(lower).toList()
        if (matches.isEmpty()) return 0

        // Reject if leftover non-connector words remain so "timer for 5 apples" doesn't match
        val stripped = unitRegex.replace(lower, "").replace(Regex("(?:\\band\\b|,)+"), "").trim()
        if (stripped.isNotEmpty()) return 0

        var total = 0
        for (m in matches) {
            val value = m.groupValues[1].toIntOrNull() ?: continue
            val unit = m.groupValues[2]
            total += when {
                unit.startsWith("h") -> value * 3600
                unit.startsWith("m") -> value * 60
                unit.startsWith("s") -> value
                else -> 0
            }
        }
        return total
    }
}
