package com.nasrii0133.anla.rag

import kotlin.math.ln

object LocalRagRetriever {

    const val DEFAULT_MAX_CHUNKS = 5
    const val DEFAULT_MAX_CONTEXT_CHARS = 3800

    private val dateRegex = Regex(
        pattern = "\\b(\\d{1,2}[./-]\\d{1,2}[./-]\\d{2,4}|\\d{4}[./-]\\d{1,2}[./-]\\d{1,2}|\\d{1,2}\\s+(?:ocak|subat|şubat|mart|nisan|mayis|mayıs|haziran|temmuz|agustos|ağustos|eylul|eylül|ekim|kasim|kasım|aralik|aralık))\\b",
        option = RegexOption.IGNORE_CASE
    )

    private val amountRegex = Regex(
        pattern = "(\\d+[.,]?\\d*\\s*(?:tl|try|₺|eur|euro|€|usd|\\$|%)|(?:tl|₺|\\$|€)\\s*\\d+[.,]?\\d*)",
        option = RegexOption.IGNORE_CASE
    )

    private val turkishStopWords = setOf(
        "ve", "veya", "ile", "icin", "için", "bu", "su", "şu", "o", "bir", "iki",
        "de", "da", "mi", "mı", "mu", "mü", "midir", "mıdır", "ne", "nedir",
        "neler", "nelerdir", "nasil", "nasıl", "var", "yok", "gibi", "daha",
        "cok", "çok", "en", "olan", "olarak", "ki", "ama", "fakat", "ancak",
        "ise", "gore", "göre", "kadar", "sonra", "once", "önce", "hakkinda",
        "hakkında", "belge", "belgede", "belgenin", "metin", "metinde",
        "olur", "olursa", "edilir", "yapilir", "yapılır", "hangi", "kim",
        "kime", "neyi", "neden", "the", "and", "for", "with", "this", "that",
        "what", "when", "where", "does", "are", "is", "in", "on", "of", "to"
    )

    private val dateQueryHints = setOf(
        "tarih", "tarihi", "tarihler", "tarihleri", "vade", "vadesi",
        "sure", "süre", "suresi", "süresi", "zaman", "gun", "gün", "ay", "yil", "yıl"
    )

    private val amountQueryHints = setOf(
        "ucret", "ücret", "tutar", "tutari", "fiyat", "bedel", "bedeli",
        "odeme", "ödeme", "ceza", "cezasi", "cezası", "faiz", "faizi",
        "tl", "para", "maliyet", "borc", "borç", "fatura", "kira"
    )

    private val obligationQueryHints = setOf(
        "yukumluluk", "yükümlülük", "yukumlulukler", "yükümlülükler",
        "sorumluluk", "sorumluluklar", "taraf", "taraflar", "taraflarin",
        "borc", "borç", "hak", "haklar", "fesih", "gecikme", "ihlal"
    )

