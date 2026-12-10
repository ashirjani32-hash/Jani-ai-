package com.example.runtime

import android.content.Context
import android.util.Log
import com.example.R
import com.example.brain.DirectGeminiApiClient
import com.example.brain.GeminiBrainService
import com.example.brain.LanguageEngine
import com.example.features.CommandSuggestion
import com.example.features.ImageAiService
import com.example.features.JaniCommandType
import com.example.memory.ChatMessageEntry
import com.example.memory.JaniLanguage
import com.example.memory.MemoryEntry
import com.example.memory.MemoryRepository
import com.example.memory.UserProfileSettings
import com.example.security.JaniPreferencesStore
import com.example.voice.VoiceManager
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Application-scoped runtime holding Jani's voice engine, AI brain, and active turn state
 * so both the foreground UI and the screen-off Always-On service stay synchronized.
 */
class JaniAssistantRuntime private constructor(context: Context) {

    companion object {
        private const val TAG = "JaniRuntime"

        @Volatile
        private var instance: JaniAssistantRuntime? = null

        fun get(context: Context): JaniAssistantRuntime {
            return instance ?: synchronized(this) {
                instance ?: JaniAssistantRuntime(context.applicationContext).also {
                    instance = it
                }
            }
        }
    }

    private val appContext = context.applicationContext
    private val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val preferencesStore = JaniPreferencesStore(appContext)
    val directApiClient = DirectGeminiApiClient()
    val brainService = GeminiBrainService(preferencesStore, directApiClient)
    val imageAiService = ImageAiService(preferencesStore, directApiClient)
    val voiceManager = VoiceManager(appContext, preferencesStore)

    private val databaseId by lazy { appContext.getString(R.string.firestore_database_id) }
    val repository: MemoryRepository by lazy {
        MemoryRepository(FirebaseFirestore.getInstance(databaseId))
    }

    private val _isThinking = MutableStateFlow(false)
    val isThinking: StateFlow<Boolean> = _isThinking.asStateFlow()

    private val _streamingReply = MutableStateFlow("")
    val streamingReply: StateFlow<String> = _streamingReply.asStateFlow()

    private val _chatError = MutableStateFlow<String?>(null)
    val chatError: StateFlow<String?> = _chatError.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _activeCommand = MutableStateFlow<CommandSuggestion?>(null)
    val activeCommand: StateFlow<CommandSuggestion?> = _activeCommand.asStateFlow()

    @Volatile
    private var latestProfile: UserProfileSettings? = null

    @Volatile
    private var latestMemories: List<MemoryEntry> = emptyList()

    @Volatile
    private var latestHistory: List<ChatMessageEntry> = emptyList()

    fun syncSnapshotContext(
        profile: UserProfileSettings,
        memories: List<MemoryEntry>,
        history: List<ChatMessageEntry>
    ) {
        latestProfile = profile
        latestMemories = memories
        latestHistory = history
    }

    fun startContinuousVoice() {
        voiceManager.startContinuousListening(
            languageProvider = {
                JaniLanguage.fromCode(latestProfile?.preferredLanguage ?: JaniLanguage.AUTO.name)
            },
            onFinalResult = { transcript ->
                sendMessage(rawText = transcript)
            }
        )
    }

    fun stopContinuousVoice() {
        voiceManager.stopContinuousListening()
    }

    fun stopSpeaking() {
        voiceManager.stopSpeaking()
        voiceManager.markAssistantTurnFinished(waitingForTts = false)
    }

    fun sendMessage(
        rawText: String,
        userIdOverride: String? = null,
        profileOverride: UserProfileSettings? = null,
        memoriesOverride: List<MemoryEntry>? = null,
        historyOverride: List<ChatMessageEntry>? = null
    ) {
        val text = rawText.trim()
        if (text.isEmpty() || _isThinking.value) return

        val uid = userIdOverride ?: Firebase.auth.currentUser?.uid
        val profile = profileOverride ?: latestProfile ?: UserProfileSettings(userId = uid.orEmpty())
        val preferredLang = JaniLanguage.fromCode(profile.preferredLanguage)
        val memories = memoriesOverride ?: latestMemories
        val history = historyOverride ?: latestHistory

        _chatError.value = null
        _activeCommand.value = null
        _isThinking.value = true
        _streamingReply.value = ""
        voiceManager.pauseForAssistantTurn()
        voiceManager.stopSpeaking()

        runtimeScope.launch {
            var ttsStarted = false
            try {
                val detectedQuickLang = LanguageEngine.detectLanguage(text, preferredLang)
                if (!uid.isNullOrBlank()) {
                    repository.addMessage(
                        userId = uid,
                        role = "user",
                        text = text,
                        language = detectedQuickLang
                    ).onFailure { err ->
                        _chatError.value = err.localizedMessage ?: "Failed to save message."
                    }
                }

                val analysisDeferred = async {
                    brainService.analyzeTurn(text, preferredLang)
                }

                val replyBuilder = StringBuilder()
                brainService.streamAssistantReply(
                    userMessage = text,
                    preferredLanguage = preferredLang,
                    memories = memories,
                    recentHistory = history
                ).collect { partial ->
                    replyBuilder.clear()
                    replyBuilder.append(partial)
                    _streamingReply.value = partial
                }

                val finalReply = replyBuilder.toString().trim()
                val analysis = analysisDeferred.await()

                val commandType = JaniCommandType.fromCode(analysis.commandType)
                val commandSuggestion = if (commandType != null) {
                    CommandSuggestion(commandType, analysis.commandArg.orEmpty())
                } else {
                    null
                }
                _activeCommand.value = commandSuggestion

                if (analysis.shouldSaveMemory && !uid.isNullOrBlank()) {
                    repository.addMemory(
                        userId = uid,
                        category = analysis.memoryCategory,
                        title = analysis.memoryTitle,
                        content = analysis.memoryContent,
                        source = "AUTO",
                        pinned = false
                    ).onSuccess {
                        _statusBanner.value = "Memory saved: ${analysis.memoryTitle}"
                    }
                }

                val commandLabel = commandSuggestion?.let {
                    "${it.type.name}:${it.argument}"
                }

                if (finalReply.isNotEmpty()) {
                    if (!uid.isNullOrBlank()) {
                        repository.addMessage(
                            userId = uid,
                            role = "assistant",
                            text = finalReply,
                            language = analysis.detectedLanguage,
                            commandAction = commandLabel
                        ).onFailure { err ->
                            _chatError.value = err.localizedMessage ?: "Failed to persist reply."
                        }
                    }

                    if (profile.autoSpeak) {
                        ttsStarted = voiceManager.speak(
                            text = finalReply,
                            language = analysis.detectedLanguage,
                            speechRate = profile.speechRate.toFloat()
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error during Jani turn", e)
                _chatError.value = e.localizedMessage ?: "Jani encountered an error generating a response."
            } finally {
                _isThinking.value = false
                _streamingReply.value = ""
                voiceManager.markAssistantTurnFinished(waitingForTts = ttsStarted)
            }
        }
    }

    fun setStatusBanner(message: String?) {
        _statusBanner.value = message
    }

    fun dismissBanner() {
        _statusBanner.value = null
        _chatError.value = null
        voiceManager.clearError()
    }
}
