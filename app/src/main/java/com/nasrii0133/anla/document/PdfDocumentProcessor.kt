package com.nasrii0133.anla.document

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import com.google.mlkit.vision.common.InputImage
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

/**
 * Dijital (metin tabanlı), taranmış (görsel tabanlı) ve karma PDF belgeleri için birleşik işleyici.
 *
 * - Sayfa düzeyinde PdfBox-Android ile yerel metin çıkarır.
 * - Yeterli yerel metin bulunmayan (taranmış) sayfalarda Android PdfRenderer ile sınırlı çözünürlükte
 *   bitmap üretip mevcut Google ML Kit OCR motoruna aktarır ve her bitmap'i anında serbest bırakır.
 */
class PdfDocumentProcessor(
    private val maxFileBytes: Long = DocumentLimits.MAX_PDF_BYTES,
    private val maxPageCount: Int = DocumentLimits.MAX_PDF_PAGES,
    private val maxOutputChars: Int = DocumentLimits.MAX_EXTRACTED_TEXT_CHARS,
    private val maxRenderDimensionPx: Int = 1600,
    private val minNativeCharsPerPage: Int = 20,
    private val sparseMixedPageMaxNativeChars: Int = 400,
    private val ocrEngine: MultiScriptOcrEngine = MultiScriptOcrEngine()
) : DocumentProcessor {

    override val supportedTypes: Set<DocumentType> = setOf(DocumentType.PDF)

    override suspend fun extractText(
        context: Context,
        document: SelectedDocument,
        onProgress: ((String) -> Unit)?
    ): DocumentProcessingResult = extractText(
        context = context,
        document = document,
        maxPageLimit = null,
        onProgress = onProgress
    )

    override suspend fun extractText(
        context: Context,
        document: SelectedDocument,
        maxPageLimit: Int?,
        onProgress: ((String) -> Unit)?
    ): DocumentProcessingResult = withContext(Dispatchers.IO) {
        ensurePdfBoxInitialized(context.applicationContext)
        onProgress?.invoke("PDF dosyası hazırlanıyor...")

        val tempFile = createTempPdfFile(context.applicationContext)
        try {
            val copiedBytes = context.contentResolver.openInputStream(document.uri)?.use { stream ->
                copyWithLimit(stream, tempFile, maxFileBytes)
            } ?: return@withContext DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "PDF dosyası açılamadı."
            )

            if (copiedBytes < 0L) {
                val maxMb = maxFileBytes / (1024L * 1024L)
                return@withContext DocumentProcessingResult.Failure(
                    reason = DocumentErrorReason.FILE_TOO_LARGE,
                    message = "PDF boyutu analiz sınırını aşıyor. En fazla $maxMb MB desteklenmektedir."
                )
            }
            if (copiedBytes == 0L) {
                return@withContext DocumentProcessingResult.Failure(
                    reason = DocumentErrorReason.EMPTY_DOCUMENT,
                    message = "Bu PDF belgesinde okunabilir metin bulunamadı."
                )
            }

            extractFromLocalFile(
                pdfFile = tempFile,
                onProgress = onProgress,
                effectiveMaxPageCount = maxPageLimit
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "PDF dosyasına okuma erişimi sağlanamadı."
            )
        } catch (_: OutOfMemoryError) {
            DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.FILE_TOO_LARGE,
                message = "PDF dosyası cihaz belleği sınırını aştığı için işlenemedi."
            )
        } catch (_: Exception) {
            DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "PDF dosyası bozuk veya okunamıyor."
            )
        } finally {
            tempFile.delete()
        }
    }

    suspend fun extractFromLocalFile(
        pdfFile: File,
        onProgress: ((String) -> Unit)? = null,
        ocrFallbackEnabled: Boolean = true,
        effectiveMaxPageCount: Int? = null
    ): DocumentProcessingResult {
        val pdDocument: PDDocument = try {
            PDDocument.load(pdfFile, MemoryUsageSetting.setupTempFileOnly())
        } catch (_: InvalidPasswordException) {
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.PASSWORD_PROTECTED,
                message = "Bu PDF şifre korumalı olduğu için açılamıyor."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "PDF dosyası bozuk veya okunamıyor."
            )
        }

        return try {
            if (pdDocument.isEncrypted) {
                // Bazı PDF'ler boş kullanıcı parolasıyla açılabilir ama izin kısıtlı olabilir; okunabiliyorsa devam et.
            }

            val totalPages = pdDocument.numberOfPages
            if (totalPages <= 0) {
                return DocumentProcessingResult.Failure(
                    reason = DocumentErrorReason.EMPTY_DOCUMENT,
                    message = "Bu PDF belgesinde okunabilir sayfa bulunamadı."
                )
            }

            val allowedPages = (effectiveMaxPageCount ?: maxPageCount)
                .coerceIn(1, DocumentLimits.MAX_PDF_PAGES)
            validatePageLimit(totalPages = totalPages, allowedPages = allowedPages)?.let { limitFailure ->
                return limitFailure
            }

            val pageTexts = arrayOfNulls<String>(totalPages)
            val pagesNeedingOcr = mutableListOf<Int>()
            val pageHadNativeText = BooleanArray(totalPages)
            val stripper = PDFTextStripper().apply {
                sortByPosition = true
            }

            for (pageIndex in 0 until totalPages) {
                coroutineContext.ensureActive()
                val pageNum = pageIndex + 1
                onProgress?.invoke("PDF metni çıkarılıyor... ($pageNum / $totalPages sayfa)")

                val rawPageText = try {
                    stripper.startPage = pageNum
                    stripper.endPage = pageNum
                    stripper.getText(pdDocument)
                } catch (_: Exception) {
                    ""
                }

                val cleaned = normalizePageText(rawPageText)
                val meaningfulChars = cleaned.count { !it.isWhitespace() }
                val hasLargeEmbeddedImage = pageContainsLargeImage(pdDocument.getPage(pageIndex))
                pageTexts[pageIndex] = cleaned

                if (meaningfulChars >= minNativeCharsPerPage) {
                    pageHadNativeText[pageIndex] = true
                }

                val needsOcr = meaningfulChars < minNativeCharsPerPage ||
                    (hasLargeEmbeddedImage && meaningfulChars < sparseMixedPageMaxNativeChars)

                if (needsOcr) {
                    pagesNeedingOcr.add(pageIndex)
                }
            }

            val detectedTitle = pdDocument.documentInformation?.title?.trim()?.takeIf { it.isNotEmpty() }
            pdDocument.close()

            var ocrSuccessCount = 0
            var ocrFailureCount = 0

            if (ocrFallbackEnabled && pagesNeedingOcr.isNotEmpty()) {
                val ocrResults = runPdfPagesOcr(
                    pdfFile = pdfFile,
                    pageIndices = pagesNeedingOcr,
                    totalPages = totalPages,
                    onProgress = onProgress
                )
                for ((pageIdx, ocrText) in ocrResults) {
                    if (!ocrText.isNullOrBlank()) {
                        val existing = pageTexts[pageIdx].orEmpty()
                        pageTexts[pageIdx] = mergeNativeAndOcrText(existing, ocrText)
                        ocrSuccessCount++
                    } else {
                        ocrFailureCount++
                    }
                }
            }

            val nativeCount = pageHadNativeText.count { it }
            val assembled = StringBuilder()
            var nonEmptyPages = 0

            for (i in 0 until totalPages) {
                val text = pageTexts[i].orEmpty().trim()
                if (text.isNotEmpty()) {
                    nonEmptyPages++
                    if (assembled.isNotEmpty()) {
                        assembled.append("\n\n")
                    }
                    if (totalPages > 1) {
                        assembled.append("SAYFA ${i + 1}\n")
                    }
                    assembled.append(text)
                }
            }

            val finalText = assembled.toString().trim()
            if (finalText.isBlank()) {
                return DocumentProcessingResult.Failure(
                    reason = DocumentErrorReason.EMPTY_DOCUMENT,
                    message = "Bu PDF belgesinde okunabilir metin bulunamadı."
                )
            }

            if (finalText.length > maxOutputChars) {
                return DocumentProcessingResult.Failure(
                    reason = DocumentErrorReason.FILE_TOO_LARGE,
                    message = "PDF belgesinden çıkarılan metin desteklenen karakter sınırını ($maxOutputChars karakter) aşıyor."
                )
            }

            val extractionMethod = when {
                ocrSuccessCount > 0 && nativeCount > 0 -> ExtractionMethod.MIXED_PDF
                ocrSuccessCount > 0 -> ExtractionMethod.OCR_PDF
                else -> ExtractionMethod.NATIVE_PDF_TEXT
            }

            val warnings = mutableListOf<String>()
            if (extractionMethod == ExtractionMethod.OCR_PDF) {
                when (val ocrQuality = OcrQualityEvaluator.evaluate(finalText)) {
                    is OcrQualityAssessment.Unreadable -> {
                        return DocumentProcessingResult.Failure(
                            reason = DocumentErrorReason.EMPTY_DOCUMENT,
                            message = ocrQuality.userMessage
                        )
                    }

                    is OcrQualityAssessment.LowQualityWarning -> {
                        warnings.add(ocrQuality.warningMessage)
                    }

                    OcrQualityAssessment.Acceptable -> Unit
                }
            }
            val unreadablePages = totalPages - nonEmptyPages
            if (unreadablePages > 0 && nonEmptyPages > 0) {
                warnings.add("$totalPages sayfanın $unreadablePages tanesinde okunabilir metin bulunamadı.")
            } else if (ocrFailureCount > 0 && ocrSuccessCount > 0) {
                warnings.add("Bazı taranmış sayfalarda metin tanıma sınırlı kaldı.")
            }

            DocumentProcessingResult.Extracted(
                text = finalText,
                extractionMethod = extractionMethod,
                pageCount = totalPages,
                warnings = warnings,
                detectedTitle = detectedTitle
            )
        } finally {
            try {
                pdDocument.close()
            } catch (_: Exception) {
                // Zaten kapatıldı.
            }
        }
    }

    private suspend fun runPdfPagesOcr(
        pdfFile: File,
        pageIndices: List<Int>,
        totalPages: Int,
        onProgress: ((String) -> Unit)?
    ): Map<Int, String?> {
        val results = linkedMapOf<Int, String?>()
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        val ocrSession = ocrEngine.openSession()

        try {
            pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)

            for (pageIndex in pageIndices) {
                coroutineContext.ensureActive()
                if (pageIndex < 0 || pageIndex >= renderer.pageCount) {
                    results[pageIndex] = null
                    continue
                }

                onProgress?.invoke("PDF sayfaları taranıyor (OCR)... (${pageIndex + 1} / $totalPages sayfa)")

                var bitmap: Bitmap? = null
                try {
                    val page = renderer.openPage(pageIndex)
                    try {
                        val (targetW, targetH) = computeBoundedDimensions(
                            width = page.width,
                            height = page.height,
                            maxDimension = maxRenderDimensionPx
                        )
                        bitmap = createBitmap(targetW, targetH)
                        val canvas = Canvas(bitmap)
                        canvas.drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    } finally {
                        page.close()
                    }

                    val renderedBitmap = bitmap
                    val ocrSelection = ocrSession.recognize(InputImage.fromBitmap(renderedBitmap, 0))
                    val ocrText = ocrSelection.text
                    results[pageIndex] = ocrText.takeIf { it.isNotBlank() }?.let { normalizePageText(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: OutOfMemoryError) {
                    results[pageIndex] = null
                } catch (_: Exception) {
                    results[pageIndex] = null
                } finally {
                    bitmap?.recycle()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // PdfRenderer açılamazsa yerel metin sonucu korunur.
        } finally {
            try {
                ocrSession.close()
            } catch (_: Exception) {
                // Kapatma hatasını yut.
            }
            try {
                renderer?.close()
            } catch (_: Exception) {
                // Kapatma hatasını yut.
            }
            try {
                pfd?.close()
            } catch (_: Exception) {
                // Kapatma hatasını yut.
            }
        }

        return results
    }

    private suspend fun copyWithLimit(
        source: InputStream,
        destination: File,
        maxBytes: Long
    ): Long {
        var total = 0L
        val buffer = ByteArray(8 * 1024)
        FileOutputStream(destination).use { out ->
            while (true) {
                coroutineContext.ensureActive()
                val read = source.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    return -1L
                }
                out.write(buffer, 0, read)
            }
            out.flush()
        }
        return total
    }

    private fun createTempPdfFile(context: Context): File {
        val dir = File(context.cacheDir, "pdf_input").apply {
            if (!exists()) mkdirs()
        }
        return File.createTempFile("anla_pdf_", ".pdf", dir)
    }

    private fun pageContainsLargeImage(page: PDPage): Boolean {
        return try {
            val resources = page.resources ?: return false
            for (name in resources.xObjectNames) {
                if (resources.isImageXObject(name)) {
                    val xObj = resources.getXObject(name)
                    if (xObj is PDImageXObject && xObj.width >= 200 && xObj.height >= 150) {
                        return true
                    }
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun normalizePageText(raw: String): String {
        return raw
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(Regex("[ \\t]+\n"), "\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    companion object {
        private val pdfBoxInitialized = AtomicBoolean(false)

        fun ensurePdfBoxInitialized(appContext: Context) {
            if (pdfBoxInitialized.compareAndSet(false, true)) {
                try {
                    PDFBoxResourceLoader.init(appContext)
                } catch (_: Exception) {
                    pdfBoxInitialized.set(false)
                }
            }
        }

        internal fun mergeNativeAndOcrText(nativeText: String, ocrText: String): String {
            val cleanNative = nativeText.trim()
            val cleanOcr = ocrText.trim()
            if (cleanNative.isEmpty()) return cleanOcr
            if (cleanOcr.isEmpty()) return cleanNative

            fun normalizeForCompare(line: String): String =
                line.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

            val nativeNormSet = cleanNative.lines()
                .map { normalizeForCompare(it) }
                .filter { it.length >= 4 }
                .toSet()
            val nativeFlatNorm = normalizeForCompare(cleanNative)

            val extraOcrLines = cleanOcr.lines().map { it.trim() }.filter { line ->
                if (line.isEmpty()) return@filter false
                val norm = normalizeForCompare(line)
                if (norm.isEmpty()) return@filter false
                val alreadyInNative = norm in nativeNormSet ||
                    (norm.length >= 6 && nativeFlatNorm.contains(norm))
                !alreadyInNative
            }

            return if (extraOcrLines.isEmpty()) {
                cleanNative
            } else {
                "$cleanNative\n${extraOcrLines.joinToString("\n")}".trim()
            }
        }

        internal fun computeBoundedDimensions(
            width: Int,
            height: Int,
            maxDimension: Int
        ): Pair<Int, Int> {
            val safeW = width.coerceAtLeast(1)
            val safeH = height.coerceAtLeast(1)
            val scale = minOf(
                maxDimension.toFloat() / maxOf(safeW, safeH).toFloat(),
                2.0f
            ).coerceAtLeast(0.25f)
            val outW = (safeW * scale).toInt().coerceIn(64, maxDimension)
            val outH = (safeH * scale).toInt().coerceIn(64, maxDimension)
            return outW to outH
        }

        internal fun validatePageLimit(
            totalPages: Int,
            allowedPages: Int
        ): DocumentProcessingResult.Failure? {
            val safeAllowed = allowedPages.coerceIn(1, DocumentLimits.MAX_PDF_PAGES)
            if (totalPages <= safeAllowed) return null
            val upgradeNote = when {
                safeAllowed <= 5 -> " Daha uzun belgeler için ANLA Plus (30 sayfa) veya ANLA Pro (100 sayfa) planlarını inceleyebilirsiniz."
                safeAllowed <= 30 -> " 100 sayfaya kadar belgeler için ANLA Pro planını inceleyebilirsiniz."
                else -> ""
            }
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.PAGE_LIMIT_EXCEEDED,
                message = "Seçilen PDF belgesi $totalPages sayfa içeriyor. Mevcut planınızda tek belge için en fazla $safeAllowed sayfa desteklenmektedir; belge otomatik kırpılmadı.$upgradeNote",
                actualPageCount = totalPages,
                allowedPageLimit = safeAllowed
            )
        }
    }
}
