package com.nasrii0133.anla.export

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

@RunWith(AndroidJUnit4::class)
class DocumentPdfExporterTest {

    @Test
    fun writePdf_rejectsBlankContent() {
        val output = ByteArrayOutputStream()
        val result = DocumentPdfExporter.writePdfToOutputStream(
            title = "Boş Test",
            content = "   \n\t  ",
            outputStream = output
        )

        assertTrue(result is PdfExportResult.Error)
        assertEquals(0, output.size())
    }

    @Test
    fun writePdf_createsValidSinglePageTurkishPdf() {
        val output = ByteArrayOutputStream()
        val content = "Öğrenci işleri duyurusu: Çevrimiçi başvurular 15 Mayıs 2026 tarihine kadar tamamlanmalıdır. " +
            "İlgili öğrenciler şahsen veya e-Devlet üzerinden işlem yapabilir."

        val result = DocumentPdfExporter.writePdfToOutputStream(
            title = "Belgeden Çıkarılan Metin",
            content = content,
            outputStream = output
        )

        assertTrue(result is PdfExportResult.Success)
        val success = result as PdfExportResult.Success
        assertEquals(1, success.pageCount)

        val bytes = output.toByteArray()
        assertTrue(bytes.size > 500)
        val header = String(bytes, 0, 5, StandardCharsets.US_ASCII)
        assertEquals("%PDF-", header)
    }

    @Test
    fun writePdf_splitsLongTurkishContentAcrossMultiplePages() {
        val output = ByteArrayOutputStream()
        val paragraph = "Madde %d: İşbu sözleşme kapsamında yüklenici, belirlenen çalışma takvimine uymakla, " +
            "ödemeleri fatura tarihinden itibaren 15 iş günü içerisinde gerçekleştirmekle ve gizlilik yükümlülüğünü " +
            "eksiksiz biçimde yerine getirmekle sorumludur. Türkçe karakter testi: ğĞ şŞ ıİ öÖ üÜ çÇ.\n\n"
        val longContent = buildString {
            for (index in 1..45) {
                append(paragraph.format(index))
            }
        }

        val result = DocumentPdfExporter.writePdfToOutputStream(
            title = "Uzun Belge PDF Testi",
            content = longContent,
            outputStream = output
        )

        assertTrue(result is PdfExportResult.Success)
        val success = result as PdfExportResult.Success
        assertTrue("Çok sayfalı PDF bekleniyordu, üretilen: ${success.pageCount}", success.pageCount >= 2)

        val bytes = output.toByteArray()
        assertTrue(bytes.size > 2000)
        val header = String(bytes, 0, 5, StandardCharsets.US_ASCII)
        assertEquals("%PDF-", header)
    }
}
