package com.nasrii0133.anla.document

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nasrii0133.anla.export.DocumentPdfExporter
import com.nasrii0133.anla.export.PdfExportResult
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class PdfDocumentProcessorInstrumentedTest {

    private lateinit var cacheDir: File

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        PdfDocumentProcessor.ensurePdfBoxInitialized(context.applicationContext)
        cacheDir = File(context.cacheDir, "pdf_processor_tests").apply {
            if (!exists()) mkdirs()
        }
    }

    private fun createDigitalMultiPagePdf(file: File, pages: List<String>) {
        PDDocument().use { doc ->
            for (text in pages) {
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use { stream ->
                    stream.beginText()
                    stream.setFont(PDType1Font.HELVETICA, 14f)
                    stream.newLineAtOffset(50f, 700f)
                    stream.showText(text)
                    stream.endText()
                }
            }
            doc.save(file)
        }
    }

    private fun createScannedImagePdf(file: File, lines: List<String>) {
        val bmp = Bitmap.createBitmap(1000, 420, Bitmap.Config.ARGB_8888)
        val bmpCanvas = Canvas(bmp)
        bmpCanvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 42f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        var y = 100f
        for (line in lines) {
            bmpCanvas.drawText(line, 40f, y, paint)
            y += 90f
        }

        val pdf = PdfDocument()
        try {
            val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
            val page = pdf.startPage(pageInfo)
            page.canvas.drawColor(Color.WHITE)
            page.canvas.drawBitmap(bmp, null, android.graphics.Rect(30, 60, 565, 290), null)
            pdf.finishPage(page)
            FileOutputStream(file).use { out ->
                pdf.writeTo(out)
            }
        } finally {
            pdf.close()
            bmp.recycle()
        }
    }

    @Test
    fun digitalMultiPagePdf_extractsTextInPageOrderAndReportsPageCount() = runBlocking {
        val pdfFile = File(cacheDir, "digital_multipage.pdf")
        try {
            createDigitalMultiPagePdf(
                pdfFile,
                listOf(
                    "ANLA Digital PDF Page One - Contract summary details and payment terms.",
                    "ANLA Digital PDF Page Two - Obligations and termination notice rules."
                )
            )

            val processor = PdfDocumentProcessor()
            val result = processor.extractFromLocalFile(pdfFile, ocrFallbackEnabled = false)

            assertTrue(result is DocumentProcessingResult.Extracted)
            val extracted = result as DocumentProcessingResult.Extracted
            assertEquals(ExtractionMethod.NATIVE_PDF_TEXT, extracted.extractionMethod)
            assertEquals(2, extracted.pageCount)
            assertTrue(extracted.text.contains("SAYFA 1"))
            assertTrue(extracted.text.contains("SAYFA 2"))
            assertTrue(extracted.text.contains("Contract summary details"))
            assertTrue(extracted.text.contains("Obligations and termination"))
            assertTrue(extracted.text.indexOf("SAYFA 1") < extracted.text.indexOf("SAYFA 2"))
        } finally {
            pdfFile.delete()
        }
    }

    @Test
    fun scannedImageOnlyPdf_fallsBackToMlKitOcrAndExtractsText() = runBlocking {
        val pdfFile = File(cacheDir, "scanned_image.pdf")
        try {
            createScannedImagePdf(
                pdfFile,
                listOf(
                    "TARANMIS BELGE TESTI",
                    "ODEME TUTARI 2500 TL",
                    "SON TARIH 15 OCAK 2027"
                )
            )

            val processor = PdfDocumentProcessor()
            val progressSteps = mutableListOf<String>()
            val result = processor.extractFromLocalFile(
                pdfFile = pdfFile,
                onProgress = { progressSteps.add(it) },
                ocrFallbackEnabled = true
            )

            assertTrue("Expected Extracted, got $result", result is DocumentProcessingResult.Extracted)
            val extracted = result as DocumentProcessingResult.Extracted
            assertEquals(ExtractionMethod.OCR_PDF, extracted.extractionMethod)
            assertEquals(1, extracted.pageCount)
            assertTrue(extracted.text.uppercase().contains("2500"))
            assertTrue(progressSteps.any { it.contains("OCR") })
        } finally {
            pdfFile.delete()
        }
    }

    @Test
    fun passwordProtectedPdf_returnsPasswordProtectedErrorWithoutCrashing() = runBlocking {
        val pdfFile = File(cacheDir, "protected.pdf")
        try {
            PDDocument().use { doc ->
                doc.addPage(PDPage())
                val policy = StandardProtectionPolicy("ownerPass123", "userPass123", AccessPermission())
                policy.encryptionKeyLength = 128
                doc.protect(policy)
                doc.save(pdfFile)
            }

            val processor = PdfDocumentProcessor()
            val result = processor.extractFromLocalFile(pdfFile)
            assertTrue(result is DocumentProcessingResult.Failure)
            val failure = result as DocumentProcessingResult.Failure
            assertEquals(DocumentErrorReason.PASSWORD_PROTECTED, failure.reason)
            assertTrue(failure.message.contains("şifre korumalı"))
        } finally {
            pdfFile.delete()
        }
    }

    @Test
    fun corruptedEmptyAndPageLimitPdf_areHandledSafely() = runBlocking {
        val corruptFile = File(cacheDir, "corrupt.pdf")
        val emptyFile = File(cacheDir, "empty_page.pdf")
        val manyPagesFile = File(cacheDir, "many_pages.pdf")
        try {
            corruptFile.writeText("%PDF-1.4\nnot-valid-pdf-stream")
            val corruptRes = PdfDocumentProcessor().extractFromLocalFile(corruptFile)
            assertTrue(corruptRes is DocumentProcessingResult.Failure)
            assertEquals(DocumentErrorReason.INVALID_OR_CORRUPTED, (corruptRes as DocumentProcessingResult.Failure).reason)

            PDDocument().use { doc ->
                doc.addPage(PDPage())
                doc.save(emptyFile)
            }
            val emptyRes = PdfDocumentProcessor().extractFromLocalFile(emptyFile, ocrFallbackEnabled = false)
            assertTrue(emptyRes is DocumentProcessingResult.Failure)
            assertEquals(DocumentErrorReason.EMPTY_DOCUMENT, (emptyRes as DocumentProcessingResult.Failure).reason)

            createDigitalMultiPagePdf(manyPagesFile, listOf("Page 1 text content here.", "Page 2 text content here.", "Page 3 text content here."))
            val limitedRes = PdfDocumentProcessor(maxPageCount = 2).extractFromLocalFile(manyPagesFile, ocrFallbackEnabled = false)
            assertTrue(limitedRes is DocumentProcessingResult.Failure)
            assertEquals(DocumentErrorReason.PAGE_LIMIT_EXCEEDED, (limitedRes as DocumentProcessingResult.Failure).reason)
        } finally {
            corruptFile.delete()
            emptyFile.delete()
            manyPagesFile.delete()
        }
    }

    @Test
    fun exportedTurkishAnalysisPdf_canBeGeneratedWithoutCorruption() {
        val out = ByteArrayOutputStream()
        val exportResult = DocumentPdfExporter.writePdfToOutputStream(
            title = "Yapay Zekâ Belge Analizi (Word / PDF / TXT)",
            content = "Belge: Ders_Notlari.docx\nBelge Türü: Microsoft Word Belgesi\n\nSade Türkçe Açıklama\nTürkçe karakterler: ç, ğ, ı, İ, ö, ş, ü.",
            outputStream = out
        )
        assertTrue(exportResult is PdfExportResult.Success)
        val bytes = out.toByteArray()
        assertTrue(bytes.size > 500)
        assertEquals('%'.code.toByte(), bytes[0])
        assertEquals('P'.code.toByte(), bytes[1])
        assertEquals('D'.code.toByte(), bytes[2])
        assertEquals('F'.code.toByte(), bytes[3])
    }
}
