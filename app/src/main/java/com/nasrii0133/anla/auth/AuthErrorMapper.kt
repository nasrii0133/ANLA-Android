package com.nasrii0133.anla.auth

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException

object AuthErrorMapper {

    fun mapExceptionToMessage(
        throwable: Throwable,
        fallbackMessage: String = "Kimlik doğrulama sırasında bir hata oluştu. Lütfen tekrar deneyin."
    ): String {
        return when (throwable) {
            is FirebaseNetworkException -> {
                "İnternet bağlantısı kurulamadı. Bağlantınızı kontrol edip tekrar deneyin."
            }

            is FirebaseTooManyRequestsException -> {
                "Çok fazla deneme yapıldı. Lütfen biraz bekleyip tekrar deneyin."
            }

            is FirebaseAuthWeakPasswordException -> {
                "Şifreniz çok zayıf. Lütfen en az 6 karakterli daha güçlü bir şifre belirleyin."
            }

            is FirebaseAuthUserCollisionException -> {
                "Bu e-posta adresiyle kayıtlı bir hesap zaten bulunuyor. Giriş yapmayı deneyin."
            }

            is FirebaseAuthInvalidUserException -> {
                mapErrorCode(throwable.errorCode)
                    ?: "Bu e-posta adresiyle eşleşen aktif bir hesap bulunamadı."
            }

            is FirebaseAuthInvalidCredentialsException -> {
                mapErrorCode(throwable.errorCode)
                    ?: "E-posta adresi veya şifre hatalı. Bilgilerinizi kontrol edip tekrar deneyin."
            }

            is FirebaseAuthRecentLoginRequiredException -> {
                "Güvenlik nedeniyle bu işlem için yeniden giriş yapmanız gerekiyor."
            }

            is FirebaseAuthException -> {
                mapErrorCode(throwable.errorCode) ?: fallbackMessage
            }

            else -> {
                val msg = throwable.message.orEmpty().lowercase()
                when {
                    msg.contains("network") || msg.contains("unable to resolve host") || msg.contains("timeout") ->
                        "İnternet bağlantısı kurulamadı. Bağlantınızı kontrol edip tekrar deneyin."

                    msg.contains("too-many-requests") || msg.contains("too many requests") ->
                        "Çok fazla deneme yapıldı. Lütfen biraz bekleyip tekrar deneyin."

                    msg.contains("requires-recent-login") || msg.contains("recent login") ->
                        "Güvenlik nedeniyle bu işlem için yeniden giriş yapmanız gerekiyor."

                    else -> fallbackMessage
                }
            }
        }
    }

    fun mapGoogleAuthExceptionToMessage(
        throwable: Throwable,
        fallbackMessage: String = "Google ile giriş tamamlanamadı. Lütfen tekrar deneyin."
    ): String {
        if (throwable is FirebaseAuthInvalidCredentialsException) {
            return "Google kimlik doğrulaması sunucu tarafından kabul edilmedi. Lütfen tekrar deneyin."
        }
        if (throwable is FirebaseAuthException) {
            when (throwable.errorCode.trim().uppercase()) {
                "ERROR_INVALID_CREDENTIAL" ->
                    return "Google kimlik doğrulaması sunucu tarafından kabul edilmedi. Lütfen tekrar deneyin."
                "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" ->
                    return "Bu e-posta adresiyle başka bir yöntemle kayıtlı hesap bulunuyor. E-posta ve şifreyle giriş yapmayı deneyin."
                "ERROR_OPERATION_NOT_ALLOWED" ->
                    return "Google ile giriş şu anda sunucuda etkin değil."
            }
        }
        return mapExceptionToMessage(throwable, fallbackMessage)
    }

    fun isRequiresRecentLogin(throwable: Throwable): Boolean {
        if (throwable is FirebaseAuthRecentLoginRequiredException) return true
        if (throwable is FirebaseAuthException &&
            throwable.errorCode.equals("ERROR_REQUIRES_RECENT_LOGIN", ignoreCase = true)
        ) {
            return true
        }
        val msg = throwable.message.orEmpty().lowercase()
        return msg.contains("requires-recent-login") ||
            msg.contains("error_requires_recent_login") ||
            msg.contains("recent login")
    }

    internal fun mapErrorCode(errorCode: String?): String? {
        return when (errorCode?.trim()?.uppercase()) {
            "ERROR_INVALID_EMAIL" ->
                "Geçersiz bir e-posta adresi girdiniz."

            "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL" ->
                "E-posta adresi veya şifre hatalı. Bilgilerinizi kontrol edip tekrar deneyin."

            "ERROR_USER_NOT_FOUND" ->
                "Bu e-posta adresiyle kayıtlı bir hesap bulunamadı."

            "ERROR_USER_DISABLED" ->
                "Bu kullanıcı hesabı devre dışı bırakılmış."

            "ERROR_EMAIL_ALREADY_IN_USE", "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" ->
                "Bu e-posta adresiyle kayıtlı bir hesap zaten bulunuyor. Farklı yöntemle giriş yapmayı deneyin."

            "ERROR_WEAK_PASSWORD" ->
                "Şifreniz çok zayıf. Lütfen en az 6 karakterli bir şifre belirleyin."

            "ERROR_TOO_MANY_REQUESTS" ->
                "Çok fazla deneme yapıldı. Lütfen biraz bekleyip tekrar deneyin."

            "ERROR_OPERATION_NOT_ALLOWED" ->
                "Bu giriş yöntemi şu anda etkin değil."

            "ERROR_NETWORK_REQUEST_FAILED" ->
                "İnternet bağlantısı kurulamadı. Bağlantınızı kontrol edip tekrar deneyin."

            "ERROR_REQUIRES_RECENT_LOGIN" ->
                "Güvenlik nedeniyle bu işlem için yeniden giriş yapmanız gerekiyor."

            else -> null
        }
    }
}
