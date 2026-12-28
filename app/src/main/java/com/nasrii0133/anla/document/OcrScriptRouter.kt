package com.nasrii0133.anla.document

import java.text.Normalizer

enum class OcrSelectedScript {
    NONE,
    LATIN,
    JAPANESE,
    BILINGUAL_TURKISH_JAPANESE
}

data class OcrScriptMetrics(
    val totalNonWhitespaceChars: Int,
    val japaneseCharCount: Int,
    val kanaCharCount: Int,
    val latinLetterCount: Int,
    val turkishDiacriticCount: Int,
    val digitCount: Int
) {
    val hasJapaneseScript: Boolean
        get() = japaneseCharCount > 0
}

data class OcrScriptSelectionResult(
    val text: String,
    val selectedScript: OcrSelectedScript,
    val japaneseCharCount: Int,
    val latinCharCount: Int,
    val turkishDiacriticCount: Int
)

/**
 * Latin (Türkçe/İngilizce) ve Japonca (Hiragana/Katakana/Kanji) ML Kit OCR çıktıları
 * arasında deterministik ve gizlilik-güvenli (ham metin loglamayan) seçim motoru.
 *
 * - Saf Türkçe / İngilizce belgelerde Latin tanıyıcı %100 korunur (ç, ğ, ı, İ, ö, ş, ü kaybı olmaz).
 * - Japonca veya Japonca+İngilizce belgelerde Japonca tanıyıcı çıktısı seçilir.
 * - İki dilli (Türkçe + Japonca çeviri sayfası gibi) belgelerde Japonca satırlar korunurken
 *   Türkçe diakritikli satırlar birleştirilir.
 */
object OcrScriptRouter {

    private val INVISIBLE_NOISE_REGEX = Regex("[\\u200B-\\u200D\\uFEFF\\u00AD]")
    private val TURKISH_DIACRITICS = setOf('ç', 'ğ', 'ı', 'İ', 'ö', 'ş', 'ü', 'Ç', 'Ğ', 'Ö', 'Ş', 'Ü')

    fun isHiragana(ch: Char): Boolean = ch in '\u3040'..'\u309F'

    fun isKatakana(ch: Char): Boolean =
        ch in '\u30A0'..'\u30FF' ||
            ch in '\u31F0'..'\u31FF' ||
            ch in '\uFF65'..'\uFF9F'

    fun isKanjiOrCjkIdeograph(ch: Char): Boolean =
        ch in '\u4E00'..'\u9FFF' ||
            ch in '\u3400'..'\u4DBF' ||
            ch in '\uF900'..'\uFAFF'

    fun isJapaneseScriptChar(ch: Char): Boolean =
        isHiragana(ch) || isKatakana(ch) || isKanjiOrCjkIdeograph(ch)

    fun isTurkishDiacritic(ch: Char): Boolean = ch in TURKISH_DIACRITICS

    fun containsJapaneseScript(text: String): Boolean = text.any { isJapaneseScriptChar(it) }

