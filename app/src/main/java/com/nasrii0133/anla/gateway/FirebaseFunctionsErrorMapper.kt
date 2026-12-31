package com.nasrii0133.anla.gateway

import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.TimeoutCancellationException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Cloud Functions callable hatalarını, ağ/zaman aşımı istisnalarını ve sunucu
 * `HttpsError.details.gatewayCode` kodlarını kullanıcıya güvenli Türkçe [GatewayError]
 * modellerine dönüştürür.
 *
 * Gizlilik ve güvenlik kuralı:
 * - Ham istisna yığın izi, URL, token, anahtar veya iç sunucu yolu kullanıcı mesajına aktarılmaz.
 */
object FirebaseFunctionsErrorMapper {

    fun map(throwable: Throwable): GatewayError {
        if (throwable is GatewayCallException) {
            return throwable.error
        }

        if (throwable is AppCheckPreflightException) {
            return throwable.gatewayError
        }

        if (throwable is TimeoutCancellationException || hasCause<SocketTimeoutException>(throwable)) {
            return GatewayError(
                category = GatewayErrorCategory.TIMEOUT,
                userMessage = "Sunucu yanıt süresi aşıldı. Çift işlem oluşmaması için lütfen kısa bir süre sonra tekrar dene.",
                retryable = false,
                isAmbiguousTimeout = true
            )
        }

        if (throwable is FirebaseFunctionsException) {
            return mapFunctionsException(throwable)
        }

        if (hasCause<SSLException>(throwable)) {
            return GatewayError(
                category = GatewayErrorCategory.NETWORK_OFFLINE,
                userMessage = "Güvenli bağlantı kurulamadı. Cihaz tarih/saat ve ağ ayarlarını kontrol edip tekrar dene.",
                retryable = false
            )
        }

        if (hasCause<UnknownHostException>(throwable) ||
            hasCause<ConnectException>(throwable) ||
            hasCause<IOException>(throwable)
        ) {
            return GatewayError(
                category = GatewayErrorCategory.NETWORK_OFFLINE,
                userMessage = "İnternet bağlantısı kurulamadı. Bağlantını kontrol edip tekrar dene.",
                retryable = false
            )
        }

        return GatewayError(
            category = GatewayErrorCategory.UNKNOWN,
            userMessage = "Sunucu ile iletişim kurulurken beklenmeyen bir hata oluştu.",
            retryable = false
        )
    }

    internal fun mapStructuredError(
        functionsCodeName: String?,
        rawMessage: String?,
        details: Any?,
        cause: Throwable? = null
    ): GatewayError {
        if (cause != null) {
            if (hasCause<SocketTimeoutException>(cause)) {
                return GatewayError(
                    category = GatewayErrorCategory.TIMEOUT,
                    userMessage = "Sunucu yanıt süresi aşıldı. Çift işlem oluşmaması için lütfen kısa bir süre sonra tekrar dene.",
                    retryable = false,
                    isAmbiguousTimeout = true
                )
            }
            if (hasCause<UnknownHostException>(cause) ||
                hasCause<ConnectException>(cause) ||
                hasCause<SSLException>(cause) ||
                hasCause<IOException>(cause)
            ) {
                return GatewayError(
                    category = GatewayErrorCategory.NETWORK_OFFLINE,
                    userMessage = "İnternet bağlantısı kurulamadı. Bağlantını kontrol edip tekrar dene.",
                    retryable = false
                )
            }
        }

        val detailsMap = details as? Map<*, *>
        val gatewayCode = (detailsMap?.get("gatewayCode") as? String)?.trim()?.uppercase()
        val detailRetryable = detailsMap?.get("retryable") as? Boolean
        val retryAfterSeconds = (detailsMap?.get("retryAfterSeconds") as? Number)?.toInt()

        if (!gatewayCode.isNullOrEmpty()) {
            val category = mapServerGatewayCode(gatewayCode)
            val isTimeout = category == GatewayErrorCategory.TIMEOUT
            return GatewayError(
                category = category,
                userMessage = sanitizeServerMessage(rawMessage) ?: defaultMessageFor(category),
                retryable = if (isTimeout) false else (detailRetryable ?: defaultRetryableFor(category)),
                retryAfterSeconds = retryAfterSeconds,
                isAmbiguousTimeout = isTimeout
            )
        }

        val category = mapFunctionsCodeName(functionsCodeName, rawMessage)
        val isTimeout = category == GatewayErrorCategory.TIMEOUT
        return GatewayError(
            category = category,
            userMessage = defaultMessageFor(category),
            retryable = if (isTimeout) false else defaultRetryableFor(category),
            retryAfterSeconds = retryAfterSeconds,
            isAmbiguousTimeout = isTimeout
        )
    }

