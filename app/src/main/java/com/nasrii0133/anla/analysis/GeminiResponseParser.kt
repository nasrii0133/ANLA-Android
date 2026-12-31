package com.nasrii0133.anla.analysis

import org.json.JSONArray
import org.json.JSONObject

class GeminiResponseParser {

    fun parseModelText(
        extractedText: String,
        finishReason: String? = null,
        promptBlockReason: String? = null
    ): AnalysisOutcome {
        val cleanBlockReason = promptBlockReason?.trim().orEmpty()
        if (cleanBlockReason.isNotEmpty() && extractedText.isBlank()) {
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.SAFETY_BLOCKED,
                message = "Belge güvenlik politikaları nedeniyle analiz edilemedi."
            )
        }

        val normalizedFinish = finishReason?.trim().orEmpty().uppercase()
        mapBlockingFinishReason(normalizedFinish)?.let { failure ->
            return failure
        }

        if (extractedText.isBlank()) {
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Yapay zekâ yanıtında okunabilir analiz metni bulunamadı."
            )
        }

        val cleanedText = stripMarkdownCodeFences(extractedText)
        val payloadJson = tryParseJsonObject(cleanedText)

        if (payloadJson != null) {
            return buildStructuredOutcome(payloadJson)
        }

        // JSON ayrıştırılamazsa ama düz metin okunabilirse uygulamayı çökertmeden göster.
        val looksLikeBrokenJson = cleanedText.startsWith("{") || cleanedText.startsWith("[")
        if (!looksLikeBrokenJson && cleanedText.length >= 10) {
            return AnalysisOutcome.Success(
                DocumentAnalysisResult(
                    summary = cleanedText,
                    source = AnalysisSource.GEMINI_AI,
                    notice = "Yanıt beklenen yapılandırılmış biçimde gelmedi; açıklama düz metin olarak gösteriliyor."
                )
            )
        }

        return AnalysisOutcome.Failure(
            type = AnalysisErrorType.INVALID_RESPONSE,
            message = "Yapay zekâ yanıtı beklenen formatta değil. Lütfen tekrar deneyin."
        )
    }

    fun parse(rawResponseBody: String): AnalysisOutcome {
        if (rawResponseBody.isBlank()) {
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Yapay zekâ servisinden boş yanıt alındı."
            )
        }

        val rootJson = try {
            JSONObject(rawResponseBody)
        } catch (e: Exception) {
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Yapay zekâ yanıtı okunamadı.",
                cause = e
            )
        }

        val candidates = rootJson.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            val blockReason = rootJson.optJSONObject("promptFeedback")
                ?.optCleanString("blockReason")
                .orEmpty()

            val message = if (blockReason.isNotEmpty()) {
                "Belge güvenlik politikaları nedeniyle analiz edilemedi."
            } else {
                "Yapay zekâ servisinden geçerli bir analiz yanıtı alınamadı."
            }

            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = message
            )
        }

        val firstCandidate = candidates.optJSONObject(0)
        val finishReason = firstCandidate?.optCleanString("finishReason").orEmpty().uppercase()
        mapBlockingFinishReason(finishReason)?.let { failure ->
            return failure
        }

        val extractedText = extractCandidateText(firstCandidate)
        if (extractedText.isBlank()) {
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Yapay zekâ yanıtında okunabilir analiz metni bulunamadı."
            )
        }

        val cleanedText = stripMarkdownCodeFences(extractedText)
        val payloadJson = tryParseJsonObject(cleanedText)

        if (payloadJson != null) {
            return buildStructuredOutcome(payloadJson)
        }

        // JSON ayrıştırılamazsa ama düz metin okunabilirse uygulamayı çökertmeden göster.
        val looksLikeBrokenJson = cleanedText.startsWith("{") || cleanedText.startsWith("[")
        if (!looksLikeBrokenJson && cleanedText.length >= 10) {
            return AnalysisOutcome.Success(
                DocumentAnalysisResult(
                    summary = cleanedText,
                    source = AnalysisSource.GEMINI_AI,
                    notice = "Yanıt beklenen yapılandırılmış biçimde gelmedi; açıklama düz metin olarak gösteriliyor."
                )
            )
        }

        return AnalysisOutcome.Failure(
            type = AnalysisErrorType.INVALID_RESPONSE,
            message = "Yapay zekâ yanıtı beklenen formatta değil. Lütfen tekrar deneyin."
        )
    }

    private fun mapBlockingFinishReason(finishReason: String): AnalysisOutcome.Failure? {
        return when (finishReason) {
            "MAX_TOKENS" -> AnalysisOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Yapay zekâ yanıtı uzunluk sınırına ulaştığı için yarım kaldı (MAX_TOKENS). Lütfen daha kısa bir metinle tekrar deneyin."
            )
            "SAFETY", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII" -> AnalysisOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Belge güvenlik politikaları nedeniyle analiz edilemedi ($finishReason)."
            )
            "RECITATION" -> AnalysisOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Belge telif veya alıntı kısıtlamaları nedeniyle analiz edilemedi (RECITATION)."
            )
            else -> null
        }
    }

    private fun extractCandidateText(firstCandidate: JSONObject?): String {
        val builder = StringBuilder()
        val content = firstCandidate?.optJSONObject("content") ?: return ""
        val parts = content.optJSONArray("parts") ?: return ""

        for (index in 0 until parts.length()) {
            val part = parts.optJSONObject(index) ?: continue
            // Düşünme (thought) parçalarını nihai JSON çıktısına karıştırma.
            if (part.optBoolean("thought", false)) continue

            val text = part.optCleanString("text")
            if (text.isNotBlank()) {
                if (builder.isNotEmpty()) builder.append("\n")
                builder.append(text)
            }
        }

        return builder.toString().trim()
    }

    private fun stripMarkdownCodeFences(text: String): String {
        val trimmed = text.trim()
        if (!trimmed.startsWith("```")) return trimmed

        val lines = trimmed.lines()
        if (lines.size < 2) return trimmed

        val withoutOpening = lines.drop(1)
        val withoutClosing = if (withoutOpening.lastOrNull()?.trim() == "```") {
            withoutOpening.dropLast(1)
        } else {
            withoutOpening
        }

        return withoutClosing.joinToString("\n").trim()
    }

    private fun tryParseJsonObject(text: String): JSONObject? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) {
            return null
        }

        try {
            return JSONObject(text)
        } catch (_: Exception) {
            // Metin etrafında ekstra açıklama varsa ilk '{' ile son '}' arasını dene.
        }

        return try {
            JSONObject(text.substring(start, end + 1))
        } catch (_: Exception) {
            null
        }
    }

    private fun buildStructuredOutcome(json: JSONObject): AnalysisOutcome {
        val documentType = json.optCleanString("documentType")
        val detectedLanguage = json.optCleanString("detectedLanguage")
        val rawSummary = json.optCleanString("summary")
        val keyPoints = parseStringList(json.optJSONArray("keyPoints"))
        val difficultTerms = parseDifficultTerms(json.optJSONArray("difficultTerms"))
        val criticalDetails = parseStringList(json.optJSONArray("criticalDetails"))
        val coverageNote = json.optCleanString("coverageNote").takeIf { it.isNotBlank() }

        val summary = when {
            rawSummary.isNotBlank() -> rawSummary
            keyPoints.isNotEmpty() -> keyPoints.joinToString("\n")
            documentType.isNotBlank() -> documentType
            else -> ""
        }

        if (summary.isBlank()) {
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Yapay zekâ yanıtında özet bilgisi bulunamadı."
            )
        }

        return AnalysisOutcome.Success(
            DocumentAnalysisResult(
                summary = summary,
                source = AnalysisSource.GEMINI_AI,
                documentType = documentType,
                detectedLanguage = detectedLanguage,
                keyPoints = keyPoints,
                difficultTerms = difficultTerms,
                criticalDetails = criticalDetails,
                notice = coverageNote
            )
        )
    }

    private fun parseStringList(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        val items = mutableListOf<String>()
        for (index in 0 until array.length()) {
            val value = array.optCleanString(index)
            if (value.isNotBlank()) {
                items.add(value)
            }
        }
        return items
    }

    private fun parseDifficultTerms(array: JSONArray?): List<DifficultTerm> {
        if (array == null) return emptyList()
        val items = mutableListOf<DifficultTerm>()
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index) ?: continue
            val term = obj.optCleanString("term")
            val explanation = obj.optCleanString("explanation")
            if (term.isNotBlank() && explanation.isNotBlank()) {
                items.add(DifficultTerm(term = term, explanation = explanation))
            }
        }
        return items
    }

    private fun JSONObject.optCleanString(key: String): String {
        if (isNull(key)) return ""
        return optString(key, "").trim()
    }

    private fun JSONArray.optCleanString(index: Int): String {
        if (isNull(index)) return ""
        return optString(index, "").trim()
    }
}
