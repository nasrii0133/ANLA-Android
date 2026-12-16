package com.nasrii0133.anla.export

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nasrii0133.anla.analysis.AnalysisSource
import com.nasrii0133.anla.analysis.DifficultTerm
import com.nasrii0133.anla.analysis.DocumentAnalysisResult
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

    @Test
    fun writePdf_exportsFullAiAnalysisWithTurkishCharacters() {
        val analysis = DocumentAnalysisResult(
            summary = "Bu hizmet sözleşmesi aylık 18.500 TL bedel, 20.05.2026 son ödeme tarihi ve %4 gecikme faizi içerir.",
            source = AnalysisSource.GEMINI_AI,
            documentType = "Hizmet Sözleşmesi",
            detectedLanguage = "Türkçe",
            keyPoints = listOf(
                "Aylık ödeme tutarı 18.500 TL'dir.",
                "Erken fesih cezası 2 aylık bedeldir."
            ),
            difficultTerms = listOf(
                DifficultTerm("Fesih", "Sözleşmenin sona erdirilmesi."),
                DifficultTerm("Yüklenici", "Hizmeti üstlenen taraf.")
            )
        )

        val exportContent = analysis.toExportableText(documentLabel = "sozlesme_v2.png")
        assertTrue(exportContent.contains("Sade Türkçe Açıklama"))
        assertTrue(exportContent.contains("Genel Konu"))
        assertTrue(exportContent.contains("Önemli Noktalar"))
        assertTrue(exportContent.contains("Zor Terimler ve Açıklamaları"))

        val suggestedName = DocumentPdfExporter.buildSuggestedFileName("anla_ai_analiz")
        assertTrue(suggestedName.startsWith("anla_ai_analiz_"))
        assertTrue(suggestedName.endsWith(".pdf"))

        val output = ByteArrayOutputStream()
        val result = DocumentPdfExporter.writePdfToOutputStream(
            title = "Yapay Zekâ Belge Analizi",
            content = exportContent,
            outputStream = output
        )

        assertTrue(result is PdfExportResult.Success)
        assertEquals(1, (result as PdfExportResult.Success).pageCount)
        val bytes = output.toByteArray()
        assertTrue(bytes.size > 800)
        assertEquals("%PDF-", String(bytes, 0, 5, StandardCharsets.US_ASCII))
    }

    @Test
    fun writePdf_splitsLongAiAnalysisAcrossMultiplePages() {
        val manyPoints = (1..35).map { idx ->
            "Önemli madde $idx: Sözleşme kapsamındaki ödeme, teslimat ve yükümlülük şartları eksiksiz uygulanır (ğĞ şŞ ıİ öÖ üÜ çÇ)."
        }
        val manyTerms = (1..20).map { idx ->
            DifficultTerm(
                term = "Terim $idx",
                explanation = "Hukuki veya teknik terim $idx için sade Türkçe açıklama metni."
            )
        }
        val longAnalysis = DocumentAnalysisResult(
            summary = "Uzun sözleşmenin kapsamlı sade Türkçe açıklamasıdır. ".repeat(12),
            source = AnalysisSource.GEMINI_AI,
            documentType = "Kapsamlı Hizmet Sözleşmesi",
            detectedLanguage = "Türkçe",
            keyPoints = manyPoints,
            difficultTerms = manyTerms
        )

        val output = ByteArrayOutputStream()
        val result = DocumentPdfExporter.writePdfToOutputStream(
            title = "Yapay Zekâ Belge Analizi",
            content = longAnalysis.toExportableText(documentLabel = "uzun_sozlesme.png"),
            outputStream = output
        )

        assertTrue(result is PdfExportResult.Success)
        val pageCount = (result as PdfExportResult.Success).pageCount
        assertTrue("Uzun AI analizi çok sayfalı PDF üretmeliydi, üretilen: $pageCount", pageCount >= 2)
        val bytes = output.toByteArray()
        assertTrue(bytes.size > 2000)
        assertEquals("%PDF-", String(bytes, 0, 5, StandardCharsets.US_ASCII))
    }

    @Test
    fun writePdf_rejectsEmptyAiAnalysis() {
        val emptyAnalysis = DocumentAnalysisResult(
            summary = "",
            source = AnalysisSource.GEMINI_AI
        )

        val output = ByteArrayOutputStream()
        val result = DocumentPdfExporter.writePdfToOutputStream(
            title = "Yapay Zekâ Belge Analizi",
            content = emptyAnalysis.toExportableText(),
            outputStream = output
        )

        assertTrue(result is PdfExportResult.Error)
        assertEquals(0, output.size())
    }
}
