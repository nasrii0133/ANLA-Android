package com.nasrii0133.anla.gateway

import com.google.firebase.appcheck.FirebaseAppCheck
import com.nasrii0133.anla.security.AppCheckProviderInstaller
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Firebase App Check token ön kontrolü.
 *
 * Firebase Functions Android SDK (`FirebaseContextProvider`), App Check token üretimi başarısız
 * olduğunda çağrıyı durdurmak yerine sunucuya sahte/yer tutucu (`DUMMY_TOKEN`) gönderir; bu durum
 * Cloud Functions v2 üzerinde `app-check/invalid-argument` ("Decoding App Check token failed") ve
 * istemcide yanıltıcı `UNAUTHENTICATED` hatasına yol açar.
 *
 * Bu ön kontrol, üretim callable çağrısından önce geçerli bir JWT App Check tokenının gerçekten
 * üretilebildiğini doğrular (başarılı olduğunda token Firebase SDK önbelleğinde tutulduğundan
 * hemen ardından yapılan Functions çağrısı ek Play Integrity isteği yapmadan aynı tokenı kullanır).
 * Ham token değeri ASLA loglanmaz, saklanmaz veya kullanıcı arayüzüne aktarılmaz.
 */
interface AppCheckTokenPreflight {
    suspend fun verifyReady(forceRefresh: Boolean = false)
}

enum class AppCheckFailureReason {
    PROVIDER_NOT_INSTALLED,
    RETRY_BACKOFF_ACTIVE,
    ATTESTATION_REJECTED_403,
    API_REQUEST_ERROR_4XX,
    PLAY_INTEGRITY_ERROR,
    INVALID_TOKEN_FORMAT,
    NETWORK_ERROR,
    TIMEOUT,
    UNKNOWN
}

class AppCheckPreflightException(
    val reason: AppCheckFailureReason,
    val diagnosticCode: String,
    val gatewayError: GatewayError
) : Exception("App Check preflight failed ($diagnosticCode)")

object AppCheckTokenFormatValidator {
    private val JWT_SEGMENT_REGEX = Regex("^[A-Za-z0-9_-]+$")

    /**
     * Ham tokenı loglamadan yalnızca 3 parçalı JWT yapısında olduğunu doğrular.
     * Firebase SDK'nın hata durumunda ürettiği noktasız `DUMMY_TOKEN` değerini reddeder.
     */
    fun isStructurallyValidJwt(token: String?): Boolean {
        val clean = token?.trim() ?: return false
        if (clean.length < 20) return false
        val parts = clean.split('.')
        if (parts.size != 3) return false
        return parts.all { part -> part.isNotEmpty() && JWT_SEGMENT_REGEX.matches(part) }
    }
}

object AppCheckErrorClassifier {
    private val HTTP_CODE_REGEX = Regex("""\bcode\s*[:=]\s*(\d{3})\b""", RegexOption.IGNORE_CASE)
    private val INTEGRITY_CODE_REGEX = Regex("""Integrity API error\s*\(\s*(-?\d+)\s*\)""", RegexOption.IGNORE_CASE)