    fun retrieveRelevantChunks(
        chunks: List<DocumentChunk>,
        question: String,
        maxChunks: Int = DEFAULT_MAX_CHUNKS,
        maxContextChars: Int = DEFAULT_MAX_CONTEXT_CHARS
    ): List<RetrievedChunk> {
        if (chunks.isEmpty()) return emptyList()
        val safeMaxChunks = maxChunks.coerceAtLeast(1)
        val safeBudget = maxContextChars.coerceAtLeast(400)

        val queryTokens = tokenizeMeaningful(question)
        val queryStems = queryTokens.map { stemToken(it) }.toSet()

        val chunkTokenLists = chunks.map { chunk ->
            tokenizeAll(chunk.text)
        }
        val chunkLabelTokens = chunks.map { chunk ->
            tokenizeAll(chunk.sectionLabel)
        }

        // Compute IDF across chunks for TF-IDF weighting
        val totalChunks = chunks.size.toDouble()
        val docFreq = mutableMapOf<String, Int>()
        chunkTokenLists.forEachIndexed { idx, tokens ->
            val uniqueStems = (tokens + chunkLabelTokens[idx]).map { stemToken(it) }.toSet()
            uniqueStems.forEach { stem ->
                docFreq[stem] = (docFreq[stem] ?: 0) + 1
            }
        }

        val asksAboutDates = queryTokens.any { it in dateQueryHints || foldAscii(it) in dateQueryHints }
        val asksAboutAmounts = queryTokens.any { it in amountQueryHints || foldAscii(it) in amountQueryHints }
        val asksAboutObligations = queryTokens.any { it in obligationQueryHints || foldAscii(it) in obligationQueryHints }

        val scored = chunks.mapIndexed { idx, chunk ->
            val bodyTokens = chunkTokenLists[idx]
            val labelTokens = chunkLabelTokens[idx]
            val bodyLength = bodyTokens.size.coerceAtLeast(1).toDouble()

            val bodyStemCounts = mutableMapOf<String, Int>()
            bodyTokens.forEach { token ->
                val stem = stemToken(token)
                bodyStemCounts[stem] = (bodyStemCounts[stem] ?: 0) + 1
            }

            val labelStemSet = labelTokens.map { stemToken(it) }.toSet()

            var score = 0.0
            val matchedTerms = mutableSetOf<String>()

            for (rawQueryToken in queryTokens) {
                val queryStem = stemToken(rawQueryToken)
                val df = docFreq[queryStem] ?: 0
                val idf = ln((totalChunks + 1.0) / (df + 1.0)) + 1.0

                val bodyCount = bodyStemCounts[queryStem] ?: 0
                if (bodyCount > 0) {
                    // Sub-linear TF * IDF
                    val tf = (1.0 + ln(bodyCount.toDouble())) / ln(bodyLength + 2.0)
                    score += tf * idf * 3.0
                    matchedTerms.add(rawQueryToken)
                }

                if (queryStem in labelStemSet) {
                    score += idf * 2.2
                    matchedTerms.add(rawQueryToken)
                }

                // Exact numeric/article number boost (e.g., "madde 5", "2026", "15")
                if (rawQueryToken.any { it.isDigit() } && bodyTokens.contains(rawQueryToken)) {
                    score += 2.5
                    matchedTerms.add(rawQueryToken)
                }
            }

            // Intent-based structural boosts
            if (asksAboutDates && dateRegex.containsMatchIn(chunk.text)) {
                score += 1.6
            }
            if (asksAboutAmounts && amountRegex.containsMatchIn(chunk.text)) {
                score += 1.6
            }
            if (asksAboutObligations) {
                val bodyStems = bodyStemCounts.keys
                if (bodyStems.any { it.startsWith("yukum") || it.startsWith("sorum") || it.startsWith("taraf") || it.startsWith("fesih") || it.startsWith("gecik") }) {
                    score += 1.2
                }
            }

            // Coverage bonus when multiple distinct query concepts appear in the same chunk
            if (queryStems.isNotEmpty() && matchedTerms.size > 1) {
                val coverage = matchedTerms.size.toDouble() / queryStems.size.toDouble()
                score += coverage * 2.0
            }

            RetrievedChunk(
                chunk = chunk,
                score = score,
                matchedTerms = matchedTerms.toList()
            )
        }

        val positiveMatches = scored
            .filter { it.score > 0.0 }
            .sortedByDescending { it.score }

        val rankedCandidates = if (positiveMatches.isNotEmpty()) {
            positiveMatches
        } else {
            // Broad or general question with no direct keyword match: take opening chunks within budget
            scored.sortedBy { it.chunk.index }
        }

        val selected = mutableListOf<RetrievedChunk>()
        var totalChars = 0

        for (candidate in rankedCandidates) {
            if (selected.size >= safeMaxChunks) break
            val estimatedChars = candidate.chunk.sectionLabel.length + candidate.chunk.text.length + 24
            if (selected.isNotEmpty() && totalChars + estimatedChars > safeBudget) {
                continue
            }
            selected.add(candidate)
            totalChars += estimatedChars
        }

        // Preserve original document reading order for Gemini
        return selected.sortedBy { it.chunk.index }
    }

