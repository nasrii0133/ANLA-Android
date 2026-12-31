package com.nasrii0133.anla.document

import android.net.Uri

enum class DocumentSource(val turkishLabel: String) {
    CAMERA("Kamera"),
    GALLERY("Galeri"),
    FILE_PICKER("Dosya Seçici")
}

enum class ExtractionMethod(val turkishLabel: String) {
    OCR_IMAGE("Optik karakter tanıma (OCR)"),
    OCR_PDF("Taranmış PDF (OCR)"),
    NATIVE_PDF_TEXT("PDF metin çıkarma"),
    MIXED_PDF("Karma PDF (Metin + OCR)"),
    DOCX_TEXT("Word metin çıkarma"),
    PLAIN_TEXT("Metin okuma")
}

enum class DocumentType(
    val turkishLabel: String,
    val isCurrentlySupported: Boolean
) {
    IMAGE_JPEG("JPEG Görsel", true),
    IMAGE_PNG("PNG Görsel", true),
    IMAGE_OTHER("Görsel Dosyası", true),
    PDF("PDF Belgesi", true),
    DOCX("Microsoft Word Belgesi", true),
    TXT("Metin Belgesi", true),
    UNSUPPORTED("Desteklenmeyen Dosya", false);

    val isImage: Boolean
        get() = this == IMAGE_JPEG || this == IMAGE_PNG || this == IMAGE_OTHER

    companion object {
        const val MIME_JPEG = "image/jpeg"
        const val MIME_PNG = "image/png"
        const val MIME_PDF = "application/pdf"
        const val MIME_DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        const val MIME_TXT = "text/plain"
        const val MIME_LEGACY_DOC = "application/msword"

        val SUPPORTED_PICKER_MIME_TYPES: Array<String> = arrayOf(
            MIME_JPEG,
            MIME_PNG,
            MIME_PDF,
            MIME_DOCX,
            MIME_TXT,
            "image/*"
        )

        fun fromMimeTypeAndName(mimeType: String?, fileName: String? = null): DocumentType {
            val normalizedMime = mimeType?.trim()?.lowercase().orEmpty()
            val normalizedName = fileName?.trim()?.lowercase().orEmpty()

            if (normalizedMime == MIME_LEGACY_DOC || normalizedName.endsWith(".doc")) {
                return UNSUPPORTED
            }

            return when {
                normalizedMime == MIME_JPEG || normalizedMime == "image/jpg" ||
                    normalizedName.endsWith(".jpg") || normalizedName.endsWith(".jpeg") -> IMAGE_JPEG

                normalizedMime == MIME_PNG || normalizedName.endsWith(".png") -> IMAGE_PNG

                normalizedMime == MIME_PDF || normalizedName.endsWith(".pdf") -> PDF

                normalizedMime == MIME_DOCX || normalizedName.endsWith(".docx") -> DOCX

                normalizedMime == MIME_TXT || normalizedName.endsWith(".txt") -> TXT

                normalizedMime.startsWith("image/") -> IMAGE_OTHER

                else -> UNSUPPORTED
            }
        }
    }
}

data class SelectedDocument(
    val uri: Uri,
    val displayName: String,
    val mimeType: String?,
    val type: DocumentType,
    val source: DocumentSource,
    val fileSizeBytes: Long? = null
)

data class ProcessedDocument(
    val displayName: String,
    val mimeType: String?,
    val documentType: DocumentType,
    val source: DocumentSource,
    val extractedText: String,
    val sourceFingerprint: String,
    val pageCount: Int? = null,
    val extractionMethod: ExtractionMethod,
    val warnings: List<String> = emptyList(),
    val fileSizeBytes: Long? = null
)

enum class DocumentErrorReason {
    UNSUPPORTED_FORMAT,
    PASSWORD_PROTECTED,
    INVALID_OR_CORRUPTED,
    FILE_TOO_LARGE,
    PAGE_LIMIT_EXCEEDED,
    EMPTY_DOCUMENT,
    ENCODING_ERROR,
    PROCESSING_ERROR
}

sealed interface DocumentProcessingResult {
    data class Extracted(
        val text: String,
        val extractionMethod: ExtractionMethod,
        val pageCount: Int? = null,
        val warnings: List<String> = emptyList(),
        val detectedTitle: String? = null
    ) : DocumentProcessingResult

    data class Failure(
        val reason: DocumentErrorReason,
        val message: String,
        val actualPageCount: Int? = null,
        val allowedPageLimit: Int? = null
    ) : DocumentProcessingResult
}
