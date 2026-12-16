package com.nasrii0133.anla.compare

import org.junit.Assert.assertTrue
import org.junit.Test

class ComparisonFormattingTest {

    @Test
    fun toExportableText_includesAllSevenSectionsAndDocumentLabels() {
        val result = DocumentComparisonResult(
            generalSummary = "İki sözleşme temelde aynı hizmeti kapsıyor ancak ücret ve vade değişmiş.",
            commonPoints = listOf("Her iki belgede hizmet süresi 12 ay."),
            differences = listOf("Belge 2'de ek bakım hizmeti dahil edilmiş."),
            changedDates = listOf("Son ödeme günü: Belge 1'de ayın 10'u, Belge 2'de ayın 15'i."),
            changedAmounts = listOf("Aylık bedel: Belge 1'de 15.000 TL, Belge 2'de 18.500 TL."),
            differentObligations = emptyList(),
            attentionPoints = listOf("Ücret artışı ve yeni fesih maddesi kontrol edilmeli.")
        )

        val formatted = result.toExportableText("Eski Sözleşme", "Yeni Sözleşme")

        assertTrue(formatted.contains("Belge 1: Eski Sözleşme"))
        assertTrue(formatted.contains("Belge 2: Yeni Sözleşme"))
        assertTrue(formatted.contains("1. Genel Karşılaştırma Özeti"))
        assertTrue(formatted.contains("2. Ortak Noktalar"))
        assertTrue(formatted.contains("3. Farklılıklar"))
        assertTrue(formatted.contains("4. Değişen Tarihler"))
        assertTrue(formatted.contains("5. Değişen Ücretler ve Tutarlar"))
        assertTrue(formatted.contains("6. Farklı Yükümlülükler"))
        assertTrue(formatted.contains("7. Kullanıcı Açısından Dikkat Edilmesi Gereken Noktalar"))
        assertTrue(formatted.contains("18.500 TL"))
        assertTrue(formatted.contains("Belgelerde bu başlıkta tespit edilen bir kayıt bulunmadı."))
    }
}