    /**
     * Uzun belgelerin iki belge karşılaştırmasında güvenli bağlam sınırları içinde
     * temsil edilebilmesi için tarih, tutar, yükümlülük ve giriş/sonuç bölümlerini önceliklendirir.
     */
    fun selectRepresentativeChunks(
        chunks: List<DocumentChunk>,
        maxChunks: Int = 6,
        maxContextChars: Int = 4200
    ): List<DocumentChunk> {
        if (chunks.isEmpty()) return emptyList()
        val totalAllChars = chunks.sumOf { it.text.length + it.sectionLabel.length + 20 }
        if (chunks.size <= maxChunks && totalAllChars <= maxContextChars) {
            return chunks
        }

        val scored = chunks.mapIndexed { idx, chunk ->
            var priority = 0.0
            if (idx == 0) priority += 4.0 // Belge başlangıcı / taraflar / konu
            if (idx == chunks.lastIndex) priority += 2.0 // İmza / yürürlük / son hükümler
            if (dateRegex.containsMatchIn(chunk.text)) priority += 3.0
            if (amountRegex.containsMatchIn(chunk.text)) priority += 3.5

            val folded = foldAscii(normalizeTurkish(chunk.text))
            if (folded.contains("yukumlu") || folded.contains("sorumlu") || folded.contains("zorunlu")) {
                priority += 2.5
            }
            if (folded.contains("fesih") || folded.contains("ceza") || folded.contains("gecikme") || folded.contains("faiz")) {
                priority += 2.5
            }
            if (folded.contains("odeme") || folded.contains("tutar") || folded.contains("ucret") || folded.contains("vade")) {
                priority += 2.0
            }

            chunk to priority
        }.sortedByDescending { it.second }

        val picked = mutableListOf<DocumentChunk>()
        var charBudget = 0
        for ((chunk, _) in scored) {
            if (picked.size >= maxChunks) break
            val cost = chunk.sectionLabel.length + chunk.text.length + 24
            if (picked.isNotEmpty() && charBudget + cost > maxContextChars) continue
            picked.add(chunk)
            charBudget += cost
        }

        return picked.sortedBy { it.index }
    }

    internal fun normalizeTurkish(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                'İ' -> sb.append('i')
                'I' -> sb.append('ı')
                'Ğ' -> sb.append('ğ')
                'Ş' -> sb.append('ş')
                'Ö' -> sb.append('ö')
                'Ü' -> sb.append('ü')
                'Ç' -> sb.append('ç')
                else -> sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString()
    }

    internal fun foldAscii(normalized: String): String {
        val sb = StringBuilder(normalized.length)
        for (ch in normalized) {
            when (ch) {
                'ğ' -> sb.append('g')
                'ş' -> sb.append('s')
                'ı' -> sb.append('i')
                'ö' -> sb.append('o')
                'ü' -> sb.append('u')
                'ç' -> sb.append('c')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun tokenizeAll(text: String): List<String> {
        val normalized = normalizeTurkish(text)
        val tokens = mutableListOf<String>()
        Regex("[a-zçğıöşü0-9]+")
            .findAll(normalized)
            .map { it.value }
            .filter { it.length >= 2 || it.any { ch -> ch.isDigit() } }
            .forEach { tokens.add(it) }

        // Japonca (Hiragana / Katakana / Kanji) belgelerde RAG bağlam araması için CJK bigram/karakter tokenları
        Regex("[\\u3040-\\u309F\\u30A0-\\u30FF\\u3400-\\u4DBF\\u4E00-\\u9FFF\\uFF65-\\uFF9F]+")
            .findAll(normalized)
            .forEach { match ->
                val run = match.value
                if (run.length <= 2) {
                    tokens.add(run)
                } else {
                    for (i in 0 until run.length - 1) {
                        tokens.add(run.substring(i, i + 2))
                    }
                }
            }
        return tokens
    }

    private fun tokenizeMeaningful(question: String): List<String> {
        val tokens = tokenizeAll(question)
        val filtered = tokens.filterNot { token ->
            token in turkishStopWords || foldAscii(token) in turkishStopWords
        }
        return if (filtered.isNotEmpty()) filtered else tokens
    }

    private fun stemToken(token: String): String {
        val folded = foldAscii(token)
        if (folded.any { it.isDigit() }) return folded
        return when {
            folded.length >= 7 -> folded.substring(0, 6)
            folded.length >= 5 -> folded.substring(0, 5)
            else -> folded
        }
    }
}