    fun normalizeRecognizedText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC)
        return nfc
            .replace(INVISIBLE_NOISE_REGEX, "")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(Regex("[ \\t]+\n"), "\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    fun analyzeMetrics(text: String): OcrScriptMetrics {
        var nonWhitespace = 0
        var jpCount = 0
        var kanaCount = 0
        var latinCount = 0
        var turkishCount = 0
        var digitCount = 0

        for (ch in text) {
            if (ch.isWhitespace()) continue
            nonWhitespace++
            when {
                isHiragana(ch) || isKatakana(ch) -> {
                    jpCount++
                    kanaCount++
                }

                isKanjiOrCjkIdeograph(ch) -> {
                    jpCount++
                }

                ch in TURKISH_DIACRITICS -> {
                    latinCount++
                    turkishCount++
                }

                ch in 'a'..'z' || ch in 'A'..'Z' -> {
                    latinCount++
                }

                ch.isDigit() -> {
                    digitCount++
                }
            }
        }

        return OcrScriptMetrics(
            totalNonWhitespaceChars = nonWhitespace,
            japaneseCharCount = jpCount,
            kanaCharCount = kanaCount,
            latinLetterCount = latinCount,
            turkishDiacriticCount = turkishCount,
            digitCount = digitCount
        )
    }

    fun selectBestResult(
        latinRawText: String?,
        japaneseRawText: String?
    ): OcrScriptSelectionResult {
        val latin = normalizeRecognizedText(latinRawText)
        val japanese = normalizeRecognizedText(japaneseRawText)

        if (latin.isEmpty() && japanese.isEmpty()) {
            return OcrScriptSelectionResult(
                text = "",
                selectedScript = OcrSelectedScript.NONE,
                japaneseCharCount = 0,
                latinCharCount = 0,
                turkishDiacriticCount = 0
            )
        }

        if (japanese.isEmpty()) {
            val lm = analyzeMetrics(latin)
            return OcrScriptSelectionResult(
                text = latin,
                selectedScript = OcrSelectedScript.LATIN,
                japaneseCharCount = lm.japaneseCharCount,
                latinCharCount = lm.latinLetterCount,
                turkishDiacriticCount = lm.turkishDiacriticCount
            )
        }

        if (latin.isEmpty()) {
            val jm = analyzeMetrics(japanese)
            return OcrScriptSelectionResult(
                text = japanese,
                selectedScript = OcrSelectedScript.JAPANESE,
                japaneseCharCount = jm.japaneseCharCount,
                latinCharCount = jm.latinLetterCount,
                turkishDiacriticCount = jm.turkishDiacriticCount
            )
        }

        val latinMetrics = analyzeMetrics(latin)
        val japaneseMetrics = analyzeMetrics(japanese)

        // Japonca tanıyıcı hiç gerçek Japonca karakter üretmediyse her zaman Latin sonucunu seç
        // (Türkçe diakritikler ve İngilizce biçimlendirme %100 korunur).
        if (japaneseMetrics.japaneseCharCount == 0) {
            return OcrScriptSelectionResult(
                text = latin,
                selectedScript = OcrSelectedScript.LATIN,
                japaneseCharCount = 0,
                latinCharCount = latinMetrics.latinLetterCount,
                turkishDiacriticCount = latinMetrics.turkishDiacriticCount
            )
        }

        // Bulanık Türkçe/İngilizce görselde tek bir yanlış pozitif Kanji koruma eşiği:
        val likelyStrayCjkNoise =
            japaneseMetrics.kanaCharCount == 0 &&
                japaneseMetrics.japaneseCharCount < 2 &&
                latinMetrics.latinLetterCount >= 12 &&
                (latinMetrics.turkishDiacriticCount >= 1 || latinMetrics.latinLetterCount >= 24)

        if (likelyStrayCjkNoise) {
            return OcrScriptSelectionResult(
                text = latin,
                selectedScript = OcrSelectedScript.LATIN,
                japaneseCharCount = 0,
                latinCharCount = latinMetrics.latinLetterCount,
                turkishDiacriticCount = latinMetrics.turkishDiacriticCount
            )
        }

        // İki dilli Türkçe + Japonca (ör. Japonca Mütercim Tercümanlık çalışma/çeviri sayfası):
        // Japonca metinde kaybolan Türkçe diakritikli satırları koru.
        if (latinMetrics.turkishDiacriticCount >= 2 && japaneseMetrics.japaneseCharCount >= 2) {
            val merged = mergeBilingualTurkishAndJapanese(latin, japanese)
            val mergedMetrics = analyzeMetrics(merged)
            return OcrScriptSelectionResult(
                text = merged,
                selectedScript = OcrSelectedScript.BILINGUAL_TURKISH_JAPANESE,
                japaneseCharCount = mergedMetrics.japaneseCharCount,
                latinCharCount = mergedMetrics.latinLetterCount,
                turkishDiacriticCount = mergedMetrics.turkishDiacriticCount
            )
        }

        return OcrScriptSelectionResult(
            text = japanese,
            selectedScript = OcrSelectedScript.JAPANESE,
            japaneseCharCount = japaneseMetrics.japaneseCharCount,
            latinCharCount = japaneseMetrics.latinLetterCount,
            turkishDiacriticCount = japaneseMetrics.turkishDiacriticCount
        )
    }

    internal fun mergeBilingualTurkishAndJapanese(latinText: String, japaneseText: String): String {
        val jpLines = japaneseText.lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        val latinLines = latinText.lines().map { it.trim() }.filter { it.isNotEmpty() }

        // Japonca tanıyıcının ASCII'ye indirgediği Türkçe satırları Latin tanıyıcıdaki
        // diakritikli halleriyle eşleştirip düzelt.
        val turkishRichLatinLines = latinLines.filter { line ->
            val metrics = analyzeMetrics(line)
            metrics.turkishDiacriticCount >= 1 && metrics.latinLetterCount >= 4
        }

        val replacedIndices = mutableSetOf<Int>()
        for (trLine in turkishRichLatinLines) {
            val trFolded = foldAsciiForMatch(trLine)
            if (trFolded.length < 4) continue
            val matchIdx = jpLines.indexOfFirst { jpLine ->
                !containsJapaneseScript(jpLine) && foldAsciiForMatch(jpLine) == trFolded
            }
            if (matchIdx >= 0) {
                jpLines[matchIdx] = trLine
                replacedIndices.add(matchIdx)
            }
        }

        return jpLines.joinToString("\n").trim()
    }

    private fun foldAsciiForMatch(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                'ç', 'Ç' -> sb.append('c')
                'ğ', 'Ğ' -> sb.append('g')
                'ı', 'İ', 'I' -> sb.append('i')
                'ö', 'Ö' -> sb.append('o')
                'ş', 'Ş' -> sb.append('s')
                'ü', 'Ü' -> sb.append('u')
                else -> if (ch.isLetterOrDigit()) sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString()
    }
}

