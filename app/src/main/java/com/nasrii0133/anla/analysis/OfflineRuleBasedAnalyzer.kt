package com.nasrii0133.anla.analysis

import com.nasrii0133.anla.document.OcrScriptRouter
import java.util.Locale

class OfflineRuleBasedAnalyzer : DocumentAnalyzer {
    override val source: AnalysisSource = AnalysisSource.OFFLINE_RULE_BASED

    override suspend fun analyze(text: String): AnalysisOutcome {
        return AnalysisOutcome.Success(
            DocumentAnalysisResult(
                summary = createQuickSummary(text),
                source = source
            )
        )
    }

    fun createQuickSummary(text: String): String {
        val cleaned = text
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .trim()
        if (cleaned.isEmpty()) {
            return "Özet oluşturulamadı."
        }

        val hasJapanese = OcrScriptRouter.containsJapaneseScript(cleaned)
        if (!hasJapanese) {
            val sentences = cleaned
                .replace("\n", " ")
                .replace(MULTI_SPACE_REGEX, " ")
                .split(SENTENCE_SPLIT_REGEX)
                .map { it.trim() }
                .filter { it.length > 20 && !isDecorativeLine(it) }

            if (sentences.isEmpty()) {
                return "Özet oluşturulamadı."
            }
            if (sentences.size <= 3) {
                return sentences.joinToString("\n\n")
            }

            // Çok cümleli belgelerde antet/giriş yerine tutar, tarih, son süre ve yükümlülük
            // taşıyan en yüksek bilgi yoğunluklu 3 cümleyi orijinal belge sırasıyla seç.
            val selectedIndices = sentences
                .mapIndexed { index, sentence ->
                    index to scoreSentence(sentence, index)
                }
                .sortedWith(
                    compareByDescending<Pair<Int, Int>> { it.second }
                        .thenBy { it.first }
                )
                .take(3)
                .map { it.first }
                .sorted()

            return selectedIndices.joinToString("\n\n") { sentences[it] }
        }

        // Japonca ve karma CJK+Latin belgelerde boşluksuz 。！？ cümle sonlarını ve satırları koru.
        val japaneseSentences = cleaned
            .split(Regex("(?<=[。！？])|(?<=[.!?])\\s+|\\n+"))
            .map { it.trim() }
            .filter { segment ->
                val nonWhitespace = segment.count { !it.isWhitespace() }
                if (OcrScriptRouter.containsJapaneseScript(segment)) {
                    nonWhitespace >= 5
                } else {
                    segment.length > 12
                }
            }

        return when {
            japaneseSentences.isNotEmpty() -> japaneseSentences.take(3).joinToString("\n\n")
            cleaned.count { !it.isWhitespace() } >= 3 -> cleaned.take(360)
            else -> "Özet oluşturulamadı."
        }
    }

    private fun scoreSentence(sentence: String, index: Int): Int {
        val lower = sentence.lowercase(TR_LOCALE)
        var score = 0

        // Giriş bağlamı için ilk cümleye hafif öncelik (yüksek sinyalli cümleleri ezmeden)
        if (index == 0) score += 2
        if (sentence.length in 45..260) score += 2
        if (AMOUNT_OR_CURRENCY_REGEX.containsMatchIn(sentence)) score += 5
        if (DATE_REGEX.containsMatchIn(sentence)) score += 4
        if (PERCENT_REGEX.containsMatchIn(sentence)) score += 3

        var keywordHits = 0
        for (keyword in HIGH_SIGNAL_KEYWORDS) {
            if (lower.contains(keyword)) {
                keywordHits += 1
                if (keywordHits >= 3) break
            }
        }
        score += keywordHits * 3

        return score
    }

    private fun isDecorativeLine(sentence: String): Boolean {
        val nonSpace = sentence.filterNot { it.isWhitespace() }
        if (nonSpace.isEmpty()) return true
        val alnumCount = nonSpace.count { it.isLetterOrDigit() }
        return alnumCount < 6
    }

    companion object {
        private val TR_LOCALE = Locale.forLanguageTag("tr-TR")
        private val MULTI_SPACE_REGEX = Regex("\\s{2,}")
        private val SENTENCE_SPLIT_REGEX = Regex("(?<=[.!?])\\s+")
        private val AMOUNT_OR_CURRENCY_REGEX = Regex(
            "(?:\\b\\d{1,3}(?:[.,]\\d{3})*(?:[.,]\\d{1,2})?\\s?(?:tl|try|usd|eur|gbp|₺|\\$|€|lira|dolar|euro)\\b|(?:₺|\\$|€)\\s?\\d)",
            RegexOption.IGNORE_CASE
        )
        private val DATE_REGEX = Regex(
            "(?:\\b\\d{1,2}[./-]\\d{1,2}[./-]\\d{2,4}\\b|\\b\\d{4}[./-]\\d{1,2}[./-]\\d{1,2}\\b|\\b(?:ocak|şubat|mart|nisan|mayıs|haziran|temmuz|ağustos|eylül|ekim|kasım|aralık)\\s+20\\d{2}\\b)",
            RegexOption.IGNORE_CASE
        )
        private val PERCENT_REGEX = Regex("%\\s?\\d|\\d\\s?%")
        private val HIGH_SIGNAL_KEYWORDS = listOf(
            "son ödeme", "vade", "ödeme", "tutar", "bedel", "ücret", "toplam", "fatura",
            "ceza", "fesih", "iptal", "ihtar", "tebligat", "yükümlü", "sorumlu", "taahhüt",
            "sözleşme", "kira", "depozito", "süre", "tarih", "onay", "garanti", "faiz",
            "deadline", "payment", "amount", "penalty", "termination", "obligation", "total", "due"
        )
    }
}
