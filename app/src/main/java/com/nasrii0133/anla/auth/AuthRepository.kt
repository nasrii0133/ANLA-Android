package com.nasrii0133.anla.auth

import kotlinx.coroutines.flow.Flow

interface AuthRepository {
    val authState: Flow<AuthState>
    fun isInitialized(): Boolean
    fun getCurrentUser(): AuthUser?
    fun getCurrentUid(): String?
    fun getCurrentEmail(): String?
    fun isEmailVerified(): Boolean
    suspend fun signInWithEmail(email: String, password: String): AuthUserActionResult
    suspend fun signUpWithEmail(
        email: String,
        password: String,
        displayName: String? = null
    ): AuthUserActionResult
    suspend fun signInWithGoogleIdToken(idToken: String): AuthUserActionResult
    suspend fun sendEmailVerification(): AuthActionResult
    suspend fun reloadCurrentUser(): AuthUserActionResult
    suspend fun sendPasswordResetEmail(email: String): AuthActionResult
    suspend fun signOut(): AuthActionResult
    suspend fun reauthenticateWithEmail(password: String): AuthActionResult
    suspend fun reauthenticateWithGoogleIdToken(idToken: String): AuthActionResult
    suspend fun deleteCurrentAccount(): AuthDeleteResult
}
