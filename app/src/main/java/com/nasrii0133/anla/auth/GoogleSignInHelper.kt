package com.nasrii0133.anla.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.nasrii0133.anla.BuildConfig
import com.nasrii0133.anla.R
import com.nasrii0133.anla.security.AppSigningCertFingerprintReader
import kotlinx.coroutines.CancellationException

sealed interface GoogleSignInCredentialResult {
    data class Success(val idToken: String) : GoogleSignInCredentialResult
    data class Cancelled(
        val userMessage: String = "Google hesap seçimi tamamlanmadan kapatıldı. Devam etmek için tekrar deneyebilirsiniz."
    ) : GoogleSignInCredentialResult

    data class Failure(
        val message: String,
        val cause: Throwable? = null,
        val diagnosticCode: String? = null
    ) : GoogleSignInCredentialResult
}

/**
 * Google Credential Manager hata ve iptal istisnalarını gizli veri/token sızdırmadan
 * anlaşılır Türkçe kullanıcı mesajlarına ve güvenli tanı kodlarına ayırır.
 *
 * KRİTİK: `androidx.credentials:credentials-play-services-auth:1.5.0` içindeki
 * `CredentialProviderGetSignInIntentController.handleResponse`, hem Play Services
 * `ApiException(statusCode=16)` (`[16] Account reauth failed` / OAuth SHA-1 uyumsuzluğu)
 * hem de `Activity.RESULT_CANCELED (0)` durumlarını `GetCredentialCancellationException`
 * olarak sarar. Bu sınıf bu hataların sessiz iptal gibi yutulmasını engeller.
 */
object GoogleSignInErrorClassifier {

    const val CODE_OAUTH_CONFIG = "GOOGLE_OAUTH_CONFIG_ERROR"
    const val CODE_OAUTH_REAUTH_16 = "GOOGLE_OAUTH_REAUTH_16"
    const val CODE_OAUTH_SHA1_MISMATCH = "GOOGLE_OAUTH_SHA1_MISMATCH"
    const val CODE_NETWORK = "GOOGLE_AUTH_NETWORK_ERROR"
    const val CODE_NO_CREDENTIAL = "GOOGLE_NO_CREDENTIAL"
    const val CODE_PROVIDER_UNAVAILABLE = "GOOGLE_PROVIDER_UNAVAILABLE"
    const val CODE_INTERRUPTED = "GOOGLE_AUTH_INTERRUPTED"
    const val CODE_TOKEN_PARSE = "GOOGLE_TOKEN_PARSE_ERROR"
    const val CODE_MISSING_ACTIVITY = "GOOGLE_MISSING_ACTIVITY_CONTEXT"
    const val CODE_MISSING_WEB_CLIENT = "GOOGLE_MISSING_WEB_CLIENT_ID"
    const val CODE_UNKNOWN = "GOOGLE_AUTH_UNKNOWN_ERROR"

    /**
     * Firebase `anla-f9e70` Android uygulamasında Android OAuth istemcisi (client_type=1)
     * doğrulanmış genel (public) sertifika SHA-1 özetleri (gizli anahtar değildir).
     * Yalnızca başarısızlık sonrası tanı üretimi için kullanılır; çağrıyı asla önceden engellemez.
     */
    internal val KNOWN_REGISTERED_OAUTH_SHA1_HEX: Set<String> = setOf(
        "cd10d724baf5ea7a42c4fc3a3b912738849a8459", // Debug keystore
        "5535bfcc79fdaf756e6c5598d6589b253174b8bf", // Upload key (key0)
        "31410bb22381943c51dcf60c3a76b2a31c49229e", // Play Console Classic App Signing key
        "f3394fd0c63b4f44ee1dea129e5b594866a76e2b"  // Play Console Active App Signing key (V9 fiziksel cihazda doğrulandı)
    )

    internal val defaultIncludeInternalDiagnostics: Boolean
        get() = BuildConfig.DEBUG || BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS

