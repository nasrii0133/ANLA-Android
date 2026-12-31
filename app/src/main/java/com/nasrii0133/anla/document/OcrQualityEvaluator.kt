package com.nasrii0133.anla.document

/**
 * Cihaz-içi ML Kit OCR çıktısı için hafif, deterministik kalite denetimi.
 *
 * Amaç:
 * - Bulanık, karanlık veya gürültülü çekimlerden çıkan anlamsız OCR metinlerinin
 *   sessizce yapay zekâya gönderilmesini (hem maliyet hem kalite kaybını) önlemek.
 * - Türkçe Latin diakritikleri (ç, ğ, ı, İ, ö, ş, ü) ile Japonca (Hiragana/Katakana/Kanji)
 *   karakterleri tam geçerli yazı karakteri saymak.
 * - Ham OCR metnini asla loglamamak.
 */
sealed interface OcrQualityAssessment {
    data object Acceptable : OcrQualityAssessment

    data class LowQualityWarning(
        val warningMessage: String
    ) : OcrQualityAssessment

    data class Unreadable(
        val userMessage: String
    ) : OcrQualityAssessment
}

object OcrQualityEvaluator {

    private const val MIN_NON_WHITESPACE_CHARS = 6
    private const val MIN_MEANINGFUL_CHARS = 4
    private const val MIN_RECOGNIZABLE_RATIO = 0.45
    private const val WARNING_RECOGNIZABLE_RATIO = 0.65

    const val UNREADABLE_CAMERA_GUIDANCE =
        "Görseldeki yazı yeterince net okunamadı; hakkın korunuyor. " +
            "Daha aydınlık bir ortamda belgeyi düz tutarak yeniden fotoğraf çekin veya daha net bir dosya seçin."

    const val LOW_QUALITY_WARNING_MESSAGE =
        "Belgedeki bazı bölümler düşük netlik nedeniyle sınırlı okundu. Sonuç eksik görünüyorsa daha net bir fotoğraf ile tekrar deneyebilirsiniz."

    fun evaluate(rawText: String?): OcrQualityAssessment {
        val normalized = OcrScriptRouter.normalizeRecognizedText(rawText)
        if (normalized.isBlank()) {
            return OcrQualityAssessment.Unreadable(UNREADABLE_CAMERA_GUIDANCE)
        }

        val metrics = OcrScriptRouter.analyzeMetrics(normalized)
        if (metrics.totalNonWhitespaceChars < MIN_NON_WHITESPACE_CHARS) {
            return OcrQualityAssessment.Unreadable(UNREADABLE_CAMERA_GUIDANCE)
        }

        val meaningfulCount = metrics.latinLetterCount + metrics.japaneseCharCount + metrics.digitCount
        if (meaningfulCount < MIN_MEANINGFUL_CHARS) {
            return OcrQualityAssessment.Unreadable(UNREADABLE_CAMERA_GUIDANCE)
        }

        val recognizableRatio = meaningfulCount.toDouble() / metrics.totalNonWhitespaceChars.toDouble()
        if (recognizableRatio < MIN_RECOGNIZABLE_RATIO) {
            return OcrQualityAssessment.Unreadable(UNREADABLE_CAMERA_GUIDANCE)
        }

        if (recognizableRatio < WARNING_RECOGNIZABLE_RATIO && metrics.totalNonWhitespaceChars >= 20) {
            return OcrQualityAssessment.LowQualityWarning(LOW_QUALITY_WARNING_MESSAGE)
        }

        return OcrQualityAssessment.Acceptable
    }
}
