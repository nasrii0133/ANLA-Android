package com.nasrii0133.anla.analysis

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
        val sentences = text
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
}