    fun classifyRawMessage(
        rawMessage: String?,
        includeInternalDiagnostics: Boolean = defaultIncludeInternalDiagnostics
    ): Pair<String, String> {
        val lowerMsg = rawMessage.orEmpty().lowercase()
        return when {
            lowerMsg.contains("network") ||
                lowerMsg.contains("offline") ||
                lowerMsg.contains("connection") ||
                lowerMsg.contains("unable to resolve host") ||
                lowerMsg.contains("timeout") ||
                lowerMsg.contains("status code: 7") -> {
                "İnternet bağlantısı kurulamadı. Bağlantınızı kontrol edip tekrar deneyin." to CODE_NETWORK
            }

            lowerMsg.contains("reauth failed") ||
                lowerMsg.contains("[16]") ||
                lowerMsg.contains("16:") ||
                lowerMsg.contains("status code: 16") ||
                lowerMsg.contains("one tap") -> {
                val base = "Google hesap doğrulaması tamamlanamadı. Lütfen tekrar deneyin veya e-posta ile devam edin."
                val msg = if (includeInternalDiagnostics) "$base [$CODE_OAUTH_REAUTH_16]" else base
                msg to CODE_OAUTH_REAUTH_16
            }

            lowerMsg.contains("developer") ||
                lowerMsg.contains("sha") ||
                lowerMsg.contains("client") ||
                lowerMsg.contains("28444") ||
                lowerMsg.contains("status code: 10") ||
                lowerMsg.contains("10:") ||
                lowerMsg.contains("12500") ||
                lowerMsg.contains("caller is not authorized") ||
                lowerMsg.contains("cannot find a matching credential") ||
                lowerMsg.contains("misconfigured") -> {
                val base = "Google ile giriş şu anda doğrulanamadı. Lütfen daha sonra tekrar deneyin veya e-posta ile devam edin."
                val msg = if (includeInternalDiagnostics) "$base [$CODE_OAUTH_CONFIG]" else base
                msg to CODE_OAUTH_CONFIG
            }

            lowerMsg.contains("cancel") || lowerMsg.contains("dismiss") -> {
                "Google hesap seçimi iptal edildi." to "GOOGLE_AUTH_CANCELLED"
            }

            else -> {
                "Google ile giriş yapılamadı. İnternet bağlantınızı ve Google hesabınızı kontrol edip tekrar deneyin." to CODE_UNKNOWN
            }
        }
    }

    /**
     * `GetCredentialCancellationException` gerçek bir kullanıcı iptali mi, yoksa
     * Play Services `ApiException(16)` / OAuth SHA-1 uyumsuzluğu nedeniyle sarılmış
     * bir hata mı olduğunu ayırt eder.
     *
     * Üretim güvenlik kuralı: Normal son kullanıcı üretim derlemelerinde (`includeInternalDiagnostics=false`)
     * ham APK SHA-1 parmak izi ve iç tanı kodları kullanıcı arayüzünde gösterilmez;
     * yalnızca yetkili dahili/debug derlemelerinde görünür.
     */
    fun classifyCancellationException(
        rawMessage: String?,
        installedApkSha1: String? = null,
        cause: Throwable? = null,
        includeInternalDiagnostics: Boolean = defaultIncludeInternalDiagnostics
    ): GoogleSignInCredentialResult {
        val lower = rawMessage.orEmpty().lowercase()

        val looksLikePlayServicesOrOAuthError =
            lower.contains("reauth") ||
                lower.contains("[16]") ||
                lower.contains("16:") ||
                lower.contains("status code: 16") ||
                lower.contains("28444") ||
                lower.contains("developer") ||
                lower.contains("status code: 10") ||
                lower.contains("10:") ||
                lower.contains("12500") ||
                lower.contains("one tap") ||
                lower.contains("cannot find a matching") ||
                lower.contains("not authorized") ||
                lower.contains("failure response") ||
                lower.contains("network") ||
                lower.contains("timeout")

        if (looksLikePlayServicesOrOAuthError) {
            val (msg, code) = classifyRawMessage(
                rawMessage = rawMessage,
                includeInternalDiagnostics = includeInternalDiagnostics
            )
            val isSha1Mismatch = isUnregisteredSha1(installedApkSha1)
            val suffix = if (includeInternalDiagnostics) {
                buildUnregisteredSha1HintIfMismatch(installedApkSha1)
            } else {
                null
            }
            return GoogleSignInCredentialResult.Failure(
                message = if (suffix != null) "$msg $suffix" else msg,
                cause = cause,
                diagnosticCode = if (isSha1Mismatch) CODE_OAUTH_SHA1_MISMATCH else code
            )
        }

        // Play Services RESULT_CANCELED (0) döndürdüğünde CredentialManager "activity is cancelled by the user."
        // üretir. Yüklü APK'nın genel imzalama SHA-1'i Firebase OAuth kayıtlarında yoksa bu sessiz
        // iptal değil, Play App Signing SHA-1 uyumsuzluğudur.
        if (isUnregisteredSha1(installedApkSha1)) {
            val message = if (includeInternalDiagnostics) {
                val mismatchHint = buildUnregisteredSha1HintIfMismatch(installedApkSha1).orEmpty()
                "Google hesap doğrulaması tamamlanamadı: yüklü uygulamanın Play imzası Firebase OAuth " +
                    "kayıtlarıyla eşleşmiyor. $mismatchHint [$CODE_OAUTH_SHA1_MISMATCH]".trim()
            } else {
                "Google ile giriş şu anda tamamlanamadı. Lütfen uygulamayı Google Play üzerinden güncelleyip tekrar deneyin veya e-posta ile devam edin."
            }
            return GoogleSignInCredentialResult.Failure(
                message = message,
                cause = cause,
                diagnosticCode = CODE_OAUTH_SHA1_MISMATCH
            )
        }

        return GoogleSignInCredentialResult.Cancelled()
    }

