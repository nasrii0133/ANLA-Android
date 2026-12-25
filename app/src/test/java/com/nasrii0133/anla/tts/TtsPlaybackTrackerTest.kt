package com.nasrii0133.anla.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsPlaybackTrackerTest {

    @Test
    fun shortText_pauseAndResume_continuesFromPausedWordNotBeginning() {
        val tracker = TtsPlaybackTracker()
        val text = "Bu sözleşme aylık on beş bin lira ödeme ve gecikme faizi şartlarını düzenler."
        assertTrue(tracker.startNew(text))

        val initialSlice = requireNotNull(tracker.currentSpeakSlice())
        assertEquals(0, initialSlice.chunkIndex)
        assertEquals(0, initialSlice.baseOffsetInChunk)
        assertEquals(text, initialSlice.text)

        tracker.onUtteranceStarted(chunkIndex = 0, baseOffsetInChunk = 0, nowMs = 1_000L)
        val resumeWordIdx = text.indexOf("ödeme")
        tracker.onRangeStart(chunkIndex = 0, relativeStart = resumeWordIdx, relativeEnd = resumeWordIdx + 5)
        tracker.onPaused(nowMs = 3_500L)

        val resumedSlice = requireNotNull(tracker.currentSpeakSlice())
        assertEquals(0, resumedSlice.chunkIndex)
        assertTrue("Devam metni kaldığı kelimeden başlamalıydı: ${resumedSlice.text}", resumedSlice.text.startsWith("ödeme"))
        assertFalse("Devam metni en baştan başlamamalıydı", resumedSlice.text.startsWith("Bu sözleşme"))
    }

    @Test
    fun longMultiChunkText_pauseAndResume_continuesInsideSecondChunk() {
        val tracker = TtsPlaybackTracker()
        val sentence1 = "Birinci cümle sözleşme taraflarını ve tarihini açıkça belirtmektedir. "
        val sentence2 = "İkinci bölümde aylık ücret, son ödeme günü ve gecikme faizi kuralları yer alır. "
        val sentence3 = "Üçüncü bölümde erken fesih cezası ile yüklenicinin teknik destek yükümlülükleri tanımlanır."
        val longText = sentence1 + sentence2 + sentence3

        assertTrue(tracker.startNew(longText, maxChunkLength = 95))
        assertTrue("Çok parçalı metin bekleniyordu", tracker.chunkCount >= 3)

        // İlk parça tamamlanıp ikinci parçaya geçsin
        val slice0 = requireNotNull(tracker.currentSpeakSlice())
        tracker.onUtteranceStarted(slice0.chunkIndex, slice0.baseOffsetInChunk, 1_000L)
        assertTrue(tracker.onUtteranceDone(slice0.chunkIndex))

        val slice1 = requireNotNull(tracker.currentSpeakSlice())
        assertEquals(1, slice1.chunkIndex)
        tracker.onUtteranceStarted(slice1.chunkIndex, slice1.baseOffsetInChunk, 4_000L)

        val pauseIdx = slice1.text.indexOf("gecikme")
        assertTrue(pauseIdx > 0)
        tracker.onRangeStart(slice1.chunkIndex, pauseIdx, pauseIdx + 7)
        tracker.onPaused(6_200L)

        val resumed = requireNotNull(tracker.currentSpeakSlice())
        assertEquals(1, resumed.chunkIndex)
        assertTrue("İkinci parçada kaldığı yerden devam etmeliydi: ${resumed.text}", resumed.text.startsWith("gecikme"))
        assertTrue(tracker.progressPercent() > 30)
    }

    @Test
    fun turkishCharacters_preservedAcrossMidSentencePauseAndResume() {
        val tracker = TtsPlaybackTracker()
        val text = "Öğrencilerin çevrimiçi başvuruları şubeye ulaştığında değerlendirme süreci başlatılacaktır."
        assertTrue(tracker.startNew(text))

        val slice = requireNotNull(tracker.currentSpeakSlice())
        tracker.onUtteranceStarted(0, 0, 500L)

        // Kelime ortasından bir ofset gelse bile kelime başlangıcına hizalanmalı (Türkçe karakter bozulmadan)
        val wordIdx = text.indexOf("şubeye")
        tracker.onRangeStart(0, wordIdx + 2, wordIdx + 6)
        tracker.onPaused(2_000L)

        val resumed = requireNotNull(tracker.currentSpeakSlice())
        assertTrue("Türkçe karakterli kelime bütünlüğü korunmalıydı: ${resumed.text}", resumed.text.startsWith("şubeye"))
        assertTrue(resumed.text.contains("değerlendirme"))
        assertTrue(resumed.text.contains("başlatılacaktır"))
    }

    @Test
    fun rapidPauseResumeCycles_advanceMonotonicallyWithoutRestarting() {
        val tracker = TtsPlaybackTracker()
        val text = "Birinci kelime ikinci kelime üçüncü kelime dördüncü kelime beşinci kelime altıncı kelime."
        assertTrue(tracker.startNew(text))

        // 1. Duraklatma
        val s1 = requireNotNull(tracker.currentSpeakSlice())
        tracker.onUtteranceStarted(s1.chunkIndex, s1.baseOffsetInChunk, 1_000L)
        val idx1 = s1.text.indexOf("üçüncü")
        tracker.onRangeStart(s1.chunkIndex, idx1, idx1 + 6)
        tracker.onPaused(2_000L)

        // 1. Devam -> 2. Duraklatma (aynı parça içinde daha ileri bir kelime)
        val s2 = requireNotNull(tracker.currentSpeakSlice())
        assertTrue(s2.text.startsWith("üçüncü"))
        tracker.onUtteranceStarted(s2.chunkIndex, s2.baseOffsetInChunk, 2_200L)
        val idx2 = s2.text.indexOf("beşinci")
        assertTrue(idx2 > 0)
        tracker.onRangeStart(s2.chunkIndex, idx2, idx2 + 7)
        tracker.onPaused(3_100L)

        // 2. Devam -> en baştan değil "beşinci" kelimesinden başlamalı
        val s3 = requireNotNull(tracker.currentSpeakSlice())
        assertTrue("Art arda duraklat/devam sonrası ileri konum korunmalıydı: ${s3.text}", s3.text.startsWith("beşinci"))
        assertTrue(s3.baseOffsetInChunk > s2.baseOffsetInChunk)
    }

    @Test
    fun fallbackWithoutOnRangeStart_advancesSafelyToWordOrSentenceBoundary() {
        val tracker = TtsPlaybackTracker(speechRate = 1.0f)
        val text = "İlk cümle burada biter. İkinci cümle ödemeler hakkında bilgi verir. Üçüncü cümle son hükümleri anlatır."
        assertTrue(tracker.startNew(text))

        val s1 = requireNotNull(tracker.currentSpeakSlice())
        tracker.onUtteranceStarted(s1.chunkIndex, s1.baseOffsetInChunk, 1_000L)
        // onRangeStart çağrılmadan 3.5 saniye sonra duraklatıldı (eski Android / özel motor simülasyonu)
        tracker.onPaused(4_500L)

        val resumed = requireNotNull(tracker.currentSpeakSlice())
        assertTrue("Geri dönüş mekanizması sıfırdan ileri gitmeliydi", resumed.baseOffsetInChunk > 0)
        assertFalse("Metin en baştan başlamamalıydı", resumed.text.startsWith("İlk cümle"))
        assertTrue("Kalan metin geçerli bir kelimeyle başlamalıydı", resumed.text.first().isLetterOrDigit())
    }

    @Test
    fun newDocumentOrStop_resetsPreviousReadingPositionCompletely() {
        val tracker = TtsPlaybackTracker()
        val doc1 = "Eski belge metni burada yer almaktadır ve yarısına kadar okunmuştur."
        assertTrue(tracker.startNew(doc1))
        tracker.onUtteranceStarted(0, 0, 1_000L)
        val idx = doc1.indexOf("yarısına")
        tracker.onRangeStart(0, idx, idx + 8)
        tracker.onPaused(2_500L)
        assertTrue(tracker.activeCharOffsetInChunk > 0)

        // Yeni belge açıldığında eski konum taşınmamalı
        val doc2 = "Yeni belge içeriği baştan okunmalıdır."
        assertTrue(tracker.startNew(doc2))
        assertEquals(0, tracker.activeChunkIndex)
        assertEquals(0, tracker.activeCharOffsetInChunk)
        val doc2Slice = requireNotNull(tracker.currentSpeakSlice())
        assertEquals(doc2, doc2Slice.text)

        // Durdurulduktan sonra tekrar başlatıldığında baştan başlamalı
        tracker.onUtteranceStarted(0, 0, 3_000L)
        tracker.onRangeStart(0, doc2.indexOf("baştan"), doc2.indexOf("baştan") + 6)
        tracker.reset()
        assertTrue(tracker.isEmpty())
        assertEquals(0, tracker.progressPercent())

        assertTrue(tracker.startNew(doc2))
        val restartSlice = requireNotNull(tracker.currentSpeakSlice())
        assertNotNull(restartSlice)
        assertEquals(0, restartSlice.baseOffsetInChunk)
        assertEquals(doc2, restartSlice.text)
    }
}
