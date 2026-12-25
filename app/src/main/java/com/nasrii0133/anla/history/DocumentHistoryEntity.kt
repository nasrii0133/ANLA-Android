package com.nasrii0133.anla.history

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.nasrii0133.anla.analysis.AnalysisSource
import com.nasrii0133.anla.analysis.DifficultTerm
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.ExtractionMethod

/**
 * Kalıcı yerel belge geçmişi tablosu.
 *
 * Gizlilik ilkesi gereği ham belge içeriği, taranmış fotoğraf, dosya URI'si,
 * API anahtarı, debug token veya hesap parolası saklanmaz.
 */
@Entity(
    tableName = "document_history",
    indices = [
        Index(value = ["owner_scope", "document_hash"], unique = true),
        Index(value = ["owner_scope", "updated_at"]),
        Index(value = ["owner_scope", "document_type"])
    ]
)
data class DocumentHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,

    @ColumnInfo(name = "owner_scope")
    val ownerScope: String,

    @ColumnInfo(name = "document_hash")
    val documentHash: String,

    @ColumnInfo(name = "display_name")
    val displayName: String,

    @ColumnInfo(name = "display_name_normalized")
    val displayNameNormalized: String,

    @ColumnInfo(name = "mime_type")
    val mimeType: String? = null,

    @ColumnInfo(name = "document_type")
    val documentType: DocumentType,

    @ColumnInfo(name = "extraction_method")
    val extractionMethod: ExtractionMethod? = null,

    @ColumnInfo(name = "page_count")
    val pageCount: Int? = null,

    @ColumnInfo(name = "created_at")
    val createdAt: Long,

    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,

    @ColumnInfo(name = "analysis_source")
    val analysisSource: AnalysisSource,

    @ColumnInfo(name = "analysis_status")
    val analysisStatus: HistoryAnalysisStatus,

    @ColumnInfo(name = "document_topic")
    val documentTopic: String = "",

    @ColumnInfo(name = "detected_language")
    val detectedLanguage: String = "",

    @ColumnInfo(name = "summary")
    val summary: String = "",

    @ColumnInfo(name = "quick_summary")
    val quickSummary: String = "",

    @ColumnInfo(name = "key_points_json")
    val keyPoints: List<String> = emptyList(),

    @ColumnInfo(name = "difficult_terms_json")
    val difficultTerms: List<DifficultTerm> = emptyList(),

    @ColumnInfo(name = "critical_details_json")
    val criticalDetails: List<String> = emptyList(),

    @ColumnInfo(name = "analysis_notice")
    val analysisNotice: String? = null,

    @ColumnInfo(name = "schema_version")
    val schemaVersion: Int = DocumentHistoryItem.CURRENT_HISTORY_SCHEMA_VERSION
)

fun DocumentHistoryEntity.toDomainModel(): DocumentHistoryItem {
    return DocumentHistoryItem(
        id = id,
        ownerScope = ownerScope,
        documentHash = documentHash,
        displayName = displayName,
        mimeType = mimeType,
        documentType = documentType,
        extractionMethod = extractionMethod,
        pageCount = pageCount,
        createdAt = createdAt,
        updatedAt = updatedAt,
        analysisSource = analysisSource,
        analysisStatus = analysisStatus,
        documentTopic = documentTopic,
        detectedLanguage = detectedLanguage,
        summary = summary,
        quickSummary = quickSummary,
        keyPoints = keyPoints,
        difficultTerms = difficultTerms,
        criticalDetails = criticalDetails,
        analysisNotice = analysisNotice,
        schemaVersion = schemaVersion
    )
}
