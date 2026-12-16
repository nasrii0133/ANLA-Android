package com.nasrii0133.anla.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalRagRetrieverTest {

    private val sampleContract = """
        MADDE 1 - TARAFLAR
        Bu hizmet sözleşmesi ABC Yazılım A.Ş. ile XYZ Danışmanlık Ltd. Şti. arasında 01.03.2026 tarihinde imzalanmıştır.

        MADDE 2 - HİZMET KAPSAMI
        Yüklenici, mobil uygulama bakım ve teknik destek hizmetlerini aylık periyotlarla sunacaktır.

        MADDE 3 - ÜCRET VE ÖDEME TARİHİ
        Aylık hizmet bedeli 18.500 TL olup her ayın en geç 10. günü işverenin bildirdiği IBAN hesabına ödenir.

        MADDE 4 - GECİKME VE FAİZ
        Ödemenin vadesinde yapılmaması hâlinde aylık %3 oranında gecikme faizi uygulanır. 30 günü aşan gecikmelerde hizmet askıya alınabilir.

        MADDE 5 - ERKEN FESİH CEZASI
        Taraflardan biri sözleşmeyi 12 aylık süre dolmadan haksız şekilde feshederse 2 aylık hizmet bedeli tutarında erken fesih cezası öder.

        MADDE 6 - GİZLİLİK
        Taraflar sözleşme süresince öğrendikleri ticari sırları 3 yıl boyunca üçüncü kişilerle paylaşmamakla yükümlüdür.
    """.trimIndent()

    @Test
    fun chunkDocument_preservesSectionLabelsAndOrder() {
        val chunks = DocumentChunker.chunkDocument(sampleContract, maxChunkChars = 320, overlapChars = 40)

        assertTrue("Birden fazla bölüm parçası bekleniyordu", chunks.size >= 6)
        assertEquals(0, chunks.first().index)
        assertTrue(chunks.any { it.sectionLabel.contains("MADDE 3") })
        assertTrue(chunks.any { it.sectionLabel.contains("MADDE 5") })
        for (i in 1 until chunks.size) {
            assertTrue(chunks[i].index > chunks[i - 1].index)
        }
    }

    @Test
    fun retrieveRelevantChunks_findsEarlyTerminationClauseInContract() {
        val chunks = DocumentChunker.chunkDocument(sampleContract, maxChunkChars = 320, overlapChars = 40)
        val retrieved = LocalRagRetriever.retrieveRelevantChunks(
            chunks = chunks,
            question = "Bu sözleşmede erken fesih cezası var mı?",
            maxChunks = 2,
            maxContextChars = 900
        )

        assertTrue(retrieved.isNotEmpty())
        assertTrue(
            "MADDE 5 (erken fesih) en alakalı parçalar arasında olmalıydı",
            retrieved.any { it.chunk.sectionLabel.contains("MADDE 5") }
        )
    }

    @Test
    fun retrieveRelevantChunks_matchesAsciiFoldedTurkishQueryForPaymentDate() {
        val chunks = DocumentChunker.chunkDocument(sampleContract, maxChunkChars = 320, overlapChars = 40)
        val retrieved = LocalRagRetriever.retrieveRelevantChunks(
            chunks = chunks,
            question = "Odeme tarihi ve aylik ucret nedir?",
            maxChunks = 2,
            maxContextChars = 900
        )

        assertTrue(retrieved.isNotEmpty())
        assertTrue(
            "MADDE 3 (ödeme/ücret) ASCII dönüşümüyle eşleşmeliydi",
            retrieved.any { it.chunk.sectionLabel.contains("MADDE 3") }
        )
    }

    @Test
    fun retrieveRelevantChunks_respectsContextBudgetOnVeryLongDocument() {
        val longDoc = buildString {
            for (i in 1..30) {
                append("MADDE $i - GENEL HÜKÜM\n")
                append("Bu madde standart operasyonel prosedürleri ve genel çalışma esaslarını düzenler. ".repeat(8))
                if (i == 22) {
                    append("Özel teslimat tarihi 24.11.2026 olup ceza bedeli 45.000 TL olarak belirlenmiştir.")
                }
                append("\n\n")
            }
        }

        val chunks = DocumentChunker.chunkDocument(longDoc, maxChunkChars = 500, overlapChars = 60)
        assertTrue("Uzun belge çok parçaya bölünmeliydi", chunks.size >= 25)

        val retrieved = LocalRagRetriever.retrieveRelevantChunks(
            chunks = chunks,
            question = "Özel teslimat tarihi ve ceza bedeli nedir?",
            maxChunks = 4,
            maxContextChars = 2200
        )

        assertTrue(retrieved.size <= 4)
        val totalChars = retrieved.sumOf { it.chunk.text.length }
        assertTrue("Bağlam bütçesi aşılmamalıydı: $totalChars", totalChars <= 2200)
        assertTrue(
            "Uzun belgenin 22. maddesi doğru şekilde bulunmalıydı",
            retrieved.any { it.chunk.text.contains("24.11.2026") && it.chunk.text.contains("45.000 TL") }
        )
    }

    @Test
    fun selectRepresentativeChunks_capsLongDocumentWithinBudget() {
        val longDoc = buildString {
            for (i in 1..20) {
                append("MADDE $i - BÖLÜM\n")
                append("Standart sözleşme metni satırları tekrar ediyor. ".repeat(10))
                if (i == 12) append("Toplam ücret 25.000 TL ve son ödeme tarihi 18.08.2026.")
                append("\n\n")
            }
        }

        val chunks = DocumentChunker.chunkDocument(longDoc, maxChunkChars = 450, overlapChars = 50)
        val representative = LocalRagRetriever.selectRepresentativeChunks(
            chunks = chunks,
            maxChunks = 5,
            maxContextChars = 2500
        )

        assertTrue(representative.size <= 5)
        assertTrue(representative.any { it.text.contains("25.000 TL") })
    }
}
