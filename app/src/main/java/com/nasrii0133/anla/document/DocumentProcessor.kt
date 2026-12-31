package com.nasrii0133.anla.document

import android.content.Context
import com.nasrii0133.anla.media.ImageFileValidator
import com.nasrii0133.anla.media.ImageValidationResult
import kotlinx.coroutines.CancellationException

/**
 * Tüm desteklenen belge biçimleri (JPG, PNG, PDF, DOCX, TXT) için ortak belge işleme sözleşmesi.
 */
interface DocumentProcessor {
    val supportedTypes: Set<DocumentType>
    fun canHandle(type: DocumentType): Boolean = type in supportedTypes
    suspend fun extractText(
        context: Context,
        document: SelectedDocument,
        onProgress: ((String) -> Unit)? = null
    ): DocumentProcessingResult

    suspend fun extractText(
        context: Context,
        document: SelectedDocument,
        maxPageLimit: Int?,
        onProgress: ((String) -> Unit)? = null
    ): DocumentProcessingResult = extractText(context, document, onProgress)
}

/**
 * Mevcut Google ML Kit OCR ve ImageFileValidator altyapısını kullanan görsel işleyici.
 */
class ImageDocumentProcessor(
    private val ocrEngine: MultiScriptOcrEngine = MultiScriptOcrEngine()
) : DocumentProcessor {

    override val supportedTypes: Set<DocumentType> = setOf(
        DocumentType.IMAGE_JPEG,
        DocumentType.IMAGE_PNG,
        DocumentType.IMAGE_OTHER
    )

    override suspend fun extractText(
        context: Context,
        document: SelectedDocument,
        onProgress: ((String) -> Unit)?
    ): DocumentProcessingResult {
        onProgress?.invoke("Görsel doğrulanıyor...")
        when (val validation = ImageFileValidator.validateImageUri(context, document.uri)) {
            is ImageValidationResult.Invalid -> {
                return DocumentProcessingResult.Failure(
                    reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                    message = validation.message
                )
            }

            is ImageValidationResult.Valid -> Unit
        }

        onProgress?.invoke("Görseldeki yazılar okunuyor (OCR)...")
        return try {
            val selection = ocrEngine.recognizeFromUri(context, document.uri)
            val extracted = selection.text

            when (val quality = OcrQualityEvaluator.evaluate(extracted)) {
                is OcrQualityAssessment.Unreadable -> {
                    DocumentProcessingResult.Failure(
                        reason = DocumentErrorReason.EMPTY_DOCUMENT,
                        message = quality.userMessage
                    )
                }

                is OcrQualityAssessment.LowQualityWarning -> {
                    DocumentProcessingResult.Extracted(
                        text = extracted,
                        extractionMethod = ExtractionMethod.OCR_IMAGE,
                        pageCount = 1,
                        warnings = listOf(quality.warningMessage)
                    )
                }

                OcrQualityAssessment.Acceptable -> {
                    DocumentProcessingResult.Extracted(
                        text = extracted,
                        extractionMethod = ExtractionMethod.OCR_IMAGE,
                        pageCount = 1
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "Görsel dosyasına okuma erişimi sağlanamadı. Lütfen belgeyi tekrar seçin."
            )
        } catch (_: OutOfMemoryError) {
            DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.FILE_TOO_LARGE,
                message = "Görsel cihaz belleği sınırını aştığı için okunamadı. Daha küçük bir görsel seçmeyi deneyin."
            )
        } catch (_: Exception) {
            DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.PROCESSING_ERROR,
                message = "OCR metin tanıma başarısız oldu; hakkın korunuyor. Lütfen daha net bir çekimle tekrar deneyin."
            )
        }
    }
}

/**
 * Seçilen belgenin türüne göre uygun işleyiciyi seçer; desteklenmeyen biçimleri
 * OCR hattına veya Gemini API'ye aktarmadan kullanıcıya anlaşılır Türkçe mesaj döndürür.
 */
class DocumentProcessorRegistry(
    private val processors: List<DocumentProcessor> = listOf(
        ImageDocumentProcessor(),
        PdfDocumentProcessor(),
        WordDocumentProcessor(),
        TextDocumentProcessor()
    )
) {

    fun findProcessor(type: DocumentType): DocumentProcessor? {
        return processors.firstOrNull { it.canHandle(type) }
    }

    fun unsupportedMessageFor(type: DocumentType): String {
        return "Seçilen dosya formatı (${type.turkishLabel}) desteklenmemektedir. Desteklenen formatlar: JPG, JPEG, PNG, PDF, DOCX ve TXT."
    }

    suspend fun process(
        context: Context,
        document: SelectedDocument,
        maxPageLimit: Int? = null,
        onProgress: ((String) -> Unit)? = null
    ): DocumentProcessingResult {
        val processor = findProcessor(document.type)
            ?: return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.UNSUPPORTED_FORMAT,
                message = unsupportedMessageFor(document.type)
            )
        return processor.extractText(context, document, maxPageLimit, onProgress)
    }
}
