package com.nasrii0133.anla.document

import com.nasrii0133.anla.analysis.AnalysisOutcome
import com.nasrii0133.anla.analysis.GeminiDocumentAnalyzer
import com.nasrii0133.anla.analysis.LongDocumentTextSplitter
import com.nasrii0133.anla.gateway.FakeSecureAnalysisGateway
import com.nasrii0133.anla.gateway.FirebaseFunctionsErrorMapper
import com.nasrii0133.anla.gateway.GatewayCallableMapper
import com.nasrii0133.anla.gateway.GatewayErrorCategory
import com.nasrii0133.anla.gateway.GatewayOperationType
import com.nasrii0133.anla.gateway.OperationId
import com.nasrii0133.anla.gateway.RegisterDocumentScanRequest
import com.nasrii0133.anla.gateway.SecureAnalysisGateway
import com.nasrii0133.anla.gateway.SecureAnalysisRequest
import com.nasrii0133.anla.gateway.SecureAnalysisResult
import com.nasrii0133.anla.quota.DocumentFeatureType
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.subscription.EntitlementLoadState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiStateMapper
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionCatalog
import com.nasrii0133.anla.subscription.SubscriptionStatus
import com.nasrii0133.anla.subscription.UserEntitlement
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentPageLimitsAndLongDocTest {

    @Test
    fun subscriptionCatalogAndUiState_enforceExactPageLimitsAndFallbackOnUnverifiedOrExpired() {
        assertEquals(5, SubscriptionCatalog.maxPagesFor(PlanTier.FREE))
        assertEquals(30, SubscriptionCatalog.maxPagesFor(PlanTier.PLUS))
        assertEquals(100, SubscriptionCatalog.maxPagesFor(PlanTier.PRO))
        assertEquals(100, DocumentLimits.MAX_PDF_PAGES)
        assertEquals(600_000, DocumentLimits.MAX_EXTRACTED_TEXT_CHARS)

        val loadedQuota = DocumentQuotaState(isLoaded = true, maxFreeDocuments = 5)

        val freeUi = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(UserEntitlement.guestFree()),
            quotaState = loadedQuota
        )
        assertEquals(5, freeUi.maxPagesPerDocument)

        val plusUi = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(
                UserEntitlement(
                    plan = PlanTier.PLUS,
                    subscriptionStatus = SubscriptionStatus.ACTIVE,
                    userId = "uid_plus",
                    source = EntitlementSource.SERVER_VERIFIED
                )
            ),
            quotaState = loadedQuota
        )
        assertEquals(30, plusUi.maxPagesPerDocument)

        val proUi = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(
                UserEntitlement(
                    plan = PlanTier.PRO,
                    subscriptionStatus = SubscriptionStatus.ACTIVE,
                    userId = "uid_pro",
                    source = EntitlementSource.SERVER_VERIFIED
                )
            ),
            quotaState = loadedQuota
        )
        assertEquals(100, proUi.maxPagesPerDocument)

        // Doğrulanmamış sahte PRO -> FREE (5 sayfa)
        val unverifiedProUi = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(
                UserEntitlement(
                    plan = PlanTier.PRO,
                    subscriptionStatus = SubscriptionStatus.ACTIVE,
                    userId = "uid_fake",
                    source = EntitlementSource.LOCAL_FREE
                )
            ),
            quotaState = loadedQuota
        )
        assertEquals(PlanTier.FREE, unverifiedProUi.activePlan)
        assertEquals(5, unverifiedProUi.maxPagesPerDocument)

        // Süresi dolmuş PRO -> FREE (5 sayfa)
        val expiredProUi = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(
                UserEntitlement(
                    plan = PlanTier.PRO,
                    subscriptionStatus = SubscriptionStatus.EXPIRED,
                    userId = "uid_exp",
                    source = EntitlementSource.SERVER_VERIFIED
                )
            ),
            quotaState = loadedQuota
        )
        assertEquals(PlanTier.FREE, expiredProUi.activePlan)
        assertEquals(5, expiredProUi.maxPagesPerDocument)
    }

    @Test
    fun pdfProcessor_enforcesFree5Plus30Pro100PageLimitsWithoutSilentTruncation() {
        // FREE: 5 kabul, 6 red
        assertNull(PdfDocumentProcessor.validatePageLimit(totalPages = 5, allowedPages = 5))
        val free6Fail = PdfDocumentProcessor.validatePageLimit(totalPages = 6, allowedPages = 5)
        assertNotNull(free6Fail)
        assertEquals(DocumentErrorReason.PAGE_LIMIT_EXCEEDED, free6Fail!!.reason)
        assertEquals(6, free6Fail.actualPageCount)
        assertEquals(5, free6Fail.allowedPageLimit)
        assertTrue(free6Fail.message.contains("otomatik kırpılmadı"))
        assertTrue(free6Fail.message.contains("ANLA Plus"))

        // PLUS: 30 kabul, 31 red
        assertNull(PdfDocumentProcessor.validatePageLimit(totalPages = 30, allowedPages = 30))
        val plus31Fail = PdfDocumentProcessor.validatePageLimit(totalPages = 31, allowedPages = 30)
        assertNotNull(plus31Fail)
        assertEquals(DocumentErrorReason.PAGE_LIMIT_EXCEEDED, plus31Fail!!.reason)
        assertEquals(31, plus31Fail.actualPageCount)
        assertEquals(30, plus31Fail.allowedPageLimit)
        assertTrue(plus31Fail.message.contains("ANLA Pro"))

        // PRO: 100 kabul, 101 red (ve üst tavan 100 asla aşılamaz)
        assertNull(PdfDocumentProcessor.validatePageLimit(totalPages = 100, allowedPages = 100))
        val pro101Fail = PdfDocumentProcessor.validatePageLimit(totalPages = 101, allowedPages = 100)
        assertNotNull(pro101Fail)
        assertEquals(DocumentErrorReason.PAGE_LIMIT_EXCEEDED, pro101Fail!!.reason)
        assertEquals(101, pro101Fail.actualPageCount)
        assertEquals(100, pro101Fail.allowedPageLimit)

        // Sahte yüksek allowedPages (ör. 999) dahi sistem tavanı 100 ile sınırlandırılır
        val clampedFail = PdfDocumentProcessor.validatePageLimit(totalPages = 101, allowedPages = 999)
        assertNotNull(clampedFail)
        assertEquals(100, clampedFail!!.allowedPageLimit)
    }

    @Test
    fun ocrQualityEvaluator_acceptsTurkishAndJapaneseAndBlocksBlurryGarbage() {
        val turkishRes = OcrQualityEvaluator.evaluate(
            "Kira Sözleşmesi: İstanbul Büyükşehir sınırlarında geçerli şartlar, ödeme günleri ve yükümlülükler (çğıöşüÇĞİÖŞÜ)."
        )
        assertTrue(turkishRes is OcrQualityAssessment.Acceptable)

        val japaneseRes = OcrQualityEvaluator.evaluate("日本語の契約書テスト：重要事項説明書")
        assertTrue(japaneseRes is OcrQualityAssessment.Acceptable)

        val garbageRes = OcrQualityEvaluator.evaluate("||| ... ### @@@ %%% ~~~ !!!")
        assertTrue(garbageRes is OcrQualityAssessment.Unreadable)
        assertTrue((garbageRes as OcrQualityAssessment.Unreadable).userMessage.contains("yeniden fotoğraf"))

        val tooShortRes = OcrQualityEvaluator.evaluate("a .")
        assertTrue(tooShortRes is OcrQualityAssessment.Unreadable)

        // %55 okunabilir oran (0.45..0.65) -> LowQualityWarning
        val borderlineRes = OcrQualityEvaluator.evaluate("Madde 1: Kira sözleşmesi ### %%% *** ||| ~~~")
        assertTrue(borderlineRes is OcrQualityAssessment.LowQualityWarning)
    }

    @Test
    fun proLongDocumentPipeline_analyzes100PagesWithoutUnnecessarySplittingAndHandlesChunkedSynthesis() = runBlocking {
        val capturedRequests = mutableListOf<SecureAnalysisRequest>()
        val fakeDelegate = FakeSecureAnalysisGateway(dailyTokenLimit = 1_000_000, dailyRequestLimit = 100)
        val recordingGateway = object : SecureAnalysisGateway by fakeDelegate {
            override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
                capturedRequests.add(request)
                return SecureAnalysisResult.Success(
                    operationId = request.operationId,
                    structuredJson = "SAYFA 1, SAYFA 50 ve SAYFA 100 eksiksiz analiz edildi; tüm bölümler ve riskler özetlendi.",
                    documentFingerprint = request.clientDocumentHash ?: "f".repeat(64),
                    provider = "MOCK",
                    model = "gemini-3.5-flash-lite",
                    reusedExistingResult = false,
                    quotaSnapshot = fakeDelegate.getQuotaStatus()
                )
            }
        }
        val analyzer = GeminiDocumentAnalyzer(gateway = recordingGateway)

        // 1. 100 sayfalık normal PRO belgesi (~150K karakter <= 220K): YALNIZCA 1 çağrıda tamamlanır!
        val pro100SinglePass = (1..100).joinToString("\n\n") { page ->
            "SAYFA $page\n" + "Türkçe sözleşme maddesi ve açıklaması (çğıöşü). ".repeat(30)
        }
        assertTrue(pro100SinglePass.length in 100_000..LongDocumentTextSplitter.PRO_SINGLE_REQUEST_MAX_CHARS)

        val progressEvents1 = mutableListOf<String>()
        val singleOutcome = analyzer.analyze(
            text = pro100SinglePass,
            activePlan = PlanTier.PRO,
            pageCount = 100,
            onProgress = { progressEvents1.add(it) }
        )
        assertTrue(singleOutcome is AnalysisOutcome.Success)
        assertEquals(1, capturedRequests.size)
        assertEquals(100, capturedRequests[0].pageCount)
        val singleResult = (singleOutcome as AnalysisOutcome.Success).result
        assertNotNull(singleResult.notice)
        assertTrue(singleResult.notice!!.contains("100 sayfa"))
        assertTrue(progressEvents1.isNotEmpty())

        // 2. Çok yoğun 100 sayfalık PRO belgesi (~390K karakter): 3 büyük parça + 1 final sentez = 4 çağrı,
        // baş (SAYFA 1), orta (SAYFA 50) ve son (SAYFA 100) eksiksiz kapsanır!
        capturedRequests.clear()
        val pro100UltraDense = (1..100).joinToString("\n\n") { page ->
            "SAYFA $page\n" + "Detaylı teknik şartname ve hukuki değerlendirme metni (çğıöşüÇĞİÖŞÜ). ".repeat(55)
        }
        assertTrue(pro100UltraDense.length in 250_000..LongDocumentTextSplitter.MAX_TOTAL_ANALYSIS_CHARS)

        val progressEvents2 = mutableListOf<String>()
        val denseOutcome = analyzer.analyze(
            text = pro100UltraDense,
            activePlan = PlanTier.PRO,
            pageCount = 100,
            onProgress = { progressEvents2.add(it) }
        )
        assertTrue(denseOutcome is AnalysisOutcome.Success)
        assertTrue("Beklenen az sayıda çağrı (3-5), gerçek: ${capturedRequests.size}", capturedRequests.size in 3..5)
        assertTrue(capturedRequests.first().text.contains("SAYFA 1"))
        val allChunksText = capturedRequests.dropLast(1).joinToString("\n") { it.text }
        assertTrue(allChunksText.contains("SAYFA 50"))
        assertTrue(allChunksText.contains("SAYFA 100"))
        assertEquals(true, capturedRequests.last().isFinalSynthesis)
        assertTrue(progressEvents2.any { it.contains("Bölüm 1") })
        assertTrue(progressEvents2.any { it.contains("bütünleştiriliyor") })

        // 3. Context overflow (>600K karakter): sessiz kırpma yapmadan açık hata döner (0 çağrı)
        capturedRequests.clear()
        val overflowText = "A".repeat(LongDocumentTextSplitter.MAX_TOTAL_ANALYSIS_CHARS + 500)
        val overflowOutcome = analyzer.analyze(
            text = overflowText,
            activePlan = PlanTier.PRO,
            pageCount = 100
        )
        assertTrue(overflowOutcome is AnalysisOutcome.Failure)
        assertEquals(0, capturedRequests.size)
        assertTrue((overflowOutcome as AnalysisOutcome.Failure).message.contains("sessizce kırpılmadı"))
    }

    @Test
    fun gatewayMapperAndErrorMapper_handlePageCountAndPageLimitExceededSafely() {
        val analysisReq = SecureAnalysisRequest(
            operationId = OperationId.generate("doc"),
            operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
            text = "SAYFA 1\nTest metni",
            pageCount = 30
        )
        val mappedAnalysis = GatewayCallableMapper.toCallableRequestMap(analysisReq)
        assertEquals(30, mappedAnalysis["pageCount"])
        assertFalse(mappedAnalysis.containsKey("planTier"))
        assertFalse(mappedAnalysis.containsKey("maxPagesPerDocument"))

        val scanReq = RegisterDocumentScanRequest(
            operationId = OperationId.generate("scan"),
            documentFingerprint = "a".repeat(64),
            extractionFeature = DocumentFeatureType.PDF_PROCESSING,
            pageCount = 100
        )
        val mappedScan = GatewayCallableMapper.toRegisterDocumentScanMap(scanReq)
        assertEquals(100, mappedScan["pageCount"])

        val mappedError = FirebaseFunctionsErrorMapper.mapStructuredError(
            functionsCodeName = "FAILED_PRECONDITION",
            rawMessage = "Ücretsiz planında tek belgede en fazla 5 sayfa desteklenmektedir.",
            details = mapOf("gatewayCode" to "PAGE_LIMIT_EXCEEDED", "retryable" to false)
        )
        assertEquals(GatewayErrorCategory.PAGE_LIMIT_EXCEEDED, mappedError.category)
        assertFalse(mappedError.retryable)

        val parsedQuota = GatewayCallableMapper.parseQuotaSnapshot(
            mapOf(
                "uid" to "uid_pro_1",
                "planTier" to "PRO",
                "subscriptionStatus" to "ACTIVE",
                "entitlementSource" to "SERVER_VERIFIED",
                "freeUniqueDocumentLimit" to 5,
                "consumedUniqueDocuments" to 0,
                "remainingUniqueDocuments" to 5,
                "dailyRequestCount" to 0,
                "dailyRequestLimit" to 150,
                "dailyTokenCount" to 0,
                "dailyTokenLimit" to 500_000,
                "aiEnabled" to true,
                "maxPagesPerDocument" to 100
            )
        )
        assertNotNull(parsedQuota)
        assertEquals(PlanTier.PRO, parsedQuota!!.plan)
        assertEquals(100, parsedQuota.maxPagesPerDocument)
    }

    @Test
    fun pro100PageFixture_preservesAllEightCriticalMarkersAcrossChunksAndBlocksMaxTokensTruncation() = runBlocking {
        val markerPages = listOf(1, 17, 37, 50, 68, 83, 99, 100)
        val markersByPage = markerPages.associateWith { p ->
            "[KRITIK-P${p.toString().padStart(2, '0')}] Özel kritik madde sayfa $p (çğıöşüÇĞİÖŞÜ)."
        }

        // Yoğun 100 sayfalık sentetik belge (~390K karakter -> çoklu parça + final sentez)
        val dense100Pages = (1..100).joinToString("\n\n") { page ->
            val marker = markersByPage[page]?.let { "$it\n" }.orEmpty()
            "SAYFA $page\n$marker" +
                "Sözleşme yükümlülükleri, ödeme vadesi ve hukuki şartlar metni (çğıöşüÇĞİÖŞÜ). ".repeat(50)
        }

        val capturedRequests = mutableListOf<SecureAnalysisRequest>()
        val fakeDelegate = FakeSecureAnalysisGateway(dailyTokenLimit = 1_500_000, dailyRequestLimit = 100)
        val recordingGateway = object : SecureAnalysisGateway by fakeDelegate {
            override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
                capturedRequests.add(request)
                return SecureAnalysisResult.Success(
                    operationId = request.operationId,
                    structuredJson = "Parça özeti eksiksiz üretildi: kritik maddeler ve sayfa referansları korundu.",
                    documentFingerprint = request.clientDocumentHash ?: "f".repeat(64),
                    provider = "MOCK",
                    model = "gemini-3.5-flash-lite",
                    reusedExistingResult = false,
                    quotaSnapshot = fakeDelegate.getQuotaStatus()
                )
            }
        }
        val analyzer = GeminiDocumentAnalyzer(gateway = recordingGateway)
        val outcome = analyzer.analyze(
            text = dense100Pages,
            activePlan = PlanTier.PRO,
            pageCount = 100
        )
        assertTrue(outcome is AnalysisOutcome.Success)

        val contentChunkPayload = capturedRequests
            .filter { it.isFinalSynthesis != true }
            .joinToString("\n") { it.text }

        // 1, 17, 37, 50, 68, 83, 99, 100. sayfalardaki 8 benzersiz kritik işaretin %100'ü kayıpsız iletilmeli!
        for ((page, marker) in markersByPage) {
            assertTrue(
                "Sayfa $page kritik işareti chunk sınırında kayboldu!",
                contentChunkPayload.contains(marker)
            )
            assertTrue(
                "SAYFA $page işareti kayboldu!",
                contentChunkPayload.contains("SAYFA $page")
            )
        }

        // MAX_TOKENS kesilmesi asla başarılı analiz gibi gösterilmez!
        val maxTokensOutcome = com.nasrii0133.anla.analysis.GeminiResponseParser().parseModelText(
            extractedText = "Yarım kalmış özet metni...",
            finishReason = "MAX_TOKENS"
        )
        assertTrue(maxTokensOutcome is AnalysisOutcome.Failure)
        assertTrue((maxTokensOutcome as AnalysisOutcome.Failure).message.contains("MAX_TOKENS"))
    }
}