    private fun mapFunctionsException(exception: FirebaseFunctionsException): GatewayError {
        return mapStructuredError(
            functionsCodeName = exception.code.name,
            rawMessage = exception.message,
            details = exception.details,
            cause = exception.cause
        )
    }

    private fun mapServerGatewayCode(code: String): GatewayErrorCategory = when (code) {
        "UNAUTHENTICATED" -> GatewayErrorCategory.UNAUTHENTICATED
        "ACCOUNT_DELETED" -> GatewayErrorCategory.ACCOUNT_DELETED
        "REQUIRES_RECENT_LOGIN" -> GatewayErrorCategory.REQUIRES_RECENT_LOGIN
        "EMAIL_VERIFICATION_REQUIRED" -> GatewayErrorCategory.EMAIL_VERIFICATION_REQUIRED
        "APP_CHECK_FAILED" -> GatewayErrorCategory.APP_CHECK_FAILED
        "INVALID_REQUEST" -> GatewayErrorCategory.INVALID_REQUEST
        "PAGE_LIMIT_EXCEEDED" -> GatewayErrorCategory.PAGE_LIMIT_EXCEEDED
        "QUOTA_EXHAUSTED" -> GatewayErrorCategory.QUOTA_EXHAUSTED
        "FEATURE_RIGHT_EXHAUSTED" -> GatewayErrorCategory.FEATURE_RIGHT_EXHAUSTED
        "RATE_LIMITED" -> GatewayErrorCategory.RATE_LIMITED
        "TOKEN_BUDGET_EXCEEDED" -> GatewayErrorCategory.TOKEN_BUDGET_EXCEEDED
        "GLOBAL_LIMIT_EXCEEDED" -> GatewayErrorCategory.GLOBAL_LIMIT_EXCEEDED
        "KILL_SWITCH_ACTIVE" -> GatewayErrorCategory.KILL_SWITCH_ACTIVE
        "IDEMPOTENCY_CONFLICT" -> GatewayErrorCategory.IDEMPOTENCY_CONFLICT
        "OPERATION_IN_PROGRESS" -> GatewayErrorCategory.OPERATION_IN_PROGRESS
        "PURCHASE_TOKEN_OWNERSHIP_CONFLICT" -> GatewayErrorCategory.PURCHASE_TOKEN_OWNERSHIP_CONFLICT
        "BILLING_VERIFICATION_FAILED" -> GatewayErrorCategory.BILLING_VERIFICATION_FAILED
        "BILLING_PROVIDER_UNCONFIGURED" -> GatewayErrorCategory.BILLING_PROVIDER_UNCONFIGURED
        "PROVIDER_UNAVAILABLE" -> GatewayErrorCategory.PROVIDER_UNAVAILABLE
        "PROVIDER_TIMEOUT" -> GatewayErrorCategory.TIMEOUT
        "SAFETY_BLOCKED" -> GatewayErrorCategory.SAFETY_BLOCKED
        else -> GatewayErrorCategory.UNKNOWN
    }

    private fun mapFunctionsCodeName(codeName: String?, rawMessage: String?): GatewayErrorCategory {
        val msgLower = rawMessage.orEmpty().lowercase()
        return when (codeName?.uppercase()) {
            "UNAUTHENTICATED" -> {
                if (msgLower.contains("app check") || msgLower.contains("appcheck")) {
                    GatewayErrorCategory.APP_CHECK_FAILED
                } else {
                    GatewayErrorCategory.UNAUTHENTICATED
                }
            }
            "PERMISSION_DENIED" -> GatewayErrorCategory.APP_CHECK_FAILED
            "INVALID_ARGUMENT" -> GatewayErrorCategory.INVALID_REQUEST
            "RESOURCE_EXHAUSTED" -> GatewayErrorCategory.RATE_LIMITED
            "FAILED_PRECONDITION" -> GatewayErrorCategory.KILL_SWITCH_ACTIVE
            "ALREADY_EXISTS" -> GatewayErrorCategory.IDEMPOTENCY_CONFLICT
            "ABORTED" -> GatewayErrorCategory.OPERATION_IN_PROGRESS
            "DEADLINE_EXCEEDED" -> GatewayErrorCategory.TIMEOUT
            "UNAVAILABLE" -> GatewayErrorCategory.PROVIDER_UNAVAILABLE
            "CANCELLED" -> GatewayErrorCategory.CANCELLED
            else -> GatewayErrorCategory.UNKNOWN
        }
    }

    private fun defaultRetryableFor(category: GatewayErrorCategory): Boolean =
        category == GatewayErrorCategory.PROVIDER_UNAVAILABLE

