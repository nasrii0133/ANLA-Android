package com.nasrii0133.anla.privacy

/**
 * ANLA Privacy Shield — Cihaz İçi Hassas Veri Maskeleme ve Veri Minimizasyonu Katmanı.
 *
 * Amaç:
 * OCR / PDF / Word / TXT metni yapay zekâ servisine (Firebase AI Logic veya Cloud Functions Gateway)
 * gönderilmeden önce hassas kişisel verileri ve gizli anahtarları deterministik olarak maskelemek.
 *
 * Sınır Notu:
 * - Teknik maskeleme veri minimizasyonu sağlar ancak tek başına KVKK / GDPR hukuki uyumluluğunu
 *   garanti etmez.
 * - Serbest biçimli adres veya bağlama bağlı özel nitelikli sağlık/kişisel veriler regex tabanlı
 *   kurallarla %100 yakalanamayabilir; bu nedenle kullanıcı bilgilendirmesi ve sunucu tarafı ek
 *   savunma katmanı ile birlikte kullanılır.
 */
enum class SensitiveDataCategory(val turkishLabel: String, val placeholder: String) {
    SECRET("API Anahtarı / Gizli Belirteç", "[MASKED_SECRET]"),
    IBAN("IBAN", "[MASKED_IBAN]"),
    EMAIL("E-posta", "[MASKED_EMAIL]"),
    CARD_NUMBER("Kart Numarası", "[MASKED_CARD]"),
    TCKN("T.C. Kimlik No", "[MASKED_TCKN]"),
    PHONE("Telefon Numarası", "[MASKED_PHONE]"),
    PASSPORT_OR_ID("Pasaport / Kimlik Seri No", "[MASKED_PASSPORT_OR_ID]"),
    TAX_ID("Vergi / Mersis No", "[MASKED_TAX_ID]"),
    ADDRESS("Açık Adres", "[MASKED_ADDRESS]"),
    HEALTH_SENSITIVITY("Sağlık Verisi Sinyali", "[HEALTH_SIGNAL]")
}

