package com.nasrii0133.anla.rag

import com.nasrii0133.anla.analysis.AnalysisErrorType

data class DocumentChunk(
    val index: Int,
    val sectionLabel: String,
    val text: String
)

data class RetrievedChunk(
    val chunk: DocumentChunk,
    val score: Double,
    val matchedTerms: List<String>
)

data class RagAnswer(
    val answerText: String,
    val foundInDocument: Boolean,
    val citedSections: List<String> = emptyList(),
    val generalInfoNote: String? = null,
    val retrievedSections: List<String> = emptyList()
)

sealed interface RagAnswerOutcome {
    data class Success(val answer: RagAnswer) : RagAnswerOutcome
    data class Failure(
        val type: AnalysisErrorType,
        val message: String
    ) : RagAnswerOutcome
}

data class DocumentChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    val citedSections: List<String> = emptyList(),
    val foundInDocument: Boolean = true,
    val generalInfoNote: String? = null,
    val isError: Boolean = false,
    val retryQuestion: String? = null
)
