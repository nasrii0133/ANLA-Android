package com.nasrii0133.anla.document

import android.net.Uri

enum class DocumentSource(val turkishLabel: String) {
    CAMERA("Kamera"),
    GALLERY("Galeri"),
    FILE_PICKER("Dosya Seçici")
}

enum class DocumentType(
    val turkishLabel: String,
    val isCurrentlySupported: Boolean
) {
    IMAGE_JPEG("JPEG Görsel", true),
    IMAGE_PNG("PNG Görsel", true),
    IMAGE_OTHER("Görsel Dosyası", true),
    PDF("PDF Belgesi", false),
    DOCX("Word (DOCX) Belgesi", false),
    TXT("Metin (TXT) Belgesi", false),
    UNSUPPORTED("Desteklenmeyen Dosya", false);

    companion object {
        const val MIME_JPEG = "image/jpeg"
        const val MIME_PNG = "image/png"
        const val MIME_PDF = "application/pdf"
        const val MIME_DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        const val MIME_TXT = "text/plain"

        fun fromMimeTypeAndName(mimeType: String?, fileName: String? = null): DocumentType {
            val normalizedMime = mimeType?.trim()?.lowercase().orEmpty()
            val normalizedName = fileName?.trim()?.lowercase().orEmpty()

            return when {
                normalizedMime == MIME_JPEG || normalizedMime == "image/jpg" ||
                    normalizedName.endsWith(".jpg") || normalizedName.endsWith(".jpeg") -> IMAGE_JPEG

                normalizedMime == MIME_PNG || normalizedName.endsWith(".png") -> IMAGE_PNG

                normalizedMime.startsWith("image/") -> IMAGE_OTHER

                normalizedMime == MIME_PDF || normalizedName.endsWith(".pdf") -> PDF

                normalizedMime == MIME_DOCX || normalizedName.endsWith(".docx") -> DOCX

                normalizedMime == MIME_TXT || normalizedName.endsWith(".txt") -> TXT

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
    val source: DocumentSource
)

sealed interface DocumentProcessingResult {
    data class ExtractedText(val text: String) : DocumentProcessingResult
    data class UnsupportedFormat(
        val type: DocumentType,
        val message: String
    ) : DocumentProcessingResult
    data class Failure(val message: String) : DocumentProcessingResult
}
