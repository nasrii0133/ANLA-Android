package com.nasrii0133.anla.history

import androidx.room.TypeConverter
import com.nasrii0133.anla.analysis.AnalysisSource
import com.nasrii0133.anla.analysis.DifficultTerm
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.ExtractionMethod

class HistoryTypeConverters {

    @TypeConverter
    fun fromStringList(value: List<String>?): String {
        return HistoryJsonCodec.encodeStringList(value.orEmpty())
    }

    @TypeConverter
    fun toStringList(raw: String?): List<String> {
        return HistoryJsonCodec.decodeStringList(raw)
    }

    @TypeConverter
    fun fromDifficultTermList(value: List<DifficultTerm>?): String {
        return HistoryJsonCodec.encodeDifficultTerms(value.orEmpty())
    }

    @TypeConverter
    fun toDifficultTermList(raw: String?): List<DifficultTerm> {
        return HistoryJsonCodec.decodeDifficultTerms(raw)
    }

    @TypeConverter
    fun fromDocumentType(value: DocumentType?): String {
        return (value ?: DocumentType.UNSUPPORTED).name
    }

    @TypeConverter
    fun toDocumentType(raw: String?): DocumentType {
        if (raw.isNullOrBlank()) return DocumentType.UNSUPPORTED
        return DocumentType.entries.firstOrNull { it.name == raw } ?: DocumentType.UNSUPPORTED
    }

    @TypeConverter
    fun fromExtractionMethod(value: ExtractionMethod?): String? {
        return value?.name
    }

    @TypeConverter
    fun toExtractionMethod(raw: String?): ExtractionMethod? {
        if (raw.isNullOrBlank()) return null
        return ExtractionMethod.entries.firstOrNull { it.name == raw }
    }

    @TypeConverter
    fun fromAnalysisSource(value: AnalysisSource?): String {
        return (value ?: AnalysisSource.OFFLINE_RULE_BASED).name
    }

    @TypeConverter
    fun toAnalysisSource(raw: String?): AnalysisSource {
        if (raw.isNullOrBlank()) return AnalysisSource.OFFLINE_RULE_BASED
        return AnalysisSource.entries.firstOrNull { it.name == raw } ?: AnalysisSource.OFFLINE_RULE_BASED
    }

    @TypeConverter
    fun fromAnalysisStatus(value: HistoryAnalysisStatus?): String {
        return (value ?: HistoryAnalysisStatus.COMPLETED_QUICK_SUMMARY).name
    }

    @TypeConverter
    fun toAnalysisStatus(raw: String?): HistoryAnalysisStatus {
        if (raw.isNullOrBlank()) return HistoryAnalysisStatus.COMPLETED_QUICK_SUMMARY
        return HistoryAnalysisStatus.entries.firstOrNull { it.name == raw }
            ?: HistoryAnalysisStatus.COMPLETED_QUICK_SUMMARY
    }
}
