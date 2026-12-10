package com.example.brain

import android.util.Log
import com.example.memory.ChatMessageEntry
import com.example.memory.JaniLanguage
import com.example.memory.MemoryCategory
import com.example.memory.MemoryEntry
import com.example.security.JaniPreferencesStore
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class BrainTurnAnalysis(
    val detectedLanguage: JaniLanguage,
    val shouldSaveMemory: Boolean,
    val memoryCategory: MemoryCategory,
    val memoryTitle: String,
    val memoryContent: String,
    val commandType: String?,
    val commandArg: String?
)

class GeminiBrainService(
    private val preferencesStore: JaniPreferencesStore,
    private val directApiClient: DirectGeminiApiClient
) {

    companion object {
        private const val TAG = "GeminiBrainService"
        private const val PRIMARY_MODEL = "gemini-4-hydrogen"
        private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L

        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded"
        )
    }

    private val analysisSchema = Schema.obj(
        properties = mapOf(
            "detectedLanguage" to Schema.enumeration(
                values = listOf("EN", "UR", "HI"),
                description = "Primary language of the user message: EN, UR (Urdu/Roman Urdu), or HI (Hindi/Hinglish)."
            ),
            "shouldSaveMemory" to Schema.boolean(
                description = "True if the user shared a durable personal fact, preference, goal, task, or explicitly asked Jani to remember something."
            ),
            "memoryCategory" to Schema.enumeration(
                values = listOf("FACT", "PREFERENCE", "GOAL", "TASK", "NOTE"),
                description = "Category for the extracted memory."
            ),
            "memoryTitle" to Schema.string(
                description = "Concise 2 to 6 word title for the memory if shouldSaveMemory is true, else empty string."
            ),
            "memoryContent" to Schema.string(
                description = "Self-contained sentence summarizing what to remember if shouldSaveMemory is true, else empty string."
            ),
            "commandType" to Schema.enumeration(
                values = listOf("NONE", "WEB_SEARCH", "SET_TIMER", "DIAL_NUMBER", "COMPOSE_EMAIL", "OPEN_SETTINGS"),
                description = "Device intent command requested by the user, or NONE."
            ),
            "commandArg" to Schema.string(
                description = "Argument for the command (e.g. search query, timer seconds, phone number, email subject), or empty string."
            )
        )
    )

    private fun createChatModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.7f
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private fun createAnalyzerModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = analysisSchema
                maxOutputTokens = 4096
                temperature = 0.1f
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryChatModel by lazy {
        createChatModel(PRIMARY_MODEL, ThinkingLevel.LOW)
    }

    private val fallbackChatModel by lazy {
        createChatModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL)
    }

    private val primaryAnalyzerModel by lazy {
        createAnalyzerModel(PRIMARY_MODEL, ThinkingLevel.LOW)
    }

    private val fallbackAnalyzerModel by lazy {
        createAnalyzerModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    fun streamAssistantReply(
        userMessage: String,
        preferredLanguage: JaniLanguage,
        memories: List<MemoryEntry>,
        recentHistory: List<ChatMessageEntry>
    ): Flow<String> = flow {
        val memoryContext = if (memories.isEmpty()) {
            "No saved memories yet."
        } else {
            memories.take(25).joinToString("\n") { mem ->
                "- [${mem.category}] ${mem.title}: ${mem.content}"
            }
        }

        val systemInstruction = """
            You are JANI, a personal, voice-first intelligent AI assistant with a futuristic holographic interface.
            ${LanguageEngine.promptDirective(preferredLanguage)}

            PERMANENT SAVED MEMORIES FOR THIS USER:
            $memoryContext

            HONEST CAPABILITY RULES (STRICT):
            1. Never make false claims about capabilities you do not have.
            2. You CAN: converse naturally in English, Urdu, and Hindi; recall and reference the user's saved memories above; analyze or generate images inside the Vision Lab tab; and prepare Android device command intents (Web Search, Set Timer, Open Phone Dialer, Compose Email, Open Settings) for the user to launch with one tap.
            3. You CANNOT: silently browse live websites on your own, read private files outside the app, run Termux/shell commands directly, or place calls/send messages without opening the Android system app. If asked for real-time live web info (news/weather/prices), clearly state you cannot fetch live web pages yourself and offer a Web Search command.
            4. Keep spoken-friendly replies clear, warm, concise, and helpful.
        """.trimIndent()

        val customApiKey = preferencesStore.getFreeGeminiApiKey()
        if (customApiKey.isNotBlank()) {
            val historyPairs = recentHistory.takeLast(8).map { it.role to it.text }
            directApiClient.streamChat(
                apiKey = customApiKey,
                systemInstruction = systemInstruction,
                historyPairs = historyPairs,
                userMessage = userMessage
            ).collect { partial ->
                emit(partial)
            }
            return@flow
        }

        val historyContents = recentHistory.takeLast(8).map { entry ->
            content(role = if (entry.role == "assistant") "model" else "user") {
                text(entry.text)
            }
        }

        val promptContent = content("user") {
            text("$systemInstruction\n\nUser message: $userMessage")
        }

        try {
            val finalReply = runWithFallback(primaryChatModel, fallbackChatModel) { model ->
                val chat = model.startChat(history = historyContents)
                val fullText = StringBuilder()
                chat.sendMessageStream(promptContent).collect { chunk ->
                    val piece = chunk.text
                    if (!piece.isNullOrEmpty()) {
                        fullText.append(piece)
                        emit(fullText.toString())
                    }
                }
                fullText.toString()
            }
            if (finalReply.isBlank()) {
                throw IllegalStateException("Jani returned an empty response.")
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Chat generation timed out", e)
            throw IllegalStateException("Response timed out. Please check your connection and try again.", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Chat generation failed", e)
            throw e
        }
    }

    suspend fun analyzeTurn(
        userMessage: String,
        preferredLanguage: JaniLanguage
    ): BrainTurnAnalysis {
        val fallbackLang = LanguageEngine.detectLanguage(userMessage, preferredLanguage)
        return try {
            val prompt = """
                Analyze this user message sent to JANI AI assistant:
                "$userMessage"

                Return a JSON object with exact keys:
                - "detectedLanguage": "EN", "UR", or "HI"
                - "shouldSaveMemory": boolean (true only if user shared a durable personal fact, preference, goal, task, or explicitly asked to remember something)
                - "memoryCategory": "FACT", "PREFERENCE", "GOAL", "TASK", or "NOTE"
                - "memoryTitle": short 2 to 6 word title (or "")
                - "memoryContent": concise self-contained sentence (or "")
                - "commandType": "NONE", "WEB_SEARCH", "SET_TIMER", "DIAL_NUMBER", "COMPOSE_EMAIL", or "OPEN_SETTINGS"
                - "commandArg": query, timer seconds as integer string e.g. "300", digits, email subject, or ""
            """.trimIndent()

            val customApiKey = preferencesStore.getFreeGeminiApiKey()
            val rawJson = if (customApiKey.isNotBlank()) {
                directApiClient.generateStructuredJson(customApiKey, prompt)
            } else {
                runWithFallback(primaryAnalyzerModel, fallbackAnalyzerModel) { model ->
                    val buffer = StringBuilder()
                    model.generateContentStream(prompt).collect { chunk ->
                        buffer.append(chunk.text.orEmpty())
                    }
                    buffer.toString()
                }
            }
            if (rawJson.isBlank()) throw IllegalStateException("Empty analysis JSON")
            val json = JSONObject(rawJson)

            val lang = JaniLanguage.fromCode(json.optString("detectedLanguage", fallbackLang.name))
            val shouldSave = json.optBoolean("shouldSaveMemory", false)
            val category = MemoryCategory.fromCode(json.optString("memoryCategory", "FACT"))
            val title = json.optString("memoryTitle", "").trim()
            val contentText = json.optString("memoryContent", "").trim()
            val cmdType = json.optString("commandType", "NONE").takeIf { it != "NONE" && it.isNotBlank() }
            val cmdArg = json.optString("commandArg", "").trim().takeIf { it.isNotEmpty() }

            BrainTurnAnalysis(
                detectedLanguage = if (preferredLanguage == JaniLanguage.AUTO) lang else preferredLanguage,
                shouldSaveMemory = shouldSave && title.isNotEmpty() && contentText.isNotEmpty(),
                memoryCategory = category,
                memoryTitle = title,
                memoryContent = contentText,
                commandType = cmdType,
                commandArg = cmdArg
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Structured turn analysis skipped: ${e.message}")
            BrainTurnAnalysis(
                detectedLanguage = fallbackLang,
                shouldSaveMemory = false,
                memoryCategory = MemoryCategory.FACT,
                memoryTitle = "",
                memoryContent = "",
                commandType = null,
                commandArg = null
            )
        }
    }
}
