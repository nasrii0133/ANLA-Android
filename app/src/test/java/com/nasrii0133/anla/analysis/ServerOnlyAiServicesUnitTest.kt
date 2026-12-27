package com.nasrii0133.anla.analysis

import com.nasrii0133.anla.compare.DocumentComparisonOutcome
import com.nasrii0133.anla.compare.DocumentComparisonParser
import com.nasrii0133.anla.compare.DocumentComparisonService
import com.nasrii0133.anla.createTestPreferencesDataStore
import com.nasrii0133.anla.gateway.GatewayError
import com.nasrii0133.anla.gateway.GatewayErrorCategory
import com.nasrii0133.anla.gateway.GatewayOperationType
import com.nasrii0133.anla.gateway.RemoteQuotaSnapshot
import com.nasrii0133.anla.gateway.SecureAnalysisGateway
import com.nasrii0133.anla.gateway.SecureAnalysisRequest
import com.nasrii0133.anla.gateway.SecureAnalysisResult
import com.nasrii0133.anla.gateway.UnconfiguredServerAnalysisGateway
import com.nasrii0133.anla.quota.DataStoreDocumentQuotaRepository
import com.nasrii0133.anla.quota.DocumentFingerprint
import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.quota.QuotaCommitResult
import com.nasrii0133.anla.rag.DocumentChatMessage
import com.nasrii0133.anla.rag.DocumentQaService
import com.nasrii0133.anla.rag.RagAnswerOutcome
import com.nasrii0133.anla.rag.RagResponseParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ServerOnlyAiServicesUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class CapturingGateway(
        private val responder: suspend (SecureAnalysisRequest) -> SecureAnalysisResult
    ) : SecureAnalysisGateway {
        val capturedRequests = mutableListOf<SecureAnalysisRequest>()

        override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
            capturedRequests.add(request)
            return responder(request)
        }

        override suspend fun getQuotaStatus(): RemoteQuotaSnapshot =
            RemoteQuotaSnapshot(userId = "test_uid")
    }

    private fun okResult(request: SecureAnalysisRequest, structuredJson: String): SecureAnalysisResult.Success =
        SecureAnalysisResult.Success(
            operationId = request.operationId,
            structuredJson = structuredJson,
            documentFingerprint = "a".repeat(64),
            provider = "TEST_SERVER_GATEWAY",
            model = "gemini-3.5-flash-lite",
            quotaSnapshot = RemoteQuotaSnapshot(userId = "test_uid")
        )

    @Test
    fun analyzer_routesSingleDocumentStrictlyThroughServerGateway() = runBlocking {
        val gateway = CapturingGateway { req ->
            okResult(req, "Kısa sade Türkçe belge açıklaması başarıyla oluşturuldu.")
        }
        val analyzer = GeminiDocumentAnalyzer(gateway = gateway)
        val outcome = analyzer.analyze("Sözleşme bedeli 10.000 TL'dir. Teslim tarihi 01.05.2027.")

        assertTrue(outcome is AnalysisOutcome.Success)
        assertEquals(1, gateway.capturedRequests.size)
        val req = gateway.capturedRequests.single()
        assertEquals(GatewayOperationType.DOCUMENT_ANALYSIS, req.operationType)
        assertNotNull(req.clientDocumentHash)
        assertEquals(64, req.clientDocumentHash!!.length)
        assertTrue(req.text.contains("10.000 TL"))
    }

    @Test
    fun analyzer_rejectsEmptyAndOverLimitTextWithoutCallingServerGateway() = runBlocking {
        val gateway = CapturingGateway { req ->
            okResult(req, "should not be called")
        }
        val analyzer = GeminiDocumentAnalyzer(gateway = gateway)

        val empty = analyzer.analyze("   \n\t  ")
        assertTrue(empty is AnalysisOutcome.Failure)
        assertEquals(AnalysisErrorType.EMPTY_TEXT, (empty as AnalysisOutcome.Failure).type)

        val huge = analyzer.analyze("a".repeat(LongDocumentTextSplitter.MAX_TOTAL_ANALYSIS_CHARS + 1))
        assertTrue(huge is AnalysisOutcome.Failure)
        assertTrue((huge as AnalysisOutcome.Failure).message.contains("sessizce kırpılmadı"))
        assertEquals(0, gateway.capturedRequests.size)
    }

    @Test
    fun analyzer_propagatesAppCheckFailureDirectlyWithoutInsecureFallback() = runBlocking {
        val gateway = CapturingGateway { req ->
            SecureAnalysisResult.Failure(
                operationId = req.operationId,
                error = GatewayError(
                    category = GatewayErrorCategory.APP_CHECK_FAILED,
                    userMessage = "İstek doğrulanamadı. Lütfen daha sonra tekrar dene."
                )
            )
        }
        val analyzer = GeminiDocumentAnalyzer(gateway = gateway)
        val outcome = analyzer.analyze("Örnek sözleşme metni.")

        assertTrue(outcome is AnalysisOutcome.Failure)
        val fail = outcome as AnalysisOutcome.Failure
        assertEquals(AnalysisErrorType.APP_CHECK_FAILED, fail.type)
        assertEquals(1, gateway.capturedRequests.size)
    }

    @Test
    fun analyzer_rethrowsCancellationExceptionWithoutSwallowing() {
        val gateway = CapturingGateway {
            throw CancellationException("User cancelled")
        }
        val analyzer = GeminiDocumentAnalyzer(gateway = gateway)

        var cancelled = false
        try {
            runBlocking { analyzer.analyze("İptal edilecek metin.") }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    @Test
    fun analyzer_splitsLongDocumentIntoServerBoundedChunksWithGroupMetadataAndSynthesis() = runBlocking {
        val gateway = CapturingGateway { req ->
            okResult(req, "Bölüm veya birleştirilmiş sade Türkçe analiz metni.")
        }
        val analyzer = GeminiDocumentAnalyzer(gateway = gateway)
        val longText = buildString {
            repeat(210) { idx ->
                appendLine("Madde ${idx + 1}: Bu sözleşme maddesi tarafların ödeme, teslimat ve gizlilik yükümlülüklerini ayrıntılı biçimde düzenler.")
            }
        }
        assertTrue(longText.length > LongDocumentTextSplitter.SINGLE_REQUEST_MAX_CHARS)

        val outcome = analyzer.analyze(longText)
        assertTrue(outcome is AnalysisOutcome.Success)
        // En az 2 parça + 1 birleştirme = 3 sunucu gateway çağrısı
        assertTrue(gateway.capturedRequests.size >= 3)
        val groupId = gateway.capturedRequests.first().documentGroupId
        assertNotNull(groupId)
        assertEquals(64, groupId!!.length)
        for (req in gateway.capturedRequests) {
            assertEquals(groupId, req.documentGroupId)
            assertTrue(
                "Her parça sunucu 20.000 karakter sınırı altında olmalı",
                req.text.length <= LongDocumentTextSplitter.SINGLE_REQUEST_MAX_CHARS
            )
        }
        assertEquals(false, gateway.capturedRequests.first().isFinalSynthesis)
        assertEquals(true, gateway.capturedRequests.last().isFinalSynthesis)
        assertTrue((outcome as AnalysisOutcome.Success).result.notice.orEmpty().contains("bölüm"))
    }

    @Test
    fun ragService_preservesLocalRetrievalAndRoutesBoundedContextThroughServerGateway() = runBlocking {
        val gateway = CapturingGateway { req ->
            okResult(req, "Belgede ödeme tarihinin 15 Mayıs 2027 olduğu belirtilmektedir.")
        }
        val qaService = DocumentQaService(gateway = gateway)

        val doc = """
            Bölüm 1: Genel Tanımlar
            Bu sözleşme yazılım hizmeti kapsamını belirler.

            Bölüm 2: Ödeme Koşulları
            Ödeme tarihi 15 Mayıs 2027 olarak kesinleştirilmiştir.
        """.trimIndent()

        val history = listOf(
            DocumentChatMessage(id = 1L, isUser = true, text = "Belge ne hakkında?"),
            DocumentChatMessage(id = 2L, isUser = false, text = "Yazılım hizmeti sözleşmesi.")
        )

        val outcome = qaService.askQuestion(doc, "Ödeme tarihi nedir?", history)
        assertTrue(outcome is RagAnswerOutcome.Success)
        assertEquals(1, gateway.capturedRequests.size)
        val req = gateway.capturedRequests.single()
        assertEquals(GatewayOperationType.DOCUMENT_RAG, req.operationType)
        assertEquals("Ödeme tarihi nedir?", req.question)
        assertTrue(req.text.contains("15 Mayıs 2027"))
        assertTrue(req.text.contains("Önceki Sohbet Özeti"))
    }

    @Test
    fun comparisonService_routesBothDocumentsThroughServerGatewayWithoutLegacySdk() = runBlocking {
        val gateway = CapturingGateway { req ->
            okResult(req, "Belge 1 ve Belge 2 arasındaki temel fark ödeme tutarındaki artıştır.")
        }
        val service = DocumentComparisonService(gateway = gateway)

        val empty = service.compare("Belge 1 var", "   ")
        assertTrue(empty is DocumentComparisonOutcome.Failure)
        assertEquals(0, gateway.capturedRequests.size)

        val result = service.compare(
            document1Text = "Aylık kira 15.000 TL'dir.",
            document2Text = "Aylık kira 18.500 TL'dir.",
            document1Name = "eski.pdf",
            document2Name = "yeni.docx"
        )
        assertTrue(result is DocumentComparisonOutcome.Success)
        assertEquals(1, gateway.capturedRequests.size)
        val req = gateway.capturedRequests.single()
        assertEquals(GatewayOperationType.DOCUMENT_COMPARE, req.operationType)
        assertTrue(req.text.contains("eski.pdf"))
        assertTrue(req.secondaryText.orEmpty().contains("yeni.docx"))
    }

    @Test
    fun parsers_handleBlankSafetyRecitationMaxTokensAndPlainTextSafely() {
        val analysisParser = GeminiResponseParser()
        assertTrue(analysisParser.parseModelText("") is AnalysisOutcome.Failure)
        assertTrue(analysisParser.parseModelText("", promptBlockReason = "SAFETY") is AnalysisOutcome.Failure)
        assertTrue(analysisParser.parseModelText("...", finishReason = "MAX_TOKENS") is AnalysisOutcome.Failure)
        assertTrue(analysisParser.parseModelText("...", finishReason = "SAFETY") is AnalysisOutcome.Failure)
        assertTrue(analysisParser.parseModelText("...", finishReason = "RECITATION") is AnalysisOutcome.Failure)
        assertTrue(analysisParser.parseModelText("```json\n{bozuk") is AnalysisOutcome.Failure)
        assertTrue(analysisParser.parseModelText("```text\nSade Türkçe düz metin açıklamasıdır.\n```") is AnalysisOutcome.Success)

        val ragParser = RagResponseParser()
        assertTrue(ragParser.parseModelText("") is RagAnswerOutcome.Failure)
        assertTrue(ragParser.parseModelText("", promptBlockReason = "SAFETY") is RagAnswerOutcome.Failure)
        assertTrue(ragParser.parseModelText("...", finishReason = "MAX_TOKENS") is RagAnswerOutcome.Failure)

        val cmpParser = DocumentComparisonParser()
        assertTrue(cmpParser.parseModelText("") is DocumentComparisonOutcome.Failure)
        assertTrue(cmpParser.parseModelText("", promptBlockReason = "SAFETY") is DocumentComparisonOutcome.Failure)
        assertTrue(cmpParser.parseModelText("...", finishReason = "SAFETY") is DocumentComparisonOutcome.Failure)
    }

    @Test
    fun serverGatewayFailure_doesNotAlterAlreadyCommittedQuotaAndFailsClosed() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = createTestPreferencesDataStore(
                file = File(tempFolder.root, "ai_fail_quota.preferences_pb"),
                scope = scope
            )
            val quotaManager = DocumentQuotaManager(DataStoreDocumentQuotaRepository(dataStore))
            val docHash = requireNotNull(DocumentFingerprint.sha256FromText("Örnek metin"))
            assertTrue(quotaManager.processDocumentWithQuota(docHash) { true } is QuotaCommitResult.Consumed)
            assertEquals(4, quotaManager.getCurrentState().remainingDocuments)

            val outcome = GeminiDocumentAnalyzer(gateway = UnconfiguredServerAnalysisGateway()).analyze("Örnek metin")
            assertTrue(outcome is AnalysisOutcome.Failure)
            assertEquals(AnalysisErrorType.CONFIGURATION_ERROR, (outcome as AnalysisOutcome.Failure).type)
            assertFalse(outcome.message.isBlank())
            // Kota aynı kalmalı (ne sıfırlanır ne ikinci kez düşer).
            assertEquals(4, quotaManager.getCurrentState().remainingDocuments)
            assertEquals(1, quotaManager.getCurrentState().usedDocuments)
        } finally {
            scope.cancel()
        }
    }
}
