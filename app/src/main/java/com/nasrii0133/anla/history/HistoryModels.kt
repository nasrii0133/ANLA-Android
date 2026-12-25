package com.nasrii0133.anla.history

import com.nasrii0133.anla.analysis.AnalysisSource
import com.nasrii0133.anla.analysis.DifficultTerm
import com.nasrii0133.anla.analysis.DocumentAnalysisResult
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.ExtractionMethod

/**
 * Yerel Room veritabanında kullanıcılar arası kayıt izolasyonunu sağlayan kapsam tanımlayıcı.
 * Misafir oturum "guest", oturum açmış Firebase kullanıcıları "user:<uid>" kapsamında tutulur.
 */
object HistoryOwnerScope {
    const val GUEST: String = "guest"
    private const val USER_PREFIX: String = "user:"

    fun fromUid(uid: String?): String {
        val clean = uid?.trim().orEmpty()
        return if (clean.isEmpty()) GUEST else "$USER_PREFIX$clean"
    }

    fun isGuest(scope: String): Boolean = scope == GUEST
}

enum class HistoryDocumentFilter(
    val documentTypes: List<DocumentType>
) {
    ALL(DocumentType.entries),
    PDF(listOf(DocumentType.PDF)),
    WORD(listOf(DocumentType.DOCX)),
    TXT(listOf(DocumentType.TXT)),
    IMAGE(listOf(DocumentType.IMAGE_JPEG, DocumentType.IMAGE_PNG, DocumentType.IMAGE_OTHER));

    val isAll: Boolean
        get() = this == ALL
}

enum class HistoryAnalysisStatus {
    COMPLETED_AI,
    COMPLETED_QUICK_SUMMARY
}

/**
 * Geçmiş ekranında ve detay görünümünde kullanılan domain/UI modeli.
 * Ham belge içeriği, dosya URI'si veya fotoğraf içermez.
 */
data class DocumentHistoryItem(
    val id: Long,
    val ownerScope: String,
    val documentHash: String,
    val displayName: String,
    val mimeType: String?,
    val documentType: DocumentType,
    val extractionMethod: ExtractionMethod?,
    val pageCount: Int?,
    val createdAt: Long,
    val updatedAt: Long,
    val analysisSource: AnalysisSource,
    val analysisStatus: HistoryAnalysisStatus,
    val documentTopic: String,
    val detectedLanguage: String,
    val summary: String,
    val quickSummary: String,
    val keyPoints: List<String>,
    val difficultTerms: List<DifficultTerm>,
    val criticalDetails: List<String>,
    val analysisNotice: String?,
    val schemaVersion: Int = CURRENT_HISTORY_SCHEMA_VERSION
) {
    val isAiAnalysis: Boolean
        get() = analysisStatus == HistoryAnalysisStatus.COMPLETED_AI

    val previewText: String
        get() = summary.trim().ifBlank { quickSummary.trim() }

    val formattedTypeSummary: String
        get() {
            val base = documentType.turkishLabel
            val pages = pageCount
            return if (pages != null && pages > 0 && documentType == DocumentType.PDF) {
                "$base • $pages sayfa"
            } else {
                base
            }
        }

    fun toDocumentAnalysisResult(): DocumentAnalysisResult? {
        if (!isAiAnalysis && summary.isBlank()) return null
        return DocumentAnalysisResult(
            summary = summary,
            source = analysisSource,
            documentType = documentTopic,
            detectedLanguage = detectedLanguage,
            keyPoints = keyPoints,
            difficultTerms = difficultTerms,
            criticalDetails = criticalDetails,
            notice = analysisNotice
        )
    }

    companion object {
        const val CURRENT_HISTORY_SCHEMA_VERSION: Int = 1
    }
}

/**
 * Başarılı bir belge analizini Room veritabanına kaydetmek için kullanılan girdi modeli.
 */
data class HistorySaveInput(
    val ownerScope: String,
    val documentHash: String,
    val displayName: String,
    val mimeType: String?,
    val documentType: DocumentType,
    val extractionMethod: ExtractionMethod?,
    val pageCount: Int?,
    val analysisSource: AnalysisSource,
    val analysisStatus: HistoryAnalysisStatus,
    val documentTopic: String = "",
    val detectedLanguage: String = "",
    val summary: String = "",
    val quickSummary: String = "",
    val keyPoints: List<String> = emptyList(),
    val difficultTerms: List<DifficultTerm> = emptyList(),
    val criticalDetails: List<String> = emptyList(),
    val analysisNotice: String? = null
)

sealed interface HistorySaveResult {
    data class Saved(
        val id: Long,
        val wasUpdated: Boolean
    ) : HistorySaveResult

    data class Skipped(val reason: String) : HistorySaveResult

    data class Error(val message: String) : HistorySaveResult
}

sealed interface HistoryDeleteResult {
    data class Success(val deletedCount: Int) : HistoryDeleteResult
    data class Error(val message: String) : HistoryDeleteResult
}
