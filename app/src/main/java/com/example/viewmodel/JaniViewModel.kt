package com.example.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.memory.ChatMessageEntry
import com.example.memory.JaniLanguage
import com.example.memory.MemoryCategory
import com.example.memory.MemoryEntry
import com.example.memory.UiState
import com.example.memory.UserProfileSettings
import com.example.runtime.JaniAssistantRuntime
import com.example.security.JaniVoicePreset
import com.example.voice.JaniAlwaysOnService
import com.example.voice.VoiceManager
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ApiKeyTestState {
    data object Idle : ApiKeyTestState
    data object Testing : ApiKeyTestState
    data class Success(val message: String) : ApiKeyTestState
    data class Error(val message: String) : ApiKeyTestState
}

class JaniViewModel(
    private val runtime: JaniAssistantRuntime,
    private val currentUserId: String
) : ViewModel() {

    companion object {
        private const val TAG = "JaniViewModel"
        private const val STOP_TIMEOUT_MS = 5000L

        fun provideFactory(
            runtime: JaniAssistantRuntime,
            currentUserId: String
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                JaniViewModel(
                    runtime = runtime,
                    currentUserId = currentUserId
                )
            }
        }
    }

    private val repository = runtime.repository
    val voiceManager: VoiceManager = runtime.voiceManager
    val preferencesStore = runtime.preferencesStore

    val profileState: StateFlow<UiState<UserProfileSettings>> = repository.observeProfile(currentUserId)
        .map<UserProfileSettings?, UiState<UserProfileSettings>> { profile ->
            UiState.Success(profile ?: UserProfileSettings(userId = currentUserId))
        }
        .catch { error ->
            emit(unwrapFirestoreError(error, "Failed to load user profile"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading
        )

    val memoriesState: StateFlow<UiState<List<MemoryEntry>>> = repository.observeMemories(currentUserId)
        .map<List<MemoryEntry>, UiState<List<MemoryEntry>>> { UiState.Success(it) }
        .catch { error ->
            emit(unwrapFirestoreError(error, "Failed to load saved memories"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading
        )

    val messagesState: StateFlow<UiState<List<ChatMessageEntry>>> = repository.observeMessages(currentUserId)
        .map<List<ChatMessageEntry>, UiState<List<ChatMessageEntry>>> { UiState.Success(it) }
        .catch { error ->
            emit(unwrapFirestoreError(error, "Failed to load conversation history"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading
        )

    val isThinking: StateFlow<Boolean> = runtime.isThinking
    val streamingReply: StateFlow<String> = runtime.streamingReply
    val chatError: StateFlow<String?> = runtime.chatError
    val statusBanner: StateFlow<String?> = runtime.statusBanner
    val activeCommand = runtime.activeCommand

    val freeGeminiApiKey: StateFlow<String> = preferencesStore.freeGeminiApiKey
    val selectedVoicePreset: StateFlow<JaniVoicePreset> = preferencesStore.selectedVoicePreset
    val customTtsVoiceName: StateFlow<String?> = preferencesStore.customTtsVoiceName
    val alwaysOnEnabled: StateFlow<Boolean> = preferencesStore.alwaysOnEnabled

    private val _apiKeyTestState = MutableStateFlow<ApiKeyTestState>(ApiKeyTestState.Idle)
    val apiKeyTestState: StateFlow<ApiKeyTestState> = _apiKeyTestState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.ensureProfileExists(currentUserId).onFailure { err ->
                Log.w(TAG, "Profile initialization warning: ${err.message}")
            }
        }
        viewModelScope.launch {
            combine(profileState, memoriesState, messagesState) { p, m, h ->
                Triple(
                    (p as? UiState.Success)?.data ?: UserProfileSettings(userId = currentUserId),
                    (m as? UiState.Success)?.data.orEmpty(),
                    (h as? UiState.Success)?.data.orEmpty()
                )
            }.collect { (profile, memories, history) ->
                runtime.syncSnapshotContext(profile, memories, history)
            }
        }
    }

    private fun currentProfile(): UserProfileSettings {
        return (profileState.value as? UiState.Success)?.data
            ?: UserProfileSettings(userId = currentUserId)
    }

    fun sendMessage(rawText: String) {
        val profile = currentProfile()
        val memories = (memoriesState.value as? UiState.Success)?.data.orEmpty()
        val history = (messagesState.value as? UiState.Success)?.data.orEmpty()
        runtime.syncSnapshotContext(profile, memories, history)
        runtime.sendMessage(
            rawText = rawText,
            userIdOverride = currentUserId,
            profileOverride = profile,
            memoriesOverride = memories,
            historyOverride = history
        )
    }

    fun startVoiceCapture() {
        runtime.startContinuousVoice()
    }

    fun stopVoiceCapture(context: Context? = null) {
        if (context != null && alwaysOnEnabled.value) {
            JaniAlwaysOnService.stop(context)
        } else {
            preferencesStore.setAlwaysOnEnabled(false)
        }
        runtime.stopContinuousVoice()
    }

    fun stopSpeaking() {
        runtime.stopSpeaking()
    }

    fun enableAlwaysOnMode(context: Context) {
        JaniAlwaysOnService.start(context)
        runtime.setStatusBanner("Always-On Screen-Off listening enabled.")
    }

    fun disableAlwaysOnMode(context: Context) {
        JaniAlwaysOnService.stop(context)
        runtime.stopContinuousVoice()
        runtime.setStatusBanner("Screen-Off Always-On listening disabled.")
    }

    fun previewVoicePreset(preset: JaniVoicePreset) {
        voiceManager.previewVoicePreset(
            preset = preset,
            speechRate = currentProfile().speechRate.toFloat()
        )
        runtime.setStatusBanner("Voice set to ${preset.displayName}")
    }

    fun previewDeviceVoice(voiceName: String, label: String? = null) {
        voiceManager.previewDeviceVoice(
            voiceName = voiceName,
            speechRate = currentProfile().speechRate.toFloat()
        )
        runtime.setStatusBanner("Voice set to ${label ?: voiceName}")
    }

    fun saveAndVerifyFreeGeminiApiKey(rawKey: String) {
        val cleaned = rawKey.trim()
        if (cleaned.isEmpty()) {
            clearFreeGeminiApiKey()
            return
        }
        preferencesStore.setFreeGeminiApiKey(cleaned)
        runtime.directApiClient.clearCachedModels()
        _apiKeyTestState.value = ApiKeyTestState.Testing
        viewModelScope.launch {
            val res = runtime.directApiClient.verifyApiKey(cleaned)
            res.onSuccess { msg ->
                _apiKeyTestState.value = ApiKeyTestState.Success(msg)
                runtime.setStatusBanner(msg)
            }.onFailure { err ->
                val reason = err.localizedMessage ?: "API key check failed."
                _apiKeyTestState.value = ApiKeyTestState.Error(reason)
            }
        }
    }

    fun clearFreeGeminiApiKey() {
        preferencesStore.clearFreeGeminiApiKey()
        runtime.directApiClient.clearCachedModels()
        _apiKeyTestState.value = ApiKeyTestState.Idle
        runtime.setStatusBanner("Switched to default keyless Firebase AI Logic mode.")
    }

    fun resetApiKeyTestState() {
        _apiKeyTestState.value = ApiKeyTestState.Idle
    }

    fun saveManualMemory(
        category: MemoryCategory,
        title: String,
        content: String,
        pinned: Boolean
    ) {
        viewModelScope.launch {
            repository.addMemory(
                userId = currentUserId,
                category = category,
                title = title,
                content = content,
                source = "MANUAL",
                pinned = pinned
            ).onSuccess {
                runtime.setStatusBanner("Stored memory: ${title.trim()}")
            }.onFailure { err ->
                runtime.setStatusBanner(err.localizedMessage ?: "Could not save memory.")
            }
        }
    }

    fun updateMemory(
        memoryId: String,
        category: MemoryCategory,
        title: String,
        content: String,
        pinned: Boolean
    ) {
        viewModelScope.launch {
            repository.updateMemory(
                userId = currentUserId,
                memoryId = memoryId,
                category = category,
                title = title,
                content = content,
                pinned = pinned
            ).onSuccess {
                runtime.setStatusBanner("Updated memory.")
            }.onFailure { err ->
                runtime.setStatusBanner(err.localizedMessage ?: "Could not update memory.")
            }
        }
    }

    fun togglePinMemory(entry: MemoryEntry) {
        viewModelScope.launch {
            repository.updateMemory(
                userId = currentUserId,
                memoryId = entry.id,
                category = MemoryCategory.fromCode(entry.category),
                title = entry.title,
                content = entry.content,
                pinned = !entry.pinned
            ).onFailure { err ->
                runtime.setStatusBanner(err.localizedMessage ?: "Could not update pin state.")
            }
        }
    }

    fun deleteMemory(memoryId: String) {
        viewModelScope.launch {
            repository.deleteMemory(currentUserId, memoryId)
                .onSuccess { runtime.setStatusBanner("Memory removed.") }
                .onFailure { err ->
                    runtime.setStatusBanner(err.localizedMessage ?: "Failed to delete memory.")
                }
        }
    }

    fun updateLanguage(language: JaniLanguage) {
        val profile = currentProfile()
        viewModelScope.launch {
            repository.updateProfile(
                userId = currentUserId,
                preferredLanguage = language,
                autoSpeak = profile.autoSpeak,
                speechRate = profile.speechRate
            ).onFailure { err ->
                runtime.setStatusBanner(err.localizedMessage ?: "Failed to save language preference.")
            }
        }
    }

    fun toggleAutoSpeak() {
        val profile = currentProfile()
        val next = !profile.autoSpeak
        if (!next) voiceManager.stopSpeaking()
        viewModelScope.launch {
            repository.updateProfile(
                userId = currentUserId,
                preferredLanguage = JaniLanguage.fromCode(profile.preferredLanguage),
                autoSpeak = next,
                speechRate = profile.speechRate
            ).onFailure { err ->
                runtime.setStatusBanner(err.localizedMessage ?: "Failed to update voice preference.")
            }
        }
    }

    fun updateSpeechRate(rate: Double) {
        val profile = currentProfile()
        viewModelScope.launch {
            repository.updateProfile(
                userId = currentUserId,
                preferredLanguage = JaniLanguage.fromCode(profile.preferredLanguage),
                autoSpeak = profile.autoSpeak,
                speechRate = rate
            ).onFailure { err ->
                runtime.setStatusBanner(err.localizedMessage ?: "Failed to update speech rate.")
            }
        }
    }

    fun clearConversation() {
        viewModelScope.launch {
            voiceManager.stopSpeaking()
            repository.clearMessages(currentUserId)
                .onSuccess { runtime.setStatusBanner("Conversation cleared. Permanent memories remain intact.") }
                .onFailure { err ->
                    runtime.setStatusBanner(err.localizedMessage ?: "Failed to clear conversation.")
                }
        }
    }

    fun dismissBanner() {
        runtime.dismissBanner()
    }

    private fun unwrapFirestoreError(error: Throwable, fallback: String): UiState.Error {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) {
            throw error
        }
        val rootError = firestoreError ?: error
        Log.w(TAG, fallback, rootError)
        return UiState.Error(rootError.localizedMessage ?: fallback)
    }
}
