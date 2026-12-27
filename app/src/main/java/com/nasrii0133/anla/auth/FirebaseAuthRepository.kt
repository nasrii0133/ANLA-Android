package com.nasrii0133.anla.auth

import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal interface AuthBackend {
    fun isAvailable(): Boolean
    fun currentUser(): AuthUser?
    fun observeUser(onUserChanged: (AuthUser?) -> Unit): () -> Unit
    suspend fun signInWithEmail(email: String, password: String): AuthUser
    suspend fun signUpWithEmail(email: String, password: String, displayName: String?): Pair<AuthUser, Boolean>
    suspend fun signInWithGoogleIdToken(idToken: String): AuthUser
    suspend fun sendEmailVerification()
    suspend fun reloadCurrentUser(): AuthUser
    suspend fun sendPasswordResetEmail(email: String)
    fun signOut()
    suspend fun reauthenticateWithEmail(password: String)
    suspend fun reauthenticateWithGoogleIdToken(idToken: String)
    suspend fun deleteCurrentAccount()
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
                // Listener kaldırma hatalarını yut.
            }
        }
    }

    override suspend fun signInWithEmail(email: String, password: String): AuthUser {
        val auth = requireAuth()
        val result = auth.signInWithEmailAndPassword(email, password).awaitTask()
        val user = result.user ?: auth.currentUser
            ?: throw IllegalStateException("Kullanıcı oturumu alınamadı.")
        return user.toAuthUser()
    }

    override suspend fun signUpWithEmail(
        email: String,
        password: String,
        displayName: String?
    ): Pair<AuthUser, Boolean> {
        val auth = requireAuth()
        val result = auth.createUserWithEmailAndPassword(email, password).awaitTask()
        val firebaseUser = result.user ?: auth.currentUser
            ?: throw IllegalStateException("Yeni kullanıcı oturumu oluşturulamadı.")

        val cleanName = displayName?.trim().orEmpty()
        if (cleanName.isNotEmpty()) {
            try {
                val request = UserProfileChangeRequest.Builder()
                    .setDisplayName(cleanName)
                    .build()
                firebaseUser.updateProfile(request).awaitTask()
            } catch (_: Exception) {
                // Görünen ad güncellenemese bile hesap oluşturma başarısını koru.
            }
        }

        val verificationSent = try {
            firebaseUser.sendEmailVerification().awaitTask()
            true
        } catch (_: Exception) {
            false
        }

        val refreshedUser = try {
            firebaseUser.reload().awaitTask()
            auth.currentUser ?: firebaseUser
        } catch (_: Exception) {
            firebaseUser
        }

        return refreshedUser.toAuthUser() to verificationSent
    }

    override suspend fun signInWithGoogleIdToken(idToken: String): AuthUser {
        val auth = requireAuth()
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        val result = auth.signInWithCredential(credential).awaitTask()
        val user = result.user ?: auth.currentUser
            ?: throw IllegalStateException("Google oturumu oluşturulamadı.")
        return user.toAuthUser()
    }

    override suspend fun sendEmailVerification() {
        val auth = requireAuth()
        val user = auth.currentUser
            ?: throw IllegalStateException("Doğrulama e-postası göndermek için aktif bir oturum gereklidir.")
        user.sendEmailVerification().awaitTask()
    }

    override suspend fun reloadCurrentUser(): AuthUser {
        val auth = requireAuth()
        val user = auth.currentUser
            ?: throw IllegalStateException("Yenilenecek aktif bir kullanıcı oturumu bulunamadı.")
        user.reload().awaitTask()
        val updated = auth.currentUser ?: user
        return updated.toAuthUser()
    }

    override suspend fun sendPasswordResetEmail(email: String) {
        val auth = requireAuth()
        auth.sendPasswordResetEmail(email).awaitTask()
    }

    override fun signOut() {
        val auth = requireAuth()
        auth.signOut()
    }

    override suspend fun reauthenticateWithEmail(password: String) {
        val auth = requireAuth()
        val user = auth.currentUser
            ?: throw IllegalStateException("Yeniden doğrulama için aktif bir kullanıcı oturumu bulunamadı.")
        val email = user.email?.trim().orEmpty()
        if (email.isEmpty()) {
            throw IllegalStateException("Bu hesap için e-posta bilgisi bulunamadı.")
        }
        val credential = EmailAuthProvider.getCredential(email, password)
        user.reauthenticate(credential).awaitTask()
    }

    override suspend fun reauthenticateWithGoogleIdToken(idToken: String) {
        val auth = requireAuth()
        val user = auth.currentUser
            ?: throw IllegalStateException("Yeniden doğrulama için aktif bir kullanıcı oturumu bulunamadı.")
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        user.reauthenticate(credential).awaitTask()
    }

    override suspend fun deleteCurrentAccount() {
        val auth = requireAuth()
        val user = auth.currentUser
            ?: throw IllegalStateException("Silinecek aktif bir kullanıcı oturumu bulunamadı.")
        user.delete().awaitTask()
    }

    private fun requireAuth(): FirebaseAuth {
        return getFirebaseAuthOrNull()
            ?: throw IllegalStateException("Firebase Authentication kullanılamıyor.")
    }

    private fun FirebaseUser.toAuthUser(): AuthUser {
        val providers = providerData
            .mapNotNull { info ->
                info.providerId?.takeIf { id -> id.isNotBlank() && id != "firebase" }
            }
            .distinct()
        return AuthUser(
            uid = uid,
            email = email,
            isEmailVerified = isEmailVerified,
            displayName = displayName,
            isAnonymous = isAnonymous,
            providerIds = providers
        )
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnCompleteListener { task ->
            if (!cont.isActive) return@addOnCompleteListener
            val error = task.exception
            when {
                error != null -> cont.resumeWithException(error)
                task.isCanceled -> cont.cancel()
                else -> cont.resume(task.result)
            }
        }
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

    override suspend fun signInWithEmail(email: String, password: String): AuthUserActionResult {
        val cleanEmail = email.trim()
        AuthInputValidator.validateEmail(cleanEmail)?.let { err ->
            return AuthUserActionResult.Failure(err)
        }
        AuthInputValidator.validateSignInPassword(password)?.let { err ->
            return AuthUserActionResult.Failure(err)
        }

        if (!isInitialized()) {
            return AuthUserActionResult.Failure("Kimlik doğrulama servisi şu anda kullanılamıyor.")
        }

        return try {
            val user = backend.signInWithEmail(cleanEmail, password)
            AuthUserActionResult.Success(user = user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AuthUserActionResult.Failure(
                message = AuthErrorMapper.mapExceptionToMessage(
                    throwable = e,
                    fallbackMessage = "E-posta ile giriş yapılamadı. Lütfen bilgilerinizi kontrol edin."
                ),
                cause = e
            )
        }
    }

    override suspend fun signUpWithEmail(
        email: String,
        password: String,
        displayName: String?
    ): AuthUserActionResult {
        val cleanEmail = email.trim()
        AuthInputValidator.validateEmail(cleanEmail)?.let { err ->
            return AuthUserActionResult.Failure(err)
        }
        AuthInputValidator.validateSignUpPassword(password, password)?.let { err ->
            return AuthUserActionResult.Failure(err)
        }

        if (!isInitialized()) {
            return AuthUserActionResult.Failure("Kimlik doğrulama servisi şu anda kullanılamıyor.")
        }

        return try {
            val (user, verificationSent) = backend.signUpWithEmail(
                email = cleanEmail,
                password = password,
                displayName = displayName?.trim()?.takeIf { it.isNotEmpty() }
            )
            AuthUserActionResult.Success(
                user = user,
                verificationEmailSent = verificationSent
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AuthUserActionResult.Failure(
                message = AuthErrorMapper.mapExceptionToMessage(
                    throwable = e,
                    fallbackMessage = "Hesap oluşturulamadı. Lütfen tekrar deneyin."
                ),
                cause = e
            )
        }
    }

    override suspend fun signInWithGoogleIdToken(idToken: String): AuthUserActionResult {
        val cleanToken = idToken.trim()
        if (cleanToken.isEmpty()) {
            return AuthUserActionResult.Failure("Google kimlik belirteci alınamadı. Lütfen tekrar deneyin.")
        }

        if (!isInitialized()) {
            return AuthUserActionResult.Failure("Kimlik doğrulama servisi şu anda kullanılamıyor.")
        }

        return try {
            val user = backend.signInWithGoogleIdToken(cleanToken)
            AuthUserActionResult.Success(user = user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AuthUserActionResult.Failure(
                message = AuthErrorMapper.mapGoogleAuthExceptionToMessage(
                    throwable = e,
                    fallbackMessage = "Google ile giriş tamamlanamadı. Lütfen tekrar deneyin."
                ),
                cause = e
            )
        }
    }

    override suspend fun sendEmailVerification(): AuthActionResult {
        if (!isInitialized()) {
            return AuthActionResult.Failure("Kimlik doğrulama servisi şu anda kullanılamıyor.")
        }

        return try {
            backend.sendEmailVerification()
            AuthActionResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AuthActionResult.Failure(
                message = AuthErrorMapper.mapExceptionToMessage(
                    throwable = e,
                    fallbackMessage = "Doğrulama e-postası gönderilemedi. Lütfen biraz sonra tekrar deneyin."
                ),
                cause = e
            )
        }
    }

    override suspend fun reloadCurrentUser(): AuthUserActionResult {
        if (!isInitialized()) {
            return AuthUserActionResult.Failure("Kimlik doğrulama servisi şu anda kullanılamıyor.")
        }

        return try {
            val user = backend.reloadCurrentUser()
            AuthUserActionResult.Success(user = user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AuthUserActionResult.Failure(
                message = AuthErrorMapper.mapExceptionToMessage(
                    throwable = e,
                    fallbackMessage = "E-posta doğrulama durumu yenilenemedi. İnternet bağlantınızı kontrol edin."
                ),
                cause = e
            )
        }
    }

    override suspend fun sendPasswordResetEmail(email: String): AuthActionResult {
        val cleanEmail = email.trim()
        AuthInputValidator.validateEmail(cleanEmail)?.let { err ->
            return AuthActionResult.Failure(err)
        }

        if (!isInitialized()) {
            return AuthActionResult.Failure("Kimlik doğrulama servisi şu anda kullanılamıyor.")
        }

        return try {
            backend.sendPasswordResetEmail(cleanEmail)
            AuthActionResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AuthActionResult.Failure(
                message = AuthErrorMapper.mapExceptionToMessage(
                    throwable = e,
                    fallbackMessage = "Şifre sıfırlama e-postası gönderilemedi. Lütfen tekrar deneyin."
                ),
                cause = e
            )
        }
    }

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

    override suspend fun reauthenticateWithEmail(password: String): AuthActionResult {
        AuthInputValidator.validateSignInPassword(password)?.let { err ->
            return AuthActionResult.Failure(err)
        }
        if (!isInitialized()) {
            return AuthActionResult.Failure("Kimlik doğrulama servisi şu anda kullanılamıyor.")
        }
        if (getCurrentUser() == null) {
            return AuthActionResult.Failure("Yeniden doğrulama için aktif bir oturum bulunamadı.")
        }

        return try {
            backend.reauthenticateWithEmail(password)
            AuthActionResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AuthActionResult.Failure(
                message = AuthErrorMapper.mapExceptionToMessage(
                    throwable = e,
                    fallbackMessage = "Kimlik doğrulaması yenilenemedi. Şifrenizi kontrol edip tekrar deneyin."
                ),
                cause = e
            )
        }
    }

    override suspend fun reauthenticateWithGoogleIdToken(idToken: String): AuthActionResult {
        val cleanToken = idToken.trim()
        if (cleanToken.isEmpty()) {
            return AuthActionResult.Failure("Google kimlik belirteci alınamadı. Lütfen tekrar deneyin.")
        }
        if (!isInitialized()) {
            return AuthActionResult.Failure("Kimlik doğrulama servisi şu anda kullanılamıyor.")
        }
        if (getCurrentUser() == null) {
            return AuthActionResult.Failure("Yeniden doğrulama için aktif bir oturum bulunamadı.")
        }

        return try {
            backend.reauthenticateWithGoogleIdToken(cleanToken)
            AuthActionResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AuthActionResult.Failure(
                message = AuthErrorMapper.mapGoogleAuthExceptionToMessage(
                    throwable = e,
                    fallbackMessage = "Google hesabı yeniden doğrulanamadı. Lütfen tekrar deneyin."
                ),
                cause = e
            )
        }
    }

    override suspend fun deleteCurrentAccount(): AuthDeleteResult {
        if (!isInitialized()) {
            return AuthDeleteResult.Failure("Kimlik doğrulama servisi şu anda kullanılamıyor.")
        }
        if (getCurrentUser() == null) {
            return AuthDeleteResult.Failure("Silinecek aktif bir oturum bulunamadı.")
        }

        return try {
            backend.deleteCurrentAccount()
            AuthDeleteResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (AuthErrorMapper.isRequiresRecentLogin(e)) {
                AuthDeleteResult.RequiresRecentLogin(
                    message = AuthErrorMapper.mapExceptionToMessage(
                        throwable = e,
                        fallbackMessage = "Güvenlik nedeniyle hesabınızı silmeden önce yeniden doğrulama yapmanız gerekiyor."
                    )
                )
            } else {
                AuthDeleteResult.Failure(
                    message = AuthErrorMapper.mapExceptionToMessage(
                        throwable = e,
                        fallbackMessage = "Hesap silinemedi. İnternet bağlantınızı kontrol edip tekrar deneyin."
                    ),
                    cause = e
                )
            }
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
