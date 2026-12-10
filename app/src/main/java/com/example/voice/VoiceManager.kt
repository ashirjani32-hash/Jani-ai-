package com.example.voice

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.brain.LanguageEngine
import com.example.memory.JaniLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

class VoiceManager(context: Context) {

    companion object {
        private const val TAG = "VoiceManager"
        private const val RESTART_DELAY_NORMAL_MS = 260L
        private const val RESTART_DELAY_BUSY_MS = 500L
        private const val RESTART_DELAY_NETWORK_MS = 1200L
        private const val BEEP_MUTE_TIMEOUT_MS = 650L
        private const val BEEP_MUTE_AFTER_READY_MS = 220L
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _isContinuousListening = MutableStateFlow(false)
    val isContinuousListening: StateFlow<Boolean> = _isContinuousListening.asStateFlow()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    val isSpeechRecognitionSupported: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(appContext)

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var isReleased = false

    private var isPausedForAssistantTurn = false
    private var continuousLanguageProvider: (() -> JaniLanguage)? = null
    private var continuousResultCallback: ((String) -> Unit)? = null
    private var consecutiveErrorCount = 0

    private val mutedStreamsByUs = mutableSetOf<Int>()
    private val restoreBeepRunnable = Runnable { restoreMicBeep() }
    private val restartListeningRunnable = Runnable {
        if (!isReleased && _isContinuousListening.value && !isPausedForAssistantTurn && !_isSpeaking.value) {
            beginListeningSession()
        }
    }

    init {
        // Defer TTS service binding until after the first frame commits to SurfaceFlinger.
        mainHandler.post {
            if (!isReleased) {
                initTts()
            }
        }
    }

    private fun initTts() {
        if (isReleased || tts != null) return
        try {
            tts = TextToSpeech(appContext) { status ->
                val ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            mainHandler.post {
                                restoreMicBeep()
                                _isSpeaking.value = true
                            }
                        }

                        override fun onDone(utteranceId: String?) {
                            mainHandler.post {
                                _isSpeaking.value = false
                                if (!isReleased && _isContinuousListening.value && !isPausedForAssistantTurn) {
                                    scheduleNextListenCycle(RESTART_DELAY_NORMAL_MS)
                                }
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            mainHandler.post {
                                _isSpeaking.value = false
                                if (!isReleased && _isContinuousListening.value && !isPausedForAssistantTurn) {
                                    scheduleNextListenCycle(RESTART_DELAY_NORMAL_MS)
                                }
                            }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            mainHandler.post {
                                _isSpeaking.value = false
                                if (!isReleased && _isContinuousListening.value && !isPausedForAssistantTurn) {
                                    scheduleNextListenCycle(RESTART_DELAY_NORMAL_MS)
                                }
                            }
                        }
                    })
                    isTtsReady = true
                } else {
                    isTtsReady = false
                    Log.w(TAG, "TextToSpeech initialization failed with status: $status")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize TextToSpeech", e)
        }
    }

    fun startContinuousListening(
        languageProvider: () -> JaniLanguage,
        onFinalResult: (String) -> Unit
    ) {
        _voiceError.value = null
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            _isContinuousListening.value = false
            _voiceError.value = "On-device speech recognition is unavailable on this device. Please type your message."
            return
        }

        continuousLanguageProvider = languageProvider
        continuousResultCallback = onFinalResult
        consecutiveErrorCount = 0
        isPausedForAssistantTurn = false
        _isContinuousListening.value = true

