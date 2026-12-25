package com.nasrii0133.anla.compare

import com.nasrii0133.anla.analysis.AnalysisErrorType
import org.json.JSONArray
import org.json.JSONObject

class DocumentComparisonParser {

    fun parseModelText(
        extractedText: String,
        finishReason: String? = null,
        promptBlockReason: String? = null
    ): DocumentComparisonOutcome {
        val cleanBlockReason = promptBlockReason?.trim().orEmpty()
        if (cleanBlockReason.isNotEmpty() && extractedText.isBlank()) {
            return DocumentComparisonOutcome.Failure(
                type = AnalysisErrorType.SAFETY_BLOCKED,
                message = "Belgeler güvenlik politikaları nedeniyle karşılaştırılamadı."
            )
        }

        val normalizedFinish = finishReason?.trim().orEmpty().uppercase()
        mapBlockingFinishReason(normalizedFinish)?.let { return it }

        if (extractedText.isBlank()) {
            return DocumentComparisonOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Karşılaştırma yanıtında okunabilir metin bulunamadı."
            )
        }

        val cleanedText = stripCodeFences(extractedText)
        val payloadJson = tryParseJsonObject(cleanedText)
        if (payloadJson != null) {
            val generalSummary = payloadJson.optCleanString("generalSummary")
            val commonPoints = parseStringList(payloadJson.optJSONArray("commonPoints"))
            val differences = parseStringList(payloadJson.optJSONArray("differences"))
            val changedDates = parseStringList(payloadJson.optJSONArray("changedDates"))
            val changedAmounts = parseStringList(payloadJson.optJSONArray("changedAmounts"))
            val differentObligations = parseStringList(payloadJson.optJSONArray("differentObligations"))
            val attentionPoints = parseStringList(payloadJson.optJSONArray("attentionPoints"))

            val resolvedSummary = when {
                generalSummary.isNotBlank() -> generalSummary
                differences.isNotEmpty() -> differences.first()
                commonPoints.isNotEmpty() -> commonPoints.first()
                else -> ""
            }

            if (resolvedSummary.isBlank()) {
                return DocumentComparisonOutcome.Failure(
                    type = AnalysisErrorType.INVALID_RESPONSE,
                    message = "Karşılaştırma yanıtında özet bilgisi bulunamadı."
                )
            }

            return DocumentComparisonOutcome.Success(
                DocumentComparisonResult(
                    generalSummary = resolvedSummary,
                    commonPoints = commonPoints,
                    differences = differences,
                    changedDates = changedDates,
                    changedAmounts = changedAmounts,
                    differentObligations = differentObligations,
                    attentionPoints = attentionPoints
                )
            )
        }

        val looksLikeBrokenJson = cleanedText.startsWith("{") || cleanedText.startsWith("[")
        if (!looksLikeBrokenJson && cleanedText.length >= 10) {
            return DocumentComparisonOutcome.Success(
                DocumentComparisonResult(
                    generalSummary = cleanedText,
                    notice = "Yanıt beklenen yapılandırılmış biçimde gelmedi; karşılaştırma düz metin olarak gösteriliyor."
                )
            )
        }

