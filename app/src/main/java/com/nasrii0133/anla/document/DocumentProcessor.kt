package com.nasrii0133.anla.document

import android.content.Context
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.nasrii0133.anla.media.ImageFileValidator
import com.nasrii0133.anla.media.ImageValidationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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
}

/**
 * Mevcut Google ML Kit OCR ve ImageFileValidator altyapısını kullanan görsel işleyici.
 */
class ImageDocumentProcessor : DocumentProcessor {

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
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            val image = InputImage.fromFilePath(context, document.uri)
            val extracted = suspendCancellableCoroutine<String> { continuation ->
                recognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        if (continuation.isActive) {
                            continuation.resume(visionText.text)
                        }
                    }
                    .addOnFailureListener { error ->
                        if (continuation.isActive) {
                            continuation.resumeWithException(error)
                        }
                    }
                    .addOnCanceledListener {
                        if (continuation.isActive) {
                            continuation.cancel()
                        }
                    }
            }

            if (extracted.isBlank()) {
                DocumentProcessingResult.Failure(
                    reason = DocumentErrorReason.EMPTY_DOCUMENT,
                    message = "Görselde okunabilir bir yazı bulunamadı."
                )
            } else {
                DocumentProcessingResult.Extracted(
                    text = extracted,
                    extractionMethod = ExtractionMethod.OCR_IMAGE,
                    pageCount = 1
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.PROCESSING_ERROR,
                message = "Belge okunurken bir hata oluştu: ${e.localizedMessage ?: "Bilinmeyen hata"}"
            )
        } finally {
            try {
                recognizer.close()
            } catch (_: Exception) {
                // Kapatma hatasını yut.
            }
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
        onProgress: ((String) -> Unit)? = null
    ): DocumentProcessingResult {
        val processor = findProcessor(document.type)
            ?: return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.UNSUPPORTED_FORMAT,
                message = unsupportedMessageFor(document.type)
            )
        return processor.extractText(context, document, onProgress)
    }
}