object OcrImageExifHelper {

    const val MAX_SAFE_OCR_DIMENSION_PX: Int = 2400

    // Android ExifInterface standart yön sabitleri (saf JVM birim testleriyle tam uyumlu)
    const val EXIF_ORIENTATION_NORMAL: Int = 1
    const val EXIF_ORIENTATION_ROTATE_180: Int = 3
    const val EXIF_ORIENTATION_FLIP_VERTICAL: Int = 4
    const val EXIF_ORIENTATION_TRANSPOSE: Int = 5
    const val EXIF_ORIENTATION_ROTATE_90: Int = 6
    const val EXIF_ORIENTATION_TRANSVERSE: Int = 7
    const val EXIF_ORIENTATION_ROTATE_270: Int = 8

    fun exifOrientationToRotationDegrees(orientation: Int): Int {
        return when (orientation) {
            EXIF_ORIENTATION_ROTATE_90,
            EXIF_ORIENTATION_TRANSPOSE -> 90

            EXIF_ORIENTATION_ROTATE_180,
            EXIF_ORIENTATION_FLIP_VERTICAL -> 180

            EXIF_ORIENTATION_ROTATE_270,
            EXIF_ORIENTATION_TRANSVERSE -> 270

            else -> 0
        }
    }

    /**
     * Yüksek çözünürlüklü kamera fotoğraflarında (ör. 12MP–50MP) bellek taşmasını (OOM) önlerken
     * ince Kanji çizgilerini koruyacak güvenli 2'nin kuvveti örnekleme faktörü hesaplar.
     */
    fun computeInSampleSize(
        width: Int,
        height: Int,
        maxDimensionPx: Int = MAX_SAFE_OCR_DIMENSION_PX
    ): Int {
        if (width <= 0 || height <= 0 || maxDimensionPx <= 0) return 1
        var inSampleSize = 1
        val maxSide = maxOf(width, height)
        while ((maxSide / (inSampleSize * 2)) >= maxDimensionPx) {
            inSampleSize *= 2
        }
        return inSampleSize
    }
}