        return DocumentComparisonOutcome.Failure(
            type = AnalysisErrorType.INVALID_RESPONSE,
            message = "Karşılaştırma yanıtı beklenen formatta değil. Lütfen tekrar deneyin."
        )
    }

    fun parse(rawResponseBody: String): DocumentComparisonOutcome {
        if (rawResponseBody.isBlank()) {
            return DocumentComparisonOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Karşılaştırma servisinden boş yanıt alındı."
            )
        }

        val rootJson = try {
            JSONObject(rawResponseBody)
        } catch (_: Exception) {
            return DocumentComparisonOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Karşılaştırma yanıtı okunamadı."
            )
        }

        val candidates = rootJson.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            val blockReason = rootJson.optJSONObject("promptFeedback")
                ?.optCleanString("blockReason")
                .orEmpty()
            val message = if (blockReason.isNotEmpty()) {
                "Belgeler güvenlik politikaları nedeniyle karşılaştırılamadı."
            } else {
                "Karşılaştırma için geçerli bir yapay zekâ yanıtı alınamadı."
            }
            return DocumentComparisonOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = message
            )
        }

        val firstCandidate = candidates.optJSONObject(0)
        val finishReason = firstCandidate?.optCleanString("finishReason").orEmpty().uppercase()
        mapBlockingFinishReason(finishReason)?.let { return it }

        val extractedText = extractCandidateText(firstCandidate)
        if (extractedText.isBlank()) {
            return DocumentComparisonOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Karşılaştırma yanıtında okunabilir metin bulunamadı."
            )
        }

        val cleanedText = stripCodeFences(extractedText)
        val payloadJson = tryParseJsonObject(cleanedText)
        if (payloadJson != null) {
            val generalSummary = payloadJson.optCleanString("generalSummary")
            val commonPoints = parseStringList(payloadJson.optJSONArray("commonPoints"))
            val differences = parseStringList(payloadJson.optJSONArray("differences"))
            val changedDates = parseStringList(payloadJson.optJSONArray("changedDates"))
            val changedAmounts = parseStringList(payloadJson.optJSONArray("changedAmounts"))
            val differentObligations = parseStringList(payloadJson.optJSONArray("differentObligations"))
            val attentionPoints = parseStringList(payloadJson.optJSONArray("attentionPoints"))

            val resolvedSummary = when {
                generalSummary.isNotBlank() -> generalSummary
                differences.isNotEmpty() -> differences.first()
                commonPoints.isNotEmpty() -> commonPoints.first()
                else -> ""
            }

            if (resolvedSummary.isBlank()) {
                return DocumentComparisonOutcome.Failure(
                    type = AnalysisErrorType.INVALID_RESPONSE,
                    message = "Karşılaştırma yanıtında özet bilgisi bulunamadı."
                )
            }

            return DocumentComparisonOutcome.Success(
                DocumentComparisonResult(
                    generalSummary = resolvedSummary,
                    commonPoints = commonPoints,
                    differences = differences,
                    changedDates = changedDates,
                    changedAmounts = changedAmounts,
                    differentObligations = differentObligations,
                    attentionPoints = attentionPoints
                )
            )
        }

        val looksLikeBrokenJson = cleanedText.startsWith("{") || cleanedText.startsWith("[")
        if (!looksLikeBrokenJson && cleanedText.length >= 10) {
            return DocumentComparisonOutcome.Success(
                DocumentComparisonResult(
                    generalSummary = cleanedText,
                    notice = "Yanıt beklenen yapılandırılmış biçimde gelmedi; karşılaştırma düz metin olarak gösteriliyor."
                )
            )
        }

        return DocumentComparisonOutcome.Failure(
            type = AnalysisErrorType.INVALID_RESPONSE,
            message = "Karşılaştırma yanıtı beklenen formatta değil. Lütfen tekrar deneyin."
        )
    }

    private fun mapBlockingFinishReason(finishReason: String): DocumentComparisonOutcome.Failure? {
        return when (finishReason) {
            "MAX_TOKENS" -> DocumentComparisonOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Karşılaştırma yanıtı uzunluk sınırına ulaştığı için yarım kaldı (MAX_TOKENS). Lütfen tekrar deneyin."
            )
            "SAFETY", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII" -> DocumentComparisonOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Belgeler güvenlik politikaları nedeniyle karşılaştırılamadı ($finishReason)."
            )
            "RECITATION" -> DocumentComparisonOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Karşılaştırma telif veya alıntı kısıtlamaları nedeniyle tamamlanamadı (RECITATION)."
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
            if (part.optBoolean("thought", false)) continue
            val text = part.optCleanString("text")
            if (text.isNotBlank()) {
                if (builder.isNotEmpty()) builder.append("\n")
                builder.append(text)
            }
        }
        return builder.toString().trim()
    }

    private fun stripCodeFences(text: String): String {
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
            // Try slicing first '{' to last '}'
        }
        return try {
            JSONObject(text.substring(start, end + 1))
        } catch (_: Exception) {
            null
        }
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

    private fun JSONObject.optCleanString(key: String): String {
        if (isNull(key)) return ""
        return optString(key, "").trim()
    }

    private fun JSONArray.optCleanString(index: Int): String {
        if (isNull(index)) return ""
        return optString(index, "").trim()
    }
}
