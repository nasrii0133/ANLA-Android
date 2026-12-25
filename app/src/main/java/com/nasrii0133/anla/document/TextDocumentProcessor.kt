package com.nasrii0133.anla.document

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import kotlin.coroutines.coroutineContext

class TextDocumentProcessor(
    private val maxFileBytes: Long = DocumentLimits.MAX_TXT_BYTES,
    private val maxOutputChars: Int = DocumentLimits.MAX_EXTRACTED_TEXT_CHARS
) : DocumentProcessor {

    override val supportedTypes: Set<DocumentType> = setOf(DocumentType.TXT)

    override suspend fun extractText(
        context: Context,
        document: SelectedDocument,
        onProgress: ((String) -> Unit)?
    ): DocumentProcessingResult = withContext(Dispatchers.IO) {
        onProgress?.invoke("Metin dosyası okunuyor...")
        try {
            val inputStream = context.contentResolver.openInputStream(document.uri)
                ?: return@withContext DocumentProcessingResult.Failure(
                    reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                    message = "Metin dosyası açılamadı."
                )

            inputStream.use { stream ->
                extractFromStream(stream)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "Metin dosyasına okuma erişimi sağlanamadı."
            )
        } catch (_: Exception) {
            DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.PROCESSING_ERROR,
                message = "Metin dosyası okunurken bir hata oluştu."
            )
        }
    }

    suspend fun extractFromStream(inputStream: InputStream): DocumentProcessingResult {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var totalRead = 0L

        while (true) {
            coroutineContext.ensureActive()
            val read = inputStream.read(buffer)
            if (read <= 0) break
            totalRead += read
            if (totalRead > maxFileBytes) {
                val maxMb = maxFileBytes / (1024L * 1024L)
                return DocumentProcessingResult.Failure(
                    reason = DocumentErrorReason.FILE_TOO_LARGE,
                    message = "Metin dosyası boyutu sınırı aşıyor. En fazla $maxMb MB desteklenmektedir."
                )
            }
            out.write(buffer, 0, read)
        }

        val rawBytes = out.toByteArray()
        return extractFromBytes(rawBytes)
    }

    fun extractFromBytes(rawBytes: ByteArray): DocumentProcessingResult {
        if (rawBytes.isEmpty()) {
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.EMPTY_DOCUMENT,
                message = "Metin dosyası boş."
            )
        }

        if (rawBytes.size.toLong() > maxFileBytes) {
            val maxMb = maxFileBytes / (1024L * 1024L)
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.FILE_TOO_LARGE,
                message = "Metin dosyası boyutu sınırı aşıyor. En fazla $maxMb MB desteklenmektedir."
            )
        }

        val warnings = mutableListOf<String>()
        val decoded: String = when {
            hasUtf8Bom(rawBytes) -> {
                decodeStrict(rawBytes, 3, rawBytes.size - 3, StandardCharsets.UTF_8)
                    ?: return DocumentProcessingResult.Failure(
                        reason = DocumentErrorReason.ENCODING_ERROR,
                        message = "Dosyanın UTF-8 karakter kodlaması okunamadı."
                    )
            }

            hasUtf16BeBom(rawBytes) -> {
                decodeStrict(rawBytes, 2, rawBytes.size - 2, StandardCharsets.UTF_16BE)
                    ?: return DocumentProcessingResult.Failure(
                        reason = DocumentErrorReason.ENCODING_ERROR,
                        message = "Dosyanın UTF-16 karakter kodlaması okunamadı."
                    )
            }

            hasUtf16LeBom(rawBytes) -> {
                decodeStrict(rawBytes, 2, rawBytes.size - 2, StandardCharsets.UTF_16LE)
                    ?: return DocumentProcessingResult.Failure(
                        reason = DocumentErrorReason.ENCODING_ERROR,
                        message = "Dosyanın UTF-16 karakter kodlaması okunamadı."
                    )
            }

            else -> {
                if (looksLikeBinaryPayload(rawBytes)) {
                    return DocumentProcessingResult.Failure(
                        reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                        message = "Dosya geçerli bir metin belgesi değil."
                    )
                }

                val strictUtf8 = decodeStrict(rawBytes, 0, rawBytes.size, StandardCharsets.UTF_8)
                if (strictUtf8 != null) {
                    strictUtf8
                } else {
                    // Türkçe legacy ANSI (Windows-1254) geri dönüşü — açık uyarı ile
                    val turkishCharset = try {
                        Charset.forName("windows-1254")
                    } catch (_: Exception) {
                        null
                    }
                    val fallbackText = turkishCharset?.let {
                        decodeStrict(rawBytes, 0, rawBytes.size, it)
                    }
                    if (fallbackText != null && !hasExcessiveControlChars(fallbackText)) {
                        warnings.add(
                            "Dosya UTF-8 yerine Türkçe Windows-1254 kodlamasıyla okundu; bazı özel karakterleri kontrol etmeniz önerilir."
                        )
                        fallbackText
                    } else {
                        return DocumentProcessingResult.Failure(
                            reason = DocumentErrorReason.ENCODING_ERROR,
                            message = "Dosyanın karakter kodlaması okunamadı. Lütfen dosyanın UTF-8 metin biçiminde olduğundan emin olun."
                        )
                    }
                }
            }
        }

        if (hasExcessiveControlChars(decoded)) {
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "Dosya geçerli bir metin belgesi değil."
            )
        }

        val normalized = normalizeExtractedPlainText(decoded)
        if (normalized.isBlank()) {
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.EMPTY_DOCUMENT,
                message = "Metin dosyası boş."
            )
        }

        if (normalized.length > maxOutputChars) {
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.FILE_TOO_LARGE,
                message = "Belge metni desteklenen karakter sınırını ($maxOutputChars karakter) aşıyor."
            )
        }

        return DocumentProcessingResult.Extracted(
            text = normalized,
            extractionMethod = ExtractionMethod.PLAIN_TEXT,
            pageCount = null,
            warnings = warnings
        )
    }

    private fun decodeStrict(bytes: ByteArray, offset: Int, length: Int, charset: Charset): String? {
        return try {
            val decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes, offset, length)).toString()
        } catch (_: Exception) {
            null
        }
    }

    private fun hasUtf8Bom(bytes: ByteArray): Boolean {
        return bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
    }

    private fun hasUtf16BeBom(bytes: ByteArray): Boolean {
        return bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()
    }

    private fun hasUtf16LeBom(bytes: ByteArray): Boolean {
        return bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()
    }

    private fun looksLikeBinaryPayload(bytes: ByteArray): Boolean {
        val sampleSize = minOf(bytes.size, 4096)
        var suspiciousControl = 0
        for (i in 0 until sampleSize) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0x00) return true
            val isAllowedControl = b == 0x09 || b == 0x0A || b == 0x0D || b == 0x0C
            if (b < 0x20 && !isAllowedControl) {
                suspiciousControl++
            }
        }
        return sampleSize > 0 && (suspiciousControl.toDouble() / sampleSize.toDouble()) > 0.05
    }

    private fun hasExcessiveControlChars(text: String): Boolean {
        if (text.isEmpty()) return false
        val sampleLen = minOf(text.length, 4096)
        var controlCount = 0
        for (i in 0 until sampleLen) {
            val ch = text[i]
            if (ch == '\u0000') return true
            if (ch.code < 0x20 && ch != '\n' && ch != '\r' && ch != '\t') {
                controlCount++
            }
        }
        return (controlCount.toDouble() / sampleLen.toDouble()) > 0.05
    }

    private fun normalizeExtractedPlainText(raw: String): String {
        val sb = StringBuilder(raw.length)
        val unified = raw.replace("\r\n", "\n").replace('\r', '\n')
        for (ch in unified) {
            if (ch == '\n' || ch == '\t' || ch.code >= 0x20) {
                sb.append(ch)
            }
        }
        return sb.toString()
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }
}
