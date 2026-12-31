package com.nasrii0133.anla.analysis

import com.nasrii0133.anla.gateway.AnlaGatewayProvider
import com.nasrii0133.anla.gateway.GatewayMigrationAdapter
import com.nasrii0133.anla.gateway.GatewayOperationType
import com.nasrii0133.anla.gateway.OperationId
import com.nasrii0133.anla.gateway.SecureAnalysisGateway
import com.nasrii0133.anla.gateway.SecureAnalysisRequest
import com.nasrii0133.anla.gateway.SecureAnalysisResult
import com.nasrii0133.anla.privacy.PrivacyShieldSanitizer
import com.nasrii0133.anla.quota.DocumentFingerprint
import com.nasrii0133.anla.subscription.PlanTier

/**
 * Sunucu-yetkili belge analiz servisi (GATE 11: yalnızca Firebase Callable Cloud Functions gateway).
 *
 * - İstemci tarafında doğrudan AI SDK veya alternatif model çağrısı yapmaz.
 * - Plan bazlı tek istek penceresi (FREE 20K / PLUS 120K / PRO 220K) sayesinde belgeleri gereksiz
 *   yere çoklu Gemini çağrılarına bölmez; nihai yetki ve sayfa limiti HER ZAMAN sunucu tarafından doğrulanır.
 * - 100 sayfalık çok yoğun PRO belgelerinde (220K–600K karakter) baş, orta ve sonun tamamını
 *   kapsayan dinamik bölümleme ve final sentez uygular; sessiz kırpma ASLA yapmaz.
 */
