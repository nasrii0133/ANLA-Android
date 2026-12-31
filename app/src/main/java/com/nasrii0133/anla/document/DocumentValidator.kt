package com.nasrii0133.anla.document

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

object DocumentLimits {
    const val MAX_TXT_BYTES: Long = 5L * 1024L * 1024L // 5 MB
    const val MAX_DOCX_COMPRESSED_BYTES: Long = 15L * 1024L * 1024L // 15 MB
    const val MAX_DOCX_UNCOMPRESSED_BYTES: Long = 25L * 1024L * 1024L // 25 MB
    const val MAX_DOCX_SINGLE_XML_BYTES: Long = 10L * 1024L * 1024L // 10 MB
    const val MAX_DOCX_ENTRY_COUNT: Int = 500
    const val MAX_DOCX_COMPRESSION_RATIO: Double = 100.0
    const val MAX_PDF_BYTES: Long = 25L * 1024L * 1024L // 25 MB
    const val MAX_PDF_PAGES: Int = 100
    const val MAX_IMAGE_BYTES: Long = 20L * 1024L * 1024L // 20 MB
    const val MAX_EXTRACTED_TEXT_CHARS: Int = 600_000
}

sealed interface DocumentValidationResult {
    data class Valid(
        val resolvedType: DocumentType,
        val fileSizeBytes: Long?,
        val mimeType: String?
    ) : DocumentValidationResult

    data class Invalid(
        val reason: DocumentErrorReason,
        val message: String
    ) : DocumentValidationResult
}

object DocumentValidator {

