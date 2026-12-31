package com.nasrii0133.anla.evolution

import com.nasrii0133.anla.analysis.AnalysisErrorType
import com.nasrii0133.anla.analysis.AnalysisOutcome
import com.nasrii0133.anla.analysis.GeminiResponseParser
import com.nasrii0133.anla.analysis.OfflineRuleBasedAnalyzer
import com.nasrii0133.anla.compare.DocumentComparisonOutcome
import com.nasrii0133.anla.compare.DocumentComparisonParser
import com.nasrii0133.anla.document.OcrScriptRouter
import com.nasrii0133.anla.document.OcrSelectedScript
import com.nasrii0133.anla.rag.RagAnswerOutcome
import com.nasrii0133.anla.rag.RagResponseParser
import com.nasrii0133.anla.telemetry.AnlaTelemetry
import com.nasrii0133.anla.telemetry.AnlaTelemetryEvent
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Bağımsız Post-Production doğrulama testleri (Android):
 * - OfflineRuleBasedAnalyzer: fatura/dekont (noktasız satırlar), antet/sermaye cezalandırma,
 *   olumsuzluk/istisna cümle önceliği ve Japonca regresyonu
 * - Gemini / RAG / Karşılaştırma parser'larının nullable responseSchema ve thought:true parçalarıyla tam uyumu
 * - Gizlilik dostu AnlaTelemetry allowlist ve PII engelleme testleri
 * - OcrScriptRouter çift dil (Türkçe + Japonca) ve tek motor fallback tutarlılığı
 */
class PostProductionValidationAuditTest {

    @Test
    fun offlineSummary_handlesPeriodlessBillAndReceiptLinesWithoutMergingIntoOneGiantSentence() {
        val analyzer = OfflineRuleBasedAnalyzer()
        val bill = """
            ENERJİ DAĞITIM A.Ş.
            Ticaret Sicil No: 451234 Ödenmiş Sermaye: 500.000.000 TL
            Abone No: 90441233
            Son Ödeme Tarihi: 22.05.2026
            Ödenecek Toplam Tutar: 1.482,75 TL
            Gecikme halinde günlük %0,15 faiz uygulanır ve elektrik kesilir
            Müşteri hizmetleri web: www.ornek-enerji.com.tr
        """.trimIndent()

        val summary = analyzer.createQuickSummary(bill)
        assertTrue("Son ödeme tarihi özette olmalı: $summary", summary.contains("22.05.2026"))
        assertTrue("Ödenecek tutar özette olmalı: $summary", summary.contains("1.482,75 TL"))
        assertTrue("Gecikme faizi özette olmalı: $summary", summary.contains("%0,15"))
        assertFalse("Şirket sermaye antet satırı seçilmemeli: $summary", summary.contains("500.000.000 TL"))
    }

    @Test
    fun offlineSummary_prioritizesNegationAndExceptionClausesOverGenericMarketingProse() {
        val analyzer = OfflineRuleBasedAnalyzer()
        val contract = listOf(
            "Ticaret Sicil No: 112233, Mersis: 0123456789000011, Sermaye: 2.000.000 TL olan şirketimiz bilgilendirme metnidir.",
            "Şirketimiz müşterilerine her zaman güler yüzlü ve hızlı hizmet sunmayı amaçlamaktadır.",
            "Abonelik ücreti aylık 499 TL olarak her ayın 10.06.2026 tarihinde tahsil edilir.",
            "Özel üretim siparişlerde cayma hakkı hariçtir ve ödenen ücret iade edilmez.",
            "Ayrıca ofislerimiz hafta içi saat dokuz ile on sekiz arasında ziyaret edilebilir.",
            "Sözleşme fesih bildirimi yapılmazsa otomatik yenilenir ve kullanıcı sorumlu değildir ifadesi geçersiz sayılır."
        ).joinToString(" ")

        val summary = analyzer.createQuickSummary(contract)
        assertTrue("Tutar/tarih cümlesi korunmalı", summary.contains("499 TL"))
        assertTrue("İstisna/iade edilmez cümlesi korunmalı", summary.contains("iade edilmez"))
        assertTrue("Otomatik yenilenme/fesih cümlesi korunmalı", summary.contains("otomatik yenilenir"))
        assertFalse("Şirket sicil/sermaye satırı öne geçmemeli", summary.contains("Mersis:"))
    }

