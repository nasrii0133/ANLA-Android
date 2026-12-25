package com.nasrii0133.anla.auth

import kotlinx.coroutines.flow.Flow

interface AuthRepository {
    val authState: Flow<AuthState>
    fun isInitialized(): Boolean
    fun getCurrentUser(): AuthUser?
    fun getCurrentUid(): String?
    fun getCurrentEmail(): String?
    fun isEmailVerified(): Boolean
    suspend fun signOut(): AuthActionResult
}
