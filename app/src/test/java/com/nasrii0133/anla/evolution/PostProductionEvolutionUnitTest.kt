package com.nasrii0133.anla.evolution

import com.nasrii0133.anla.analysis.OfflineRuleBasedAnalyzer
import com.nasrii0133.anla.viewmodel.AnalysisUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Post-Production Evolution birim testleri:
 * - Android Auto Backup / Data Extraction gizlilik hariç tutmaları ve cleartext engeli
 * - AnalysisUiState.chunkCount'un UI thread'de her recomposition'da yeniden hesaplanmaması
 * - OfflineRuleBasedAnalyzer yüksek bilgi sinyalli cümle seçimi (tarih/tutar/yükümlülük)
 * - ProGuard / R8 üretim kural hazırlığı
 */
class PostProductionEvolutionUnitTest {

    private fun resolveProjectRoot(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".").canonicalFile
        return when {
            File(cwd, "app/src/main/AndroidManifest.xml").exists() -> cwd
            File(cwd, "src/main/AndroidManifest.xml").exists() -> cwd.parentFile
            else -> cwd
        }
    }

    @Test
    fun androidBackupAndDataExtractionRules_excludeSensitiveDataStoreFiles() {
        val root = resolveProjectRoot()
        val dataExtraction = File(root, "app/src/main/res/xml/data_extraction_rules.xml").readText()
        val backupRules = File(root, "app/src/main/res/xml/backup_rules.xml").readText()

        listOf(
            "anla_document_history.db",
            "datastore/anla_document_rights.preferences_pb",
            "datastore/anla_document_quota.preferences_pb"
        ).forEach { expectedPath ->
            assertTrue(
                "data_extraction_rules.xml '$expectedPath' dosyasını hariç tutmalı",
                dataExtraction.contains(expectedPath)
            )
            assertTrue(
                "backup_rules.xml '$expectedPath' dosyasını hariç tutmalı",
                backupRules.contains(expectedPath)
            )
        }
    }

    @Test
    fun androidManifest_disablesCleartextTrafficExplicitly() {
        val root = resolveProjectRoot()
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText()
        assertTrue(
            "AndroidManifest.xml android:usesCleartextTraffic=\"false\" içermeli",
            manifest.contains("android:usesCleartextTraffic=\"false\"")
        )
    }

    @Test
    fun proguardRules_containFirebaseBillingRoomAndPdfBoxKeepRules() {
        val root = resolveProjectRoot()
        val rules = File(root, "app/proguard-rules.pro").readText()
        assertTrue(rules.contains("com.google.firebase.functions.**"))
        assertTrue(rules.contains("com.android.billingclient.api.**"))
        assertTrue(rules.contains("androidx.room.RoomDatabase"))
        assertTrue(rules.contains("com.tom_roush.pdfbox.**"))
        assertTrue(rules.contains("com.google.mlkit.vision.text.**"))
    }

    @Test
    fun analysisUiState_storesCachedChunkCountInsteadOfRecomputingOnRead() {
        val emptyState = AnalysisUiState()
        assertEquals(0, emptyState.chunkCount)

        val populated = AnalysisUiState(
            recognizedText = "Örnek belge metni ".repeat(200),
            chunkCount = 7
        )
        // Stored field doğrudan okunur; getter yeniden chunking yapmaz.
        assertEquals(7, populated.chunkCount)
    }

    @Test
    fun offlineRuleBasedAnalyzer_prioritizesAmountsDatesAndObligationsInOriginalOrder() {
        val analyzer = OfflineRuleBasedAnalyzer()
        val contractText = listOf(
            "ÖRNEK KURUMSAL HİZMET BİLGİLENDİRME METNİ BAŞLIĞI BURADADIR.",
            "Bu belge genel kurumsal tanıtım amacıyla paylaşılmış standart bir kapak notudur.",
            "Hizmetin aylık toplam bedeli 14.500 TL olup her ayın en geç 15.05.2026 tarihine kadar ödenmelidir.",
            "Ofis çalışma saatlerimiz hafta içi dokuz ile on sekiz arasında değişebilmektedir.",
            "Gecikme halinde günlük %2 oranında faiz ve sözleşme fesih hakkı uygulanır.",
            "Müşteri temsilcimizle dilediğiniz zaman genel bilgi almak üzere görüşebilirsiniz.",
            "Taraflar işbu sözleşme kapsamında gizlilik yükümlülüğünü 31.12.2026 tarihine kadar kabul eder."
        ).joinToString(" ")

        val summary = analyzer.createQuickSummary(contractText)

        assertTrue("Tutar ve son ödeme tarihi içeren cümle seçilmeli", summary.contains("14.500 TL"))
        assertTrue("Faiz/fesih cümlesi seçilmeli", summary.contains("%2 oranında faiz"))
        assertTrue("Yükümlülük ve tarih cümlesi seçilmeli", summary.contains("31.12.2026"))
        assertFalse("Düşük bilgi değerli çalışma saati cümlesi elenmeli", summary.contains("çalışma saatlerimiz"))

        // Orijinal belge sırası korunmalı
        val pos1 = summary.indexOf("14.500 TL")
        val pos2 = summary.indexOf("%2 oranında faiz")
        val pos3 = summary.indexOf("31.12.2026")
        assertTrue("Seçilen cümleler orijinal belge sırasında olmalı", pos1 < pos2 && pos2 < pos3)
    }

    @Test
    fun offlineRuleBasedAnalyzer_ignoresDecorativeSeparatorNoiseAndPreservesShortDocs() {
        val analyzer = OfflineRuleBasedAnalyzer()
        val noisy = "______________________. Bu sözleşme 10.06.2026 tarihinde başlar. Kira bedeli 25.000 TL olarak belirlenmiştir."
        val summary = analyzer.createQuickSummary(noisy)
        assertFalse("Dekoratif çizgi satırı özete alınmamalı", summary.contains("____"))
        assertTrue(summary.contains("10.06.2026"))
        assertTrue(summary.contains("25.000 TL"))
    }
}
