package com.nasrii0133.anla.tts

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class TtsPlaybackState {
    IDLE,
    PLAYING,
    PAUSED
}

data class TtsUiState(
    val isInitialized: Boolean = false,
    val isTurkishSupported: Boolean = false,
    val playbackState: TtsPlaybackState = TtsPlaybackState.IDLE,
    val activeTargetId: String? = null,
    val currentChunkNumber: Int = 0,
    val totalChunks: Int = 0,
    val errorMessage: String? = null
)

class TurkishTtsController(context: Context) {

    private val appContext = context.applicationContext
    private val lock = Any()
    private val turkishLocale = Locale.forLanguageTag("tr-TR")

    private val _uiState = MutableStateFlow(TtsUiState())
    val uiState: StateFlow<TtsUiState> = _uiState.asStateFlow()

    private var tts: TextToSpeech? = null
    private var isReleased = false
    private var isInitFailed = false
    private var playbackSessionId = 0L
    private var chunks: List<String> = emptyList()
    private var currentChunkIndex = 0
    private var pendingSpeakRequest: Pair<String, String>? = null

    init {
        try {
            tts = TextToSpeech(appContext) { status ->
                onTtsInitialized(status)
            }
        } catch (_: Exception) {
            synchronized(lock) {
                isInitFailed = true
                _uiState.value = TtsUiState(
                    isInitialized = true,
                    isTurkishSupported = false,
                    errorMessage = "Bu cihazda sesli okuma servisi başlatılamadı."
                )
            }
        }
    }

