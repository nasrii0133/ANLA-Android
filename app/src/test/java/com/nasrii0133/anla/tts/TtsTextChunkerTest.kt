package com.nasrii0133.anla.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsTextChunkerTest {

    @Test
    fun splitForSpeech_returnsEmptyListForBlankText() {
        assertTrue(TtsTextChunker.splitForSpeech("   \n\t ").isEmpty())
    }

    @Test
    fun splitForSpeech_preservesShortTurkishTextInSingleChunk() {
        val text = "Bu belge kira sözleşmesine aittir. Aylık ödeme her ayın beşinci gününe kadar yapılır."
        val chunks = TtsTextChunker.splitForSpeech(text, maxChunkLength = 300)

        assertEquals(1, chunks.size)
        assertEquals(text, chunks.first())
    }

    @Test
    fun splitForSpeech_splitsLongTextRespectingMaxLengthAndTurkishCharacters() {
        val sentence = "Sözleşme şartlarına göre gecikme faizi uygulanır ve ödemeler şubeden yapılır. "
        val longText = sentence.repeat(12)

        val chunks = TtsTextChunker.splitForSpeech(longText, maxChunkLength = 180)

        assertTrue("Birden fazla TTS parçası bekleniyordu", chunks.size >= 4)
        chunks.forEach { chunk ->
            assertTrue("Parça üst sınırı aşıldı: ${chunk.length}", chunk.length <= 180)
            assertTrue(chunk.isNotBlank())
        }
        assertTrue(chunks.joinToString(" ").contains("şartlarına"))
    }

    @Test
    fun splitForSpeech_splitsVeryLongSentenceWithoutPunctuation() {
        val longSentence = List(40) { "yükümlülük" }.joinToString(" ")
        val chunks = TtsTextChunker.splitForSpeech(longSentence, maxChunkLength = 120)

        assertTrue(chunks.size >= 3)
        chunks.forEach { chunk ->
            assertTrue(chunk.length <= 120)
        }
    }
}
