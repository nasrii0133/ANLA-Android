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
)

enum class AnalysisErrorType {
    NO_INTERNET,
    SSL_ERROR,
    MISSING_API_KEY,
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
