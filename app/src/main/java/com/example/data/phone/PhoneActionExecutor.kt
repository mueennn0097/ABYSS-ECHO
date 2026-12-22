package com.example.data.phone

import android.Manifest
import android.annotation.SuppressLint
import android.app.SearchManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.example.domain.validation.DestinationValidator
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URLEncoder
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

sealed class VolumeAction {
    object Up : VolumeAction()
    object Down : VolumeAction()
    object Mute : VolumeAction()
    object Unmute : VolumeAction()
    data class SetPercent(val percent: Int) : VolumeAction()
}

enum class MediaControlAction(val keyCode: Int, val label: String) {
    PLAY(KeyEvent.KEYCODE_MEDIA_PLAY, "Resuming media"),
    PAUSE(KeyEvent.KEYCODE_MEDIA_PAUSE, "Pausing media"),
    PLAY_PAUSE(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "Toggling playback"),
    NEXT(KeyEvent.KEYCODE_MEDIA_NEXT, "Skipping to next track"),
    PREVIOUS(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Going to previous track"),
}

data class BatteryInfo(
    val levelPercent: Int?,
    val isCharging: Boolean,
    val chargingSource: String,
) {
    fun formatSummary(): String = if (levelPercent != null) {
        "$levelPercent% · $chargingSource"
    } else {
        "Unavailable"
    }
}

@Singleton
class PhoneActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val _batteryState = MutableStateFlow(readBatteryInfo())
    val batteryState: StateFlow<BatteryInfo> = _batteryState.asStateFlow()