    private fun defaultMessageFor(category: GatewayErrorCategory): String = when (category) {
        GatewayErrorCategory.UNAUTHENTICATED ->
            "Bu işlem için doğrulanmış bir oturum veya uygulama doğrulaması gereklidir."
        GatewayErrorCategory.ACCOUNT_DELETED ->
            "Bu hesap silindiği için işlem gerçekleştirilemez."
        GatewayErrorCategory.REQUIRES_RECENT_LOGIN ->
            "Güvenliğiniz için hesabınızı silmeden önce kimliğinizi yeniden doğrulamanız gerekir."
        GatewayErrorCategory.EMAIL_VERIFICATION_REQUIRED ->
            "Ücretsiz tarama hakkınızı kullanmak için önce e-posta adresinizi doğrulamanız gerekir."
        GatewayErrorCategory.APP_CHECK_FAILED ->
            "Uygulama bütünlüğü (App Check) doğrulanamadı. Lütfen uygulamayı Google Play üzerinden güncelleyip tekrar dene."
        GatewayErrorCategory.INVALID_REQUEST ->
            "Gönderilen istek geçersiz veya sunucu metin sınırını aşıyor."
        GatewayErrorCategory.PAGE_LIMIT_EXCEEDED ->
            "Seçilen belge mevcut planınızın tek belge sayfa sınırını aşıyor."
        GatewayErrorCategory.QUOTA_EXHAUSTED ->
            "Ücretsiz plandaki 5 benzersiz belge tarama hakkın doldu. Mevcut belgelerinin kullanılmamış özelliklerini kullanmaya devam edebilirsin."
        GatewayErrorCategory.FEATURE_RIGHT_EXHAUSTED ->
            "Bu belge için ilgili özellik hakkı (1/1) daha önce kullanıldı."
        GatewayErrorCategory.RATE_LIMITED ->
            "Kısa sürede çok fazla istek gönderildi. Lütfen biraz bekleyip tekrar dene."
        GatewayErrorCategory.TOKEN_BUDGET_EXCEEDED ->
            "Günlük yapay zekâ kullanım bütçene ulaştın."
        GatewayErrorCategory.GLOBAL_LIMIT_EXCEEDED ->
            "Sistem günlük yapay zekâ kapasitesine ulaştı. Lütfen daha sonra tekrar dene."
        GatewayErrorCategory.KILL_SWITCH_ACTIVE ->
            "Yapay zekâ sunucu servisi şu anda geçici olarak kapalı veya bakım modundadır."
        GatewayErrorCategory.IDEMPOTENCY_CONFLICT ->
            "Bu işlem kimliği daha önce kullanıldı. Lütfen yeni bir işlem başlat."
        GatewayErrorCategory.OPERATION_IN_PROGRESS ->
            "Bu analiz isteği zaten işleniyor. Lütfen tamamlanmasını bekle."
        GatewayErrorCategory.PURCHASE_TOKEN_OWNERSHIP_CONFLICT ->
            "Bu abonelik farklı bir ANLA hesabıyla ilişkilendirilmiş olabilir."
        GatewayErrorCategory.BILLING_VERIFICATION_FAILED ->
            "Abonelik bilgilerinizi şu anda doğrulayamıyoruz. Lütfen tekrar deneyin."
        GatewayErrorCategory.BILLING_PROVIDER_UNCONFIGURED ->
            "Abonelik bilgilerinizi şu anda doğrulayamıyoruz. Lütfen tekrar deneyin."
        GatewayErrorCategory.PROVIDER_UNAVAILABLE ->
            "Sunucu geçici olarak yanıt veremiyor. Lütfen biraz sonra tekrar dene."
        GatewayErrorCategory.TIMEOUT ->
            "Sunucu yanıt süresi aşıldı. Lütfen kısa bir süre sonra tekrar dene."
        GatewayErrorCategory.NETWORK_OFFLINE ->
            "İnternet bağlantısı kurulamadı. Bağlantını kontrol edip tekrar dene."
        GatewayErrorCategory.SAFETY_BLOCKED ->
            "Belge içeriği güvenlik politikaları nedeniyle analiz edilemedi."
        GatewayErrorCategory.CANCELLED ->
            "İşlem iptal edildi."
        GatewayErrorCategory.UNKNOWN ->
            "Sunucu işlemi tamamlanamadı. Lütfen daha sonra tekrar dene."
    }

    private fun sanitizeServerMessage(rawMessage: String?): String? {
        val clean = rawMessage?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val lower = clean.lowercase()
        val unsafeMarkers = listOf(
            "http://",
            "https://",
            "at ",
            "exception",
            "stack",
            "/workspace",
            "node_modules",
            "gserviceaccount",
            "bearer ",
            "aiza",
            "sunucu doğrulama yetkisi",
            "sunucu erişim yetkisi",
            "sunucu abonelik doğrulama izni",
            "androidpublisher"
        )
        if (clean.length > 220 || unsafeMarkers.any { lower.contains(it) }) {
            return null
        }
        return clean
    }

    private inline fun <reified T : Throwable> hasCause(throwable: Throwable): Boolean {
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 10) {
            if (current is T) return true
            current = current.cause
            depth += 1
        }
        return false
    }
}