data class PrivacyShieldResult(
    val sanitizedText: String,
    val redactionCount: Int,
    val maskedCategories: Set<SensitiveDataCategory>,
    val containsHealthSensitivity: Boolean
) {
    val wasRedacted: Boolean
        get() = redactionCount > 0

    fun buildUserNotice(): String? {
        val parts = mutableListOf<String>()
        if (redactionCount > 0) {
            val labels = maskedCategories
                .filter { it != SensitiveDataCategory.HEALTH_SENSITIVITY }
                .joinToString(", ") { it.turkishLabel }
            parts.add(
                "Gizlilik Kalkanı: Yapay zekâya gönderilmeden önce $redactionCount hassas veri alanı ($labels) cihazda maskelendi."
            )
        }
        if (containsHealthSensitivity) {
            parts.add(
                "Uyarı: Belgede sağlık verisi içerebilecek ifadeler tespit edildi; hassas tıbbi kayıtları haricî yapay zekâya göndermeden önce kontrol etmeniz önerilir."
            )
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }
}

object PrivacyShieldSanitizer {

    private val PEM_PRIVATE_KEY_REGEX = Regex(
        """-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----""",
        RegexOption.IGNORE_CASE
    )
    private val GOOGLE_API_KEY_REGEX = Regex("""\bAIza[0-9A-Za-z\-_]{35}\b""")
    private val PREFIX_SECRET_KEY_REGEX = Regex("""\b(?:sk|pk|rk|ghp|gho|xoxb|xoxp)-[0-9A-Za-z\-_]{16,}\b""")
    private val BEARER_TOKEN_REGEX = Regex("""\bBearer\s+[A-Za-z0-9\-._~+/]+=*\b""", RegexOption.IGNORE_CASE)
    private val JWT_REGEX = Regex("""\beyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b""")
    private val KEY_VALUE_SECRET_REGEX = Regex(
        """(?i)\b(api[_-]?key|secret[_-]?key|access[_-]?token|refresh[_-]?token|private[_-]?key|password|parola|sifre|şifre)\s*[:=]\s*([^\s,;'"\n]{6,})"""
    )

    private val TR_IBAN_REGEX = Regex(
        """(?i)\bTR\d{2}(?:[\s-]?\d{4}){5}[\s-]?\d{2}\b"""
    )
    private val INTL_IBAN_REGEX = Regex(
        """(?i)\b[A-Z]{2}\d{2}(?:[\s-]?[A-Z0-9]{4}){3,7}(?:[\s-]?[A-Z0-9]{1,4})?\b"""
    )

    private val EMAIL_REGEX = Regex(
        """\b[A-Za-z0-9._%+\-]{1,64}@[A-Za-z0-9.\-]{1,253}\.[A-Za-z]{2,24}\b"""
    )

    // 13-19 haneli olası kart numarası (Luhn doğrulaması ile yanlış pozitifler elenir)
    private val CARD_CANDIDATE_REGEX = Regex(
        """(?<!\d)(?:\d[ \-]?){13,19}(?!\d)"""
    )

    // Bağlam etiketli T.C. Kimlik No (OCR kaynaklı tek hane bozulmalarında dahi koruma sağlar)
    private val LABELED_TCKN_REGEX = Regex(
        """(?i)(\b(?:T\.?\s*C\.?\s*(?:Kimlik\s*)?(?:No|Numaras[ıi])?|TCKN)\s*[:#-]?\s*)(\d{11})\b"""
    )
    // Etiketsiz 11 haneli sayı (resmî TCKN mod-10 algoritması ile doğrulanır)
    private val STANDALONE_11_DIGITS_REGEX = Regex("""(?<!\d)([1-9]\d{10})(?!\d)""")

    // Türkiye cep / sabit telefon numaraları ve uluslararası +ülke kodu biçimi
    private val TR_PHONE_REGEX = Regex(
        """(?<!\d)(?:(?:\+90|0090)[\s\-]?|0)\(?[2-5]\d{2}\)?[\s\-]?\d{3}[\s\-]?\d{2}[\s\-]?\d{2}(?!\d)"""
    )
    private val INTL_PHONE_REGEX = Regex(
        """(?<!\d)\+[1-9]\d{1,2}[\s\-]?\(?\d{2,4}\)?[\s\-]?\d{3,4}[\s\-]?\d{2,4}(?!\d)"""
    )

    private val LABELED_PASSPORT_OR_ID_REGEX = Regex(
        """(?i)(\b(?:Pasaport\s*(?:No|Numaras[ıi])?|Passport\s*(?:No|Number)?|Kimlik\s*Seri\s*(?:No)?|Seri\s*No)\s*[:#-]?\s*)([A-Z]\d{2}[A-Z0-9]\d{5,6}|[A-Z]{1,2}\d{6,8})\b"""
    )

    private val LABELED_TAX_ID_REGEX = Regex(
        """(?i)(\b(?:VKN|Vergi\s*(?:Kimlik\s*)?(?:No|Numaras[ıi])?|Mersis\s*(?:No)?)\s*[:#-]?\s*)(\d{10,16})\b"""
    )

    // Türkiye standart adres kalıbı (Mahalle + Cadde/Sokak/Bulvar + No/Daire)
    private val TR_ADDRESS_REGEX = Regex(
        """(?i)\b[\p{L}0-9.\- ]{2,40}\s+(?:Mah\.|Mahallesi)\s+[\p{L}0-9.,\-/ ]{3,75}?(?:Cad\.|Caddesi|Sok\.|Soka[ğg][ıi]|Sk\.|Bulvar[ıi]|Blv\.)[\p{L}0-9.,\-/: ]{1,55}?(?:No\s*[:.]?\s*\d+[\p{L}0-9/\-]*)(?:\s+(?:Kat|Daire|D)\s*[:.]?\s*\d+[\p{L}0-9/\-]*){0,2}"""
    )

    private val HEALTH_SIGNAL_REGEX = Regex(
        """(?i)\b(epikriz|tan[ıi]\s*kodu|icd-?10|kan\s*grubu|patoloji\s*raporu|ameliyat\s*notu|re[çc]ete\s*no|psikiyatri|onkoloji|kemoterapi|hiv\s*pozitif|hepatit\s*[bc]|hemoglobin|tahlil\s*sonucu|muayene\s*bulgular[ıi]|kronik\s*hastal[ıi]k)\b"""
    )

    fun sanitize(input: String): PrivacyShieldResult {
        if (input.isBlank()) {
            return PrivacyShieldResult(
                sanitizedText = input,
                redactionCount = 0,
                maskedCategories = emptySet(),
                containsHealthSensitivity = false
            )
        }

        var current = input
        var totalRedactions = 0
        val categories = linkedSetOf<SensitiveDataCategory>()

        fun replaceRegex(regex: Regex, category: SensitiveDataCategory) {
            var count = 0
            current = regex.replace(current) {
                count += 1
                category.placeholder
            }
            if (count > 0) {
                totalRedactions += count
                categories.add(category)
            }
        }

        // 1. Gizli anahtarlar, tokenlar ve kimlik bilgileri
        replaceRegex(PEM_PRIVATE_KEY_REGEX, SensitiveDataCategory.SECRET)
        replaceRegex(GOOGLE_API_KEY_REGEX, SensitiveDataCategory.SECRET)
        replaceRegex(PREFIX_SECRET_KEY_REGEX, SensitiveDataCategory.SECRET)
        replaceRegex(BEARER_TOKEN_REGEX, SensitiveDataCategory.SECRET)
        replaceRegex(JWT_REGEX, SensitiveDataCategory.SECRET)
        run {
            var count = 0
            current = KEY_VALUE_SECRET_REGEX.replace(current) { match ->
                val value = match.groupValues[2]
                if (value.startsWith("[MASKED_")) {
                    match.value
                } else {
                    count += 1
                    "${match.groupValues[1]}=${SensitiveDataCategory.SECRET.placeholder}"
                }
            }
            if (count > 0) {
                totalRedactions += count
                categories.add(SensitiveDataCategory.SECRET)
            }
        }

        // 2. IBAN (TR ve uluslararası MOD-97 doğrulamalı)
        replaceRegex(TR_IBAN_REGEX, SensitiveDataCategory.IBAN)
        run {
            var count = 0
            current = INTL_IBAN_REGEX.replace(current) { match ->
                val compact = match.value.replace(Regex("[\\s-]"), "").uppercase()
                if (compact.length in 15..34 && isValidIbanMod97(compact)) {
                    count += 1
                    SensitiveDataCategory.IBAN.placeholder
                } else {
                    match.value
                }
            }
            if (count > 0) {
                totalRedactions += count
                categories.add(SensitiveDataCategory.IBAN)
            }
        }

        // 3. E-posta adresleri
        replaceRegex(EMAIL_REGEX, SensitiveDataCategory.EMAIL)

        // 4. Banka / kredi kartı numaraları (Luhn doğrulamalı)
        run {
            var count = 0
            current = CARD_CANDIDATE_REGEX.replace(current) { match ->
                val digits = match.value.filter { it.isDigit() }
                if (digits.length in 13..19 && isValidLuhn(digits)) {
                    count += 1
                    SensitiveDataCategory.CARD_NUMBER.placeholder
                } else {
                    match.value
                }
            }
            if (count > 0) {
                totalRedactions += count
                categories.add(SensitiveDataCategory.CARD_NUMBER)
            }
        }

        // 5. T.C. Kimlik Numarası (bağlam etiketli + resmî mod-10 checksum doğrulamalı)
        run {
            var count = 0
            current = LABELED_TCKN_REGEX.replace(current) { match ->
                count += 1
                "${match.groupValues[1]}${SensitiveDataCategory.TCKN.placeholder}"
            }
            current = STANDALONE_11_DIGITS_REGEX.replace(current) { match ->
                val digits = match.groupValues[1]
                if (isValidTurkishIdNumber(digits)) {
                    count += 1
                    SensitiveDataCategory.TCKN.placeholder
                } else {
                    match.value
                }
            }
            if (count > 0) {
                totalRedactions += count
                categories.add(SensitiveDataCategory.TCKN)
            }
        }

        // 6. Telefon numaraları
        replaceRegex(TR_PHONE_REGEX, SensitiveDataCategory.PHONE)
        replaceRegex(INTL_PHONE_REGEX, SensitiveDataCategory.PHONE)

        // 7. Pasaport ve kimlik seri numaraları (bağlam etiketli)
        run {
            var count = 0
            current = LABELED_PASSPORT_OR_ID_REGEX.replace(current) { match ->
                count += 1
                "${match.groupValues[1]}${SensitiveDataCategory.PASSPORT_OR_ID.placeholder}"
            }
            if (count > 0) {
                totalRedactions += count
                categories.add(SensitiveDataCategory.PASSPORT_OR_ID)
            }
        }

        // 8. Vergi / Mersis numaraları (bağlam etiketli)
        run {
            var count = 0
            current = LABELED_TAX_ID_REGEX.replace(current) { match ->
                count += 1
                "${match.groupValues[1]}${SensitiveDataCategory.TAX_ID.placeholder}"
            }
            if (count > 0) {
                totalRedactions += count
                categories.add(SensitiveDataCategory.TAX_ID)
            }
        }

        // 9. Açık adres kalıpları (sezgisel Türkiye adres biçimi)
        replaceRegex(TR_ADDRESS_REGEX, SensitiveDataCategory.ADDRESS)

        // 10. Sağlık verisi sinyali (uyarı üretir; tıbbi metnin okunabilirliğini bozmadan farkındalık sağlar)
        val hasHealthSignal = HEALTH_SIGNAL_REGEX.containsMatchIn(current)
        if (hasHealthSignal) {
            categories.add(SensitiveDataCategory.HEALTH_SENSITIVITY)
        }

        return PrivacyShieldResult(
            sanitizedText = current,
            redactionCount = totalRedactions,
            maskedCategories = categories,
            containsHealthSensitivity = hasHealthSignal
        )
    }

    internal fun isValidTurkishIdNumber(digits: String): Boolean {
        if (digits.length != 11 || digits[0] == '0' || !digits.all { it.isDigit() }) return false
        val d = IntArray(11) { digits[it] - '0' }
        val oddSum = d[0] + d[2] + d[4] + d[6] + d[8]
        val evenSum = d[1] + d[3] + d[5] + d[7]
        val tenth = ((oddSum * 7) - evenSum).mod(10)
        if (tenth != d[9]) return false
        val firstTenSum = (0..9).sumOf { d[it] }
        return firstTenSum % 10 == d[10]
    }

    internal fun isValidLuhn(digits: String): Boolean {
        if (digits.length !in 13..19 || !digits.all { it.isDigit() }) return false
        var sum = 0
        var doubleNext = false
        for (i in digits.length - 1 downTo 0) {
            var n = digits[i] - '0'
            if (doubleNext) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            doubleNext = !doubleNext
        }
        return sum % 10 == 0
    }

    internal fun isValidIbanMod97(compactUpper: String): Boolean {
        if (compactUpper.length !in 15..34) return false
        if (!compactUpper[0].isLetter() || !compactUpper[1].isLetter()) return false
        if (!compactUpper[2].isDigit() || !compactUpper[3].isDigit()) return false
        val rearranged = compactUpper.substring(4) + compactUpper.substring(0, 4)
        var remainder = 0
        for (ch in rearranged) {
            when {
                ch.isDigit() -> remainder = (remainder * 10 + (ch - '0')) % 97
                ch in 'A'..'Z' -> {
                    val v = ch - 'A' + 10
                    remainder = (remainder * 100 + v) % 97
                }
                else -> return false
            }
        }
        return remainder == 1
    }
}
