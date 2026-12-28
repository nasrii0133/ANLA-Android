package com.nasrii0133.anla.auth

import kotlinx.coroutines.CancellationException

/**
 * Giriş, Kayıt ve Profil ekranlarının tamamının paylaştığı ortak, deterministik ve
 * sessiz başarısızlığa kapalı Google Kimlik Doğrulama akışı.
 *
 * Saf Kotlin sınıfıdır; JVM birim testlerinde tüm başarı, iptal, OAuth/Play Services
 * hata ve hesap başlatma senaryolarını doğrudan doğrulamaya imkân tanır.
 */
sealed interface GoogleAuthPipelineOutcome {
    data class Authenticated(
        val user: AuthUser,
        val accountInitWarning: String? = null
    ) : GoogleAuthPipelineOutcome

    data class Cancelled(val infoMessage: String) : GoogleAuthPipelineOutcome

    data class Failed(
        val errorMessage: String,
        val diagnosticCode: String? = null
    ) : GoogleAuthPipelineOutcome
}

class GoogleAuthPipeline(
    private val requestCredential: suspend () -> GoogleSignInCredentialResult,
    private val signInWithIdToken: suspend (String) -> AuthUserActionResult,
    private val initializeAccount: suspend (AuthUser) -> Unit = {}
) {

    suspend fun execute(): GoogleAuthPipelineOutcome {
        val credResult = try {
            requestCredential()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            val (msg, code) = GoogleSignInErrorClassifier.classifyRawMessage(e.message)
            return GoogleAuthPipelineOutcome.Failed(
                errorMessage = msg,
                diagnosticCode = code
            )
        }

        return when (credResult) {
            is GoogleSignInCredentialResult.Success -> {
                val cleanToken = credResult.idToken.trim()
                if (cleanToken.isEmpty()) {
                    return GoogleAuthPipelineOutcome.Failed(
                        errorMessage = "Google kimlik belirteci boş döndü. Lütfen tekrar deneyin.",
                        diagnosticCode = GoogleSignInErrorClassifier.CODE_TOKEN_PARSE
                    )
                }

                val authResult = try {
                    signInWithIdToken(cleanToken)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    return GoogleAuthPipelineOutcome.Failed(
                        errorMessage = AuthErrorMapper.mapGoogleAuthExceptionToMessage(e)
                    )
                }

                when (authResult) {
                    is AuthUserActionResult.Success -> {
                        val warning = try {
                            initializeAccount(authResult.user)
                            null
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            "Oturum açıldı ancak kota bilgisi hemen yenilenemedi; ana ekrandan yenileyebilirsiniz."
                        }
                        GoogleAuthPipelineOutcome.Authenticated(
                            user = authResult.user,
                            accountInitWarning = warning
                        )
                    }

                    is AuthUserActionResult.Failure -> {
                        GoogleAuthPipelineOutcome.Failed(
                            errorMessage = authResult.message.ifBlank {
                                "Google ile giriş tamamlanamadı. Lütfen tekrar deneyin."
                            }
                        )
                    }
                }
            }

            is GoogleSignInCredentialResult.Cancelled -> {
                GoogleAuthPipelineOutcome.Cancelled(
                    infoMessage = credResult.userMessage.ifBlank {
                        "Google hesap seçimi tamamlanmadan kapatıldı. Devam etmek için tekrar deneyebilirsiniz."
                    }
                )
            }

            is GoogleSignInCredentialResult.Failure -> {
                GoogleAuthPipelineOutcome.Failed(
                    errorMessage = credResult.message.ifBlank {
                        "Google ile giriş yapılamadı. Lütfen tekrar deneyin."
                    },
                    diagnosticCode = credResult.diagnosticCode
                )
            }
        }
    }
}
