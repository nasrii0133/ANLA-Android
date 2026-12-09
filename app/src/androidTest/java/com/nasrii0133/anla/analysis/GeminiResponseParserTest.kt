package com.nasrii0133.anla.analysis

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GeminiResponseParserTest {

    private val parser = GeminiResponseParser()

    @Test
    fun parse_validStructuredResponse_returnsSuccess() {
        val raw = """
            {
              "candidates": [
                {
                  "finishReason": "STOP",
                  "content": {
                    "parts": [
                      {
                        "text": "{\"documentType\":\"Elektrik Faturası\",\"detectedLanguage\":\"Türkçe\",\"summary\":\"Bu belge aylık elektrik tüketim tutarını ve son ödeme tarihini bildirir.\",\"keyPoints\":[\"Son ödeme tarihi 15 Mayıs\",\"Toplam tutar 650 TL\"],\"difficultTerms\":[{\"term\":\"Dağıtım Bedeli\",\"explanation\":\"Elektriğin eve ulaştırılması için alınan hizmet ücreti\"}]}"
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val outcome = parser.parse(raw)
        assertTrue(outcome is AnalysisOutcome.Success)
        val result = (outcome as AnalysisOutcome.Success).result
        assertEquals(AnalysisSource.GEMINI_AI, result.source)
        assertEquals("Elektrik Faturası", result.documentType)
        assertEquals("Türkçe", result.detectedLanguage)
        assertEquals(2, result.keyPoints.size)
        assertEquals(1, result.difficultTerms.size)
        assertEquals("Dağıtım Bedeli", result.difficultTerms[0].term)
    }

    @Test
    fun parse_explicitJsonNullFields_neverProducesLiteralNullStrings() {
        val raw = """
            {
              "candidates": [
                {
                  "finishReason": "STOP",
                  "content": {
                    "parts": [
                      {
                        "text": "{\"documentType\":null,\"detectedLanguage\":null,\"summary\":\"Kısa ve anlaşılır belge özeti.\",\"keyPoints\":[null,\"Geçerli madde\",\"   \"],\"difficultTerms\":[{\"term\":null,\"explanation\":\"Açıklama\"},{\"term\":\"Tebligat\",\"explanation\":null},{\"term\":\"İhtar\",\"explanation\":\"Resmî uyarı yazısı\"}]}"
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val outcome = parser.parse(raw)
        assertTrue(outcome is AnalysisOutcome.Success)
        val result = (outcome as AnalysisOutcome.Success).result
        assertEquals("", result.documentType)
        assertEquals("", result.detectedLanguage)
        assertEquals("Kısa ve anlaşılır belge özeti.", result.summary)
        assertEquals(listOf("Geçerli madde"), result.keyPoints)
        assertEquals(listOf(DifficultTerm("İhtar", "Resmî uyarı yazısı")), result.difficultTerms)
        assertFalse(result.documentType.equals("null", ignoreCase = true))
        assertFalse(result.detectedLanguage.equals("null", ignoreCase = true))
    }

    @Test
    fun parse_missingOptionalFieldsAndMissingSummary_fallsBackToKeyPointsSafely() {
        val raw = """
            {
              "candidates": [
                {
                  "finishReason": "STOP",
                  "content": {
                    "parts": [
                      {
                        "text": "{\"documentType\":\"Okul Duyurusu\",\"keyPoints\":[\"Kayıtlar Cuma günü sona erer.\"]}"
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val outcome = parser.parse(raw)
        assertTrue(outcome is AnalysisOutcome.Success)
        val result = (outcome as AnalysisOutcome.Success).result
        assertEquals("Okul Duyurusu", result.documentType)
        assertEquals("", result.detectedLanguage)
        assertEquals("Kayıtlar Cuma günü sona erer.", result.summary)
        assertTrue(result.difficultTerms.isEmpty())
    }

    @Test
    fun parse_allFieldsNull_returnsInvalidResponseFailure() {
        val raw = """
            {
              "candidates": [
                {
                  "finishReason": "STOP",
                  "content": {
                    "parts": [
                      {
                        "text": "{\"documentType\":null,\"detectedLanguage\":null,\"summary\":null,\"keyPoints\":[null],\"difficultTerms\":[]}"
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val outcome = parser.parse(raw)
        assertTrue(outcome is AnalysisOutcome.Failure)
        val failure = outcome as AnalysisOutcome.Failure
        assertEquals(AnalysisErrorType.INVALID_RESPONSE, failure.type)
    }

    @Test
    fun parse_finishReasonMaxTokens_returnsClearFailure() {
        val raw = """
            {
              "candidates": [
                {
                  "finishReason": "MAX_TOKENS",
                  "content": {
                    "parts": [
                      {
                        "text": "{\"documentType\":\"Uzun Sözleşme\",\"summary\":\"Yarım kalan metin..."
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val outcome = parser.parse(raw)
        assertTrue(outcome is AnalysisOutcome.Failure)
        val failure = outcome as AnalysisOutcome.Failure
        assertEquals(AnalysisErrorType.INVALID_RESPONSE, failure.type)
        assertTrue(failure.message.contains("MAX_TOKENS"))
    }

    @Test
    fun parse_finishReasonSafety_returnsClearFailure() {
        val raw = """
            {
              "candidates": [
                {
                  "finishReason": "SAFETY"
                }
              ]
            }
        """.trimIndent()

        val outcome = parser.parse(raw)
        assertTrue(outcome is AnalysisOutcome.Failure)
        val failure = outcome as AnalysisOutcome.Failure
        assertEquals(AnalysisErrorType.INVALID_RESPONSE, failure.type)
        assertTrue(failure.message.contains("SAFETY"))
    }

    @Test
    fun parse_finishReasonRecitation_returnsClearFailure() {
        val raw = """
            {
              "candidates": [
                {
                  "finishReason": "RECITATION"
                }
              ]
            }
        """.trimIndent()

        val outcome = parser.parse(raw)
        assertTrue(outcome is AnalysisOutcome.Failure)
        val failure = outcome as AnalysisOutcome.Failure
        assertEquals(AnalysisErrorType.INVALID_RESPONSE, failure.type)
        assertTrue(failure.message.contains("RECITATION"))
    }
}