    private val SIGNATURE_PDF = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D) // %PDF-
    private val SIGNATURE_ZIP = byteArrayOf(0x50, 0x4B, 0x03, 0x04) // PK\x03\x04
    private val SIGNATURE_ZIP_EMPTY = byteArrayOf(0x50, 0x4B, 0x05, 0x06)
    private val SIGNATURE_OLE2 = byteArrayOf(
        0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte()
    )
    private val SIGNATURE_PNG = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    )
    private val SIGNATURE_JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())

    suspend fun validateDocumentUri(
        context: Context,
        uri: Uri,
        displayName: String,
        reportedMimeType: String?
    ): DocumentValidationResult = withContext(Dispatchers.IO) {
        val reportedSize = queryFileSize(context, uri)
        val headerBytes = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                readHeaderBytes(stream, maxBytes = 16)
            } ?: return@withContext DocumentValidationResult.Invalid(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "Seçilen belge açılamadı. Dosya sağlayıcısı erişime izin vermiyor olabilir."
            )
        } catch (_: SecurityException) {
            return@withContext DocumentValidationResult.Invalid(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "Seçilen belgeye okuma erişimi sağlanamadı. Lütfen belgeyi tekrar seçin."
            )
        } catch (_: Exception) {
            return@withContext DocumentValidationResult.Invalid(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "Seçilen belge okunamadı. Dosya taşınmış veya bozuk olabilir."
            )
        }

        validateMetadataAndSignature(
            displayName = displayName,
            reportedMimeType = reportedMimeType,
            fileSizeBytes = reportedSize,
            headerBytes = headerBytes
        )
    }

    fun validateMetadataAndSignature(
        displayName: String,
        reportedMimeType: String?,
        fileSizeBytes: Long?,
        headerBytes: ByteArray
    ): DocumentValidationResult {
        if (headerBytes.isEmpty() || (fileSizeBytes != null && fileSizeBytes == 0L)) {
            return DocumentValidationResult.Invalid(
                reason = DocumentErrorReason.EMPTY_DOCUMENT,
                message = "Seçilen dosya boş olduğu için analiz edilemiyor."
            )
        }

        val normalizedName = displayName.trim().lowercase()
        val normalizedMime = reportedMimeType?.trim()?.lowercase().orEmpty()

        // Eski .doc formatını açıkça reddet
        if (normalizedMime == DocumentType.MIME_LEGACY_DOC || normalizedName.endsWith(".doc")) {
            return DocumentValidationResult.Invalid(
                reason = DocumentErrorReason.UNSUPPORTED_FORMAT,
                message = "Eski .doc (Word 97-2003) biçimi desteklenmemektedir. Lütfen belgeyi .docx olarak kaydedip tekrar deneyin."
            )
        }

        // İmza tabanlı ön tespit
        val isPdfSig = matchesPrefix(headerBytes, SIGNATURE_PDF)
        val isZipSig = matchesPrefix(headerBytes, SIGNATURE_ZIP) || matchesPrefix(headerBytes, SIGNATURE_ZIP_EMPTY)
        val isOle2Sig = matchesPrefix(headerBytes, SIGNATURE_OLE2)
        val isPngSig = matchesPrefix(headerBytes, SIGNATURE_PNG)
        val isJpegSig = matchesPrefix(headerBytes, SIGNATURE_JPEG)

        val candidateType = DocumentType.fromMimeTypeAndName(reportedMimeType, displayName)

        // Şifreli / OLE2 Word dosyası tespiti (şifre korumalı .docx dosyaları OLE2 container kullanır)
        if ((candidateType == DocumentType.DOCX || normalizedName.endsWith(".docx")) && isOle2Sig) {
            return DocumentValidationResult.Invalid(
                reason = DocumentErrorReason.PASSWORD_PROTECTED,
                message = "Şifre korumalı Word belgeleri henüz desteklenmiyor."
            )
        }

        // İmza ile bildirilen türün uyumunu doğrula (yanıltıcı uzantıları yakala)
        val resolvedType = when {
            isPdfSig -> DocumentType.PDF
            isPngSig -> DocumentType.IMAGE_PNG
            isJpegSig -> DocumentType.IMAGE_JPEG
            isZipSig && (candidateType == DocumentType.DOCX || normalizedName.endsWith(".docx")) -> DocumentType.DOCX
            candidateType == DocumentType.PDF && !isPdfSig -> {
                return DocumentValidationResult.Invalid(
                    reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                    message = "PDF dosyası geçerli bir PDF imzası taşımıyor; dosya bozuk veya farklı bir biçimde olabilir."
                )
            }
            candidateType == DocumentType.DOCX && !isZipSig -> {
                return DocumentValidationResult.Invalid(
                    reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                    message = "Belge bozuk veya desteklenmeyen bir Word biçiminde olabilir."
                )
            }
            candidateType == DocumentType.TXT -> {
                if (isZipSig || isOle2Sig) {
                    return DocumentValidationResult.Invalid(
                        reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                        message = "Dosya geçerli bir metin belgesi değil."
                    )
                }
                DocumentType.TXT
            }
            candidateType.isImage -> candidateType
            else -> {
                return DocumentValidationResult.Invalid(
                    reason = DocumentErrorReason.UNSUPPORTED_FORMAT,
                    message = "Desteklenmeyen dosya biçimi. Desteklenen formatlar: JPG, JPEG, PNG, PDF, DOCX ve TXT."
                )
            }
        }

        // Boyut sınırı kontrolü
        if (fileSizeBytes != null && fileSizeBytes > 0L) {
            val maxAllowed = maxAllowedBytesFor(resolvedType)
            if (fileSizeBytes > maxAllowed) {
                val maxMb = maxAllowed / (1024L * 1024L)
                return DocumentValidationResult.Invalid(
                    reason = DocumentErrorReason.FILE_TOO_LARGE,
                    message = "Belge boyutu analiz sınırını aşıyor. ${resolvedType.turkishLabel} için en fazla $maxMb MB desteklenmektedir."
                )
            }
        }

        return DocumentValidationResult.Valid(
            resolvedType = resolvedType,
            fileSizeBytes = fileSizeBytes,
            mimeType = reportedMimeType
        )
    }

    fun maxAllowedBytesFor(type: DocumentType): Long {
        return when (type) {
            DocumentType.TXT -> DocumentLimits.MAX_TXT_BYTES
            DocumentType.DOCX -> DocumentLimits.MAX_DOCX_COMPRESSED_BYTES
            DocumentType.PDF -> DocumentLimits.MAX_PDF_BYTES
            DocumentType.IMAGE_JPEG,
            DocumentType.IMAGE_PNG,
            DocumentType.IMAGE_OTHER -> DocumentLimits.MAX_IMAGE_BYTES
            DocumentType.UNSUPPORTED -> 0L
        }
    }

    private fun queryFileSize(context: Context, uri: Uri): Long? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else null
                    } else {
                        null
                    }
                }
        } catch (_: Exception) {
            null
        }
    }

    private fun readHeaderBytes(stream: InputStream, maxBytes: Int): ByteArray {
        val buffer = ByteArray(maxBytes)
        var offset = 0
        while (offset < maxBytes) {
            val read = stream.read(buffer, offset, maxBytes - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == maxBytes) buffer else buffer.copyOf(offset)
    }

    private fun matchesPrefix(data: ByteArray, prefix: ByteArray): Boolean {
        if (data.size < prefix.size) return false
        for (i in prefix.indices) {
            if (data[i] != prefix[i]) return false
        }
        return true
    }
}
