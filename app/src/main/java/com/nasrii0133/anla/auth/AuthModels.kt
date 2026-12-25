package com.nasrii0133.anla.auth

data class AuthUser(
    val uid: String,
    val email: String?,
    val isEmailVerified: Boolean,
    val displayName: String? = null,
    val isAnonymous: Boolean = false
)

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