    private fun resolveProjectRoot(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".").canonicalFile
        return when {
            File(cwd, "app/src/main/AndroidManifest.xml").exists() -> cwd
            File(cwd, "src/main/AndroidManifest.xml").exists() -> cwd.parentFile
            else -> cwd
        }
    }

    @Test
    fun parsers_handleBlockingFinishReasonsPlainTextFallbackAndNullableSchemaContracts() {
        // Saf JVM birim testlerinde org.json.JSONObject Android stub'ı olduğundan:
        // 1) Runtime: SAFETY / MAX_TOKENS / boş metin / düz metin fallback davranışları doğrulanır.
        val docParser = GeminiResponseParser()
        val safetyDoc = docParser.parseModelText("", promptBlockReason = "SAFETY")
        assertTrue(safetyDoc is AnalysisOutcome.Failure)
        assertEquals(AnalysisErrorType.SAFETY_BLOCKED, (safetyDoc as AnalysisOutcome.Failure).type)

        val plainDoc = docParser.parseModelText("Belge özeti düz metin olarak döndü.")
        assertTrue(plainDoc is AnalysisOutcome.Success)
        assertEquals("Belge özeti düz metin olarak döndü.", (plainDoc as AnalysisOutcome.Success).result.summary)

        val ragParser = RagResponseParser()
        val emptyRag = ragParser.parseModelText("   ")
        assertTrue(emptyRag is RagAnswerOutcome.Failure)
        val plainRag = ragParser.parseModelText("Son ödeme 22.05.2026 tarihidir.")
        assertTrue(plainRag is RagAnswerOutcome.Success)

        val cmpParser = DocumentComparisonParser()
        val maxTokCmp = cmpParser.parseModelText("partial", finishReason = "MAX_TOKENS")
        assertTrue(maxTokCmp is DocumentComparisonOutcome.Failure)

        // 2) Kaynak sözleşmesi: Her 3 parser'ın nullable alanlar (isNull) ve thought:true parçaları için korumalı olduğu doğrulanır.
        val root = resolveProjectRoot()
        listOf(
            "app/src/main/java/com/nasrii0133/anla/analysis/GeminiResponseParser.kt",
            "app/src/main/java/com/nasrii0133/anla/rag/RagResponseParser.kt",
            "app/src/main/java/com/nasrii0133/anla/compare/DocumentComparisonParser.kt"
        ).forEach { relPath ->
            val src = File(root, relPath).readText()
            assertTrue("$relPath isNull koruması içermeli", src.contains("if (isNull(key)) return \"\""))
            assertTrue("$relPath thought:true filtresi içermeli", src.contains("optBoolean(\"thought\", false)"))
        }
    }

    @Test
    fun multiScriptOcrEngine_defaultsToMemorySafeSequentialModeAndProducesIdenticalRoutingOutput() = runBlocking {
        val root = resolveProjectRoot()
        val engineSrc = File(
            root,
            "app/src/main/java/com/nasrii0133/anla/document/MultiScriptOcrEngine.kt"
        ).readText()
        assertTrue(
            "MultiScriptOcrEngine varsayılan olarak bellek-güvenli sıralı (false) modda olmalı",
            engineSrc.contains("private val allowConcurrentDualExecution: Boolean = false")
        )

        // Sentetik JVM kıyaslaması: sıralı vs eşzamanlı çağrıda OcrScriptRouter çıktısı birebir özdeştir.
        suspend fun fakeLatin(): String { delay(20); return "Kira sözleşmesi 15.000 TL" }
        suspend fun fakeJapanese(): String { delay(20); return "Kira sozlesmesi 15.000 TL\n第1条：契約期間" }

        val seqStart = System.nanoTime()
        val seqResult = OcrScriptRouter.selectBestResult(fakeLatin(), fakeJapanese())
        val seqMs = (System.nanoTime() - seqStart) / 1_000_000L

        val parStart = System.nanoTime()
        val parResult = coroutineScope {
            val l = async { fakeLatin() }
            val j = async { fakeJapanese() }
            OcrScriptRouter.selectBestResult(l.await(), j.await())
        }
        val parMs = (System.nanoTime() - parStart) / 1_000_000L

        assertEquals(seqResult, parResult)
        assertTrue("Sıralı sentetik süre >= 30ms olmalı (gerçek: ${seqMs}ms)", seqMs >= 30L)
        assertTrue("Paralel sentetik süre pozitif olmalı (gerçek: ${parMs}ms)", parMs >= 15L)
    }

    @Test
    fun telemetry_enforcesStrictAllowlistAndBlocksAllPiiFieldsAndValues() {
        AnlaTelemetry.clearBufferForTesting()
        val event = AnlaTelemetry.record(
            event = AnlaTelemetryEvent.AI_ANALYSIS_COMPLETED,
            params = mapOf(
                "operationType" to "DOCUMENT_ANALYSIS",
                "planTier" to "PRO",
                "durationMs" to 1250L,
                "pageCount" to 12,
                // Yasaklı anahtarlar ve hassas değerler kesinlikle elenmeli:
                "ocrText" to "Gizli kira sözleşmesi metni",
                "documentContent" to "TC 12345678901",
                "email" to "test@example.com",
                "uid" to "abc123uid",
                "purchaseToken" to "gpa.1234-5678",
                "source" to "user@example.com", // email-like value in allowed key -> blocked!
                "reason" to "12345678901"       // 10+ digit run (TC/IBAN) -> blocked!
            )
        )

        assertEquals("ai_analysis_completed", event.name)
        assertEquals("DOCUMENT_ANALYSIS", event.params["operationType"])
        assertEquals("PRO", event.params["planTier"])
        assertEquals(1250L, event.params["durationMs"])
        assertEquals(12, event.params["pageCount"])
        assertFalse(event.params.containsKey("ocrText"))
        assertFalse(event.params.containsKey("documentContent"))
        assertFalse(event.params.containsKey("email"))
        assertFalse(event.params.containsKey("uid"))
        assertFalse(event.params.containsKey("purchaseToken"))
        assertFalse("E-posta biçimli değer izinli anahtarda bile engellenmeli", event.params.containsKey("source"))
        assertFalse("10+ haneli sayı dizisi izinli anahtarda bile engellenmeli", event.params.containsKey("reason"))
        assertNotNull(AnlaTelemetry.recentEventsSnapshot().lastOrNull())
    }

    @Test
    fun ocrScriptRouter_preservesBilingualTurkishJapaneseAndSingleEngineFallback() {
        // Tek motor başarısız olduğunda (null) diğer motorun sonucu kayıpsız döner
        val latinOnly = OcrScriptRouter.selectBestResult(
            latinRawText = "Kira sözleşmesi ücreti 15.000 TL'dir.",
            japaneseRawText = null
        )
        assertEquals(OcrSelectedScript.LATIN, latinOnly.selectedScript)
        assertTrue(latinOnly.text.contains("sözleşmesi"))

        val jpOnly = OcrScriptRouter.selectBestResult(
            latinRawText = null,
            japaneseRawText = "第1条：契約期間は1年間とします。"
        )
        assertEquals(OcrSelectedScript.JAPANESE, jpOnly.selectedScript)
        assertTrue(jpOnly.text.contains("契約期間"))

        // İki dilli Türkçe + Japonca sayfada Türkçe diakritikler korunurken Japonca satırlar kaybolmaz
        val bilingual = OcrScriptRouter.selectBestResult(
            latinRawText = "Önemli Açıklama ve Öğrenci Bilgisi\nDai 1 jo",
            japaneseRawText = "Onemli Aciklama ve Ogrenci Bilgisi\n第1条：試験は来週です。"
        )
        assertEquals(OcrSelectedScript.BILINGUAL_TURKISH_JAPANESE, bilingual.selectedScript)
        assertTrue(bilingual.text.contains("Önemli Açıklama ve Öğrenci Bilgisi"))
        assertTrue(bilingual.text.contains("第1条：試験は来週です。"))
    }
}
