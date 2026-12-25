package com.nasrii0133.anla.rag

import com.nasrii0133.anla.analysis.AnalysisErrorType
import org.json.JSONArray
import org.json.JSONObject

class RagResponseParser {

    fun parseModelText(
        extractedText: String,
        finishReason: String? = null,
        promptBlockReason: String? = null,
        retrievedSections: List<String> = emptyList()
    ): RagAnswerOutcome {
        val cleanBlockReason = promptBlockReason?.trim().orEmpty()
        if (cleanBlockReason.isNotEmpty() && extractedText.isBlank()) {
            return RagAnswerOutcome.Failure(
                type = AnalysisErrorType.SAFETY_BLOCKED,
                message = "Soru veya belge içeriği güvenlik politikaları nedeniyle yanıtlanamadı."
            )
        }

        val normalizedFinish = finishReason?.trim().orEmpty().uppercase()
        mapBlockingFinishReason(normalizedFinish)?.let { return it }

        if (extractedText.isBlank()) {
            return RagAnswerOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Yapay zekâ yanıtında okunabilir bir cevap bulunamadı."
            )
        }

        val cleanedText = stripCodeFences(extractedText)
        val payloadJson = tryParseJsonObject(cleanedText)
        if (payloadJson != null) {
            val answer = payloadJson.optCleanString("answer")
            if (answer.isBlank()) {
                return RagAnswerOutcome.Failure(
                    type = AnalysisErrorType.INVALID_RESPONSE,
                    message = "Yapay zekâ cevabı boş döndü. Lütfen tekrar deneyin."
                )
            }

            val foundInDocument = payloadJson.optBoolean("foundInDocument", true)
            val citedSections = parseStringList(payloadJson.optJSONArray("citedSections"))
            val generalInfoNote = payloadJson.optCleanString("generalInfoNote").ifBlank { null }

            return RagAnswerOutcome.Success(
                RagAnswer(
                    answerText = answer,
                    foundInDocument = foundInDocument,
                    citedSections = citedSections,
                    generalInfoNote = generalInfoNote,
                    retrievedSections = retrievedSections
                )
            )
        }

        val looksLikeBrokenJson = cleanedText.startsWith("{") || cleanedText.startsWith("[")
        if (!looksLikeBrokenJson && cleanedText.length >= 6) {
            return RagAnswerOutcome.Success(
                RagAnswer(
                    answerText = cleanedText,
                    foundInDocument = true,
                    retrievedSections = retrievedSections
                )
            )
        }

        return RagAnswerOutcome.Failure(
            type = AnalysisErrorType.INVALID_RESPONSE,
            message = "Yapay zekâ cevabı beklenen formatta değil. Lütfen tekrar deneyin."
        )
    }

    fun parse(
        rawResponseBody: String,
        retrievedSections: List<String> = emptyList()
    ): RagAnswerOutcome {
        if (rawResponseBody.isBlank()) {
            return RagAnswerOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Yapay zekâ servisinden boş yanıt alındı."
            )
        }

        val rootJson = try {
            JSONObject(rawResponseBody)
        } catch (_: Exception) {
            return RagAnswerOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Yapay zekâ yanıtı okunamadı."
            )
        }

        val candidates = rootJson.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            val blockReason = rootJson.optJSONObject("promptFeedback")
                ?.optCleanString("blockReason")
                .orEmpty()
            val message = if (blockReason.isNotEmpty()) {
                "Soru veya belge içeriği güvenlik politikaları nedeniyle yanıtlanamadı."
            } else {
                "Yapay zekâ servisinden geçerli bir yanıt alınamadı."
            }
            return RagAnswerOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = message
            )
        }

        val firstCandidate = candidates.optJSONObject(0)
        val finishReason = firstCandidate?.optCleanString("finishReason").orEmpty().uppercase()
        mapBlockingFinishReason(finishReason)?.let { return it }

        val extractedText = extractCandidateText(firstCandidate)
        if (extractedText.isBlank()) {
            return RagAnswerOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Yapay zekâ yanıtında okunabilir bir cevap bulunamadı."
            )
        }

        val cleanedText = stripCodeFences(extractedText)
        val payloadJson = tryParseJsonObject(cleanedText)
        if (payloadJson != null) {
            val answer = payloadJson.optCleanString("answer")
            if (answer.isBlank()) {
                return RagAnswerOutcome.Failure(
                    type = AnalysisErrorType.INVALID_RESPONSE,
                    message = "Yapay zekâ cevabı boş döndü. Lütfen tekrar deneyin."
                )
            }

            val foundInDocument = payloadJson.optBoolean("foundInDocument", true)
            val citedSections = parseStringList(payloadJson.optJSONArray("citedSections"))
            val generalInfoNote = payloadJson.optCleanString("generalInfoNote").ifBlank { null }

            return RagAnswerOutcome.Success(
                RagAnswer(
                    answerText = answer,
                    foundInDocument = foundInDocument,
                    citedSections = citedSections,
                    generalInfoNote = generalInfoNote,
                    retrievedSections = retrievedSections
                )
            )
        }

        val looksLikeBrokenJson = cleanedText.startsWith("{") || cleanedText.startsWith("[")
        if (!looksLikeBrokenJson && cleanedText.length >= 6) {
            return RagAnswerOutcome.Success(
                RagAnswer(
                    answerText = cleanedText,
                    foundInDocument = true,
                    retrievedSections = retrievedSections
                )
            )
        }

        return RagAnswerOutcome.Failure(
            type = AnalysisErrorType.INVALID_RESPONSE,
            message = "Yapay zekâ cevabı beklenen formatta değil. Lütfen tekrar deneyin."
        )
    }

    private fun mapBlockingFinishReason(finishReason: String): RagAnswerOutcome.Failure? {
        return when (finishReason) {
            "MAX_TOKENS" -> RagAnswerOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Cevap uzunluk sınırına ulaştığı için yarım kaldı (MAX_TOKENS). Daha spesifik bir soru sorabilirsiniz."
            )
            "SAFETY", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII" -> RagAnswerOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Bu soru güvenlik politikaları nedeniyle yanıtlanamadı ($finishReason)."
            )
            "RECITATION" -> RagAnswerOutcome.Failure(
                type = AnalysisErrorType.INVALID_RESPONSE,
                message = "Cevap telif veya alıntı kısıtlamaları nedeniyle tamamlanamadı (RECITATION)."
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
