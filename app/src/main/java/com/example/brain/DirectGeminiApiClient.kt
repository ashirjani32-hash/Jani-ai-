package com.example.brain

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

class DirectGeminiApiClient {

    companion object {
        private const val TAG = "DirectGeminiApi"
        private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        private val DEFAULT_MODELS = listOf(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.0-flash"
        )
    }

    @Volatile
    private var cachedModels: List<String>? = null

    fun clearCachedModels() {
        cachedModels = null
    }

    suspend fun verifyApiKey(apiKey: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("API key cannot be empty."))
        }
        try {
            val models = discoverModels(cleanKey)
            val chosen = models.firstOrNull() ?: DEFAULT_MODELS.first()
            val reply = generateUnaryText(
                apiKey = cleanKey,
                modelName = chosen,
                contentsJson = JSONArray().put(
                    JSONObject().put("role", "user").put(
                        "parts", JSONArray().put(JSONObject().put("text", "Reply with only: OK"))
                    )
                ),
                systemInstruction = null,
                temperature = 0.0
            )
            if (reply.isNotBlank()) {
                Result.success("Connected using free Gemini API ($chosen)")
            } else {
                Result.failure(IllegalStateException("Gemini API returned an empty test response."))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun streamChat(
        apiKey: String,
        systemInstruction: String,
        historyPairs: List<Pair<String, String>>,
        userMessage: String
    ): Flow<String> = flow {
        val cleanKey = apiKey.trim()
        val contents = JSONArray()
        historyPairs.forEach { (role, text) ->
            contents.put(
                JSONObject()
                    .put("role", if (role == "assistant") "model" else "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", text)))
            )
        }
        contents.put(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", userMessage)))
        )

        val models = discoverModels(cleanKey)
        var lastError: Exception? = null
        for (model in models) {
            try {
                val accumulated = StringBuilder()
                streamGenerateContent(
                    apiKey = cleanKey,
                    modelName = model,
                    contentsJson = contents,
                    systemInstruction = systemInstruction,
                    temperature = 0.7
                ) { chunk ->
                    accumulated.append(chunk)
                    emit(accumulated.toString())
                }
                if (accumulated.isNotBlank()) {
                    return@flow
                }
            } catch (e: Exception) {
                Log.w(TAG, "Direct Gemini chat model $model failed: ${e.message}")
                lastError = e
                val msg = e.message.orEmpty()
                if ("API_KEY_INVALID" in msg || "401" in msg || "403" in msg) {
                    throw e
                }
            }
        }
        throw lastError ?: IllegalStateException("Free Gemini API call failed across available models.")
    }.flowOn(Dispatchers.IO)

    suspend fun generateStructuredJson(
        apiKey: String,
        prompt: String
    ): String = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        val contents = JSONArray().put(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", prompt)))
        )
        val models = discoverModels(cleanKey)
        var lastError: Exception? = null
        for (model in models) {
            try {
                return@withContext generateUnaryText(
                    apiKey = cleanKey,
                    modelName = model,
                    contentsJson = contents,
                    systemInstruction = null,
                    temperature = 0.1,
                    responseMimeType = "application/json"
                )
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("Free Gemini JSON analysis failed.")
    }

    fun streamVisionAnalysis(
        apiKey: String,
        bitmap: Bitmap,
        prompt: String
    ): Flow<String> = flow {
        val cleanKey = apiKey.trim()
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, baos)
        val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)

        val parts = JSONArray()
            .put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", b64)
                )
            )
            .put(JSONObject().put("text", prompt))

        val contents = JSONArray().put(
            JSONObject()
                .put("role", "user")
                .put("parts", parts)
        )

        val models = discoverModels(cleanKey)
        var lastError: Exception? = null
        for (model in models) {
            try {
                val accumulated = StringBuilder()
                streamGenerateContent(
                    apiKey = cleanKey,
                    modelName = model,
                    contentsJson = contents,
                    systemInstruction = null,
                    temperature = 0.4
                ) { chunk ->
                    accumulated.append(chunk)
                    emit(accumulated.toString())
                }
                if (accumulated.isNotBlank()) {
                    return@flow
                }
            } catch (e: Exception) {
                lastError = e
                val msg = e.message.orEmpty()
                if ("API_KEY_INVALID" in msg || "401" in msg || "403" in msg) {
                    throw e
                }
            }
        }
        throw lastError ?: IllegalStateException("Free Gemini vision analysis failed.")
    }.flowOn(Dispatchers.IO)

    private fun discoverModels(apiKey: String): List<String> {
        cachedModels?.let { return it }
        return try {
            val url = URL("$BASE_URL/models")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("x-goog-api-key", apiKey)
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            if (code !in 200..299) {
                DEFAULT_MODELS
            } else {
                val arr = JSONObject(raw).optJSONArray("models") ?: JSONArray()
                val discovered = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    val name = item.optString("name", "").removePrefix("models/")
                    val methods = item.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                    if ("generateContent" in methods && "flash" in name && "tts" !in name && "image" !in name && "thinking" !in name) {
                        discovered.add(name)
                    }
                }
                val ordered = (DEFAULT_MODELS.filter { it in discovered } + discovered.filter { it !in DEFAULT_MODELS })
                    .distinct()
                    .ifEmpty { DEFAULT_MODELS }
                cachedModels = ordered
                ordered
            }
        } catch (_: Exception) {
            DEFAULT_MODELS
        }
    }

    private suspend fun streamGenerateContent(
        apiKey: String,
        modelName: String,
        contentsJson: JSONArray,
        systemInstruction: String?,
        temperature: Double,
        onChunk: suspend (String) -> Unit
    ) {
        val body = buildRequestBody(contentsJson, systemInstruction, temperature, null)
        val url = URL("$BASE_URL/models/$modelName:streamGenerateContent?alt=sse")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 45_000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

        val code = conn.responseCode
        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            throw IllegalStateException(extractApiError(code, err))
        }

        BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val trimmed = line?.trim().orEmpty()
                if (!trimmed.startsWith("data:")) continue
                val jsonPayload = trimmed.removePrefix("data:").trim()
                if (jsonPayload.isEmpty() || jsonPayload == "[DONE]") continue
                val textPiece = extractTextFromResponse(jsonPayload)
                if (textPiece.isNotEmpty()) {
                    onChunk(textPiece)
                }
            }
        }
        conn.disconnect()
    }

    private fun generateUnaryText(
        apiKey: String,
        modelName: String,
        contentsJson: JSONArray,
        systemInstruction: String?,
        temperature: Double,
        responseMimeType: String? = null
    ): String {
        val body = buildRequestBody(contentsJson, systemInstruction, temperature, responseMimeType)
        val url = URL("$BASE_URL/models/$modelName:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) {
            throw IllegalStateException(extractApiError(code, raw))
        }
        return extractTextFromResponse(raw)
    }

    private fun buildRequestBody(
        contentsJson: JSONArray,
        systemInstruction: String?,
        temperature: Double,
        responseMimeType: String?
    ): JSONObject {
        val genConfig = JSONObject().put("temperature", temperature)
        if (!responseMimeType.isNullOrBlank()) {
            genConfig.put("responseMimeType", responseMimeType)
        }
        val body = JSONObject()
            .put("contents", contentsJson)
            .put("generationConfig", genConfig)
        if (!systemInstruction.isNullOrBlank()) {
            body.put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
            )
        }
        return body
    }

    private fun extractTextFromResponse(rawJson: String): String {
        val root = JSONObject(rawJson)
        val candidates = root.optJSONArray("candidates") ?: return ""
        if (candidates.length() == 0) return ""
        val parts = candidates.getJSONObject(0)
            .optJSONObject("content")
            ?.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.getJSONObject(i)
            if (!part.optBoolean("thought", false)) {
                sb.append(part.optString("text", ""))
            }
        }
        return sb.toString()
    }

    private fun extractApiError(code: Int, rawBody: String): String {
        return try {
            val msg = JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
            if (msg.isNotBlank()) "Gemini API ($code): $msg" else "Gemini API error ($code)"
        } catch (_: Exception) {
            "Gemini API error ($code)"
        }
    }
}
