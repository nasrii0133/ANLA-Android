package com.nasrii0133.anla.analysis

import com.nasrii0133.anla.compare.DocumentComparisonOutcome
import com.nasrii0133.anla.compare.DocumentComparisonParser
import com.nasrii0133.anla.compare.DocumentComparisonService
import com.nasrii0133.anla.createTestPreferencesDataStore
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
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class FirebaseAiLogicMigrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeAiTextGenerator(
        private val responder: suspend (AiGenerationRequest) -> AiGenerationResult
    ) : AiTextGenerator {
        val capturedRequests = mutableListOf<AiGenerationRequest>()
        override suspend fun generate(request: AiGenerationRequest): AiGenerationResult {
            capturedRequests.add(request)
            return responder(request)
        }
    }

    @Test
    fun errorMapper_mapsNetworkTimeoutSslAppCheckRateLimitServiceAndUnknownCleanly() {
        val net = FirebaseAiErrorMapper.map(UnknownHostException("unable to resolve host"))
        assertEquals(AnalysisErrorType.NO_INTERNET, net.type)
        assertFalse(net.retryable)
        assertTrue(net.userMessage.contains("İnternet"))

        val io = FirebaseAiErrorMapper.map(IOException("network error"))
        assertEquals(AnalysisErrorType.NO_INTERNET, io.type)

        val timeout = FirebaseAiErrorMapper.map(SocketTimeoutException("timed out"))
        assertEquals(AnalysisErrorType.TIMEOUT, timeout.type)
        assertFalse(timeout.retryable)

        val ssl = FirebaseAiErrorMapper.map(SSLHandshakeException("cert failed"))
        assertEquals(AnalysisErrorType.SSL_ERROR, ssl.type)
        assertFalse(ssl.retryable)

        val appCheck = FirebaseAiErrorMapper.mapMessageForTesting("App Check attestation failed (403)")
        assertEquals(AnalysisErrorType.APP_CHECK_FAILED, appCheck.type)
        assertFalse(appCheck.retryable)
        assertTrue(appCheck.userMessage.contains("doğrulanamadı"))

        val rateLimit = FirebaseAiErrorMapper.mapMessageForTesting("HTTP 429 RESOURCE_EXHAUSTED quota")
        assertEquals(AnalysisErrorType.RATE_LIMITED, rateLimit.type)
        assertTrue(rateLimit.retryable)

        val server503 = FirebaseAiErrorMapper.mapMessageForTesting("503 service unavailable", isServerError = true)
        assertEquals(AnalysisErrorType.SERVER_ERROR, server503.type)
        assertTrue(server503.retryable)

        val disabled = FirebaseAiErrorMapper.mapMessageForTesting("firebaseai.googleapis.com SERVICE_DISABLED")
        assertEquals(AnalysisErrorType.CONFIGURATION_ERROR, disabled.type)
        assertFalse(disabled.retryable)

        val modelNotFound = FirebaseAiErrorMapper.mapMessageForTesting("404 model is not found")
        assertEquals(AnalysisErrorType.CONFIGURATION_ERROR, modelNotFound.type)
        assertFalse(modelNotFound.retryable)

        val tooLarge = FirebaseAiErrorMapper.mapMessageForTesting("413 input token count exceeds limit")
        assertEquals(AnalysisErrorType.UNKNOWN, tooLarge.type)
        assertTrue(tooLarge.userMessage.contains("boyutu aşıyor"))

        val uninitFirebase = FirebaseAiErrorMapper.map(IllegalStateException("Default FirebaseApp is not initialized"))
        assertEquals(AnalysisErrorType.CONFIGURATION_ERROR, uninitFirebase.type)

        val unknown = FirebaseAiErrorMapper.mapMessageForTesting("unexpected random failure")
        assertEquals(AnalysisErrorType.UNKNOWN, unknown.type)
        assertFalse(unknown.retryable)
    }

    @Test
    fun analyzer_buildsFirebaseAiRequestWithSystemInstructionSchemaAndPromptIsolation() = runBlocking {
        val fake = FakeAiTextGenerator {
            AiGenerationResult.Success(
                text = "Kısa sade Türkçe belge açıklaması başarıyla oluşturuldu."
            )
        }
        val analyzer = GeminiDocumentAnalyzer(aiGenerator = fake)
        val outcome = analyzer.analyze("Sözleşme bedeli 10.000 TL'dir. Teslim tarihi 01.05.2027.")

        assertTrue(outcome is AnalysisOutcome.Success)
        assertEquals(1, fake.capturedRequests.size)
        val req = fake.capturedRequests.single()
        assertEquals(GeminiDocumentAnalyzer.DEFAULT_MODEL, req.modelName)
        assertEquals("application/json", req.responseMimeType)
        assertNotNull(req.responseSchema)
        assertTrue(req.systemInstruction.contains("GÜVENİLMEYEN VERİ"))
        assertTrue(req.userPrompt.contains("<BELGE_METNI>"))
        assertTrue(req.userPrompt.contains("10.000 TL"))
    }

    @Test
    fun analyzer_rejectsEmptyAndOverLimitTextWithoutCallingFirebaseAi() = runBlocking {
        val fake = FakeAiTextGenerator {
            AiGenerationResult.Success("should not be called")
        }
        val analyzer = GeminiDocumentAnalyzer(aiGenerator = fake)

        val empty = analyzer.analyze("   \n\t  ")
        assertTrue(empty is AnalysisOutcome.Failure)
        assertEquals(AnalysisErrorType.EMPTY_TEXT, (empty as AnalysisOutcome.Failure).type)

        val huge = analyzer.analyze("a".repeat(LongDocumentTextSplitter.MAX_TOTAL_ANALYSIS_CHARS + 1))
        assertTrue(huge is AnalysisOutcome.Failure)
        assertTrue((huge as AnalysisOutcome.Failure).message.contains("sessizce kırpılmadı"))
        assertEquals(0, fake.capturedRequests.size)
    }

    @Test
    fun analyzer_propagatesAppCheckFailureDirectlyWithoutInsecureFallback() = runBlocking {
        val fake = FakeAiTextGenerator {
            AiGenerationResult.Failure(
                type = AnalysisErrorType.APP_CHECK_FAILED,
                message = "İstek doğrulanamadı. Lütfen daha sonra tekrar dene."
            )
        }
        val analyzer = GeminiDocumentAnalyzer(aiGenerator = fake)
        val outcome = analyzer.analyze("Örnek sözleşme metni.")

        assertTrue(outcome is AnalysisOutcome.Failure)
        val fail = outcome as AnalysisOutcome.Failure
        assertEquals(AnalysisErrorType.APP_CHECK_FAILED, fail.type)
        assertEquals(1, fake.capturedRequests.size)
    }

    @Test
    fun analyzer_rethrowsCancellationExceptionWithoutSwallowing() {
        val fake = FakeAiTextGenerator {
            throw CancellationException("User cancelled")
        }
        val analyzer = GeminiDocumentAnalyzer(aiGenerator = fake)

        var cancelled = false
        try {
            runBlocking { analyzer.analyze("İptal edilecek metin.") }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    @Test
    fun analyzer_splitsLongDocumentIntoChunksAndRunsSynthesisPass() = runBlocking {
        val fake = FakeAiTextGenerator {
            AiGenerationResult.Success("Bölüm veya birleştirilmiş sade Türkçe analiz metni.")
        }
        val analyzer = GeminiDocumentAnalyzer(aiGenerator = fake)
        val longText = buildString {
            repeat(210) { idx ->
                appendLine("Madde ${idx + 1}: Bu sözleşme maddesi tarafların ödeme, teslimat ve gizlilik yükümlülüklerini ayrıntılı biçimde düzenler.")
            }
        }
        assertTrue(longText.length > LongDocumentTextSplitter.SINGLE_REQUEST_MAX_CHARS)

        val outcome = analyzer.analyze(longText)
        assertTrue(outcome is AnalysisOutcome.Success)
        // En az 2 parça + 1 birleştirme = 3 çağrı
        assertTrue(fake.capturedRequests.size >= 3)
        assertTrue((outcome as AnalysisOutcome.Success).result.notice.orEmpty().contains("bölüm"))
    }

    @Test
    fun ragService_preservesLocalRetrievalAndPassesBoundedContextToFirebaseAi() = runBlocking {
        val fake = FakeAiTextGenerator {
            AiGenerationResult.Success("Belgede ödeme tarihinin 15 Mayıs 2027 olduğu belirtilmektedir.")
        }
        val qaService = DocumentQaService(aiGenerator = fake)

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
        assertEquals(1, fake.capturedRequests.size)
        val req = fake.capturedRequests.single()
        assertEquals("DocumentRAG", req.operationName)
        assertNotNull(req.responseSchema)
        assertTrue(req.userPrompt.contains("<BELGE_PARCALARI>"))
        assertTrue(req.userPrompt.contains("15 Mayıs 2027"))
        assertTrue(req.userPrompt.contains("<ONCEKI_SOHBET_OZETI>"))
        assertTrue(req.userPrompt.contains("<KULLANICI_SORUSU>"))
    }

    @Test
    fun comparisonService_mapsBothDocumentsAndHandlesTrimmedNotice() = runBlocking {
        val fake = FakeAiTextGenerator {
            AiGenerationResult.Success("Belge 1 ve Belge 2 arasındaki temel fark ödeme tutarındaki artıştır.")
        }
        val service = DocumentComparisonService(aiGenerator = fake)

        val empty = service.compare("Belge 1 var", "   ")
        assertTrue(empty is DocumentComparisonOutcome.Failure)
        assertEquals(0, fake.capturedRequests.size)

        val result = service.compare(
            document1Text = "Aylık kira 15.000 TL'dir.",
            document2Text = "Aylık kira 18.500 TL'dir.",
            document1Name = "eski.pdf",
            document2Name = "yeni.docx"
        )
        assertTrue(result is DocumentComparisonOutcome.Success)
        assertEquals(1, fake.capturedRequests.size)
        val req = fake.capturedRequests.single()
        assertEquals("DocumentCompare", req.operationName)
        assertNotNull(req.responseSchema)
        assertTrue(req.userPrompt.contains("<BELGE_1 ad=\"eski.pdf\">"))
        assertTrue(req.userPrompt.contains("<BELGE_2 ad=\"yeni.docx\">"))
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
    fun firebaseAiFailure_doesNotAlterAlreadyCommittedQuota() = runBlocking {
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

            val failingAi = FakeAiTextGenerator {
                AiGenerationResult.Failure(
                    type = AnalysisErrorType.APP_CHECK_FAILED,
                    message = "İstek doğrulanamadı."
                )
            }
            val outcome = GeminiDocumentAnalyzer(aiGenerator = failingAi).analyze("Örnek metin")
            assertTrue(outcome is AnalysisOutcome.Failure)
            // Kota aynı kalmalı (ne sıfırlanır ne ikinci kez düşer).
            assertEquals(4, quotaManager.getCurrentState().remainingDocuments)
            assertEquals(1, quotaManager.getCurrentState().usedDocuments)
        } finally {
            scope.cancel()
        }
    }
}
