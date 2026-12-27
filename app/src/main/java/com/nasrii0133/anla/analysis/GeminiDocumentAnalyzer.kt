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

/**
 * Sunucu-yetkili belge analiz servisi (GATE 11: yalnızca Firebase Callable Cloud Functions gateway).
 *
 * İstemci tarafında doğrudan AI SDK veya alternatif model çağrısı yapmaz;
 * gateway kapalı veya başarısız olduğunda fail-closed hata döndürür.
 */
class GeminiDocumentAnalyzer(
    private val gateway: SecureAnalysisGateway = AnlaGatewayProvider.createDefaultGateway(),
    private val responseParser: GeminiResponseParser = GeminiResponseParser()
) : DocumentAnalyzer {

    override val source: AnalysisSource = AnalysisSource.GEMINI_AI

    override suspend fun analyze(text: String): AnalysisOutcome {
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

        if (cleanedInput.length <= LongDocumentTextSplitter.SINGLE_REQUEST_MAX_CHARS) {
            val request = SecureAnalysisRequest(
                operationId = OperationId.generate("doc"),
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = cleanedInput,
                clientDocumentHash = documentFingerprint
            )
            return attachPrivacyNotice(executeGatewayRequest(request), privacyNotice)
        }

        // Uzun belge stratejisi: paragraf sınırlarında böl, sunucu gateway üzerinden sırayla analiz et ve bütüncül birleştir.
        val chunks = LongDocumentTextSplitter.splitForAnalysis(cleanedInput)
        if (chunks.size > LongDocumentTextSplitter.MAX_CHUNKS) {
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.UNKNOWN,
                message = "Belge ${chunks.size} bölüme ayrılıyor ve en fazla ${LongDocumentTextSplitter.MAX_CHUNKS} bölüm analiz edilebiliyor. " +
                    "Belgenin sonraki sayfaları sessizce atlanmadı; hızlı özet ve belgeye soru sor (RAG) özelliklerini kullanabilirsiniz."
            )
        }

        val partialResults = mutableListOf<DocumentAnalysisResult>()
        for ((index, chunk) in chunks.withIndex()) {
            val partRequest = SecureAnalysisRequest(
                operationId = OperationId.generate("docp"),
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = chunk,
                clientDocumentHash = documentFingerprint,
                documentGroupId = documentFingerprint,
                chunkIndex = index,
                totalChunks = chunks.size,
                isFinalSynthesis = false
            )
            when (val partOutcome = executeGatewayRequest(partRequest)) {
                is AnalysisOutcome.Success -> partialResults.add(partOutcome.result)
                is AnalysisOutcome.Failure -> return partOutcome
            }
        }

        val synthesisInput = buildString {
            appendLine("Uzun belgenin ${partialResults.size} bölümüne ait ara analiz özeti:")
            partialResults.forEachIndexed { idx, part ->
                appendLine("=== BÖLÜM ${idx + 1} ===")
                if (part.documentType.isNotBlank()) appendLine("Konu: ${part.documentType}")
                if (part.detectedLanguage.isNotBlank()) appendLine("Dil: ${part.detectedLanguage}")
                if (part.summary.isNotBlank()) appendLine("Özet: ${part.summary}")
                if (part.keyPoints.isNotEmpty()) {
                    appendLine("Önemli Noktalar:")
                    part.keyPoints.forEach { appendLine("- $it") }
                }
                if (part.difficultTerms.isNotEmpty()) {
                    appendLine("Terimler:")
                    part.difficultTerms.forEach { appendLine("- ${it.term}: ${it.explanation}") }
                }
                appendLine()
            }
        }.trim().take(LongDocumentTextSplitter.SINGLE_REQUEST_MAX_CHARS)

        val synthesisRequest = SecureAnalysisRequest(
            operationId = OperationId.generate("docs"),
            operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
            text = synthesisInput,
            clientDocumentHash = documentFingerprint,
            documentGroupId = documentFingerprint,
            chunkIndex = chunks.size,
            totalChunks = chunks.size,
            isFinalSynthesis = true
        )

        return when (val finalOutcome = executeGatewayRequest(synthesisRequest)) {
            is AnalysisOutcome.Success -> {
                val mergedNotice = "Uzun belge (${chunks.size} bölüm) parçalara ayrılarak bütüncül analiz edildi."
                val combinedNotice = listOfNotNull(
                    finalOutcome.result.notice?.takeIf { it.isNotBlank() },
                    mergedNotice,
                    privacyNotice
                ).joinToString(" ")
                AnalysisOutcome.Success(finalOutcome.result.copy(notice = combinedNotice))
            }

            is AnalysisOutcome.Failure -> finalOutcome
        }
    }

    private fun attachPrivacyNotice(
        outcome: AnalysisOutcome,
        privacyNotice: String?
    ): AnalysisOutcome {
        if (privacyNotice.isNullOrBlank() || outcome !is AnalysisOutcome.Success) return outcome
        val merged = listOfNotNull(
            outcome.result.notice?.takeIf { it.isNotBlank() },
            privacyNotice
        ).joinToString(" ")
        return AnalysisOutcome.Success(outcome.result.copy(notice = merged))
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
