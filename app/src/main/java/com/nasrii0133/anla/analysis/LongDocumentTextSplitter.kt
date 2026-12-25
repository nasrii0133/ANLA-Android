package com.nasrii0133.anla.analysis

/**
 * Uzun PDF, Word ve TXT belgelerini Gemini istek sınırlarını aşmadan ve Türkçe kelimeleri
 * ortasından bölmeden paragraf sınırlarında anlamlı parçalara ayırır.
 */
object LongDocumentTextSplitter {

    const val SINGLE_REQUEST_MAX_CHARS: Int = 24_000
    const val CHUNK_TARGET_CHARS: Int = 18_000
    const val MAX_TOTAL_ANALYSIS_CHARS: Int = 180_000
    const val MAX_CHUNKS: Int = 10

    fun splitForAnalysis(
        text: String,
        maxChunkChars: Int = CHUNK_TARGET_CHARS
    ): List<String> {
        val normalized = text
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .trim()
        if (normalized.isEmpty()) return emptyList()

        val safeLimit = maxChunkChars.coerceAtLeast(1_000)
        if (normalized.length <= safeLimit) return listOf(normalized)

        val paragraphs = normalized.split(Regex("\n{2,}")).map { it.trim() }.filter { it.isNotEmpty() }
        val chunks = mutableListOf<String>()
        val current = StringBuilder()

        fun flushCurrent() {
            val built = current.toString().trim()
            if (built.isNotEmpty()) {
                chunks.add(built)
            }
            current.clear()
        }

        for (para in paragraphs) {
            if (para.length > safeLimit) {
                if (current.isNotEmpty()) flushCurrent()
                splitLargeParagraph(para, safeLimit, chunks)
            } else if (current.isEmpty()) {
                current.append(para)
            } else if (current.length + 2 + para.length <= safeLimit) {
                current.append("\n\n").append(para)
            } else {
                flushCurrent()
                current.append(para)
            }
        }
        flushCurrent()

        return chunks
    }

    private fun splitLargeParagraph(
        paragraph: String,
        maxChars: Int,
        output: MutableList<String>
    ) {
        var cursor = 0
        while (cursor < paragraph.length) {
            val remaining = paragraph.length - cursor
            if (remaining <= maxChars) {
                output.add(paragraph.substring(cursor).trim())
                break
            }

            val windowEnd = cursor + maxChars
            val slice = paragraph.substring(cursor, windowEnd)

            // Önce cümle sonu, sonra satır sonu, sonra kelime boşluğu sınırını tercih et
            val sentenceBreak = maxOf(
                slice.lastIndexOf(". "),
                slice.lastIndexOf("! "),
                slice.lastIndexOf("? "),
                slice.lastIndexOf('\n')
            )
            val wordBreak = slice.lastIndexOf(' ')

            val cutLength = when {
                sentenceBreak >= maxChars / 2 -> sentenceBreak + 1
                wordBreak >= maxChars / 2 -> wordBreak
                else -> maxChars
            }

            val part = paragraph.substring(cursor, cursor + cutLength).trim()
            if (part.isNotEmpty()) {
                output.add(part)
            }
            cursor += cutLength
            while (cursor < paragraph.length && paragraph[cursor].isWhitespace()) {
                cursor++
            }
        }
    }
}
