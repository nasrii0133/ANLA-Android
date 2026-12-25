package com.nasrii0133.anla.auth

import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

internal interface AuthBackend {
    fun isAvailable(): Boolean
    fun currentUser(): AuthUser?
    fun observeUser(onUserChanged: (AuthUser?) -> Unit): () -> Unit
    fun signOut()
}

internal class FirebaseAuthBackend(
    private val authInstanceProvider: () -> FirebaseAuth = { FirebaseAuth.getInstance() }
) : AuthBackend {

    fun getFirebaseAuthOrNull(): FirebaseAuth? {
        return try {
            FirebaseApp.getInstance()
            authInstanceProvider()
        } catch (_: IllegalStateException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    override fun isAvailable(): Boolean = getFirebaseAuthOrNull() != null

    override fun currentUser(): AuthUser? {
        val auth = getFirebaseAuthOrNull() ?: return null
        return auth.currentUser?.toAuthUser()
    }

    override fun observeUser(onUserChanged: (AuthUser?) -> Unit): () -> Unit {
        val auth = getFirebaseAuthOrNull()
            ?: throw IllegalStateException("Firebase Authentication başlatılamadı.")

        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            onUserChanged(firebaseAuth.currentUser?.toAuthUser())
        }
        auth.addAuthStateListener(listener)
        return {
            try {
                auth.removeAuthStateListener(listener)
            } catch (_: Exception) {
                // Listener kaldırma sırasında oluşan beklenmeyen hataları yut.
            }
        }
    }

    override fun signOut() {
        val auth = getFirebaseAuthOrNull()
            ?: throw IllegalStateException("Firebase Authentication kullanılamıyor.")
        auth.signOut()
    }

    private fun FirebaseUser.toAuthUser(): AuthUser {
        return AuthUser(
            uid = uid,
            email = email,
            isEmailVerified = isEmailVerified,
            displayName = displayName,
            isAnonymous = isAnonymous
        )
    }
}

class FirebaseAuthRepository internal constructor(
    private val backend: AuthBackend
) : AuthRepository {

    constructor() : this(FirebaseAuthBackend())

    fun firebaseAuthOrNull(): FirebaseAuth? {
        return (backend as? FirebaseAuthBackend)?.getFirebaseAuthOrNull()
    }

    override val authState: Flow<AuthState> = callbackFlow {
        val unsubscribe: (() -> Unit)? = try {
            if (!backend.isAvailable()) {
                trySend(
                    AuthState.Error(
                        message = "Kimlik doğrulama servisi şu anda başlatılamadı."
                    )
                )
                null
            } else {
                val handle = backend.observeUser { user ->
                    trySend(mapUserToState(user))
                }
                trySend(mapUserToState(backend.currentUser()))
                handle
            }
        } catch (e: Exception) {
            trySend(
                AuthState.Error(
                    message = "Oturum durumu izlenirken bir hata oluştu.",
                    cause = e
                )
            )
            null
        }

        awaitClose {
            unsubscribe?.invoke()
        }
    }.distinctUntilChanged()

    override fun isInitialized(): Boolean {
        return try {
            backend.isAvailable()
        } catch (_: Exception) {
            false
        }
    }

    override fun getCurrentUser(): AuthUser? {
        return try {
            backend.currentUser()
        } catch (_: Exception) {
            null
        }
    }

    override fun getCurrentUid(): String? = getCurrentUser()?.uid

    override fun getCurrentEmail(): String? = getCurrentUser()?.email

    override fun isEmailVerified(): Boolean = getCurrentUser()?.isEmailVerified == true

    override suspend fun signOut(): AuthActionResult {
        return try {
            if (!backend.isAvailable()) {
                return AuthActionResult.Failure(
                    message = "Kimlik doğrulama servisi kullanılamıyor."
                )
            }
            backend.signOut()
            AuthActionResult.Success
        } catch (e: Exception) {
            AuthActionResult.Failure(
                message = "Oturum kapatılırken bir hata oluştu.",
                cause = e
            )
        }
    }

    private fun mapUserToState(user: AuthUser?): AuthState {
        return if (user != null) {
            AuthState.Authenticated(user)
        } else {
            AuthState.SignedOut
        }
    }

    companion object {
        fun create(): FirebaseAuthRepository = FirebaseAuthRepository()
    }
}
