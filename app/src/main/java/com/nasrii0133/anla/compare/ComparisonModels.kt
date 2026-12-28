package com.nasrii0133.anla.compare

import com.nasrii0133.anla.analysis.AnalysisErrorType

data class CompareDocumentSlot(
    val name: String = "",
    val text: String = "",
    val documentId: String? = null,
    val status: String = "",
    val isProcessingOcr: Boolean = false
)

data class DocumentComparisonResult(
    val generalSummary: String,
    val commonPoints: List<String> = emptyList(),
    val differences: List<String> = emptyList(),
    val changedDates: List<String> = emptyList(),
    val changedAmounts: List<String> = emptyList(),
    val differentObligations: List<String> = emptyList(),
    val attentionPoints: List<String> = emptyList(),
    val notice: String? = null
) {
    fun toExportableText(
        document1Label: String = "Belge 1",
        document2Label: String = "Belge 2"
    ): String {
        val sb = StringBuilder()
        sb.append("Karşılaştırılan Belgeler\n")
        sb.append("• Belge 1: ").append(document1Label.ifBlank { "Belge 1" }).append("\n")
        sb.append("• Belge 2: ").append(document2Label.ifBlank { "Belge 2" }).append("\n\n")

        sb.append("1. Genel Karşılaştırma Özeti\n")
        sb.append(generalSummary.trim()).append("\n\n")

        appendSection(sb, "2. Ortak Noktalar", commonPoints)
        appendSection(sb, "3. Farklılıklar", differences)
        appendSection(sb, "4. Değişen Tarihler", changedDates)
        appendSection(sb, "5. Değişen Ücretler ve Tutarlar", changedAmounts)
        appendSection(sb, "6. Farklı Yükümlülükler", differentObligations)
        appendSection(sb, "7. Kullanıcı Açısından Dikkat Edilmesi Gereken Noktalar", attentionPoints)

        if (!notice.isNullOrBlank()) {
            sb.append("Not: ").append(notice.trim()).append("\n")
        }

        return sb.toString().trim()
    }

    private fun appendSection(sb: StringBuilder, title: String, items: List<String>) {
        sb.append(title).append("\n")
        if (items.isEmpty()) {
            sb.append("• Belgelerde bu başlıkta tespit edilen bir kayıt bulunmadı.\n\n")
        } else {
            items.forEach { item ->
                sb.append("• ").append(item.trim()).append("\n")
            }
            sb.append("\n")
        }
    }
}

sealed interface DocumentComparisonOutcome {
    data class Success(val result: DocumentComparisonResult) : DocumentComparisonOutcome
    data class Failure(
        val type: AnalysisErrorType,
        val message: String
    ) : DocumentComparisonOutcome
}
