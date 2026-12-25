package com.nasrii0133.anla.tts

import android.content.Context
import android.os.SystemClock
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
    val progressPercent: Int = 0,
    val errorMessage: String? = null
)

class TurkishTtsController(context: Context) {

    private val appContext = context.applicationContext
    private val lock = Any()
    private val turkishLocale = Locale.forLanguageTag("tr-TR")
    private val tracker = TtsPlaybackTracker(speechRate = SPEECH_RATE)

    private val _uiState = MutableStateFlow(TtsUiState())
    val uiState: StateFlow<TtsUiState> = _uiState.asStateFlow()

    private var tts: TextToSpeech? = null
    private var isReleased = false
    private var isInitFailed = false
    private var playbackSessionId = 0L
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

            engine.setSpeechRate(SPEECH_RATE)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    handleUtteranceStart(utteranceId)
                }

                override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                    handleUtteranceRangeStart(utteranceId, start, end)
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
            tracker.onPaused(SystemClock.elapsedRealtime())
            try {
                tts?.stop()
            } catch (_: Exception) {
                // Ignore stop failures during pause.
            }

            _uiState.value = _uiState.value.copy(
                playbackState = TtsPlaybackState.PAUSED,
                currentChunkNumber = (tracker.activeChunkIndex + 1).coerceAtMost(tracker.chunkCount),
                totalChunks = tracker.chunkCount,
                progressPercent = tracker.progressPercent(),
                errorMessage = null
            )
        }
    }

    fun resume() {
        synchronized(lock) {
            if (isReleased) return
            val currentState = _uiState.value
            if (currentState.playbackState != TtsPlaybackState.PAUSED) return
            if (!currentState.isTurkishSupported || tracker.isEmpty()) return

            val slice = tracker.currentSpeakSlice()
            if (slice == null) {
                resetToIdleLocked()
                return
            }

            playbackSessionId += 1
            val sessionId = playbackSessionId

            _uiState.value = currentState.copy(
                playbackState = TtsPlaybackState.PLAYING,
                currentChunkNumber = slice.chunkIndex + 1,
                totalChunks = tracker.chunkCount,
                progressPercent = tracker.progressPercent(),
                errorMessage = null
            )

            speakSliceLocked(sessionId, slice)
        }
    }

    fun stop() {
        synchronized(lock) {
            pendingSpeakRequest = null
            playbackSessionId += 1
            tracker.reset()
            try {
                tts?.stop()
            } catch (_: Exception) {
                // Ignore stop failures.
            }

            _uiState.value = _uiState.value.copy(
                playbackState = TtsPlaybackState.IDLE,
                activeTargetId = null,
                currentChunkNumber = 0,
                totalChunks = 0,
                progressPercent = 0
            )
        }
    }

    fun release() {
        synchronized(lock) {
            if (isReleased) return
            isReleased = true
            pendingSpeakRequest = null
            playbackSessionId += 1
            tracker.reset()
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
                totalChunks = 0,
                progressPercent = 0
            )
        }
    }

    private fun startSpeakingLocked(targetId: String, text: String) {
        if (!tracker.startNew(text)) {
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

        val firstSlice = tracker.currentSpeakSlice()
        if (firstSlice == null) {
            resetToIdleLocked()
            return
        }

        _uiState.value = _uiState.value.copy(
            playbackState = TtsPlaybackState.PLAYING,
            activeTargetId = targetId,
            currentChunkNumber = firstSlice.chunkIndex + 1,
            totalChunks = tracker.chunkCount,
            progressPercent = 0,
            errorMessage = null
        )

        speakSliceLocked(sessionId, firstSlice)
    }

    private fun speakSliceLocked(sessionId: Long, slice: TtsSpeakSlice) {
        val engine = tts
        if (engine == null) {
            resetToIdleLocked()
            return
        }

        val utteranceId = buildUtteranceId(sessionId, slice.chunkIndex, slice.baseOffsetInChunk)
        val result = try {
            engine.speak(slice.text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        } catch (_: Exception) {
            TextToSpeech.ERROR
        }

        if (result == TextToSpeech.ERROR) {
            tracker.reset()
            _uiState.value = _uiState.value.copy(
                playbackState = TtsPlaybackState.IDLE,
                activeTargetId = null,
                currentChunkNumber = 0,
                totalChunks = 0,
                progressPercent = 0,
                errorMessage = "Sesli okuma başlatılamadı. Cihazın TTS ayarlarını kontrol edin."
            )
        }
    }

    private fun handleUtteranceStart(utteranceId: String?) {
        val parsed = parseUtteranceId(utteranceId) ?: return
        synchronized(lock) {
            if (isReleased || parsed.sessionId != playbackSessionId) return
            tracker.onUtteranceStarted(
                chunkIndex = parsed.chunkIndex,
                baseOffsetInChunk = parsed.baseOffsetInChunk,
                nowMs = SystemClock.elapsedRealtime()
            )
            _uiState.value = _uiState.value.copy(
                playbackState = TtsPlaybackState.PLAYING,
                currentChunkNumber = parsed.chunkIndex + 1,
                totalChunks = tracker.chunkCount,
                progressPercent = tracker.progressPercent()
            )
        }
    }

    private fun handleUtteranceRangeStart(utteranceId: String?, start: Int, end: Int) {
        val parsed = parseUtteranceId(utteranceId) ?: return
        synchronized(lock) {
            if (isReleased || parsed.sessionId != playbackSessionId) return
            tracker.onRangeStart(
                chunkIndex = parsed.chunkIndex,
                relativeStart = start,
                relativeEnd = end
            )
            _uiState.value = _uiState.value.copy(
                progressPercent = tracker.progressPercent()
            )
        }
    }

    private fun handleUtteranceDone(utteranceId: String?) {
        val parsed = parseUtteranceId(utteranceId) ?: return
        synchronized(lock) {
            if (isReleased || parsed.sessionId != playbackSessionId) return
            val hasMore = tracker.onUtteranceDone(parsed.chunkIndex)
            if (hasMore) {
                val nextSlice = tracker.currentSpeakSlice()
                if (nextSlice != null) {
                    _uiState.value = _uiState.value.copy(
                        currentChunkNumber = nextSlice.chunkIndex + 1,
                        totalChunks = tracker.chunkCount,
                        progressPercent = tracker.progressPercent()
                    )
                    speakSliceLocked(parsed.sessionId, nextSlice)
                } else {
                    resetToIdleLocked()
                }
            } else {
                resetToIdleLocked()
            }
        }
    }

    private fun handleUtteranceError(utteranceId: String?) {
        val parsed = parseUtteranceId(utteranceId) ?: return
        synchronized(lock) {
            if (isReleased || parsed.sessionId != playbackSessionId) return
            tracker.reset()
            _uiState.value = _uiState.value.copy(
                playbackState = TtsPlaybackState.IDLE,
                activeTargetId = null,
                currentChunkNumber = 0,
                totalChunks = 0,
                progressPercent = 0,
                errorMessage = "Sesli okuma sırasında bir hata oluştu."
            )
        }
    }

    private fun resetToIdleLocked() {
        tracker.reset()
        _uiState.value = _uiState.value.copy(
            playbackState = TtsPlaybackState.IDLE,
            activeTargetId = null,
            currentChunkNumber = 0,
            totalChunks = 0,
            progressPercent = 0
        )
    }

    private data class ParsedUtteranceId(
        val sessionId: Long,
        val chunkIndex: Int,
        val baseOffsetInChunk: Int
    )

    private fun buildUtteranceId(sessionId: Long, chunkIndex: Int, baseOffsetInChunk: Int): String {
        return "anla_tts_${sessionId}_${chunkIndex}_$baseOffsetInChunk"
    }

    private fun parseUtteranceId(utteranceId: String?): ParsedUtteranceId? {
        if (utteranceId.isNullOrBlank() || !utteranceId.startsWith("anla_tts_")) return null
        val parts = utteranceId.removePrefix("anla_tts_").split('_')
        if (parts.size != 3) return null
        val sessionId = parts[0].toLongOrNull() ?: return null
        val chunkIndex = parts[1].toIntOrNull() ?: return null
        val baseOffset = parts[2].toIntOrNull() ?: return null
        return ParsedUtteranceId(sessionId, chunkIndex, baseOffset)
    }

    companion object {
        private const val SPEECH_RATE = 0.98f
        const val TARGET_AI_SUMMARY = "ai_summary"
        const val TARGET_QUICK_SUMMARY = "quick_summary"
    }
}