    fun classify(throwable: Throwable): AppCheckPreflightException {
        if (throwable is AppCheckPreflightException) {
            return throwable
        }

        if (throwable is TimeoutCancellationException || hasCause<SocketTimeoutException>(throwable)) {
            val diag = "APP_CHECK_TIMEOUT"
            return AppCheckPreflightException(
                reason = AppCheckFailureReason.TIMEOUT,
                diagnosticCode = diag,
                gatewayError = GatewayError(
                    category = GatewayErrorCategory.TIMEOUT,
                    userMessage = "Uygulama bütünlüğü doğrulaması (App Check) zaman aşımına uğradı. Lütfen tekrar dene. [$diag]",
                    retryable = false,
                    isAmbiguousTimeout = true
                )
            )
        }

        if (hasCause<SSLException>(throwable) ||
            hasCause<UnknownHostException>(throwable) ||
            hasCause<ConnectException>(throwable) ||
            hasCause<IOException>(throwable)
        ) {
            val diag = "APP_CHECK_NETWORK_OFFLINE"
            return AppCheckPreflightException(
                reason = AppCheckFailureReason.NETWORK_ERROR,
                diagnosticCode = diag,
                gatewayError = GatewayError(
                    category = GatewayErrorCategory.NETWORK_OFFLINE,
                    userMessage = "App Check doğrulaması için ağ bağlantısı kurulamadı. İnternet bağlantını kontrol edip tekrar dene. [$diag]",
                    retryable = false
                )
            )
        }

        val combinedMessages = collectMessages(throwable)
        val combinedLower = combinedMessages.lowercase()

        if (combinedLower.contains("no appcheckprovider installed")) {
            val diag = "APP_CHECK_PROVIDER_NOT_INSTALLED"
            return AppCheckPreflightException(
                reason = AppCheckFailureReason.PROVIDER_NOT_INSTALLED,
                diagnosticCode = diag,
                gatewayError = GatewayError(
                    category = GatewayErrorCategory.APP_CHECK_FAILED,
                    userMessage = "App Check sağlayıcısı bu oturumda başlatılamadı. Uygulamayı kapatıp yeniden aç. [$diag]",
                    retryable = false
                )
            )
        }

        if (combinedLower.contains("too many attempts")) {
            val diag = "APP_CHECK_RETRY_BACKOFF_ACTIVE"
            return AppCheckPreflightException(
                reason = AppCheckFailureReason.RETRY_BACKOFF_ACTIVE,
                diagnosticCode = diag,
                gatewayError = GatewayError(
                    category = GatewayErrorCategory.APP_CHECK_FAILED,
                    userMessage = "App Check önceki hata nedeniyle geçici bekleme (backoff) kilidinde. Uygulamayı tamamen kapatıp (Durmaya Zorla) yeniden başlat. [$diag]",
                    retryable = false
                )
            )
        }

        val integrityErrorCode = extractPlayIntegrityErrorCode(throwable, combinedMessages)
        if (integrityErrorCode != null) {
            val label = playIntegrityErrorLabel(integrityErrorCode)
            val diag = "PLAY_INTEGRITY_${integrityErrorCode}_$label"
            return AppCheckPreflightException(
                reason = AppCheckFailureReason.PLAY_INTEGRITY_ERROR,
                diagnosticCode = diag,
                gatewayError = GatewayError(
                    category = GatewayErrorCategory.APP_CHECK_FAILED,
                    userMessage = playIntegrityUserGuidance(integrityErrorCode, diag),
                    retryable = integrityErrorCode == -3 || integrityErrorCode == -12 || integrityErrorCode == -17
                )
            )
        }

        val httpCode = HTTP_CODE_REGEX.find(combinedMessages)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (httpCode == 403 || combinedLower.contains("app attestation failed")) {
            val diag = "APP_CHECK_HTTP_403_ATTESTATION_FAILED"
            return AppCheckPreflightException(
                reason = AppCheckFailureReason.ATTESTATION_REJECTED_403,
                diagnosticCode = diag,
                gatewayError = GatewayError(
                    category = GatewayErrorCategory.APP_CHECK_FAILED,
                    userMessage = "Firebase App Check, Play Integrity kanıtını reddetti (HTTP 403). Google Play kurulumu, Play App Signing SHA-256 ve Play Integrity proje bağlantısını doğrula. [$diag]",
                    retryable = false
                )
            )
        }

        if (httpCode != null && httpCode in 400..499) {
            val diag = "APP_CHECK_HTTP_${httpCode}"
            return AppCheckPreflightException(
                reason = AppCheckFailureReason.API_REQUEST_ERROR_4XX,
                diagnosticCode = diag,
                gatewayError = GatewayError(
                    category = GatewayErrorCategory.APP_CHECK_FAILED,
                    userMessage = "Firebase App Check API isteği reddedildi (HTTP $httpCode). Uygulama ve proje yapılandırmasını doğrula. [$diag]",
                    retryable = false
                )
            )
        }

        val safeClassName = throwable.javaClass.simpleName
            .replace(Regex("[^A-Za-z0-9_]"), "")
            .take(40)
            .ifBlank { "Error" }
        val diag = "APP_CHECK_FAILED_$safeClassName"
        return AppCheckPreflightException(
            reason = AppCheckFailureReason.UNKNOWN,
            diagnosticCode = diag,
            gatewayError = GatewayError(
                category = GatewayErrorCategory.APP_CHECK_FAILED,
                userMessage = "Uygulama bütünlüğü (App Check) tokenı alınamadı. Lütfen uygulamayı Google Play üzerinden güncelleyip tekrar dene. [$diag]",
                retryable = false
            )
        )
    }