    internal fun isUnregisteredSha1(installedApkSha1: String?): Boolean {
        val normalized = AppSigningCertFingerprintReader.normalizeFingerprintHex(installedApkSha1) ?: return false
        return normalized !in KNOWN_REGISTERED_OAUTH_SHA1_HEX
    }

    internal fun buildUnregisteredSha1HintIfMismatch(installedApkSha1: String?): String? {
        if (!isUnregisteredSha1(installedApkSha1)) return null
        val formatted = installedApkSha1?.trim().orEmpty()
        return if (formatted.isNotEmpty()) {
            "(APK SHA-1: $formatted)"
        } else {
            null
        }
    }

    fun isCancellationMessage(rawMessage: String?): Boolean {
        val lower = rawMessage.orEmpty().lowercase()
        return lower.contains("activity is cancelled by the user") ||
            lower.contains("user canceled") ||
            lower.contains("user cancelled")
    }
}

object GoogleSignInHelper {

    internal fun Context.findActivityOrNull(): Activity? {
        var current: Context? = this
        var depth = 0
        while (current != null && depth < 10) {
            if (current is Activity) return current
            current = (current as? ContextWrapper)?.baseContext
            depth += 1
        }
        return null
    }

    suspend fun requestGoogleIdToken(activityContext: Context): GoogleSignInCredentialResult {
        val resolvedActivity = activityContext.findActivityOrNull()
            ?: return GoogleSignInCredentialResult.Failure(
                message = "Google hesap seçimi için geçerli uygulama ekranı bulunamadı. Lütfen tekrar deneyin.",
                diagnosticCode = GoogleSignInErrorClassifier.CODE_MISSING_ACTIVITY
            )

        val webClientId = try {
            resolvedActivity.getString(R.string.default_web_client_id).trim()
        } catch (_: Exception) {
            ""
        }

        if (webClientId.isEmpty()) {
            return GoogleSignInCredentialResult.Failure(
                message = "Google ile giriş yapılandırması (Web Client ID) bulunamadı.",
                diagnosticCode = GoogleSignInErrorClassifier.CODE_MISSING_WEB_CLIENT
            )
        }

        val installedApkSha1 = AppSigningCertFingerprintReader.readPrimarySha1(resolvedActivity)

        return try {
            val credentialManager = CredentialManager.create(resolvedActivity)
            // GetSignInWithGoogleOption hem mevcut hem daha önce kayıt olmamış Google hesapları için
            // açık Google hesap seçiciyi başlatır; Firebase Auth ilk girişte kullanıcıyı otomatik kaydeder.
            val signInWithGoogleOption = GetSignInWithGoogleOption.Builder(webClientId).build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(signInWithGoogleOption)
                .build()

            val response = credentialManager.getCredential(
                context = resolvedActivity,
                request = request
            )

            val credential = response.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                val token = googleIdTokenCredential.idToken.trim()
                if (token.isNotEmpty()) {
                    GoogleSignInCredentialResult.Success(idToken = token)
                } else {
                    GoogleSignInCredentialResult.Failure(
                        message = "Google kimlik belirteci boş döndü. Lütfen tekrar deneyin.",
                        diagnosticCode = GoogleSignInErrorClassifier.CODE_TOKEN_PARSE
                    )
                }
            } else {
                GoogleSignInCredentialResult.Failure(
                    message = "Beklenen Google kimlik bilgisi alınamadı. Lütfen tekrar deneyin.",
                    diagnosticCode = GoogleSignInErrorClassifier.CODE_TOKEN_PARSE
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            GoogleSignInErrorClassifier.classifyCancellationException(
                rawMessage = e.message,
                installedApkSha1 = installedApkSha1,
                cause = e
            )
        } catch (e: NoCredentialException) {
            GoogleSignInCredentialResult.Failure(
                message = "Bu cihazda kullanılabilir bir Google hesabı bulunamadı. Cihaz ayarlarından Google hesabı ekleyip tekrar deneyin.",
                cause = e,
                diagnosticCode = GoogleSignInErrorClassifier.CODE_NO_CREDENTIAL
            )
        } catch (e: GetCredentialProviderConfigurationException) {
            GoogleSignInCredentialResult.Failure(
                message = "Bu cihazda Google ile giriş hizmeti (Google Play Hizmetleri) kullanılamıyor.",
                cause = e,
                diagnosticCode = GoogleSignInErrorClassifier.CODE_PROVIDER_UNAVAILABLE
            )
        } catch (e: GetCredentialInterruptedException) {
            GoogleSignInCredentialResult.Failure(
                message = "Google ile giriş işlemi kesintiye uğradı. Lütfen tekrar deneyin.",
                cause = e,
                diagnosticCode = GoogleSignInErrorClassifier.CODE_INTERRUPTED
            )
        } catch (e: GoogleIdTokenParsingException) {
            GoogleSignInCredentialResult.Failure(
                message = "Google kimlik doğrulama yanıtı işlenemedi. Lütfen tekrar deneyin.",
                cause = e,
                diagnosticCode = GoogleSignInErrorClassifier.CODE_TOKEN_PARSE
            )
        } catch (e: GetCredentialException) {
            if (GoogleSignInErrorClassifier.isCancellationMessage(e.message)) {
                return GoogleSignInErrorClassifier.classifyCancellationException(
                    rawMessage = e.message,
                    installedApkSha1 = installedApkSha1,
                    cause = e
                )
            }
            val (userMessage, diagCode) = GoogleSignInErrorClassifier.classifyRawMessage(e.message)
            val isSha1Mismatch = GoogleSignInErrorClassifier.isUnregisteredSha1(installedApkSha1)
            val mismatchHint = if (GoogleSignInErrorClassifier.defaultIncludeInternalDiagnostics) {
                GoogleSignInErrorClassifier.buildUnregisteredSha1HintIfMismatch(installedApkSha1)
            } else {
                null
            }
            GoogleSignInCredentialResult.Failure(
                message = if (mismatchHint != null && diagCode.startsWith("GOOGLE_OAUTH")) {
                    "$userMessage $mismatchHint"
                } else {
                    userMessage
                },
                cause = e,
                diagnosticCode = if (isSha1Mismatch && diagCode.startsWith("GOOGLE_OAUTH")) {
                    GoogleSignInErrorClassifier.CODE_OAUTH_SHA1_MISMATCH
                } else {
                    diagCode
                }
            )
        } catch (e: Exception) {
            val (userMessage, diagCode) = GoogleSignInErrorClassifier.classifyRawMessage(e.message)
            GoogleSignInCredentialResult.Failure(
                message = userMessage,
                cause = e,
                diagnosticCode = diagCode
            )
        }
    }

    suspend fun clearCredentialStateSafely(context: Context) {
        try {
            val credentialManager = CredentialManager.create(context)
            credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (_: Exception) {
            // Oturum kapatma sırasında temizlik başarısız olsa bile akışı kesme.
        }
    }
}
