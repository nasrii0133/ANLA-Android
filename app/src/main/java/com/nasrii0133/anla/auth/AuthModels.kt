package com.nasrii0133.anla.auth

data class AuthUser(
    val uid: String,
    val email: String?,
    val isEmailVerified: Boolean,
    val displayName: String? = null,
    val isAnonymous: Boolean = false,
    val providerIds: List<String> = emptyList()
) {
    val hasEmailPasswordProvider: Boolean
        get() = providerIds.any { it.equals("password", ignoreCase = true) }

    val hasGoogleProvider: Boolean
        get() = providerIds.any { it.equals("google.com", ignoreCase = true) }

    val resolvedDisplayName: String
        get() = displayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: email?.substringBefore('@')?.trim()?.takeIf { it.isNotEmpty() }
            ?: "ANLA Kullanıcısı"

    val avatarInitial: Char
        get() = (displayName?.trim()?.firstOrNull()
            ?: email?.trim()?.firstOrNull()
            ?: 'A').uppercaseChar()

    val providerSummaryLabel: String
        get() = when {
            hasGoogleProvider && hasEmailPasswordProvider -> "Google ve E-posta"
            hasGoogleProvider -> "Google Hesabı"
            hasEmailPasswordProvider -> "E-posta ve Şifre"
            else -> "Firebase Hesabı"
        }
}

sealed interface AuthState {
    data object Loading : AuthState
    data object SignedOut : AuthState
    data class Authenticated(val user: AuthUser) : AuthState
    data class Error(
        val message: String,
        val cause: Throwable? = null
    ) : AuthState
}

sealed interface AuthActionResult {
    data object Success : AuthActionResult
    data class Failure(
        val message: String,
        val cause: Throwable? = null
    ) : AuthActionResult
}

sealed interface AuthUserActionResult {
    data class Success(
        val user: AuthUser,
        val verificationEmailSent: Boolean = false
    ) : AuthUserActionResult

    data class Failure(
        val message: String,
        val cause: Throwable? = null
    ) : AuthUserActionResult
}

sealed interface AuthDeleteResult {
    data object Success : AuthDeleteResult
    data class RequiresRecentLogin(val message: String) : AuthDeleteResult
    data class Failure(
        val message: String,
        val cause: Throwable? = null
    ) : AuthDeleteResult
}