class GeminiDocumentAnalyzer(
    private val gateway: SecureAnalysisGateway = AnlaGatewayProvider.createDefaultGateway(),
    private val responseParser: GeminiResponseParser = GeminiResponseParser()
) : DocumentAnalyzer {

    override val source: AnalysisSource = AnalysisSource.GEMINI_AI

    override suspend fun analyze(text: String): AnalysisOutcome = analyze(
        text = text,
        activePlan = PlanTier.FREE,
        pageCount = null,
        onProgress = null
    )

    suspend fun analyze(
        text: String,
        activePlan: PlanTier = PlanTier.FREE,
        pageCount: Int? = null,
        onProgress: ((String) -> Unit)? = null
    ): AnalysisOutcome {
        val rawCleanedInput = text.trim()
        if (rawCleanedInput.isBlank()) {
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.EMPTY_TEXT,
                message = "Analiz edilecek okunabilir bir metin bulunamadı."
            )
        }

        if (rawCleanedInput.length > LongDocumentTextSplitter.MAX_TOTAL_ANALYSIS_CHARS) {
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.UNKNOWN,
                message = "Belge metni tek seferde yapay zekâ analizi sınırını (${LongDocumentTextSplitter.MAX_TOTAL_ANALYSIS_CHARS} karakter) aşıyor. " +
                    "Metin sessizce kırpılmadı; hızlı özet, belge içi soru-cevap (RAG) ve PDF dışa aktarma özelliklerini kullanabilirsiniz."
            )
        }

        val shieldResult = PrivacyShieldSanitizer.sanitize(rawCleanedInput)
        val cleanedInput = shieldResult.sanitizedText
        val privacyNotice = shieldResult.buildUserNotice()
        val documentFingerprint = DocumentFingerprint.sha256FromText(cleanedInput)

        val singlePassLimit = LongDocumentTextSplitter.singleRequestMaxCharsFor(activePlan)
        if (cleanedInput.length <= singlePassLimit) {
            onProgress?.invoke(
                if (pageCount != null && pageCount > 1) {
                    "$pageCount sayfalık belge tek seferde bütüncül analiz ediliyor…"
                } else {
                    "Belge yapay zekâ ile analiz ediliyor…"
                }
            )
            val request = SecureAnalysisRequest(
                operationId = OperationId.generate("doc"),
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = cleanedInput,
                clientDocumentHash = documentFingerprint,
                pageCount = pageCount
            )
            val coverageNote = if (pageCount != null && pageCount > 1) {
                "Belgenin tamamı ($pageCount sayfa) tek geçişte eksiksiz analiz edildi."
            } else {
                null
            }
            return attachNotices(executeGatewayRequest(request), coverageNote, privacyNotice)
        }

        // Uzun belge stratejisi: plan bazlı dinamik büyük parçalarla (PRO: 180K, PLUS: 100K, FREE: 18K)
        // sayfa ve paragraf sınırlarını koruyarak böl, sırayla analiz et ve tüm belgeyi bütünleştir.
        val chunkTarget = LongDocumentTextSplitter.chunkTargetCharsFor(activePlan)
        val chunks = LongDocumentTextSplitter.splitForAnalysis(cleanedInput, maxChunkChars = chunkTarget)
        if (chunks.size > LongDocumentTextSplitter.MAX_CHUNKS) {
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.UNKNOWN,
                message = "Belge ${chunks.size} bölüme ayrılıyor ve en fazla ${LongDocumentTextSplitter.MAX_CHUNKS} bölüm analiz edilebiliyor. " +
                    "Belgenin sonraki sayfaları sessizce atlanmadı; hızlı özet ve belgeye soru sor (RAG) özelliklerini kullanabilirsiniz."
            )
        }

        val partialResults = mutableListOf<DocumentAnalysisResult>()
        for ((index, chunk) in chunks.withIndex()) {
            onProgress?.invoke("Uzun belge analiz ediliyor… (Bölüm ${index + 1} / ${chunks.size})")
            val partRequest = SecureAnalysisRequest(
                operationId = OperationId.generate("docp"),
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = chunk,
                clientDocumentHash = documentFingerprint,
                documentGroupId = documentFingerprint,
                chunkIndex = index,
                totalChunks = chunks.size,
                isFinalSynthesis = false,
                pageCount = pageCount
            )
            when (val partOutcome = executeGatewayRequest(partRequest)) {
                is AnalysisOutcome.Success -> partialResults.add(partOutcome.result)
                is AnalysisOutcome.Failure -> return partOutcome
            }
        }

        onProgress?.invoke("Tüm bölümler (${chunks.size}/${chunks.size}) bütünleştiriliyor…")
        val synthesisInput = buildString {
            val pageHeader = if (pageCount != null && pageCount > 1) " ($pageCount sayfa)" else ""
            appendLine("Uzun belgenin$pageHeader ${partialResults.size} bölümüne ait eksiksiz ara analiz özeti (başlangıç, orta ve son bölümler):")
            partialResults.forEachIndexed { idx, part ->
                appendLine("=== BÖLÜM ${idx + 1} / ${partialResults.size} ===")
                if (part.documentType.isNotBlank()) appendLine("Konu: ${part.documentType}")
                if (part.detectedLanguage.isNotBlank()) appendLine("Dil: ${part.detectedLanguage}")
                if (part.summary.isNotBlank()) appendLine("Özet: ${part.summary}")
                if (part.keyPoints.isNotEmpty()) {
                    appendLine("Önemli Noktalar:")
                    part.keyPoints.forEach { appendLine("- $it") }
                }
                if (part.criticalDetails.isNotEmpty()) {
                    appendLine("Riskli İfadeler / Kritik Detaylar:")
                    part.criticalDetails.forEach { appendLine("- $it") }
                }
                if (part.difficultTerms.isNotEmpty()) {
                    appendLine("Terimler:")
                    part.difficultTerms.forEach { appendLine("- ${it.term}: ${it.explanation}") }
                }
                appendLine()
            }
        }.trim()

        if (synthesisInput.length > singlePassLimit) {
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.UNKNOWN,
                message = "Uzun belgenin ara özetleri final birleştirme sınırını aştığı için analiz eksik tamamlanmadı. " +
                    "Metin sessizce kırpılmadı; belge içi soru-cevap (RAG) ile istediğiniz sayfayı ayrıntılı sorgulayabilirsiniz."
            )
        }

        val synthesisRequest = SecureAnalysisRequest(
            operationId = OperationId.generate("docs"),
            operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
            text = synthesisInput,
            clientDocumentHash = documentFingerprint,
            documentGroupId = documentFingerprint,
            chunkIndex = chunks.size,
            totalChunks = chunks.size,
            isFinalSynthesis = true,
            pageCount = pageCount
        )

        return when (val finalOutcome = executeGatewayRequest(synthesisRequest)) {
            is AnalysisOutcome.Success -> {
                val pageSuffix = if (pageCount != null && pageCount > 1) "$pageCount sayfa, " else ""
                val mergedNotice = "Uzun belge ($pageSuffix${chunks.size} bölüm) başından sonuna eksiksiz analiz edilip bütünleştirildi."
                attachNotices(finalOutcome, mergedNotice, privacyNotice)
            }

            is AnalysisOutcome.Failure -> finalOutcome
        }
    }

    private fun attachNotices(
        outcome: AnalysisOutcome,
        coverageNote: String?,
        privacyNotice: String?
    ): AnalysisOutcome {
        if (outcome !is AnalysisOutcome.Success) return outcome
        val merged = listOfNotNull(
            outcome.result.notice?.takeIf { it.isNotBlank() },
            coverageNote?.takeIf { it.isNotBlank() },
            privacyNotice?.takeIf { it.isNotBlank() }
        ).distinct().joinToString(" ")
        return AnalysisOutcome.Success(
            outcome.result.copy(notice = merged.ifBlank { null })
        )
    }

    private suspend fun executeGatewayRequest(request: SecureAnalysisRequest): AnalysisOutcome {
        return when (val result = gateway.analyzeDocument(request)) {
            is SecureAnalysisResult.Success -> {
                responseParser.parseModelText(extractedText = result.structuredJson)
            }

            is SecureAnalysisResult.Failure -> {
                AnalysisOutcome.Failure(
                    type = GatewayMigrationAdapter.toAnalysisErrorType(result.error),
                    message = result.error.userMessage
                )
            }
        }
    }
}
