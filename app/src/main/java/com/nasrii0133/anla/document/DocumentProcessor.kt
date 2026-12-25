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
 * Gelecekte PDF, DOCX ve TXT işleyicilerinin eklenebilmesi için ortak belge işleme sözleşmesi.
 * Şu anda yalnızca görsel tabanlı OCR işleyicisi aktiftir.
 */
interface DocumentProcessor {
    val supportedTypes: Set<DocumentType>
    fun canHandle(type: DocumentType): Boolean = type in supportedTypes
    suspend fun extractText(context: Context, document: SelectedDocument): DocumentProcessingResult
}

/**
 * Mevcut Google ML Kit OCR ve ImageFileValidator altyapısını kullanan aktif görsel işleyici.
 */
class ImageDocumentProcessor : DocumentProcessor {

    override val supportedTypes: Set<DocumentType> = setOf(
        DocumentType.IMAGE_JPEG,
        DocumentType.IMAGE_PNG,
        DocumentType.IMAGE_OTHER
    )

    override suspend fun extractText(
        context: Context,
        document: SelectedDocument
    ): DocumentProcessingResult {
        when (val validation = ImageFileValidator.validateImageUri(context, document.uri)) {
            is ImageValidationResult.Invalid -> {
                return DocumentProcessingResult.Failure(validation.message)
            }

            is ImageValidationResult.Valid -> Unit
        }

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
                DocumentProcessingResult.Failure("Görselde okunabilir bir yazı bulunamadı.")
            } else {
                DocumentProcessingResult.ExtractedText(extracted)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DocumentProcessingResult.Failure(
                "Belge okunurken bir hata oluştu: ${e.localizedMessage ?: "Bilinmeyen hata"}"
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
 * Seçilen belgenin türüne göre uygun işleyiciyi seçer; henüz desteklenmeyen formatları
 * OCR hattına veya Gemini API'ye aktarmadan kullanıcıya anlaşılır Türkçe mesaj döndürür.
 */
class DocumentProcessorRegistry(
    private val processors: List<DocumentProcessor> = listOf(ImageDocumentProcessor())
) {

    fun findProcessor(type: DocumentType): DocumentProcessor? {
        return processors.firstOrNull { it.canHandle(type) }
    }

    fun unsupportedMessageFor(type: DocumentType): String {
        return when (type) {
            DocumentType.PDF ->
                "PDF belge analizi henüz desteklenmemektedir. Şu anda yalnızca JPG, JPEG ve PNG görselleri analiz edilebilir."

            DocumentType.DOCX ->
                "Word (DOCX) belge analizi henüz desteklenmemektedir. Şu anda yalnızca JPG, JPEG ve PNG görselleri analiz edilebilir."

            DocumentType.TXT ->
                "Metin (TXT) belge analizi henüz desteklenmemektedir. Şu anda yalnızca JPG, JPEG ve PNG görselleri analiz edilebilir."

            else ->
                "Seçilen dosya formatı şu anda desteklenmemektedir. Lütfen geçerli bir JPG, JPEG veya PNG görseli seçin."
        }
    }

    suspend fun process(
        context: Context,
        document: SelectedDocument
    ): DocumentProcessingResult {
        val processor = findProcessor(document.type)
            ?: return DocumentProcessingResult.UnsupportedFormat(
                type = document.type,
                message = unsupportedMessageFor(document.type)
            )
        return processor.extractText(context, document)
    }
}
