package com.nasrii0133.anla.auth

import android.content.Context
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
    data class Failure(val message: String, val cause: Throwable? = null) : GoogleSignInCredentialResult
}

object GoogleSignInHelper {

    suspend fun requestGoogleIdToken(activityContext: Context): GoogleSignInCredentialResult {
        val webClientId = try {
            activityContext.getString(R.string.default_web_client_id).trim()
        } catch (_: Exception) {
            ""
        }

        if (webClientId.isEmpty()) {
            return GoogleSignInCredentialResult.Failure(
                "Google ile giriş yapılandırması (Web Client ID) bulunamadı."
            )
        }

        return try {
            val credentialManager = CredentialManager.create(activityContext)
            val signInWithGoogleOption = GetSignInWithGoogleOption.Builder(webClientId).build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(signInWithGoogleOption)
                .build()

            val response = credentialManager.getCredential(
                context = activityContext,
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
                        "Google kimlik belirteci boş döndü. Lütfen tekrar deneyin."
                    )
                }
            } else {
                GoogleSignInCredentialResult.Failure(
                    "Beklenen Google kimlik bilgisi alınamadı. Lütfen tekrar deneyin."
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: GetCredentialCancellationException) {
            GoogleSignInCredentialResult.Cancelled
        } catch (e: NoCredentialException) {
            GoogleSignInCredentialResult.Failure(
                message = "Bu cihazda kullanılabilir bir Google hesabı bulunamadı. Cihaz ayarlarından Google hesabı ekleyip tekrar deneyin.",
                cause = e
            )
        } catch (e: GetCredentialProviderConfigurationException) {
            GoogleSignInCredentialResult.Failure(
                message = "Bu cihazda Google ile giriş hizmeti (Google Play Hizmetleri) kullanılamıyor.",
                cause = e
            )
        } catch (e: GetCredentialInterruptedException) {
            GoogleSignInCredentialResult.Failure(
                message = "Google ile giriş işlemi kesintiye uğradı. Lütfen tekrar deneyin.",
                cause = e
            )
        } catch (e: GoogleIdTokenParsingException) {
            GoogleSignInCredentialResult.Failure(
                message = "Google kimlik doğrulama yanıtı işlenemedi. Lütfen tekrar deneyin.",
                cause = e
            )
        } catch (e: GetCredentialException) {
            val lowerMsg = e.message.orEmpty().lowercase()
            val userMessage = when {
                lowerMsg.contains("network") || lowerMsg.contains("offline") || lowerMsg.contains("connection") ->
                    "İnternet bağlantısı kurulamadı. Bağlantınızı kontrol edip tekrar deneyin."
                lowerMsg.contains("developer") || lowerMsg.contains("sha") || lowerMsg.contains("client") ->
                    "Google ile giriş yapılandırması doğrulanamadı. Lütfen daha sonra tekrar deneyin."
                else ->
                    "Google ile giriş yapılamadı. İnternet bağlantınızı ve Google hesabınızı kontrol edip tekrar deneyin."
            }
            GoogleSignInCredentialResult.Failure(message = userMessage, cause = e)
        } catch (e: Exception) {
            GoogleSignInCredentialResult.Failure(
                message = "Google ile giriş başlatılamadı. Lütfen tekrar deneyin.",
                cause = e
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