    private fun extractPlayIntegrityErrorCode(throwable: Throwable, combinedMessages: String): Int? {
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 10) {
            val className = current.javaClass.name
            if (className.contains("IntegrityServiceException") ||
                className.contains("StandardIntegrityException")
            ) {
                val reflected = runCatching {
                    val method = current.javaClass.getMethod("getErrorCode")
                    (method.invoke(current) as? Number)?.toInt()
                }.getOrNull()
                if (reflected != null && reflected != 0) {
                    return reflected
                }
            }
            current = current.cause
            depth += 1
        }
        return INTEGRITY_CODE_REGEX.find(combinedMessages)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    internal fun playIntegrityErrorLabel(code: Int): String = when (code) {
        -1 -> "API_NOT_AVAILABLE"
        -2 -> "PLAY_STORE_NOT_FOUND"
        -3 -> "NETWORK_ERROR"
        -4 -> "PLAY_STORE_ACCOUNT_NOT_FOUND"
        -5 -> "APP_NOT_INSTALLED"
        -6 -> "PLAY_SERVICES_NOT_FOUND"
        -7 -> "APP_UID_MISMATCH"
        -8 -> "TOO_MANY_REQUESTS"
        -9 -> "CANNOT_BIND_TO_SERVICE"
        -10 -> "NONCE_TOO_SHORT"
        -11 -> "NONCE_TOO_LONG"
        -12 -> "GOOGLE_SERVER_UNAVAILABLE"
        -13 -> "NONCE_IS_NOT_BASE64"
        -14 -> "PLAY_STORE_VERSION_OUTDATED"
        -15 -> "PLAY_SERVICES_VERSION_OUTDATED"
        -16 -> "CLOUD_PROJECT_NUMBER_IS_INVALID"
        -17 -> "CLIENT_TRANSIENT_ERROR"
        -100 -> "INTERNAL_ERROR"
        else -> "ERR"
    }

    private fun playIntegrityUserGuidance(code: Int, diag: String): String = when (code) {
        -2, -4, -5 ->
            "Google Play Store doğrulaması tamamlanamadı. Uygulamanın Google Play üzerinden yüklü olduğundan ve Play hesabının aktif olduğundan emin ol. [$diag]"
        -3, -12, -17 ->
            "Play Integrity servisine geçici olarak ulaşılamadı. Bağlantını kontrol edip kısa süre sonra tekrar dene. [$diag]"
        -6, -14, -15 ->
            "Google Play Store veya Google Play Hizmetleri güncel değil. Güncelleyip tekrar dene. [$diag]"
        -8 ->
            "Play Integrity günlük/anlık istek sınırına ulaşıldı. Daha sonra tekrar dene. [$diag]"
        -16 ->
            "Google Play Integrity bulut proje bağlantısı doğrulanamadı. Play Console ile Firebase proje numarası eşleşmesini kontrol et. [$diag]"
        else ->
            "Play Integrity cihaz/uygulama doğrulaması başarısız oldu. [$diag]"
    }

    private fun collectMessages(throwable: Throwable): String {
        val parts = mutableListOf<String>()
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 10) {
            current.message?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
            current = current.cause
            depth += 1
        }
        return parts.joinToString(" | ")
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

class FirebaseAppCheckTokenPreflight(
    private val timeoutMillis: Long = DEFAULT_PREFLIGHT_TIMEOUT_MS
) : AppCheckTokenPreflight {

    override suspend fun verifyReady(forceRefresh: Boolean) {
        withContext(Dispatchers.IO) {
            AppCheckProviderInstaller.ensureInstalled()
            val tokenValue = try {
                withTimeout(timeoutMillis) {
                    FirebaseAppCheck.getInstance().getAppCheckToken(forceRefresh).await().token
                }
            } catch (cancelled: CancellationException) {
                if (cancelled is TimeoutCancellationException) {
                    throw AppCheckErrorClassifier.classify(cancelled)
                }
                throw cancelled
            } catch (t: Throwable) {
                throw AppCheckErrorClassifier.classify(t)
            }

            if (!AppCheckTokenFormatValidator.isStructurallyValidJwt(tokenValue)) {
                val diag = "APP_CHECK_INVALID_TOKEN_FORMAT"
                throw AppCheckPreflightException(
                    reason = AppCheckFailureReason.INVALID_TOKEN_FORMAT,
                    diagnosticCode = diag,
                    gatewayError = GatewayError(
                        category = GatewayErrorCategory.APP_CHECK_FAILED,
                        userMessage = "Uygulama bütünlüğü (App Check) token biçimi doğrulanamadı. [$diag]",
                        retryable = false
                    )
                )
            }
        }
    }

    companion object {
        const val DEFAULT_PREFLIGHT_TIMEOUT_MS: Long = 15_000L
    }
}
