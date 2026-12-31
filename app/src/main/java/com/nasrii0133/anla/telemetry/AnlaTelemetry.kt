package com.nasrii0133.anla.telemetry

import java.util.Collections

/**
 * ANLA gizlilik dostu, sıfır ek ücretli istemci telemetri katmanı.
 *
 * Güvenlik kuralları:
 * - Yalnızca izinli (allowlist) olay adları ve sabit sayısal/enum parametre anahtarları kabul edilir.
 * - Belge içeriği, OCR metni, dosya adı, e-posta, UID, satın alma tokenı, IBAN veya
 *   kişisel bilgi içeren hiçbir değer kaydedilmez ve dışa aktarılmaz.
 * - Dış ağ çağrısı veya ücretli SDK bağımlılığı oluşturmaz; ileride onaylı gizlilik uyumlu
 *   bir arka uca bağlanmak üzere değiştirilebilir `AnlaTelemetrySink` arabirimi sunar.
 */
enum class AnlaTelemetryEvent(val eventName: String) {
    APP_OPENED("app_opened"),
    DOCUMENT_SCAN_STARTED("document_scan_started"),
    DOCUMENT_SCAN_COMPLETED("document_scan_completed"),
    DOCUMENT_SCAN_FAILED("document_scan_failed"),
    OCR_COMPLETED("ocr_completed"),
    AI_ANALYSIS_STARTED("ai_analysis_started"),
    AI_ANALYSIS_COMPLETED("ai_analysis_completed"),
    AI_ANALYSIS_FAILED("ai_analysis_failed"),
    AI_ANALYSIS_REJECTED("ai_analysis_rejected"),
    QUOTA_EXHAUSTED("quota_exhausted"),
    GUEST_LOGIN_REQUESTED("guest_login_requested"),
    SUBSCRIPTION_SCREEN_OPENED("subscription_screen_opened"),
    PURCHASE_STARTED("purchase_started"),
    PURCHASE_VERIFIED("purchase_verified"),
    PURCHASE_FAILED("purchase_failed")
}

data class SanitizedTelemetryEvent(
    val name: String,
    val timestampMs: Long,
    val params: Map<String, Any>
)

fun interface AnlaTelemetrySink {
    fun onEvent(event: SanitizedTelemetryEvent)
}

object AnlaTelemetry {
    private const val MAX_RING_BUFFER_SIZE = 200
    private const val MAX_STRING_VALUE_LEN = 48

    private val ALLOWED_PARAM_KEYS: Set<String> = setOf(
        "source",
        "documentType",
        "extractionMethod",
        "selectedScript",
        "planTier",
        "operationType",
        "errorType",
        "reason",
        "productId",
        "durationMs",
        "pageCount",
        "chunkCount",
        "isSignedIn",
        "isRetry"
    )

    private val FORBIDDEN_KEY_REGEX = Regex(
        "(text|content|document|ocr|prompt|email|mail|uid|user|token|secret|key|password|phone|iban|tckn|name|uri|path|file)",
        RegexOption.IGNORE_CASE
    )
    private val EMAIL_LIKE_REGEX = Regex("\\S+@\\S+\\.\\S+")
    private val LONG_DIGIT_RUN_REGEX = Regex("\\d{10,}")

    private val ringBuffer: MutableList<SanitizedTelemetryEvent> =
        Collections.synchronizedList(ArrayList(MAX_RING_BUFFER_SIZE))

    @Volatile
    private var customSink: AnlaTelemetrySink? = null

    fun setSinkForTesting(sink: AnlaTelemetrySink?) {
        customSink = sink
    }

    fun clearBufferForTesting() {
        synchronized(ringBuffer) {
            ringBuffer.clear()
        }
    }

    fun recentEventsSnapshot(): List<SanitizedTelemetryEvent> {
        synchronized(ringBuffer) {
            return ringBuffer.toList()
        }
    }

    fun sanitizeParams(rawParams: Map<String, Any?>): Map<String, Any> {
        if (rawParams.isEmpty()) return emptyMap()
        val safe = LinkedHashMap<String, Any>()
        for ((key, value) in rawParams) {
            if (value == null) continue
            if (key !in ALLOWED_PARAM_KEYS || FORBIDDEN_KEY_REGEX.containsMatchIn(key)) continue
            when (value) {
                is Boolean -> safe[key] = value
                is Int -> safe[key] = value
                is Long -> safe[key] = value
                is Double -> if (value.isFinite()) safe[key] = value
                is String -> {
                    val trimmed = value.trim()
                    if (
                        trimmed.isNotEmpty() &&
                        trimmed.length <= MAX_STRING_VALUE_LEN &&
                        !EMAIL_LIKE_REGEX.containsMatchIn(trimmed) &&
                        !LONG_DIGIT_RUN_REGEX.containsMatchIn(trimmed)
                    ) {
                        safe[key] = trimmed
                    }
                }
            }
        }
        return safe
    }

    fun record(
        event: AnlaTelemetryEvent,
        params: Map<String, Any?> = emptyMap(),
        nowMs: Long = System.currentTimeMillis()
    ): SanitizedTelemetryEvent {
        val sanitized = SanitizedTelemetryEvent(
            name = event.eventName,
            timestampMs = nowMs,
            params = sanitizeParams(params)
        )
        synchronized(ringBuffer) {
            if (ringBuffer.size >= MAX_RING_BUFFER_SIZE) {
                ringBuffer.removeAt(0)
            }
            ringBuffer.add(sanitized)
        }
        try {
            customSink?.onEvent(sanitized)
        } catch (_: Exception) {
            // Telemetri hatası asla kullanıcı akışını bozmamalıdır.
        }
        return sanitized
    }
}
