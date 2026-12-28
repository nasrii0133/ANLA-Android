package com.nasrii0133.anla.rag

import com.nasrii0133.anla.analysis.AnalysisErrorType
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
 * Yerel RAG parça seçimi + sunucu-yetkili soru-cevap servisi (GATE 11: yalnızca server gateway).
 *
 * İstemci tarafında doğrudan AI SDK veya alternatif model çağrısı yapmaz;
 * gateway kapalı veya başarısız olduğunda fail-closed hata döndürür.
 */
class DocumentQaService(
    private val gateway: SecureAnalysisGateway = AnlaGatewayProvider.createDefaultGateway(),
    private val responseParser: RagResponseParser = RagResponseParser()
) {

    suspend fun askQuestion(
        documentText: String,
        question: String,
        recentHistory: List<DocumentChatMessage> = emptyList(),
        canonicalDocumentId: String? = null
    ): RagAnswerOutcome {
        val cleanedDocument = documentText.trim()
        if (cleanedDocument.isBlank()) {
            return RagAnswerOutcome.Failure(
                type = AnalysisErrorType.EMPTY_TEXT,
                message = "Soru sorulabilecek okunabilir belge metni bulunamadı."
            )
        }

        val cleanedQuestion = question.trim()
        if (cleanedQuestion.isBlank()) {
            return RagAnswerOutcome.Failure(
                type = AnalysisErrorType.EMPTY_TEXT,
                message = "Lütfen belge hakkında bir soru yazın."
            )
        }

        val sanitizedDoc = PrivacyShieldSanitizer.sanitize(cleanedDocument).sanitizedText
        val sanitizedQuestion = PrivacyShieldSanitizer.sanitize(cleanedQuestion).sanitizedText
        val sanitizedHistory = recentHistory.map { msg ->
            msg.copy(text = PrivacyShieldSanitizer.sanitize(msg.text).sanitizedText)
        }

        val allChunks = DocumentChunker.chunkDocument(sanitizedDoc)
        val retrieved = LocalRagRetriever.retrieveRelevantChunks(
            chunks = allChunks,
            question = sanitizedQuestion,
            maxChunks = LocalRagRetriever.DEFAULT_MAX_CHUNKS,
            maxContextChars = LocalRagRetriever.DEFAULT_MAX_CONTEXT_CHARS
        )

        if (retrieved.isEmpty()) {
            return RagAnswerOutcome.Failure(
                type = AnalysisErrorType.EMPTY_TEXT,
                message = "Belgeden bağlam çıkarılamadı."
            )
        }

        val contextText = buildRetrievedContextText(
            retrievedChunks = retrieved,
            totalChunkCount = allChunks.size,
            recentHistory = sanitizedHistory
        )

        val request = SecureAnalysisRequest(
            operationId = OperationId.generate("rag"),
            operationType = GatewayOperationType.DOCUMENT_RAG,
            text = contextText,
            question = sanitizedQuestion,
            clientDocumentHash = canonicalDocumentId ?: DocumentFingerprint.sha256FromText(sanitizedDoc)
        )

        return when (val callResult = gateway.analyzeDocument(request)) {
            is SecureAnalysisResult.Success -> {
                responseParser.parseModelText(
                    extractedText = callResult.structuredJson,
                    retrievedSections = retrieved.map { it.chunk.sectionLabel }.distinct()
                )
            }

            is SecureAnalysisResult.Failure -> {
                RagAnswerOutcome.Failure(
                    type = GatewayMigrationAdapter.toAnalysisErrorType(callResult.error),
                    message = callResult.error.userMessage
                )
            }
        }
    }

    internal fun buildRetrievedContextText(
        retrievedChunks: List<RetrievedChunk>,
        totalChunkCount: Int,
        recentHistory: List<DocumentChatMessage>
    ): String {
        val contextBuilder = StringBuilder()
        contextBuilder.append("Toplam belge parçası: ").append(totalChunkCount)
            .append(", seçilen en alakalı parça sayısı: ").append(retrievedChunks.size)
            .append("\n\n")

        retrievedChunks.forEach { item ->
            val chunk = item.chunk
            contextBuilder
                .append("[Parça #").append(chunk.index + 1)
                .append(" | Bölüm: ").append(chunk.sectionLabel).append("]\n")
                .append(chunk.text)
                .append("\n\n")
        }

        val safeHistory = recentHistory
            .filter { !it.isError && it.text.isNotBlank() }
            .takeLast(4)

        if (safeHistory.isNotEmpty()) {
            contextBuilder.append("Önceki Sohbet Özeti:\n")
            safeHistory.forEach { msg ->
                val roleLabel = if (msg.isUser) "Kullanıcı" else "Asistan"
                contextBuilder.append(roleLabel).append(": ")
                    .append(msg.text.take(280))
                    .append("\n")
            }
        }

        return contextBuilder.toString().trim()
    }
}
