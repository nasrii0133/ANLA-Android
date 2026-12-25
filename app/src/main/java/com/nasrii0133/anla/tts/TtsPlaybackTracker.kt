package com.nasrii0133.anla.tts

data class TtsSpeakSlice(
    val chunkIndex: Int,
    val baseOffsetInChunk: Int,
    val text: String
)

/**
 * Android TextToSpeech doğrudan pause/resume desteklemediği için
 * parça (chunk) ve karakter/kelime konumunu güvenli biçimde takip eder.
 *
 * Birincil yöntem: UtteranceProgressListener.onRangeStart() ile kesin kelime konumu.
 * Geri dönüş (fallback): onRangeStart desteklenmeyen eski/özel TTS motorlarında
 * geçen süreye dayalı muhafazakâr cümle/kelime sınırı tahmini.
 */
internal class TtsPlaybackTracker(
    private val speechRate: Float = 0.98f
) {
    private var chunks: List<String> = emptyList()
    private var currentChunkIndex: Int = 0
    private var currentCharOffsetInChunk: Int = 0
    private var currentUtteranceBaseOffset: Int = 0
    private var utteranceStartedAtMs: Long = 0L
    private var hasExactRangeForUtterance: Boolean = false
    private var totalCharacters: Int = 0

    val chunkCount: Int
        get() = chunks.size

    val activeChunkIndex: Int
        get() = currentChunkIndex

    val activeCharOffsetInChunk: Int
        get() = currentCharOffsetInChunk

    fun isEmpty(): Boolean = chunks.isEmpty()

    fun startNew(
        text: String,
        maxChunkLength: Int = TtsTextChunker.DEFAULT_MAX_CHUNK_LENGTH
    ): Boolean {
        val prepared = TtsTextChunker.splitForSpeech(text, maxChunkLength)
        if (prepared.isEmpty()) {
            reset()
            return false
        }
        chunks = prepared
        currentChunkIndex = 0
        currentCharOffsetInChunk = 0
        currentUtteranceBaseOffset = 0
        utteranceStartedAtMs = 0L
        hasExactRangeForUtterance = false
        totalCharacters = prepared.sumOf { it.length }.coerceAtLeast(1)
        return true
    }

    fun currentSpeakSlice(): TtsSpeakSlice? {
        while (currentChunkIndex in chunks.indices) {
            val chunk = chunks[currentChunkIndex]
            val safeOffset = skipLeadingSpacesAndSeparators(
                chunk,
                currentCharOffsetInChunk.coerceIn(0, chunk.length)
            )
            if (safeOffset < chunk.length) {
                val sliceText = chunk.substring(safeOffset).trim()
                if (sliceText.isNotEmpty() && sliceText.any { it.isLetterOrDigit() }) {
                    currentCharOffsetInChunk = safeOffset
                    return TtsSpeakSlice(
                        chunkIndex = currentChunkIndex,
                        baseOffsetInChunk = safeOffset,
                        text = sliceText
                    )
                }
            }
            // Kalan kısımda okunacak kelime yoksa sıradaki parçaya geç.
            currentChunkIndex += 1
            currentCharOffsetInChunk = 0
            currentUtteranceBaseOffset = 0
        }
        return null
    }

    fun onUtteranceStarted(
        chunkIndex: Int,
        baseOffsetInChunk: Int,
        nowMs: Long
    ) {
        if (chunkIndex !in chunks.indices) return
        val chunkLength = chunks[chunkIndex].length
        currentChunkIndex = chunkIndex
        currentUtteranceBaseOffset = baseOffsetInChunk.coerceIn(0, chunkLength)
        currentCharOffsetInChunk = currentUtteranceBaseOffset
        utteranceStartedAtMs = nowMs
        hasExactRangeForUtterance = false
    }

    fun onRangeStart(
        chunkIndex: Int,
        relativeStart: Int,
        relativeEnd: Int
    ) {
        if (chunkIndex !in chunks.indices) return
        val chunk = chunks[chunkIndex]
        val clampedRelativeStart = relativeStart.coerceAtLeast(0)
        val rawAbsolute = (currentUtteranceBaseOffset + clampedRelativeStart)
            .coerceIn(0, chunk.length)

        // Kelime ortasından kesilmeyi önlemek için kelimenin başlangıcına hizala.
        val aligned = snapToWordStart(chunk, rawAbsolute)
        if (aligned >= currentCharOffsetInChunk) {
            currentCharOffsetInChunk = aligned
        } else if (relativeEnd > relativeStart) {
            currentCharOffsetInChunk = aligned
        }
        hasExactRangeForUtterance = true
    }

    fun onPaused(nowMs: Long) {
        if (currentChunkIndex !in chunks.indices) return
        val chunk = chunks[currentChunkIndex]

        if (hasExactRangeForUtterance) {
            currentCharOffsetInChunk = currentCharOffsetInChunk.coerceIn(0, chunk.length)
            utteranceStartedAtMs = 0L
            return
        }

        // Geri dönüş (fallback): onRangeStart üretmeyen motorlarda geçen süreye göre güvenli tahmin.
        if (utteranceStartedAtMs > 0L && nowMs > utteranceStartedAtMs) {
            val elapsedMs = nowMs - utteranceStartedAtMs
            if (elapsedMs >= MIN_FALLBACK_ELAPSED_MS) {
                val remainingLength = (chunk.length - currentUtteranceBaseOffset).coerceAtLeast(0)
                if (remainingLength > 12) {
                    val estimatedChars = ((elapsedMs / 1000.0) * FALLBACK_CHARS_PER_SECOND * speechRate).toInt()
                    val maxAdvance = ((remainingLength * 0.85).toInt()).coerceAtLeast(0)
                    val safeAdvance = estimatedChars.coerceIn(0, maxAdvance)
                    val candidateOffset = (currentUtteranceBaseOffset + safeAdvance)
                        .coerceIn(currentUtteranceBaseOffset, chunk.length)
                    currentCharOffsetInChunk = snapToSafeResumeBoundary(
                        chunk = chunk,
                        minOffset = currentUtteranceBaseOffset,
                        candidateOffset = candidateOffset
                    )
                }
            }
        }
        utteranceStartedAtMs = 0L
    }

    fun onUtteranceDone(chunkIndex: Int): Boolean {
        if (chunkIndex !in chunks.indices) {
            reset()
            return false
        }
        val nextIndex = chunkIndex + 1
        currentChunkIndex = nextIndex
        currentCharOffsetInChunk = 0
        currentUtteranceBaseOffset = 0
        utteranceStartedAtMs = 0L
        hasExactRangeForUtterance = false
        return nextIndex < chunks.size
    }

    fun progressPercent(): Int {
        if (chunks.isEmpty() || totalCharacters <= 0) return 0
        var spokenChars = 0
        for (idx in 0 until currentChunkIndex.coerceAtMost(chunks.size)) {
            spokenChars += chunks[idx].length
        }
        if (currentChunkIndex in chunks.indices) {
            spokenChars += currentCharOffsetInChunk.coerceIn(0, chunks[currentChunkIndex].length)
        }
        return ((spokenChars * 100) / totalCharacters).coerceIn(0, 100)
    }

    fun reset() {
        chunks = emptyList()
        currentChunkIndex = 0
        currentCharOffsetInChunk = 0
        currentUtteranceBaseOffset = 0
        utteranceStartedAtMs = 0L
        hasExactRangeForUtterance = false
        totalCharacters = 0
    }

    private fun skipLeadingSpacesAndSeparators(text: String, offset: Int): Int {
        var idx = offset.coerceIn(0, text.length)
        while (idx < text.length && (text[idx].isWhitespace() || text[idx] == ',' || text[idx] == ';' || text[idx] == ':')) {
            idx += 1
        }
        return idx
    }

    private fun snapToWordStart(text: String, offset: Int): Int {
        var idx = offset.coerceIn(0, text.length)
        if (idx >= text.length) return text.length
        while (idx > 0 && !text[idx - 1].isWhitespace() && !isPunctuationBoundary(text[idx - 1])) {
            idx -= 1
        }
        return skipLeadingSpacesAndSeparators(text, idx)
    }

    private fun snapToSafeResumeBoundary(
        chunk: String,
        minOffset: Int,
        candidateOffset: Int
    ): Int {
        val safeCandidate = candidateOffset.coerceIn(minOffset, chunk.length)
        // Önce geriye doğru en yakın cümle sonunu ara; çok uzak değilse cümle başından devam et.
        val sentenceSearchLimit = (safeCandidate - 65).coerceAtLeast(minOffset)
        for (i in (safeCandidate - 1) downTo sentenceSearchLimit) {
            val ch = chunk[i]
            if ((ch == '.' || ch == '!' || ch == '?') && i + 1 < chunk.length && chunk[i + 1].isWhitespace()) {
                return skipLeadingSpacesAndSeparators(chunk, i + 1)
            }
        }
        // Cümle sınırı yakında değilse kelime başlangıcına hizala.
        return snapToWordStart(chunk, safeCandidate).coerceAtLeast(minOffset)
    }

    private fun isPunctuationBoundary(ch: Char): Boolean {
        return ch == '.' || ch == '!' || ch == '?' || ch == ';' || ch == ':' || ch == '\n'
    }

    companion object {
        private const val MIN_FALLBACK_ELAPSED_MS = 650L
        private const val FALLBACK_CHARS_PER_SECOND = 11.5
    }
}
