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
import com.nasrii0133.anla.R
import kotlinx.coroutines.CancellationException

sealed interface GoogleSignInCredentialResult {
    data class Success(val idToken: String) : GoogleSignInCredentialResult
    data object Cancelled : GoogleSignInCredentialResult
    data class Failure(
        val message: String,
        val cause: Throwable? = null,
        val diagnosticCode: String? = null
    ) : GoogleSignInCredentialResult
}

/**
 * Google Credential Manager hata mesajlarını gizli veri/token sızdırmadan
 * anlaşılır Türkçe kullanıcı mesajlarına ve güvenli tanı kodlarına ayırır.
 */
object GoogleSignInErrorClassifier {

    const val CODE_OAUTH_CONFIG = "GOOGLE_OAUTH_CONFIG_ERROR"
    const val CODE_NETWORK = "GOOGLE_AUTH_NETWORK_ERROR"
    const val CODE_NO_CREDENTIAL = "GOOGLE_NO_CREDENTIAL"
    const val CODE_PROVIDER_UNAVAILABLE = "GOOGLE_PROVIDER_UNAVAILABLE"
    const val CODE_INTERRUPTED = "GOOGLE_AUTH_INTERRUPTED"
    const val CODE_TOKEN_PARSE = "GOOGLE_TOKEN_PARSE_ERROR"
    const val CODE_MISSING_ACTIVITY = "GOOGLE_MISSING_ACTIVITY_CONTEXT"
    const val CODE_MISSING_WEB_CLIENT = "GOOGLE_MISSING_WEB_CLIENT_ID"
    const val CODE_UNKNOWN = "GOOGLE_AUTH_UNKNOWN_ERROR"

    fun classifyRawMessage(rawMessage: String?): Pair<String, String> {
        val lowerMsg = rawMessage.orEmpty().lowercase()
        return when {
            lowerMsg.contains("network") ||
                lowerMsg.contains("offline") ||
                lowerMsg.contains("connection") ||
                lowerMsg.contains("unable to resolve host") ||
                lowerMsg.contains("timeout") -> {
                "İnternet bağlantısı kurulamadı. Bağlantınızı kontrol edip tekrar deneyin." to CODE_NETWORK
            }

            lowerMsg.contains("developer") ||
                lowerMsg.contains("sha") ||
                lowerMsg.contains("client") ||
                lowerMsg.contains("28444") ||
                lowerMsg.contains("status code: 10") ||
                lowerMsg.contains("status code: 16") ||
                lowerMsg.contains("[16]") ||
                lowerMsg.contains("caller is not authorized") ||
                lowerMsg.contains("cannot find a matching credential") ||
                lowerMsg.contains("reauth failed") ||
                lowerMsg.contains("misconfigured") -> {
                "Google ile giriş yapılandırması doğrulanamadı (OAuth/imza eşleşmesi). " +
                    "Lütfen daha sonra tekrar deneyin veya e-posta ile devam edin. [$CODE_OAUTH_CONFIG]" to CODE_OAUTH_CONFIG
            }

            lowerMsg.contains("cancel") || lowerMsg.contains("dismiss") -> {
                "Google hesap seçimi iptal edildi." to "GOOGLE_AUTH_CANCELLED"
            }

            else -> {
                "Google ile giriş yapılamadı. İnternet bağlantınızı ve Google hesabınızı kontrol edip tekrar deneyin." to CODE_UNKNOWN
            }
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
        } catch (_: GetCredentialCancellationException) {
            GoogleSignInCredentialResult.Cancelled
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
                return GoogleSignInCredentialResult.Cancelled
            }
            val (userMessage, diagCode) = GoogleSignInErrorClassifier.classifyRawMessage(e.message)
            GoogleSignInCredentialResult.Failure(
                message = userMessage,
                cause = e,
                diagnosticCode = diagCode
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
