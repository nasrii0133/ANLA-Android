package com.nasrii0133.anla.quota

import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.ExtractionMethod
import java.text.Normalizer

/**
 * ANLA belge-merkezli mimarisinde her benzersiz belge için bağımsız olarak takip edilen
 * mevcut uygulama özellikleri (limit = belge başına 1 başarılı yeni işlem/üretim).
 *
 * Not: Mevcut kod tabanında AI özet ve AI detaylı analiz tek bir birleşik Gemini analiz
 * çağrısı ([AI_ANALYSIS]) olarak çalışır; ayrı bir AI özet uç noktası icat edilmemiştir.
 */
enum class DocumentFeatureType(
    val serverKey: String,
    val turkishLabel: String,
    val isAiFeature: Boolean
) {
    OCR_EXTRACTION("ocrExtraction", "OCR / Metin Çıkarma", false),
    PDF_PROCESSING("pdfProcessing", "PDF Okuma", false),
    DOCX_PROCESSING("docxProcessing", "Word (DOCX) Okuma", false),
    TXT_PROCESSING("txtProcessing", "TXT Okuma", false),
    QUICK_SUMMARY("quickSummary", "Hızlı Özet", false),
    PDF_EXPORT("pdfExport", "PDF'e Dönüştürme", false),
    AI_ANALYSIS("aiAnalysis", "AI Analiz / Özet", true),
    DOCUMENT_QA("documentQa", "Belgeye Soru Sor", true),
    DOCUMENT_COMPARE("comparison", "Belge Karşılaştırma", true);

    val isLocalFeature: Boolean
        get() = !isAiFeature

    companion object {
        const val DEFAULT_LIMIT_PER_DOCUMENT: Int = 1

        fun fromServerKey(raw: String?): DocumentFeatureType? {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull { it.serverKey.equals(clean, ignoreCase = true) }
        }
    }
}

enum class FeatureRightDisplayStatus(val turkishLabel: String) {
    AVAILABLE("Kullanılabilir (1/1)"),
    USED_WITH_SAVED_RESULT("Daha önce oluşturuldu"),
    USED("Kullanıldı (0/1)"),
    MAINTENANCE("Bakım nedeniyle geçici olarak kullanılamıyor")
}

data class DocumentFeatureRight(
    val feature: DocumentFeatureType,
    val limit: Int = DocumentFeatureType.DEFAULT_LIMIT_PER_DOCUMENT,
    val used: Int = 0,
    val hasSavedResult: Boolean = false,
    val lastUsedAtMillis: Long? = null
) {
    val safeLimit: Int
        get() = limit.coerceAtLeast(1)

    val safeUsed: Int
        get() = used.coerceIn(0, safeLimit)

    val remaining: Int
        get() = (safeLimit - safeUsed).coerceAtLeast(0)

    val isUsed: Boolean
        get() = safeUsed >= safeLimit

    val isAvailable: Boolean
        get() = !isUsed

    fun displayStatus(aiMaintenanceActive: Boolean): FeatureRightDisplayStatus {
        return when {
            isUsed && hasSavedResult -> FeatureRightDisplayStatus.USED_WITH_SAVED_RESULT
            isUsed -> FeatureRightDisplayStatus.USED
            feature.isAiFeature && aiMaintenanceActive -> FeatureRightDisplayStatus.MAINTENANCE
            else -> FeatureRightDisplayStatus.AVAILABLE
        }
    }
}

