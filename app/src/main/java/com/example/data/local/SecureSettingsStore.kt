package com.example.data.local

import android.content.Context
import com.example.domain.model.CompanionSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists standalone Abyss Echo preferences locally.
 * Contains ZERO backend URLs, ZERO API keys, and preserves the Hey Jarvis default wake phrase.
 */
@Singleton
class SecureSettingsStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<CompanionSettings> = _settings.asStateFlow()

    private fun loadSettings(): CompanionSettings {
        if (!prefs.getBoolean(KEY_AUDIO_ACCURACY_MIGRATED_V2, false)) {
            val editor = prefs.edit().putBoolean(KEY_AUDIO_ACCURACY_MIGRATED_V2, true)
            if (prefs.contains(KEY_PREFER_OFFLINE_STT) && prefs.getBoolean(KEY_PREFER_OFFLINE_STT, false)) {
                editor.putBoolean(KEY_PREFER_OFFLINE_STT, false)
            }
            if (prefs.contains(KEY_WAKE_WORD_SENSITIVITY) && prefs.getFloat(KEY_WAKE_WORD_SENSITIVITY, DEFAULT_WAKE_SENSITIVITY) <= 0.76f) {
                editor.putFloat(KEY_WAKE_WORD_SENSITIVITY, DEFAULT_WAKE_SENSITIVITY)
            }
            editor.apply()
        }
        return CompanionSettings(
            requireConfirmationForComms = prefs.getBoolean(KEY_CONFIRM_COMMS, false),
            preferDirectCall = prefs.getBoolean(KEY_PREFER_DIRECT_CALL, true),
            shareMemoryWithGemini = prefs.getBoolean(KEY_SHARE_MEMORY_GEMINI, true),
            voiceHandsFreeEnabled = prefs.getBoolean(KEY_VOICE_HANDS_FREE, true),
            preferOfflineStt = prefs.getBoolean(KEY_PREFER_OFFLINE_STT, false),
            preferBluetoothAudio = prefs.getBoolean(KEY_PREFER_BT_AUDIO, true),
            pairingLabel = prefs.getString(KEY_PAIRING_LABEL, "Unpaired Watch").orEmpty(),
            wakeWordEnabled = prefs.getBoolean(KEY_WAKE_WORD_ENABLED, false),
            wakeWord = run {
                val stored = prefs.getString(KEY_WAKE_WORD, DEFAULT_WAKE_WORD).orEmpty().trim()
                if (stored.isEmpty() || stored.equals("Mueennn", ignoreCase = true) || stored.equals("Mueen", ignoreCase = true)) {
                    if (stored.isNotEmpty()) {
                        prefs.edit().putString(KEY_WAKE_WORD, DEFAULT_WAKE_WORD).apply()
                    }
                    DEFAULT_WAKE_WORD
                } else {
                    stored
                }
            },
            wakeWordSensitivity = prefs.getFloat(KEY_WAKE_WORD_SENSITIVITY, DEFAULT_WAKE_SENSITIVITY),
            lastBootNotice = prefs.getString(KEY_LAST_BOOT_NOTICE, null)?.takeIf { it.isNotBlank() },
        )
    }

    fun setRequireConfirmationForComms(required: Boolean) {
        prefs.edit().putBoolean(KEY_CONFIRM_COMMS, required).apply()
        _settings.value = loadSettings()
    }

    fun setPreferDirectCall(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PREFER_DIRECT_CALL, enabled).apply()
        _settings.value = loadSettings()
    }

    fun setShareMemoryWithGemini(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHARE_MEMORY_GEMINI, enabled).apply()
        _settings.value = loadSettings()
    }

    fun setVoiceHandsFreeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VOICE_HANDS_FREE, enabled).apply()
        _settings.value = loadSettings()
    }

    fun setPreferOfflineStt(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PREFER_OFFLINE_STT, enabled).apply()
        _settings.value = loadSettings()
    }

    fun setPreferBluetoothAudio(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PREFER_BT_AUDIO, enabled).apply()
        _settings.value = loadSettings()
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WAKE_WORD_ENABLED, enabled).apply()
        _settings.value = loadSettings()
    }

    fun setCustomWakeWord(word: String) {
        prefs.edit().putString(KEY_WAKE_WORD, word.trim().ifEmpty { DEFAULT_WAKE_WORD }).apply()
        _settings.value = loadSettings()
    }

    fun setWakeWordSensitivity(sensitivity: Float) {
        prefs.edit().putFloat(KEY_WAKE_WORD_SENSITIVITY, sensitivity.coerceIn(0.1f, 1.0f)).apply()
        _settings.value = loadSettings()
    }

    fun updatePairingLabel(label: String) {
        prefs.edit().putString(KEY_PAIRING_LABEL, label.trim().ifEmpty { "Unpaired Watch" }).apply()
        _settings.value = loadSettings()
    }

    fun setLastBootNotice(notice: String?) {
        val editor = prefs.edit()
        if (notice.isNullOrBlank()) {
            editor.remove(KEY_LAST_BOOT_NOTICE)
        } else {
            editor.putString(KEY_LAST_BOOT_NOTICE, notice)
        }
        editor.apply()
        _settings.value = loadSettings()
    }

    fun hasPromptedInitialPermissions(): Boolean =
        prefs.getBoolean(KEY_INITIAL_PERMS_PROMPTED, false)

    fun setInitialPermissionsPrompted(prompted: Boolean) {
        prefs.edit().putBoolean(KEY_INITIAL_PERMS_PROMPTED, prompted).apply()
    }

    fun wipeAllSensitiveData() {
        prefs.edit()
            .remove(KEY_LAST_BOOT_NOTICE)
            .apply()
        _settings.value = loadSettings()
    }

    companion object {
        private const val PREFS_NAME = "smartwatch_ai_secure_prefs"
        private const val KEY_CONFIRM_COMMS = "confirm_comms_actions"
        private const val KEY_PREFER_DIRECT_CALL = "prefer_direct_call"
        private const val KEY_SHARE_MEMORY_GEMINI = "share_memory_with_gemini"
        private const val KEY_VOICE_HANDS_FREE = "voice_hands_free"
        private const val KEY_PREFER_OFFLINE_STT = "prefer_offline_stt"
        private const val KEY_PREFER_BT_AUDIO = "prefer_bluetooth_audio"
        private const val KEY_PAIRING_LABEL = "pairing_label"
        private const val KEY_WAKE_WORD_ENABLED = "wake_word_enabled"
        private const val KEY_WAKE_WORD = "custom_wake_word"
        private const val KEY_WAKE_WORD_SENSITIVITY = "wake_word_sensitivity"
        private const val KEY_LAST_BOOT_NOTICE = "last_boot_notice"
        private const val KEY_INITIAL_PERMS_PROMPTED = "initial_permissions_prompted"
        private const val KEY_AUDIO_ACCURACY_MIGRATED_V2 = "audio_accuracy_migrated_v2"
        const val DEFAULT_WAKE_WORD = "Hey Jarvis"
        const val DEFAULT_WAKE_SENSITIVITY = 0.88f
    }
}