        stopSpeaking()
        mainHandler.removeCallbacks(restartListeningRunnable)
        beginListeningSession()
    }

    fun pauseForAssistantTurn() {
        isPausedForAssistantTurn = true
        mainHandler.removeCallbacks(restartListeningRunnable)
        destroyRecognizerOnly()
    }

    fun markAssistantTurnFinished(waitingForTts: Boolean) {
        isPausedForAssistantTurn = false
        if (!waitingForTts && _isContinuousListening.value && !_isSpeaking.value && !_isListening.value) {
            scheduleNextListenCycle(RESTART_DELAY_NORMAL_MS)
        }
    }

    fun stopContinuousListening() {
        _isContinuousListening.value = false
        isPausedForAssistantTurn = false
        consecutiveErrorCount = 0
        mainHandler.removeCallbacks(restartListeningRunnable)
        destroyRecognizerOnly()
        stopSpeaking()
        restoreMicBeep()
    }

    private fun scheduleNextListenCycle(delayMs: Long) {
        if (isReleased || !_isContinuousListening.value || isPausedForAssistantTurn) return
        mainHandler.removeCallbacks(restartListeningRunnable)
        mainHandler.postDelayed(restartListeningRunnable, delayMs)
    }

    private fun beginListeningSession() {
        if (isReleased || !_isContinuousListening.value || isPausedForAssistantTurn || _isSpeaking.value) {
            return
        }
        val language = continuousLanguageProvider?.invoke() ?: JaniLanguage.AUTO
        destroyRecognizerOnly()

        try {
            // Silence Android's system mic-on beep before starting recognition.
            suppressMicBeep(autoRestoreMs = BEEP_MUTE_TIMEOUT_MS)

            val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
            speechRecognizer = recognizer

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _isListening.value = true
                    _partialTranscript.value = ""
                    consecutiveErrorCount = 0
                    // Keep beep stream muted just long enough for the system ready chime to finish, then restore.
                    mainHandler.removeCallbacks(restoreBeepRunnable)
                    mainHandler.postDelayed(restoreBeepRunnable, BEEP_MUTE_AFTER_READY_MS)
                }

                override fun onBeginningOfSpeech() {
                    restoreMicBeep()
                }

                override fun onRmsChanged(rmsdB: Float) {
                    val normalized = ((rmsdB + 2f) / 14f).coerceIn(0f, 1f)
                    _audioLevel.value = normalized
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    _isListening.value = false
                    _audioLevel.value = 0f
                    if (_isContinuousListening.value && !isPausedForAssistantTurn && !_isSpeaking.value) {
                        suppressMicBeep(autoRestoreMs = 420L)
                    }
                }

                override fun onError(error: Int) {
                    destroyRecognizerOnly()
                    if (isReleased || !_isContinuousListening.value) {
                        restoreMicBeep()
                        return
                    }

                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        restoreMicBeep()
                        _isContinuousListening.value = false
                        _voiceError.value = "Microphone permission is required for voice input."
                        return
                    }

                    if (isPausedForAssistantTurn) {
                        restoreMicBeep()
                        return
                    }

                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                            consecutiveErrorCount = 0
                            scheduleNextListenCycle(RESTART_DELAY_NORMAL_MS)
                        }
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                        SpeechRecognizer.ERROR_CLIENT -> {
                            consecutiveErrorCount++
                            if (consecutiveErrorCount <= 6) {
                                scheduleNextListenCycle(RESTART_DELAY_BUSY_MS)
                            } else {
                                restoreMicBeep()
                                _isContinuousListening.value = false
                                _voiceError.value = "Voice recognizer is busy. Tap the mic to resume."
                            }
                        }
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                            consecutiveErrorCount++
                            if (consecutiveErrorCount <= 3) {
                                scheduleNextListenCycle(RESTART_DELAY_NETWORK_MS)
                            } else {
                                restoreMicBeep()
                                _isContinuousListening.value = false
                                _voiceError.value = "Network unavailable for speech recognition."
                            }
                        }
                        SpeechRecognizer.ERROR_AUDIO -> {
                            consecutiveErrorCount++
                            if (consecutiveErrorCount <= 2) {
                                scheduleNextListenCycle(RESTART_DELAY_BUSY_MS)
                            } else {
                                restoreMicBeep()
                                _isContinuousListening.value = false
                                _voiceError.value = "Audio recording error. Check microphone access."
                            }
                        }
                        else -> {
                            consecutiveErrorCount++
                            if (consecutiveErrorCount <= 3) {
                                scheduleNextListenCycle(RESTART_DELAY_BUSY_MS)
                            } else {
                                restoreMicBeep()
                                _isContinuousListening.value = false
                                _voiceError.value = "Voice recognition paused (code $error). Tap mic to restart."
                            }
                        }
                    }
                }

                override fun onResults(results: Bundle?) {
                    restoreMicBeep()
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spokenText = matches?.firstOrNull()?.trim().orEmpty()
                    destroyRecognizerOnly()
                    _partialTranscript.value = ""

                    if (spokenText.isNotEmpty()) {
                        consecutiveErrorCount = 0
                        continuousResultCallback?.invoke(spokenText)
                    } else if (_isContinuousListening.value && !isPausedForAssistantTurn) {
                        scheduleNextListenCycle(RESTART_DELAY_NORMAL_MS)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        _partialTranscript.value = partial
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.speechLocaleTag)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            }
            recognizer.startListening(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start SpeechRecognizer", e)
            restoreMicBeep()
            destroyRecognizerOnly()
            _isContinuousListening.value = false
            _voiceError.value = e.localizedMessage ?: "Unable to start voice recognition."
        }
    }

    private fun suppressMicBeep(autoRestoreMs: Long) {
        if (_isSpeaking.value) return
        val am = audioManager ?: return
        val candidateStreams = listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM)
        for (stream in candidateStreams) {
            if (stream in mutedStreamsByUs) continue
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    if (!am.isStreamMute(stream)) {
                        am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0)
                        mutedStreamsByUs.add(stream)
                    }
                } else {
                    @Suppress("DEPRECATION")
                    am.setStreamMute(stream, true)
                    mutedStreamsByUs.add(stream)
                }
            } catch (_: SecurityException) {
                // Some OEMs restrict STREAM_SYSTEM under DND; ignore safely.
            } catch (_: Exception) {
            }
        }
        if (mutedStreamsByUs.isNotEmpty()) {
            mainHandler.removeCallbacks(restoreBeepRunnable)
            mainHandler.postDelayed(restoreBeepRunnable, autoRestoreMs)
        }
    }

    private fun restoreMicBeep() {
        mainHandler.removeCallbacks(restoreBeepRunnable)
        val am = audioManager ?: return
        if (mutedStreamsByUs.isEmpty()) return
        val streams = mutedStreamsByUs.toList()
        mutedStreamsByUs.clear()
        for (stream in streams) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
                } else {
                    @Suppress("DEPRECATION")
                    am.setStreamMute(stream, false)
                }
            } catch (_: SecurityException) {
            } catch (_: Exception) {
            }
        }
    }

    private fun destroyRecognizerOnly() {
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        } finally {
            speechRecognizer = null
            _isListening.value = false
            _audioLevel.value = 0f
            _partialTranscript.value = ""
        }
    }

    fun speak(text: String, language: JaniLanguage, speechRate: Float = 1.0f): Boolean {
        restoreMicBeep()
        if (!isTtsReady || text.isBlank()) return false
        return try {
            val engine = tts ?: return false
            val targetLocale = LanguageEngine.toTtsLocale(language)
            val availability = engine.isLanguageAvailable(targetLocale)
            if (availability >= TextToSpeech.LANG_AVAILABLE) {
                engine.language = targetLocale
            } else {
                engine.language = Locale.US
            }
            engine.setSpeechRate(speechRate.coerceIn(0.5f, 2.0f))
            val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
            if (result == TextToSpeech.SUCCESS) {
                _isSpeaking.value = true
                true
            } else {
                _isSpeaking.value = false
                false
            }
        } catch (e: Exception) {
            Log.e(TAG, "TTS speak failed", e)
            _isSpeaking.value = false
            false
        }
    }

    fun stopSpeaking() {
        try {
            tts?.stop()
        } catch (_: Exception) {
        } finally {
            _isSpeaking.value = false
        }
    }

    fun clearError() {
        _voiceError.value = null
    }

    fun release() {
        isReleased = true
        _isContinuousListening.value = false
        isPausedForAssistantTurn = false
        mainHandler.removeCallbacksAndMessages(null)
        destroyRecognizerOnly()
        stopSpeaking()
        restoreMicBeep()
        try {
            tts?.shutdown()
        } catch (_: Exception) {
        } finally {
            tts = null
            isTtsReady = false
        }
    }
}