data class DocumentFeatureRightsSnapshot(
    val documentId: String = "",
    val features: Map<DocumentFeatureType, DocumentFeatureRight> = emptyMap()
) {
    fun rightFor(feature: DocumentFeatureType): DocumentFeatureRight {
        return features[feature] ?: DocumentFeatureRight(feature = feature)
    }

    fun isAvailable(feature: DocumentFeatureType): Boolean = rightFor(feature).isAvailable

    fun relevantRows(
        documentType: DocumentType?,
        extractionMethod: ExtractionMethod?
    ): List<DocumentFeatureRight> {
        val extractionFeature = DocumentIdentityResolver.extractionFeatureFor(
            documentType = documentType,
            extractionMethod = extractionMethod
        )
        val ordered = listOf(
            extractionFeature,
            DocumentFeatureType.QUICK_SUMMARY,
            DocumentFeatureType.PDF_EXPORT,
            DocumentFeatureType.AI_ANALYSIS,
            DocumentFeatureType.DOCUMENT_QA,
            DocumentFeatureType.DOCUMENT_COMPARE
        ).distinct()
        return ordered.map { rightFor(it) }
    }
}

data class CanonicalDocumentIdentity(
    val canonicalDocumentId: String,
    val fileHash: String?,
    val contentHash: String
)

/**
 * Katmanlı benzersiz belge kimliklendirme ve karşılaştırma çifti çözücüsü.
 *
 * Sunucu tarafındaki `functions/src/security/fingerprintPolicy.ts` ile birebir aynı
 * Unicode NFC + görünmez karakter temizliği + boşluk normalizasyonu + SHA-256 algoritmasını uygular.
 */
object DocumentIdentityResolver {

    private val INVISIBLE_CHARS_REGEX = Regex("[\\u200B-\\u200D\\uFEFF\\u00AD]")

    fun normalizeTextForCanonicalIdentity(raw: String): String {
        val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC)
        return nfc
            .replace(INVISIBLE_CHARS_REGEX, "")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    fun canonicalTextSha256(text: String): String? {
        val normalized = normalizeTextForCanonicalIdentity(text)
        if (normalized.isEmpty()) return null
        return DocumentFingerprint.sha256FromBytes(normalized.toByteArray(Charsets.UTF_8))
    }

    fun resolveIdentity(
        fileHash: String?,
        extractedText: String
    ): CanonicalDocumentIdentity? {
        val cleanFileHash = fileHash?.trim()?.lowercase()?.takeIf { it.length == 64 }
        val contentHash = canonicalTextSha256(extractedText) ?: return null
        return CanonicalDocumentIdentity(
            canonicalDocumentId = contentHash,
            fileHash = cleanFileHash,
            contentHash = contentHash
        )
    }

    /**
     * A-B ve B-A karşılaştırmaları için sıradan bağımsız deterministik çift kimliği.
     * Sunucu tarafındaki `computeCanonicalPairFingerprint` ile birebir eşleşir.
     */
    fun canonicalComparisonPairId(docIdA: String, docIdB: String): String? {
        val a = docIdA.trim().lowercase()
        val b = docIdB.trim().lowercase()
        if (a.isEmpty() || b.isEmpty()) return null
        val ordered = listOf(a, b).sorted()
        return DocumentFingerprint.sha256FromBytes("${ordered[0]}|${ordered[1]}".toByteArray(Charsets.UTF_8))
    }

    fun extractionFeatureFor(
        documentType: DocumentType?,
        extractionMethod: ExtractionMethod?
    ): DocumentFeatureType {
        return when (extractionMethod) {
            ExtractionMethod.OCR_IMAGE,
            ExtractionMethod.OCR_PDF -> DocumentFeatureType.OCR_EXTRACTION
            ExtractionMethod.NATIVE_PDF_TEXT,
            ExtractionMethod.MIXED_PDF -> DocumentFeatureType.PDF_PROCESSING
            ExtractionMethod.DOCX_TEXT -> DocumentFeatureType.DOCX_PROCESSING
            ExtractionMethod.PLAIN_TEXT -> DocumentFeatureType.TXT_PROCESSING
            null -> when (documentType) {
                DocumentType.PDF -> DocumentFeatureType.PDF_PROCESSING
                DocumentType.DOCX -> DocumentFeatureType.DOCX_PROCESSING
                DocumentType.TXT -> DocumentFeatureType.TXT_PROCESSING
                else -> DocumentFeatureType.OCR_EXTRACTION
            }
        }
    }
}
