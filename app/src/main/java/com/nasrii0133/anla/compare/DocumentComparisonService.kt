package com.nasrii0133.anla.compare

import com.nasrii0133.anla.analysis.AnalysisErrorType
import com.nasrii0133.anla.gateway.AnlaGatewayProvider
import com.nasrii0133.anla.gateway.GatewayMigrationAdapter
import com.nasrii0133.anla.gateway.GatewayOperationType
import com.nasrii0133.anla.gateway.OperationId
import com.nasrii0133.anla.gateway.SecureAnalysisGateway
import com.nasrii0133.anla.gateway.SecureAnalysisRequest
import com.nasrii0133.anla.gateway.SecureAnalysisResult
import com.nasrii0133.anla.privacy.PrivacyShieldSanitizer
import com.nasrii0133.anla.rag.DocumentChunk
import com.nasrii0133.anla.rag.DocumentChunker
import com.nasrii0133.anla.rag.LocalRagRetriever

/**
 * Sunucu-yetkili iki belge karşılaştırma servisi (GATE 11: yalnızca server gateway).
 *
 * İstemci tarafında doğrudan AI SDK veya alternatif model çağrısı yapmaz;
 * gateway kapalı veya başarısız olduğunda fail-closed hata döndürür.
 */
class DocumentComparisonService(
    private val gateway: SecureAnalysisGateway = AnlaGatewayProvider.createDefaultGateway(),
    private val responseParser: DocumentComparisonParser = DocumentComparisonParser()
) {

    suspend fun compare(
        document1Text: String,
        document2Text: String,
        document1Name: String = "Belge 1",
        document2Name: String = "Belge 2",
        document1Id: String? = null,
        document2Id: String? = null
    ): DocumentComparisonOutcome {
        val doc1Clean = document1Text.trim()
        val doc2Clean = document2Text.trim()

        if (doc1Clean.isBlank() || doc2Clean.isBlank()) {
            return DocumentComparisonOutcome.Failure(
                type = AnalysisErrorType.EMPTY_TEXT,
                message = "Karşılaştırma yapabilmek için her iki belgenin de okunabilir metne sahip olması gerekir."
            )
        }

        val shield1 = PrivacyShieldSanitizer.sanitize(doc1Clean)
        val shield2 = PrivacyShieldSanitizer.sanitize(doc2Clean)
        val privacyNotice = listOfNotNull(
            shield1.buildUserNotice(),
            shield2.buildUserNotice()
        ).distinct().joinToString(" ").takeIf { it.isNotBlank() }

        val doc1Chunks = DocumentChunker.chunkDocument(shield1.sanitizedText)
        val doc2Chunks = DocumentChunker.chunkDocument(shield2.sanitizedText)

        val selectedDoc1 = LocalRagRetriever.selectRepresentativeChunks(
            chunks = doc1Chunks,
            maxChunks = MAX_CHUNKS_PER_DOCUMENT,
            maxContextChars = MAX_CHARS_PER_DOCUMENT
        )
        val selectedDoc2 = LocalRagRetriever.selectRepresentativeChunks(
            chunks = doc2Chunks,
            maxChunks = MAX_CHUNKS_PER_DOCUMENT,
            maxContextChars = MAX_CHARS_PER_DOCUMENT
        )

        val wasTrimmed = selectedDoc1.size < doc1Chunks.size || selectedDoc2.size < doc2Chunks.size

        val formattedDoc1 = formatDocumentForGateway(
            docLabel = "Belge 1",
            docName = document1Name.ifBlank { "Belge 1" },
            chunks = selectedDoc1
        )
        val formattedDoc2 = formatDocumentForGateway(
            docLabel = "Belge 2",
            docName = document2Name.ifBlank { "Belge 2" },
            chunks = selectedDoc2
        )

        val request = SecureAnalysisRequest(
            operationId = OperationId.generate("cmp"),
            operationType = GatewayOperationType.DOCUMENT_COMPARE,
            text = formattedDoc1,
            secondaryText = formattedDoc2,
            clientDocumentHash = document1Id,
            secondaryClientDocumentHash = document2Id
        )

        return when (val rawResult = gateway.analyzeDocument(request)) {
            is SecureAnalysisResult.Success -> {
                val parsed = responseParser.parseModelText(extractedText = rawResult.structuredJson)
                if (parsed is DocumentComparisonOutcome.Success && (wasTrimmed || privacyNotice != null)) {
                    val trimNote = if (wasTrimmed) {
                        "Belgeler uzun olduğu için tarih, ücret, yükümlülük ve ana hükümleri içeren öncelikli bölümler karşılaştırıldı."
                    } else {
                        null
                    }
                    val combinedNotice = listOfNotNull(
                        parsed.result.notice,
                        trimNote,
                        privacyNotice
                    ).joinToString(" ")
                    DocumentComparisonOutcome.Success(
                        parsed.result.copy(notice = combinedNotice)
                    )
                } else {
                    parsed
                }
            }

            is SecureAnalysisResult.Failure -> {
                DocumentComparisonOutcome.Failure(
                    type = GatewayMigrationAdapter.toAnalysisErrorType(rawResult.error),
                    message = rawResult.error.userMessage
                )
            }
        }
    }

    internal fun formatDocumentForGateway(
        docLabel: String,
        docName: String,
        chunks: List<DocumentChunk>
    ): String {
        val builder = StringBuilder()
        builder.append("Dosya: ").append(docName.replace("\"", "")).append("\n\n")
        chunks.forEach { chunk ->
            builder.append("[").append(docLabel).append(" | ").append(chunk.sectionLabel).append("]\n")
                .append(chunk.text).append("\n\n")
        }
        return builder.toString().trim()
    }

    companion object {
        private const val MAX_CHUNKS_PER_DOCUMENT = 6
        private const val MAX_CHARS_PER_DOCUMENT = 3600
    }
}
