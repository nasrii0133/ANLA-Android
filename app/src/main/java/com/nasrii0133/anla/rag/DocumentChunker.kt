package com.nasrii0133.anla.rag

object DocumentChunker {

    const val DEFAULT_MAX_CHUNK_CHARS = 750
    const val DEFAULT_OVERLAP_CHARS = 100

    private val sectionHeaderRegex = Regex(
        pattern = "^((?:MADDE|Madde|BÖLÜM|Bölüm|BOLUM|Bolum|SAYFA|Sayfa|EK|Ek)\\s*[-–:.]?\\s*\\d+[^\\n]{0,60}|\\d+(?:\\.\\d+){0,2}[.)]\\s+[A-ZÇĞİÖŞÜ][^\\n]{2,60})$"
    )

    private val allCapsHeadingRegex = Regex(
        pattern = "^[A-ZÇĞİÖŞÜ0-9\\s\\-–/:()]{4,55}$"
    )

    fun chunkDocument(
        documentText: String,
        maxChunkChars: Int = DEFAULT_MAX_CHUNK_CHARS,
        overlapChars: Int = DEFAULT_OVERLAP_CHARS
    ): List<DocumentChunk> {
        val safeMax = maxChunkChars.coerceAtLeast(180)
        val safeOverlap = overlapChars.coerceIn(0, safeMax / 3)

        val normalized = documentText
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .trim()

        if (normalized.isEmpty()) return emptyList()

        val blocks = extractSectionBlocks(normalized)
        val chunks = mutableListOf<DocumentChunk>()
        var chunkIndex = 0

        for ((sectionLabel, sectionContent) in blocks) {
            val splitParts = splitSectionContent(sectionContent, safeMax, safeOverlap)
            for (part in splitParts) {
                if (part.isNotBlank()) {
                    chunks.add(
                        DocumentChunk(
                            index = chunkIndex,
                            sectionLabel = sectionLabel,
                            text = part
                        )
                    )
                    chunkIndex += 1
                }
            }
        }

        return chunks
    }

    private fun extractSectionBlocks(text: String): List<Pair<String, String>> {
        val lines = text.lines()
        val blocks = mutableListOf<Pair<String, String>>()
        var currentLabel = "Bölüm 1"
        var sectionCounter = 1
        val currentBuffer = StringBuilder()

        fun flushBlock() {
            val content = currentBuffer.toString().trim()
            if (content.isNotEmpty()) {
                blocks.add(currentLabel to content)
            }
            currentBuffer.clear()
        }

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                if (currentBuffer.isNotEmpty() && !currentBuffer.endsWith("\n\n")) {
                    currentBuffer.append("\n\n")
                }
                continue
            }

            val detectedHeading = detectSectionLabel(line)
            if (detectedHeading != null) {
                if (currentBuffer.isNotEmpty()) {
                    flushBlock()
                    sectionCounter += 1
                }
                currentLabel = detectedHeading
                currentBuffer.append(line).append("\n")
            } else {
                if (currentBuffer.isEmpty() && blocks.isNotEmpty() && currentLabel == "Bölüm 1") {
                    sectionCounter += 1
                    currentLabel = "Bölüm $sectionCounter"
                }
                currentBuffer.append(line).append("\n")
            }
        }

        flushBlock()
        return blocks
    }

    private fun detectSectionLabel(line: String): String? {
        val cleaned = line.trim()
        if (cleaned.length < 4 || cleaned.length > 80) return null

        if (sectionHeaderRegex.matches(cleaned)) {
            return cleaned.take(55).trimEnd(':', '-', '–', '.')
        }

        val hasLetters = cleaned.any { it.isLetter() }
        val wordCount = cleaned.split(Regex("\\s+")).size
        if (hasLetters && wordCount in 1..6 && allCapsHeadingRegex.matches(cleaned)) {
            return cleaned.take(50).trimEnd(':', '-', '–')
        }

        return null
    }

    private fun splitSectionContent(
        content: String,
        maxChunkChars: Int,
        overlapChars: Int
    ): List<String> {
        val trimmed = content.trim()
        if (trimmed.length <= maxChunkChars) {
            return listOf(trimmed)
        }

        val paragraphs = trimmed
            .split(Regex("\\n{2,}"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val parts = mutableListOf<String>()
        val current = StringBuilder()

        fun flushWithCarry() {
            val built = current.toString().trim()
            if (built.isNotEmpty()) {
                parts.add(built)
            }
            current.clear()
            if (overlapChars > 0 && built.length > overlapChars) {
                val tail = extractCleanOverlapTail(built, overlapChars)
                if (tail.isNotEmpty()) {
                    current.append(tail)
                }
            }
        }

        for (paragraph in paragraphs) {
            if (paragraph.length > maxChunkChars) {
                if (current.isNotEmpty()) {
                    parts.add(current.toString().trim())
                    current.clear()
                }
                parts.addAll(splitOversizedParagraph(paragraph, maxChunkChars, overlapChars))
                continue
            }

            if (current.isEmpty()) {
                current.append(paragraph)
            } else if (current.length + 2 + paragraph.length <= maxChunkChars) {
                current.append("\n\n").append(paragraph)
            } else {
                flushWithCarry()
                if (current.isEmpty()) {
                    current.append(paragraph)
                } else if (current.length + 2 + paragraph.length <= maxChunkChars) {
                    current.append("\n\n").append(paragraph)
                } else {
                    current.clear()
                    current.append(paragraph)
                }
            }
        }

        val remaining = current.toString().trim()
        if (remaining.isNotEmpty() && remaining != parts.lastOrNull()) {
            parts.add(remaining)
        }

        return parts
    }

    private fun splitOversizedParagraph(
        paragraph: String,
        maxChunkChars: Int,
        overlapChars: Int
    ): List<String> {
        val result = mutableListOf<String>()
        var start = 0
        val length = paragraph.length

        while (start < length) {
            var end = (start + maxChunkChars).coerceAtMost(length)
            if (end < length) {
                val sentenceBreak = maxOf(
                    paragraph.lastIndexOf('.', end),
                    paragraph.lastIndexOf('。', end),
                    paragraph.lastIndexOf('！', end),
                    paragraph.lastIndexOf('？', end)
                )
                val spaceBreak = maxOf(
                    paragraph.lastIndexOf(' ', end),
                    paragraph.lastIndexOf('、', end)
                )
                end = when {
                    sentenceBreak > start + (maxChunkChars / 2) -> sentenceBreak + 1
                    spaceBreak > start + (maxChunkChars / 2) -> spaceBreak
                    else -> end
                }
            }

            val slice = paragraph.substring(start, end).trim()
            if (slice.isNotEmpty()) {
                result.add(slice)
            }

            if (end >= length) break
            val nextStart = (end - overlapChars).coerceAtLeast(start + 1)
            val adjustedNextStart = paragraph.indexOf(' ', nextStart)
            start = if (adjustedNextStart in nextStart until end) adjustedNextStart + 1 else nextStart
        }

        return result
    }

    private fun extractCleanOverlapTail(text: String, overlapChars: Int): String {
        val rawStart = (text.length - overlapChars).coerceAtLeast(0)
        val spaceIndex = text.indexOf(' ', rawStart)
        val safeStart = if (spaceIndex in rawStart until text.length) spaceIndex + 1 else rawStart
        return text.substring(safeStart).trim()
    }
}