    private var batteryReceiverRegistered = false
    @Volatile
    private var cachedLauncherApps: List<Triple<String, String, String>> = emptyList()
    @Volatile
    private var launcherCacheTimestampMs: Long = 0L

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val info = intent?.let(::parseBatteryIntent) ?: readBatteryInfo()
            _batteryState.value = info
        }
    }

    init {
        registerBatteryObserver()
    }

    fun isNotificationAccessGranted(): Boolean {
        return com.example.data.service.CompanionNotificationListenerService.isNotificationAccessGranted(context)
    }

    private fun registerBatteryObserver() {
        if (batteryReceiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            }
            val sticky = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(batteryReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(batteryReceiver, filter)
            }
            batteryReceiverRegistered = true
            sticky?.let { _batteryState.value = parseBatteryIntent(it) }
        } catch (_: Exception) {
            batteryReceiverRegistered = false
        }
    }

    fun hasCallPhonePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE,
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun placeCallOrDial(phoneNumber: String, preferDirectCall: Boolean): Pair<Boolean, String> {
        val cleanNumber = phoneNumber.trim()
        if (!DestinationValidator.isSafeDialDestination(cleanNumber)) {
            return false to "Invalid destination number '$cleanNumber'. Aborted before calling."
        }
        if (preferDirectCall && hasCallPhonePermission()) {
            val telUri = Uri.parse("tel:${Uri.encode(cleanNumber)}")
            // When triggered from a background wake session, use TelecomManager.placeCall directly
            // so Android's Background Activity Launch restriction does not silently drop ACTION_CALL.
            if (!com.example.data.service.CompanionForegroundService.isAppForeground.get()) {
                val placedHeadless = try {
                    val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                    if (tm != null) {
                        tm.placeCall(telUri, Bundle())
                        true
                    } else {
                        false
                    }
                } catch (_: Exception) {
                    false
                }
                if (placedHeadless) {
                    return true to "Calling $cleanNumber via Android Telecom."
                }
            }
            return try {
                val intent = Intent(Intent.ACTION_CALL).apply {
                    data = telUri
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true to "Calling $cleanNumber via Android Phone."
            } catch (_: SecurityException) {
                launchDialer(cleanNumber)
            } catch (ex: Exception) {
                val placedViaTelecom = try {
                    val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                    if (tm != null) {
                        tm.placeCall(telUri, Bundle())
                        true
                    } else {
                        false
                    }
                } catch (_: Exception) {
                    false
                }
                if (placedViaTelecom) {
                    true to "Calling $cleanNumber via Android Telecom."
                } else {
                    launchDialer(cleanNumber)
                }
            }
        }
        return launchDialer(cleanNumber)
    }

    fun launchDialer(phoneNumber: String): Pair<Boolean, String> {
        val cleanNumber = phoneNumber.trim()
        if (!DestinationValidator.isSafeDialDestination(cleanNumber)) {
            return false to "Invalid destination number '$cleanNumber'. Aborted before launching dialer."
        }
        return try {
            val intent = Intent(Intent.ACTION_DIAL).apply {
                data = Uri.parse("tel:${Uri.encode(cleanNumber)}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to "Opened Android Phone Dialer with $cleanNumber. Tap Call to dial."
        } catch (ex: Exception) {
            false to "Failed to open Phone Dialer: ${ex.message ?: "dialer app not found"}"
        }
    }

    fun launchSmsComposer(phoneNumber: String, messageBody: String): Pair<Boolean, String> {
        val cleanNumber = phoneNumber.trim()
        if (!DestinationValidator.isSafeDialDestination(cleanNumber)) {
            return false to "Invalid SMS recipient number '$cleanNumber'. Aborted before opening composer."
        }
        return try {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("smsto:${Uri.encode(cleanNumber)}")
                putExtra("sms_body", messageBody)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to "Opened messaging app with recipient $cleanNumber and drafted message. Tap Send to send — message has NOT been sent yet."
        } catch (ex: Exception) {
            false to "Failed to open SMS composer: ${ex.message ?: "SMS app not available"}"
        }
    }

    fun launchWhatsApp(phoneNumber: String, messageBody: String): Pair<Boolean, String> {
        val digitsOnly = phoneNumber.filter { it.isDigit() }
        if (digitsOnly.length < 7) {
            return false to "Invalid phone number format for WhatsApp ($phoneNumber)."
        }
        return try {
            val encodedMessage = URLEncoder.encode(messageBody, "UTF-8")
            val uri = Uri.parse("https://api.whatsapp.com/send?phone=$digitsOnly&text=$encodedMessage")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.whatsapp")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pm = context.packageManager
            if (intent.resolveActivity(pm) != null) {
                context.startActivity(intent)
                true to "Opened WhatsApp with recipient $phoneNumber and drafted message. Tap Send to send."
            } else {
                val webIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(webIntent)
                true to "WhatsApp app not detected; opened WhatsApp Web for $phoneNumber."
            }
        } catch (ex: Exception) {
            false to "Failed to open WhatsApp: ${ex.message ?: "intent error"}"
        }
    }

    fun launchApp(appQuery: String): Pair<Boolean, String> {
        val normalized = appQuery
            .trim()
            .trimEnd('.', '!', '?')
            .lowercase()
            .removePrefix("the ")
            .removePrefix("app ")
            .removeSuffix(" app")
            .trim()
        if (normalized.isEmpty()) {
            return false to "Tell me which app you want to open."
        }

        // 1. Direct system & well-known Android intents
        val directIntent: Pair<String, Intent>? = when (normalized) {
            "settings", "system settings" -> "Settings" to Intent(Settings.ACTION_SETTINGS)
            "bluetooth", "bluetooth settings" -> "Bluetooth Settings" to Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "wifi", "wi-fi", "wifi settings", "wi-fi settings" -> "Wi-Fi Settings" to Intent(Settings.ACTION_WIFI_SETTINGS)
            "camera" -> "Camera" to Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "phone", "dialer" -> "Phone" to Intent(Intent.ACTION_DIAL)
            "contacts" -> "Contacts" to Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)
            "clock", "alarm", "alarms" -> "Clock" to Intent(AlarmClock.ACTION_SHOW_ALARMS)
            "messages", "sms" -> "Messages" to Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)
            "calculator" -> "Calculator" to Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
            "calendar" -> "Calendar" to Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
            else -> null
        }
        if (directIntent != null) {
            val (label, intent) = directIntent
            if (tryStartActivity(intent)) {
                return true to "Opening $label."
            }
        }

        // 2. Known popular package aliases
        val pm = context.packageManager
        val knownPackage = KNOWN_APP_PACKAGES[normalized]
        if (knownPackage != null) {
            val launch = pm.getLaunchIntentForPackage(knownPackage)
            if (launch != null && tryStartActivity(launch)) {
                val appLabel = runCatching {
                    val info = pm.getApplicationInfo(knownPackage, 0)
                    pm.getApplicationLabel(info).toString()
                }.getOrElse { appQuery.trim() }
                return true to "Opening $appLabel."
            }
        }

        // 3. Query launcher apps with a 60s in-memory index to avoid repeated PackageManager IPC scans
        val now = System.currentTimeMillis()
        val installed = if (cachedLauncherApps.isNotEmpty() && (now - launcherCacheTimestampMs) < 60_000L) {
            cachedLauncherApps
        } else {
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = try {
                pm.queryIntentActivities(launcherIntent, 0)
            } catch (_: Throwable) {
                emptyList()
            }
            resolved.mapNotNull { info ->
                val label = info.loadLabel(pm).toString().trim()
                if (label.isEmpty()) null else Triple(label, info.activityInfo.packageName, info.activityInfo.name)
            }.also {
                cachedLauncherApps = it
                launcherCacheTimestampMs = now
            }
        }

        val bestMatch = installed
            .mapNotNull { (label, pkg, cls) ->
                val lowerLabel = label.lowercase()
                val score = when {
                    lowerLabel == normalized -> 3
                    lowerLabel.startsWith(normalized) -> 2
                    lowerLabel.contains(normalized) || normalized.contains(lowerLabel) -> 1
                    else -> 0
                }
                if (score > 0) Triple(score, label, pkg to cls) else null
            }
            .sortedWith(compareByDescending<Triple<Int, String, Pair<String, String>>> { it.first }.thenBy { it.second.length })
            .firstOrNull()

        if (bestMatch != null) {
            val (_, label, comp) = bestMatch
            val (pkg, cls) = comp
            val launch = pm.getLaunchIntentForPackage(pkg) ?: Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = ComponentName(pkg, cls)
            }
            if (tryStartActivity(launch)) {
                return true to "Opening $label."
            }
        }

        // 4. Safe web fallback for YouTube / Google if native app is absent
        if (normalized in setOf("youtube", "you tube", "u tube", "u2")) {
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://m.youtube.com"))
            if (tryStartActivity(webIntent)) {
                return true to "YouTube app not installed; opened YouTube in browser."
            }
        }
        if (normalized in setOf("google", "google search")) {
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com"))
            if (tryStartActivity(webIntent)) {
                return true to "Opened Google in browser."
            }
        }

        return false to "I couldn't find \"$appQuery\" installed on this device."
    }

    fun executeSearch(platform: SearchPlatform, query: String): Pair<Boolean, String> {
        val cleanQuery = query.trim().trimEnd('.', '!', '?').trim()
        if (cleanQuery.isEmpty()) {
            val fallbackApp = when (platform) {
                SearchPlatform.GOOGLE -> "google"
                SearchPlatform.YOUTUBE -> "youtube"
                SearchPlatform.SPOTIFY -> "spotify"
                SearchPlatform.PLAY_STORE -> "play store"
            }
            return launchApp(fallbackApp)
        }

        val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
        val pm = context.packageManager

        return when (platform) {
            SearchPlatform.GOOGLE -> {
                val googleSearchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                    putExtra(SearchManager.QUERY, cleanQuery)
                    setPackage("com.google.android.googlequicksearchbox")
                }
                if (googleSearchIntent.resolveActivity(pm) != null && tryStartActivity(googleSearchIntent)) {
                    true to "Searching Google for \"$cleanQuery\"."
                } else {
                    val webIntent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/search?q=$encoded"),
                    )
                    if (tryStartActivity(webIntent)) {
                        true to "Searching Google for \"$cleanQuery\"."
                    } else {
                        val genericWebSearch = Intent(Intent.ACTION_WEB_SEARCH).apply {
                            putExtra(SearchManager.QUERY, cleanQuery)
                        }
                        if (tryStartActivity(genericWebSearch)) {
                            true to "Searching Google for \"$cleanQuery\"."
                        } else {
                            false to "Unable to open Google Search on this device."
                        }
                    }
                }
            }
            SearchPlatform.YOUTUBE -> {
                val youtubeSearchUri = Uri.parse("https://www.youtube.com/results?search_query=$encoded")
                val ytAppResultsIntent = Intent(Intent.ACTION_VIEW, youtubeSearchUri).apply {
                    setPackage("com.google.android.youtube")
                }
                val ytAppSearchIntent = Intent(Intent.ACTION_SEARCH).apply {
                    setPackage("com.google.android.youtube")
                    putExtra("query", cleanQuery)
                }
                when {
                    ytAppResultsIntent.resolveActivity(pm) != null && tryStartActivity(ytAppResultsIntent) ->
                        true to "Searching YouTube for \"$cleanQuery\"."
                    ytAppSearchIntent.resolveActivity(pm) != null && tryStartActivity(ytAppSearchIntent) ->
                        true to "Searching YouTube for \"$cleanQuery\"."
                    tryStartActivity(Intent(Intent.ACTION_VIEW, youtubeSearchUri)) ->
                        true to "Searching YouTube in browser for \"$cleanQuery\"."
                    else ->
                        false to "Unable to open YouTube search on this device."
                }
            }
            SearchPlatform.SPOTIFY -> {
                val spotifyUriIntent = Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:$encoded")).apply {
                    setPackage("com.spotify.music")
                }
                val spotifyMediaIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                    setPackage("com.spotify.music")
                    putExtra(SearchManager.QUERY, cleanQuery)
                }
                val spotifyWebIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://open.spotify.com/search/$encoded"),
                )
                when {
                    spotifyUriIntent.resolveActivity(pm) != null && tryStartActivity(spotifyUriIntent) ->
                        true to "Searching Spotify for \"$cleanQuery\"."
                    spotifyMediaIntent.resolveActivity(pm) != null && tryStartActivity(spotifyMediaIntent) ->
                        true to "Searching Spotify for \"$cleanQuery\"."
                    tryStartActivity(spotifyWebIntent) ->
                        true to "Searching Spotify in browser for \"$cleanQuery\"."
                    else ->
                        false to "Unable to open Spotify search on this device."
                }
            }
            SearchPlatform.PLAY_STORE -> {
                val marketIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("market://search?q=$encoded&c=apps"),
                ).apply {
                    setPackage("com.android.vending")
                }
                val webPlayIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/search?q=$encoded&c=apps"),
                )
                when {
                    marketIntent.resolveActivity(pm) != null && tryStartActivity(marketIntent) ->
                        true to "Searching Play Store for \"$cleanQuery\"."
                    tryStartActivity(webPlayIntent) ->
                        true to "Searching Play Store in browser for \"$cleanQuery\"."
                    else ->
                        false to "Unable to open Play Store search on this device."
                }
            }
        }
    }

    fun setFlashlight(enabled: Boolean): Pair<Boolean, String> {
        return try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return false to "Flashlight service is unavailable on this device."
            val torchCameraId = cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val isBack = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                hasFlash && isBack
            } ?: cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (torchCameraId == null) {
                return false to "No flashlight hardware found on this device."
            }
            cameraManager.setTorchMode(torchCameraId, enabled)
            true to if (enabled) "Flashlight turned on." else "Flashlight turned off."
        } catch (ex: Exception) {
            false to "Couldn't toggle flashlight: ${ex.message ?: "unavailable"}."
        }
    }

    fun adjustVolume(action: VolumeAction): Pair<Boolean, String> {
        return try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return false to "Audio control is unavailable on this device."
            val stream = AudioManager.STREAM_MUSIC
            val maxVol = audioManager.getStreamMaxVolume(stream).coerceAtLeast(1)
            when (action) {
                VolumeAction.Up -> {
                    audioManager.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    val pct = (audioManager.getStreamVolume(stream) * 100) / maxVol
                    true to "Volume up ($pct%)."
                }
                VolumeAction.Down -> {
                    audioManager.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    val pct = (audioManager.getStreamVolume(stream) * 100) / maxVol
                    true to "Volume down ($pct%)."
                }
                VolumeAction.Mute -> {
                    audioManager.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                    true to "Media muted."
                }
                VolumeAction.Unmute -> {
                    audioManager.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                    val pct = (audioManager.getStreamVolume(stream) * 100) / maxVol
                    true to "Media unmuted ($pct%)."
                }
                is VolumeAction.SetPercent -> {
                    val clamped = action.percent.coerceIn(0, 100)
                    val target = ((clamped / 100f) * maxVol).toInt().coerceIn(0, maxVol)
                    audioManager.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
                    true to "Volume set to $clamped%."
                }
            }
        } catch (ex: Exception) {
            false to "Couldn't adjust volume: ${ex.message ?: "blocked"}."
        }
    }

    fun sendMediaCommand(action: MediaControlAction): Pair<Boolean, String> {
        return try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return false to "Media controls are unavailable on this device."
            val eventTime = SystemClock.uptimeMillis()
            val downEvent = KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, action.keyCode, 0)
            val upEvent = KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, action.keyCode, 0)
            audioManager.dispatchMediaKeyEvent(downEvent)
            audioManager.dispatchMediaKeyEvent(upEvent)
            true to "${action.label}."
        } catch (ex: Exception) {
            false to "Couldn't send media command: ${ex.message ?: "unavailable"}."
        }
    }

    fun setAlarm(hour24: Int, minute: Int, label: String = ""): Pair<Boolean, String> {
        val safeHour = hour24.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)
        val cleanLabel = label.trim()
        val displayTime = format12HourTime(safeHour, safeMinute)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, safeHour)
            putExtra(AlarmClock.EXTRA_MINUTES, safeMinute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (cleanLabel.isNotEmpty()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, cleanLabel)
            }
        }
        return if (tryStartActivity(intent)) {
            val labelSuffix = if (cleanLabel.isNotEmpty()) " for \"$cleanLabel\"" else ""
            true to "Alarm set for $displayTime$labelSuffix."
        } else {
            false to "No compatible Clock app found to set an alarm."
        }
    }

    fun setTimer(durationSeconds: Int, label: String = ""): Pair<Boolean, String> {
        val safeSeconds = durationSeconds.coerceAtLeast(1)
        val cleanLabel = label.trim()
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, safeSeconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (cleanLabel.isNotEmpty()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, cleanLabel)
            }
        }
        val formatted = formatDuration(safeSeconds)
        return if (tryStartActivity(intent)) {
            val labelSuffix = if (cleanLabel.isNotEmpty()) " for \"$cleanLabel\"" else ""
            true to "Timer set for $formatted$labelSuffix."
        } else {
            false to "No compatible Clock app found to start a timer."
        }
    }

    private fun format12HourTime(hour24: Int, minute: Int): String {
        val suffix = if (hour24 >= 12) "PM" else "AM"
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        return String.format(Locale.getDefault(), "%d:%02d %s", hour12, minute, suffix)
    }

    private fun formatDuration(totalSeconds: Int): String {
        val hours = totalSeconds / 3600
        val mins = (totalSeconds % 3600) / 60
        val secs = totalSeconds % 60
        return buildList {
            if (hours > 0) add("$hours ${if (hours == 1) "hour" else "hours"}")
            if (mins > 0) add("$mins ${if (mins == 1) "minute" else "minutes"}")
            if (secs > 0) add("$secs ${if (secs == 1) "second" else "seconds"}")
        }.joinToString(" ").ifEmpty { "1 second" }
    }

    private fun tryStartActivity(intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun getBatteryInfo(): BatteryInfo {
        val latest = readBatteryInfo()
        _batteryState.value = latest
        return latest
    }

    private fun readBatteryInfo(): BatteryInfo {
        return try {
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val intent = context.registerReceiver(null, filter)
            if (intent != null) {
                parseBatteryIntent(intent)
            } else {
                BatteryInfo(levelPercent = null, isCharging = false, chargingSource = "Unavailable")
            }
        } catch (_: Exception) {
            BatteryInfo(levelPercent = null, isCharging = false, chargingSource = "Unavailable")
        }
    }

    private fun parseBatteryIntent(intent: Intent): BatteryInfo {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)

        val percent = if (level >= 0 && scale > 0) (level * 100) / scale else null
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val plugSource = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC Wall Charger"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB Port"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless Pad"
            else -> "Battery (Discharging)"
        }
        return BatteryInfo(
            levelPercent = percent,
            isCharging = isCharging,
            chargingSource = plugSource,
        )
    }

    fun release() {
        if (batteryReceiverRegistered) {
            try {
                context.unregisterReceiver(batteryReceiver)
            } catch (_: Exception) {
            }
            batteryReceiverRegistered = false
        }
    }

    companion object {
        private val DIRECT_SYSTEM_TARGETS = setOf(
            "settings", "system settings",
            "bluetooth", "bluetooth settings",
            "wifi", "wi-fi", "wifi settings", "wi-fi settings",
            "camera", "phone", "dialer", "contacts",
            "clock", "alarm", "alarms",
            "messages", "sms", "calculator", "calendar",
        )

        fun isKnownAppOrSystemTarget(query: String): Boolean {
            val normalized = query
                .trim()
                .trimEnd('.', '!', '?')
                .lowercase()
                .removePrefix("the ")
                .removePrefix("app ")
                .removeSuffix(" app")
                .trim()
            return normalized in DIRECT_SYSTEM_TARGETS || KNOWN_APP_PACKAGES.containsKey(normalized)
        }

        private val KNOWN_APP_PACKAGES = mapOf(
            "google" to "com.google.android.googlequicksearchbox",
            "google search" to "com.google.android.googlequicksearchbox",
            "youtube" to "com.google.android.youtube",
            "you tube" to "com.google.android.youtube",
            "u tube" to "com.google.android.youtube",
            "u2" to "com.google.android.youtube",
            "youtube music" to "com.google.android.apps.youtube.music",
            "yt music" to "com.google.android.apps.youtube.music",
            "whatsapp" to "com.whatsapp",
            "whats app" to "com.whatsapp",
            "chrome" to "com.android.chrome",
            "google chrome" to "com.android.chrome",
            "browser" to "com.android.chrome",
            "maps" to "com.google.android.apps.maps",
            "google maps" to "com.google.android.apps.maps",
            "gmail" to "com.google.android.gm",
            "spotify" to "com.spotify.music",
            "instagram" to "com.instagram.android",
            "telegram" to "org.telegram.messenger",
            "play store" to "com.android.vending",
            "google play" to "com.android.vending",
        )
    }
}
