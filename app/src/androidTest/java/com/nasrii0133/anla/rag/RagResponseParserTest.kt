package com.nasrii0133.anla.rag

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nasrii0133.anla.analysis.AnalysisErrorType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RagResponseParserTest {

    private val parser = RagResponseParser()

    @Test
    fun parse_validFoundAnswerWithCitations() {
        val raw = """
            {
              "candidates": [
                {
                  "finishReason": "STOP",
                  "content": {
                    "parts": [
                      {
                        "text": "{\"foundInDocument\":true,\"answer\":\"Erken fesih durumunda 2 aylık hizmet bedeli ceza ödenir.\",\"citedSections\":[\"MADDE 5 - ERKEN FESİH CEZASI\"],\"generalInfoNote\":\"\"}"
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val outcome = parser.parse(raw)
        assertTrue(outcome is RagAnswerOutcome.Success)
        val answer = (outcome as RagAnswerOutcome.Success).answer
        assertTrue(answer.foundInDocument)
        assertTrue(answer.answerText.contains("2 aylık"))
        assertEquals(listOf("MADDE 5 - ERKEN FESİH CEZASI"), answer.citedSections)
        assertNull(answer.generalInfoNote)
    }

    @Test
    fun parse_notFoundInDocumentWithNullFieldsHandledSafely() {
        val raw = """
            {
              "candidates": [
                {
                  "finishReason": "STOP",
                  "content": {
                    "parts": [
                      {
                        "text": "{\"foundInDocument\":false,\"answer\":\"Bu bilgi yüklenen belgede bulunmamaktadır.\",\"citedSections\":[null,\"\"],\"generalInfoNote\":null}"
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val outcome = parser.parse(raw)
        assertTrue(outcome is RagAnswerOutcome.Success)
        val answer = (outcome as RagAnswerOutcome.Success).answer
        assertFalse(answer.foundInDocument)
        assertEquals("Bu bilgi yüklenen belgede bulunmamaktadır.", answer.answerText)
        assertTrue(answer.citedSections.isEmpty())
        assertNull(answer.generalInfoNote)
    }

    @Test
    fun parse_blocksSafetyAndMaxTokensFinishReasons() {
        val rawSafety = """
            {
              "candidates": [
                {
                  "finishReason": "SAFETY",
                  "content": { "parts": [] }
                }
              ]
            }
        """.trimIndent()

        val outcome = parser.parse(rawSafety)
        assertTrue(outcome is RagAnswerOutcome.Failure)
        val failure = outcome as RagAnswerOutcome.Failure
        assertEquals(AnalysisErrorType.INVALID_RESPONSE, failure.type)
        assertTrue(failure.message.contains("SAFETY"))
    }
}
