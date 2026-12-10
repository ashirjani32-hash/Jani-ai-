package com.example.security

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class JaniVoicePreset(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val pitch: Float,
    val rateMultiplier: Float,
    val preferredSlotIndex: Int,
    val preferFemaleHint: Boolean
) {
    AARAV(
        id = "AARAV",
        displayName = "Aarav (Hindi Deep)",
        subtitle = "Calm, deep male Hindi / Urdu assistant tone",
        pitch = 0.86f,
        rateMultiplier = 0.98f,
        preferredSlotIndex = 0,
        preferFemaleHint = false
    ),
    ZOYA(
        id = "ZOYA",
        displayName = "Zoya (Hindi Warm)",
        subtitle = "Natural, expressive female Hindi / Urdu voice",
        pitch = 1.12f,
        rateMultiplier = 1.00f,
        preferredSlotIndex = 1,
        preferFemaleHint = true
    ),
    KABIR(
        id = "KABIR",
        displayName = "Kabir (Studio Crisp)",
        subtitle = "Energetic & clear conversational Hindi voice",
        pitch = 1.00f,
        rateMultiplier = 1.06f,
        preferredSlotIndex = 2,
        preferFemaleHint = false
    ),
    NOOR(
        id = "NOOR",
        displayName = "Noor (Soft Velvet)",
        subtitle = "Gentle, soothing late-night assistant voice",
        pitch = 1.18f,
        rateMultiplier = 0.94f,
        preferredSlotIndex = 3,
        preferFemaleHint = true
    );

    companion object {
        fun fromId(raw: String?): JaniVoicePreset =
            entries.firstOrNull { it.id == raw } ?: ZOYA
    }
}

class JaniPreferencesStore(context: Context) {

    companion object {
        private const val PREFS_NAME = "jani_local_settings"
        private const val KEY_FREE_GEMINI_API_KEY = "free_gemini_api_key"
        private const val KEY_VOICE_PRESET_ID = "voice_preset_id"
        private const val KEY_CUSTOM_TTS_VOICE_NAME = "custom_tts_voice_name"
        private const val KEY_ALWAYS_ON_SCREEN_OFF = "always_on_screen_off"
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _freeGeminiApiKey = MutableStateFlow(
        prefs.getString(KEY_FREE_GEMINI_API_KEY, "").orEmpty().trim()
    )
    val freeGeminiApiKey: StateFlow<String> = _freeGeminiApiKey.asStateFlow()

    private val _selectedVoicePreset = MutableStateFlow(
        JaniVoicePreset.fromId(prefs.getString(KEY_VOICE_PRESET_ID, JaniVoicePreset.ZOYA.id))
    )
    val selectedVoicePreset: StateFlow<JaniVoicePreset> = _selectedVoicePreset.asStateFlow()

    private val _customTtsVoiceName = MutableStateFlow(
        prefs.getString(KEY_CUSTOM_TTS_VOICE_NAME, null)
    )
    val customTtsVoiceName: StateFlow<String?> = _customTtsVoiceName.asStateFlow()

    private val _alwaysOnEnabled = MutableStateFlow(
        prefs.getBoolean(KEY_ALWAYS_ON_SCREEN_OFF, false)
    )
    val alwaysOnEnabled: StateFlow<Boolean> = _alwaysOnEnabled.asStateFlow()

    fun getFreeGeminiApiKey(): String = _freeGeminiApiKey.value

    fun setFreeGeminiApiKey(rawKey: String) {
        val cleaned = rawKey.trim()
        prefs.edit().putString(KEY_FREE_GEMINI_API_KEY, cleaned).commit()
        _freeGeminiApiKey.value = cleaned
    }

    fun clearFreeGeminiApiKey() {
        prefs.edit().remove(KEY_FREE_GEMINI_API_KEY).commit()
        _freeGeminiApiKey.value = ""
    }

    fun selectVoicePreset(preset: JaniVoicePreset) {
        prefs.edit()
            .putString(KEY_VOICE_PRESET_ID, preset.id)
            .remove(KEY_CUSTOM_TTS_VOICE_NAME)
            .commit()
        _selectedVoicePreset.value = preset
        _customTtsVoiceName.value = null
    }

    fun selectDeviceVoice(voiceName: String) {
        prefs.edit().putString(KEY_CUSTOM_TTS_VOICE_NAME, voiceName).commit()
        _customTtsVoiceName.value = voiceName
    }

    fun setAlwaysOnEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ALWAYS_ON_SCREEN_OFF, enabled).commit()
        _alwaysOnEnabled.value = enabled
    }
}
