package com.nasrii0133.anla.compare

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nasrii0133.anla.analysis.AnalysisErrorType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DocumentComparisonParserTest {

    private val parser = DocumentComparisonParser()

    @Test
    fun parse_validComparisonJsonExtractsAllCategories() {
        val raw = """
            {
              "candidates": [
                {
                  "finishReason": "STOP",
                  "content": {
                    "parts": [
                      {
                        "text": "{\"generalSummary\":\"İki belge ücret ve tarih yönünden farklıdır.\",\"commonPoints\":[\"Taraflar aynıdır.\"],\"differences\":[\"Süre uzatılmıştır.\"],\"changedDates\":[\"Vade: Belge 1'de 10.05.2026, Belge 2'de 20.05.2026\"],\"changedAmounts\":[\"Bedel: Belge 1'de 12.000 TL, Belge 2'de 15.000 TL\"],\"differentObligations\":[\"Belge 2'de raporlama yükümlülüğü eklendi.\"],\"attentionPoints\":[\"3.000 TL artışa dikkat edilmelidir.\"]}"
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val outcome = parser.parse(raw)
        assertTrue(outcome is DocumentComparisonOutcome.Success)
        val result = (outcome as DocumentComparisonOutcome.Success).result
        assertEquals("İki belge ücret ve tarih yönünden farklıdır.", result.generalSummary)
        assertEquals(1, result.changedDates.size)
        assertEquals(1, result.changedAmounts.size)
        assertTrue(result.changedAmounts.first().contains("15.000 TL"))
    }

    @Test
    fun parse_filtersJsonNullsSafely() {
        val raw = """
            {
              "candidates": [
                {
                  "finishReason": "STOP",
                  "content": {
                    "parts": [
                      {
                        "text": "{\"generalSummary\":\"Özet mevcut.\",\"commonPoints\":[null,\"Ortak madde\"],\"differences\":null,\"changedDates\":[null],\"changedAmounts\":[],\"differentObligations\":null,\"attentionPoints\":[null]}"
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val outcome = parser.parse(raw)
        assertTrue(outcome is DocumentComparisonOutcome.Success)
        val result = (outcome as DocumentComparisonOutcome.Success).result
        assertEquals(listOf("Ortak madde"), result.commonPoints)
        assertTrue(result.differences.isEmpty())
        assertTrue(result.changedDates.isEmpty())
    }

    @Test
    fun parse_blocksMaxTokensFinishReason() {
        val raw = """
            {
              "candidates": [
                {
                  "finishReason": "MAX_TOKENS",
                  "content": { "parts": [] }
                }
              ]
            }
        """.trimIndent()

        val outcome = parser.parse(raw)
        assertTrue(outcome is DocumentComparisonOutcome.Failure)
        val failure = outcome as DocumentComparisonOutcome.Failure
        assertEquals(AnalysisErrorType.INVALID_RESPONSE, failure.type)
        assertTrue(failure.message.contains("MAX_TOKENS"))
    }

    @Test
    fun service_rejectsComparisonWhenSecondDocumentIsEmpty() = runBlocking {
        val service = DocumentComparisonService()
        val outcome = service.compare(
            document1Text = "Belge 1 içeriği mevcuttur.",
            document2Text = "   "
        )
        assertTrue(outcome is DocumentComparisonOutcome.Failure)
        assertEquals(AnalysisErrorType.EMPTY_TEXT, (outcome as DocumentComparisonOutcome.Failure).type)
    }
}
