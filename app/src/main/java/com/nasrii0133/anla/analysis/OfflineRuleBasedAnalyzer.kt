package com.nasrii0133.anla.analysis

import com.nasrii0133.anla.document.OcrScriptRouter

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
                .split(Regex("(?<=[.!?])\\s+"))
                .map { it.trim() }
                .filter { it.length > 20 }

            return if (sentences.isEmpty()) {
                "Özet oluşturulamadı."
            } else {
                sentences.take(3).joinToString("\n\n")
            }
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
}
