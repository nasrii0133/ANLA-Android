package com.nasrii0133.anla.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisExportFormattingTest {

    @Test
    fun toExportableText_includesAllPopulatedSectionsAndTurkishCharacters() {
        val result = DocumentAnalysisResult(
            summary = "Bu belge aylık 18.500 TL tutarlı hizmet sözleşmesinin şartlarını özetler.",
            source = AnalysisSource.GEMINI_AI,
            documentType = "Hizmet Sözleşmesi",
            detectedLanguage = "Türkçe",
            keyPoints = listOf(
                "Son ödeme günü her ayın 20'sidir.",
                "Gecikme faizi aylık %4 olarak belirlenmiştir."
            ),
            difficultTerms = listOf(
                DifficultTerm("Fesih", "Sözleşmenin sona erdirilmesi."),
                DifficultTerm("Yüklenici", "Hizmeti sunmayı taahhüt eden taraf.")
            )
        )

        assertTrue(result.hasExportableContent())

        val formattedWithDoc = result.toExportableText(documentLabel = "sozlesme_v2.png")
        assertTrue(formattedWithDoc.contains("Belge: sozlesme_v2.png"))
        assertTrue(formattedWithDoc.contains("Sade Türkçe Açıklama"))
        assertTrue(formattedWithDoc.contains("18.500 TL"))
        assertTrue(formattedWithDoc.contains("Genel Konu\nHizmet Sözleşmesi (Türkçe)"))
        assertTrue(formattedWithDoc.contains("Önemli Noktalar"))
        assertTrue(formattedWithDoc.contains("• Son ödeme günü her ayın 20'sidir."))
        assertTrue(formattedWithDoc.contains("Zor Terimler ve Açıklamaları"))
        assertTrue(formattedWithDoc.contains("• Yüklenici: Hizmeti sunmayı taahhüt eden taraf."))
    }

    @Test
    fun toExportableText_omitsEmptyAndBlankFields() {
        val partialResult = DocumentAnalysisResult(
            summary = "Yalnızca sade açıklama mevcuttur.",
            source = AnalysisSource.GEMINI_AI,
            documentType = "   ",
            detectedLanguage = "",
            keyPoints = listOf("   ", ""),
            difficultTerms = listOf(DifficultTerm("", "Açıklama"), DifficultTerm("Terim", "  ")),
            notice = null
        )

        assertTrue(partialResult.hasExportableContent())

        val formatted = partialResult.toExportableText()
        assertTrue(formatted.contains("Sade Türkçe Açıklama\nYalnızca sade açıklama mevcuttur."))
        assertFalse(formatted.contains("Genel Konu"))
        assertFalse(formatted.contains("Önemli Noktalar"))
        assertFalse(formatted.contains("Zor Terimler ve Açıklamaları"))
        assertFalse(formatted.contains("Not"))
        assertFalse(formatted.contains("null"))
    }

    @Test
    fun toExportableText_returnsEmptyForBlankAnalysis() {
        val emptyResult = DocumentAnalysisResult(
            summary = "   ",
            source = AnalysisSource.GEMINI_AI,
            documentType = "",
            detectedLanguage = "",
            keyPoints = emptyList(),
            difficultTerms = emptyList(),
            notice = null
        )

        assertFalse(emptyResult.hasExportableContent())
        assertEquals("", emptyResult.toExportableText(documentLabel = "belge.png"))
    }
}