    private fun onTtsInitialized(status: Int) {
        synchronized(lock) {
            if (isReleased) return

            val engine = tts
            if (status != TextToSpeech.SUCCESS || engine == null) {
                isInitFailed = true
                pendingSpeakRequest = null
                _uiState.value = TtsUiState(
                    isInitialized = true,
                    isTurkishSupported = false,
                    errorMessage = "Cihazın metin okuma (TTS) motoru başlatılamadı."
                )
                return
            }

            val languageResult = try {
                engine.setLanguage(turkishLocale)
            } catch (_: Exception) {
                TextToSpeech.LANG_NOT_SUPPORTED
            }

            val supported = languageResult != TextToSpeech.LANG_MISSING_DATA &&
                languageResult != TextToSpeech.LANG_NOT_SUPPORTED

            if (!supported) {
                pendingSpeakRequest = null
                _uiState.value = TtsUiState(
                    isInitialized = true,
                    isTurkishSupported = false,
                    errorMessage = "Bu cihazda Türkçe sesli okuma desteği bulunmuyor. Cihaz ayarlarından Türkçe TTS ses verisini yükleyebilirsiniz."
                )
                return
            }

            engine.setSpeechRate(0.98f)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    handleUtteranceStart(utteranceId)
                }

                override fun onDone(utteranceId: String?) {
                    handleUtteranceDone(utteranceId)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    handleUtteranceError(utteranceId)
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    handleUtteranceError(utteranceId)
                }
            })

            _uiState.value = TtsUiState(
                isInitialized = true,
                isTurkishSupported = true
            )

            val pending = pendingSpeakRequest
            pendingSpeakRequest = null
            if (pending != null) {
                startSpeakingLocked(pending.first, pending.second)
            }
        }
    }

    fun speak(targetId: String, text: String) {
        synchronized(lock) {
            if (isReleased) return

            val cleaned = text.trim()
            if (cleaned.isEmpty()) {
                _uiState.value = _uiState.value.copy(
                    errorMessage = "Sesli okunacak metin bulunamadı."
                )
                return
            }

            if (isInitFailed) {
                _uiState.value = _uiState.value.copy(
                    errorMessage = "Bu cihazda sesli okuma servisi kullanılamıyor."
                )
                return
            }

            if (!_uiState.value.isInitialized) {
                pendingSpeakRequest = targetId to cleaned
                _uiState.value = _uiState.value.copy(
                    activeTargetId = targetId,
                    errorMessage = null
                )
                return
            }

            if (!_uiState.value.isTurkishSupported) {
                _uiState.value = _uiState.value.copy(
                    errorMessage = "Bu cihazda Türkçe sesli okuma desteği bulunmuyor. Cihaz ayarlarından Türkçe TTS ses verisini yükleyebilirsiniz."
                )
                return
            }

            startSpeakingLocked(targetId, cleaned)
        }
    }

    fun pause() {
        synchronized(lock) {
            if (isReleased) return
            if (_uiState.value.playbackState != TtsPlaybackState.PLAYING) return

            playbackSessionId += 1
            try {
                tts?.stop()
            } catch (_: Exception) {
                // Ignore stop failures during pause.
            }

            _uiState.value = _uiState.value.copy(
                playbackState = TtsPlaybackState.PAUSED,
                errorMessage = null
            )
        }
    }

    fun resume() {
        synchronized(lock) {
            if (isReleased) return
            val currentState = _uiState.value
            if (currentState.playbackState != TtsPlaybackState.PAUSED) return
            if (!currentState.isTurkishSupported || chunks.isEmpty()) return

            val safeIndex = currentChunkIndex.coerceIn(0, chunks.lastIndex)
            currentChunkIndex = safeIndex
            playbackSessionId += 1
            val sessionId = playbackSessionId

            _uiState.value = currentState.copy(
                playbackState = TtsPlaybackState.PLAYING,
                currentChunkNumber = safeIndex + 1,
                totalChunks = chunks.size,
                errorMessage = null
            )

            speakChunkLocked(sessionId, safeIndex)
        }
    }

    fun stop() {
        synchronized(lock) {
            pendingSpeakRequest = null
            playbackSessionId += 1
            chunks = emptyList()
            currentChunkIndex = 0
            try {
                tts?.stop()
            } catch (_: Exception) {
                // Ignore stop failures.
            }

            _uiState.value = _uiState.value.copy(
                playbackState = TtsPlaybackState.IDLE,
                activeTargetId = null,
                currentChunkNumber = 0,
                totalChunks = 0
            )
        }
    }

    fun release() {
        synchronized(lock) {
            if (isReleased) return
            isReleased = true
            pendingSpeakRequest = null
            playbackSessionId += 1
            chunks = emptyList()
            currentChunkIndex = 0
            try {
                tts?.stop()
                tts?.shutdown()
            } catch (_: Exception) {
                // Ignore shutdown exceptions on release.
            }
            tts = null
            _uiState.value = _uiState.value.copy(
                playbackState = TtsPlaybackState.IDLE,
                activeTargetId = null,
                currentChunkNumber = 0,
                totalChunks = 0
            )
        }
    }

    private fun startSpeakingLocked(targetId: String, text: String) {
        val preparedChunks = TtsTextChunker.splitForSpeech(text)
        if (preparedChunks.isEmpty()) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Sesli okunacak metin bulunamadı."
            )
            return
        }

        // Aynı anda birden fazla sesli okuma başlamasını engelle.
        playbackSessionId += 1
        val sessionId = playbackSessionId
        try {
            tts?.stop()
        } catch (_: Exception) {
            // Ignore previous stop errors.
        }

        chunks = preparedChunks
        currentChunkIndex = 0

        _uiState.value = _uiState.value.copy(
            playbackState = TtsPlaybackState.PLAYING,
            activeTargetId = targetId,
            currentChunkNumber = 1,
            totalChunks = preparedChunks.size,
            errorMessage = null
        )

        speakChunkLocked(sessionId, 0)
    }

    private fun speakChunkLocked(sessionId: Long, index: Int) {
        val engine = tts
        if (engine == null || index !in chunks.indices) {
            resetToIdleLocked()
            return
        }

        val utteranceId = buildUtteranceId(sessionId, index)
        val result = try {
            engine.speak(chunks[index], TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        } catch (_: Exception) {
            TextToSpeech.ERROR
        }

        if (result == TextToSpeech.ERROR) {
            chunks = emptyList()
            currentChunkIndex = 0
            _uiState.value = _uiState.value.copy(
                playbackState = TtsPlaybackState.IDLE,
                activeTargetId = null,
                currentChunkNumber = 0,
                totalChunks = 0,
                errorMessage = "Sesli okuma başlatılamadı. Cihazın TTS ayarlarını kontrol edin."
            )
        }
    }

    private fun handleUtteranceStart(utteranceId: String?) {
        val parsed = parseUtteranceId(utteranceId) ?: return
        synchronized(lock) {
            if (isReleased || parsed.first != playbackSessionId) return
            currentChunkIndex = parsed.second
            _uiState.value = _uiState.value.copy(
                playbackState = TtsPlaybackState.PLAYING,
                currentChunkNumber = parsed.second + 1,
                totalChunks = chunks.size
            )
        }
    }

    private fun handleUtteranceDone(utteranceId: String?) {
        val parsed = parseUtteranceId(utteranceId) ?: return
        synchronized(lock) {
            if (isReleased || parsed.first != playbackSessionId) return
            val nextIndex = parsed.second + 1
            if (nextIndex < chunks.size) {
                currentChunkIndex = nextIndex
                _uiState.value = _uiState.value.copy(
                    currentChunkNumber = nextIndex + 1,
                    totalChunks = chunks.size
                )
                speakChunkLocked(parsed.first, nextIndex)
            } else {
                resetToIdleLocked()
            }
        }
    }

    private fun handleUtteranceError(utteranceId: String?) {
        val parsed = parseUtteranceId(utteranceId) ?: return
        synchronized(lock) {
            if (isReleased || parsed.first != playbackSessionId) return
            chunks = emptyList()
            currentChunkIndex = 0
            _uiState.value = _uiState.value.copy(
                playbackState = TtsPlaybackState.IDLE,
                activeTargetId = null,
                currentChunkNumber = 0,
                totalChunks = 0,
                errorMessage = "Sesli okuma sırasında bir hata oluştu."
            )
        }
    }

    private fun resetToIdleLocked() {
        chunks = emptyList()
        currentChunkIndex = 0
        _uiState.value = _uiState.value.copy(
            playbackState = TtsPlaybackState.IDLE,
            activeTargetId = null,
            currentChunkNumber = 0,
            totalChunks = 0
        )
    }

    private fun buildUtteranceId(sessionId: Long, chunkIndex: Int): String {
        return "anla_tts_${sessionId}_$chunkIndex"
    }

    private fun parseUtteranceId(utteranceId: String?): Pair<Long, Int>? {
        if (utteranceId.isNullOrBlank() || !utteranceId.startsWith("anla_tts_")) return null
        val parts = utteranceId.removePrefix("anla_tts_").split('_')
        if (parts.size != 2) return null
        val sessionId = parts[0].toLongOrNull() ?: return null
        val chunkIndex = parts[1].toIntOrNull() ?: return null
        return sessionId to chunkIndex
    }

    companion object {
        const val TARGET_AI_SUMMARY = "ai_summary"
        const val TARGET_QUICK_SUMMARY = "quick_summary"
    }
}
