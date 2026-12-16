package com.nasrii0133.anla.tts

object TtsTextChunker {

    const val DEFAULT_MAX_CHUNK_LENGTH = 360

    fun splitForSpeech(
        text: String,
        maxChunkLength: Int = DEFAULT_MAX_CHUNK_LENGTH
    ): List<String> {
        val safeLimit = maxChunkLength.coerceAtLeast(60)
        val normalized = text
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .trim()

        if (normalized.isEmpty()) return emptyList()

        val rawSegments = mutableListOf<String>()
        normalized.split(Regex("\\n+"))
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .forEach { paragraph ->
                rawSegments.addAll(splitParagraphIntoSentences(paragraph))
            }

        val chunks = mutableListOf<String>()
        val current = StringBuilder()

        fun flushCurrent() {
            val built = current.toString().trim()
            if (built.isNotEmpty()) {
                chunks.add(built)
            }
            current.clear()
        }

        for (segment in rawSegments) {
            if (segment.length > safeLimit) {
                flushCurrent()
                chunks.addAll(splitLongSegment(segment, safeLimit))
                continue
            }

            if (current.isEmpty()) {
                current.append(segment)
            } else if (current.length + 1 + segment.length <= safeLimit) {
                current.append(' ').append(segment)
            } else {
                flushCurrent()
                current.append(segment)
            }
        }

        flushCurrent()
        return chunks
    }

    private fun splitParagraphIntoSentences(paragraph: String): List<String> {
        val sentences = mutableListOf<String>()
        val current = StringBuilder()

        for (index in paragraph.indices) {
            val ch = paragraph[index]
            current.append(ch)
            val isSentenceEnd = ch == '.' || ch == '!' || ch == '?'
            val nextIsBoundary = index == paragraph.lastIndex || paragraph[index + 1].isWhitespace()

            if (isSentenceEnd && nextIsBoundary) {
                val sentence = current.toString().trim()
                if (sentence.isNotEmpty()) {
                    sentences.add(sentence)
                }
                current.clear()
            }
        }

        val remaining = current.toString().trim()
        if (remaining.isNotEmpty()) {
            sentences.add(remaining)
        }

        return sentences
    }

    private fun splitLongSegment(segment: String, maxChunkLength: Int): List<String> {
        val parts = mutableListOf<String>()
        val words = segment.split(' ').filter { it.isNotEmpty() }
        val current = StringBuilder()

        for (word in words) {
            if (word.length > maxChunkLength) {
                if (current.isNotEmpty()) {
                    parts.add(current.toString().trim())
                    current.clear()
                }
                var cursor = 0
                while (cursor < word.length) {
                    val end = (cursor + maxChunkLength).coerceAtMost(word.length)
                    parts.add(word.substring(cursor, end))
                    cursor = end
                }
                continue
            }

            if (current.isEmpty()) {
                current.append(word)
            } else if (current.length + 1 + word.length <= maxChunkLength) {
                current.append(' ').append(word)
            } else {
                parts.add(current.toString().trim())
                current.clear()
                current.append(word)
            }
        }

        if (current.isNotEmpty()) {
            parts.add(current.toString().trim())
        }

        return parts
    }
}
