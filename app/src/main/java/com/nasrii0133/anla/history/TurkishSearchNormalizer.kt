package com.nasrii0133.anla.history

import java.util.Locale

/**
 * SQLite'ın yerleşik LOWER/LIKE operatörleri yalnızca ASCII büyük/küçük harf dönüşümü yapar;
 * Türkçe 'İ/i', 'I/ı', 'Ş/ş', 'Ğ/ğ', 'Ç/ç', 'Ö/ö', 'Ü/ü' karakterlerinde eksik eşleşme verir.
 *
 * Bu normalleştirici kayıt ve arama sorgularını tutarlı biçimde Türkçe (tr-TR) küçük harfe
 * çevirir ve SQL LIKE joker karakterlerini ('%', '_', '\') güvenli biçimde kaçırır.
 */
object TurkishSearchNormalizer {
    private val turkishLocale: Locale = Locale.forLanguageTag("tr-TR")
    private val separatorRegex = Regex("[\\s_-]+")

    fun normalizeForSearch(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed
            .replace(separatorRegex, " ")
            .lowercase(turkishLocale)
    }

    fun toSqlLikePattern(rawQuery: String): String {
        val normalized = normalizeForSearch(rawQuery)
        if (normalized.isEmpty()) return "%"
        val escaped = buildString(normalized.length + 4) {
            append('%')
            for (ch in normalized) {
                when (ch) {
                    '\\', '%', '_' -> {
                        append('\\')
                        append(ch)
                    }

                    else -> append(ch)
                }
            }
            append('%')
        }
        return escaped
    }
}
