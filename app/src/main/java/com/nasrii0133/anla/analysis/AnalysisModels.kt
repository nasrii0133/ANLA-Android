package com.nasrii0133.anla.analysis

enum class AnalysisSource {
    GEMINI_AI,
    OFFLINE_RULE_BASED
}

data class DifficultTerm(
    val term: String,
    val explanation: String
)

data class DocumentAnalysisResult(
    val summary: String,
    val source: AnalysisSource,
    val documentType: String = "",
    val detectedLanguage: String = "",
    val keyPoints: List<String> = emptyList(),
    val difficultTerms: List<DifficultTerm> = emptyList(),
    val criticalDetails: List<String> = emptyList(),
    val notice: String? = null
) {
    fun hasExportableContent(): Boolean = toExportableText().isNotBlank()

    fun toExportableText(
        documentLabel: String = "",
        documentFormatLabel: String = "",
        analysisDateLabel: String = ""
    ): String {
        val sections = mutableListOf<String>()

        val cleanDocLabel = documentLabel.trim()
        val cleanFormatLabel = documentFormatLabel.trim()
        val cleanDateLabel = analysisDateLabel.trim()
        val cleanSummary = summary.trim()
        val cleanType = documentType.trim()
        val cleanLanguage = detectedLanguage.trim()
        val cleanKeyPoints = keyPoints.map { it.trim() }.filter { it.isNotEmpty() }
        val cleanTerms = difficultTerms
            .map { DifficultTerm(it.term.trim(), it.explanation.trim()) }
            .filter { it.term.isNotEmpty() && it.explanation.isNotEmpty() }
        val cleanCritical = criticalDetails.map { it.trim() }.filter { it.isNotEmpty() }
        val cleanNotice = notice?.trim().orEmpty()

        val hasBodyContent = cleanSummary.isNotEmpty() ||
            cleanType.isNotEmpty() ||
            cleanKeyPoints.isNotEmpty() ||
            cleanTerms.isNotEmpty() ||
            cleanCritical.isNotEmpty()

        if (!hasBodyContent) {
            return ""
        }

        val metadataLines = mutableListOf<String>()
        if (cleanDocLabel.isNotEmpty()) {
            metadataLines.add("Belge: $cleanDocLabel")
        }
        if (cleanFormatLabel.isNotEmpty()) {
            metadataLines.add("Belge Türü: $cleanFormatLabel")
        }
        if (cleanDateLabel.isNotEmpty()) {
            metadataLines.add("Analiz Tarihi: $cleanDateLabel")
        }
        if (metadataLines.isNotEmpty()) {
            sections.add(metadataLines.joinToString("\n"))
        }

        if (cleanSummary.isNotEmpty()) {
            sections.add("Sade Türkçe Açıklama\n$cleanSummary")
        }

        if (cleanType.isNotEmpty()) {
            val topicLine = if (cleanLanguage.isNotEmpty()) {
                "$cleanType ($cleanLanguage)"
            } else {
                cleanType
            }
            sections.add("Genel Konu\n$topicLine")
        } else if (cleanLanguage.isNotEmpty()) {
            sections.add("Tespit Edilen Dil\n$cleanLanguage")
        }

        if (cleanKeyPoints.isNotEmpty()) {
            val bulletLines = cleanKeyPoints.joinToString("\n") { "• $it" }
            sections.add("Önemli Noktalar\n$bulletLines")
        }

        if (cleanTerms.isNotEmpty()) {
            val termLines = cleanTerms.joinToString("\n") { "• ${it.term}: ${it.explanation}" }
            sections.add("Zor Terimler ve Açıklamaları\n$termLines")
        }

        if (cleanCritical.isNotEmpty()) {
            val criticalLines = cleanCritical.joinToString("\n") { "• $it" }
            sections.add("Kritik Detaylar\n$criticalLines")
        }

        if (cleanNotice.isNotEmpty()) {
            sections.add("Not\n$cleanNotice")
        }

        return sections.joinToString("\n\n").trim()
    }
}

enum class AnalysisErrorType {
    NO_INTERNET,
    SSL_ERROR,
    MISSING_API_KEY,
    APP_CHECK_FAILED,
    CONFIGURATION_ERROR,
    SAFETY_BLOCKED,
    TIMEOUT,
    RATE_LIMITED,
    SERVER_ERROR,
    INVALID_RESPONSE,
    EMPTY_TEXT,
    UNKNOWN
}

sealed interface AnalysisOutcome {
    data class Success(val result: DocumentAnalysisResult) : AnalysisOutcome
    data class Failure(
        val type: AnalysisErrorType,
        val message: String,
        val cause: Throwable? = null
    ) : AnalysisOutcome
}
