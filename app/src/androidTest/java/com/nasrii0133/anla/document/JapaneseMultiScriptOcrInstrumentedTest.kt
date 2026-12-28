package com.nasrii0133.anla.document

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nasrii0133.anla.analysis.OfflineRuleBasedAnalyzer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Gerçek cihaz/emülatör üzerinde gömülü ML Kit Japonca + Latin OCR motoru doğrulama testi
 * (`com.google.mlkit:text-recognition-japanese:16.0.1` + `com.google.mlkit:text-recognition:16.0.1`).
 *
 * Sentetik yüksek kontrastlı belge bitmap'leri oluşturup gerçek ML Kit tanıyıcılarından geçirir.
 */
@RunWith(AndroidJUnit4::class)
class JapaneseMultiScriptOcrInstrumentedTest {

    private fun renderDocumentBitmap(
        lines: List<String>,
        width: Int = 1200,
        height: Int = 600,
        textSizePx: Float = 56f,
        rotatePhysicalDegrees: Float = 0f
    ): Bitmap {
        val base = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(base)
        canvas.drawColor(Color.WHITE)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = textSizePx
            typeface = Typeface.DEFAULT
        }

        var y = 120f
        for (line in lines) {
            canvas.drawText(line, 64f, y, paint)
            y += textSizePx * 1.65f
        }

        if (rotatePhysicalDegrees == 0f) return base
        val matrix = Matrix().apply { postRotate(rotatePhysicalDegrees) }
        val rotated = Bitmap.createBitmap(base, 0, 0, base.width, base.height, matrix, true)
        base.recycle()
        return rotated
    }

    @Test
    fun realMlKitJapaneseOcr_recognizesJapaneseHiraganaKatakanaKanjiAndProducesQuickSummary() = runBlocking {
        val engine = MultiScriptOcrEngine()
        val bitmap = renderDocumentBitmap(
            lines = listOf(
                "日本語のテスト文書です。",
                "東京の天気は晴れです。",
                "カメラで文字を読み取ります。"
            )
        )
        try {
            val result = engine.recognizeBitmap(bitmap, rotationDegrees = 0)
            assertTrue(
                "Gerçek ML Kit Japonca OCR çıktı üretmeli (gelen: '${result.text}')",
                result.text.isNotBlank()
            )
            assertTrue(
                "Japonca script karakterleri korunmalı (jpCount=${result.japaneseCharCount})",
                result.japaneseCharCount >= 5
            )
            assertEquals(OcrSelectedScript.JAPANESE, result.selectedScript)

            val quickSummary = OfflineRuleBasedAnalyzer().createQuickSummary(result.text)
            assertNotEquals("Özet oluşturulamadı.", quickSummary)
            assertTrue(OcrScriptRouter.containsJapaneseScript(quickSummary))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun realMlKitJapaneseOcr_handlesRotatedCameraImageWithExifRotationDegrees() = runBlocking {
        val engine = MultiScriptOcrEngine()
        // Kamera sensörü 90 derece yatay/döndürülmüş çekim simülasyonu: bitmap 90° döndürülür,
        // EXIF telafisi 270° ile InputImage'a aktarılır.
        val bitmap = renderDocumentBitmap(
            lines = listOf(
                "日本語カメラ回転テスト。",
                "契約書の内容を確認します。"
            ),
            rotatePhysicalDegrees = 90f
        )
        try {
            val result = engine.recognizeBitmap(bitmap, rotationDegrees = 270)
            assertTrue("Döndürülmüş Japonca görsel okunabilmeli", result.text.isNotBlank())
            assertTrue("Japonca karakterler tanınmalı", result.japaneseCharCount >= 4)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun realMlKitMultiScriptOcr_preservesTurkishAndEnglishWithoutRegression() = runBlocking {
        val engine = MultiScriptOcrEngine()
        val turkishBitmap = renderDocumentBitmap(
            lines = listOf(
                "İstanbul Kira Sözleşmesi",
                "Aylık ödeme tutarı 18.000 TL olarak belirlenmiştir."
            )
        )
        val englishBitmap = renderDocumentBitmap(
            lines = listOf(
                "Rental Agreement Summary",
                "Monthly payment is due on the fifth day."
            )
        )
        try {
            val trRes = engine.recognizeBitmap(turkishBitmap, rotationDegrees = 0)
            assertTrue("Türkçe OCR boş dönmemeli", trRes.text.isNotBlank())
            assertEquals(OcrSelectedScript.LATIN, trRes.selectedScript)

            val enRes = engine.recognizeBitmap(englishBitmap, rotationDegrees = 0)
            assertTrue("İngilizce OCR boş dönmemeli", enRes.text.isNotBlank())
            assertEquals(OcrSelectedScript.LATIN, enRes.selectedScript)
        } finally {
            turkishBitmap.recycle()
            englishBitmap.recycle()
        }
    }

    @Test
    fun realMlKitMultiScriptOcr_handlesBlankImageWithoutCrash() = runBlocking {
        val engine = MultiScriptOcrEngine()
        val blank = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        try {
            val result = engine.recognizeBitmap(blank, rotationDegrees = 0)
            assertEquals("", result.text)
            assertEquals(OcrSelectedScript.NONE, result.selectedScript)
        } finally {
            blank.recycle()
        }
    }
}
