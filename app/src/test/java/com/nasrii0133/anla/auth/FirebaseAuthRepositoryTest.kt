package com.nasrii0133.anla.auth

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.nasrii0133.anla.quota.DataStoreDocumentQuotaRepository
import com.nasrii0133.anla.quota.DocumentFingerprint
import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.quota.QuotaCommitResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FirebaseAuthRepositoryTest {

    private class FakeAuthBackend(
        var available: Boolean = true,
        var user: AuthUser? = null,
        var throwOnObserve: Boolean = false,
        var throwOnSignOut: Boolean = false,
        var signInException: Exception? = null,
        var signUpException: Exception? = null,
        var googleSignInException: Exception? = null,
        var verificationEmailSentOnSignUp: Boolean = true,
        var sendVerificationException: Exception? = null,
        var reloadException: Exception? = null,
        var passwordResetException: Exception? = null,
        var reloadedUserOverride: AuthUser? = null
    ) : AuthBackend {

        private val listeners = mutableListOf<(AuthUser?) -> Unit>()
        val listenerRegistered = CompletableDeferred<Unit>()
        var lastSignInEmail: String? = null
        var lastPasswordResetEmail: String? = null
        var lastGoogleToken: String? = null
        var sendVerificationCallCount: Int = 0

        override fun isAvailable(): Boolean = available

        override fun currentUser(): AuthUser? = user

        override fun observeUser(onUserChanged: (AuthUser?) -> Unit): () -> Unit {
            if (throwOnObserve) {
                throw IllegalStateException("Listener hatası")
            }
            listeners.add(onUserChanged)
            onUserChanged(user)
            listenerRegistered.complete(Unit)
            return { listeners.remove(onUserChanged) }
        }

        override suspend fun signInWithEmail(email: String, password: String): AuthUser {
            signInException?.let { throw it }
            lastSignInEmail = email
            val signedIn = AuthUser(
                uid = "uid-email-001",
                email = email,
                isEmailVerified = true,
                displayName = "Test Kullanıcısı"
            )
            emitUser(signedIn)
            return signedIn
        }

        override suspend fun signUpWithEmail(
            email: String,
            password: String,
            displayName: String?
        ): Pair<AuthUser, Boolean> {
            signUpException?.let { throw it }
            val created = AuthUser(
                uid = "uid-signup-002",
                email = email,
                isEmailVerified = false,
                displayName = displayName
            )
            emitUser(created)
            return created to verificationEmailSentOnSignUp
        }

        override suspend fun signInWithGoogleIdToken(idToken: String): AuthUser {
            googleSignInException?.let { throw it }
            lastGoogleToken = idToken
            val googleUser = AuthUser(
                uid = "uid-google-003",
                email = "google.user@example.com",
                isEmailVerified = true,
                displayName = "Google Kullanıcısı"
            )
            emitUser(googleUser)
            return googleUser
        }

        override suspend fun sendEmailVerification() {
            sendVerificationException?.let { throw it }
            if (user == null) {
                throw IllegalStateException("Aktif oturum yok")
            }
            sendVerificationCallCount++
        }

        override suspend fun reloadCurrentUser(): AuthUser {
            reloadException?.let { throw it }
            val current = reloadedUserOverride ?: user
                ?: throw IllegalStateException("Aktif oturum yok")
            emitUser(current)
            return current
        }

        override suspend fun sendPasswordResetEmail(email: String) {
            passwordResetException?.let { throw it }
            lastPasswordResetEmail = email
        }

        override fun signOut() {
            if (throwOnSignOut) {
                throw RuntimeException("SignOut hatası")
            }
            emitUser(null)
        }

        fun emitUser(newUser: AuthUser?) {
            user = newUser
            listeners.toList().forEach { it(newUser) }
        }
    }

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun whenSignedOut_returnsNullUserAndSignedOutState() = runBlocking {
        val backend = FakeAuthBackend(available = true, user = null)
        val repository = FirebaseAuthRepository(backend)

        assertTrue(repository.isInitialized())
        assertNull(repository.getCurrentUser())
        assertNull(repository.getCurrentUid())
        assertNull(repository.getCurrentEmail())
        assertFalse(repository.isEmailVerified())

        val state = repository.authState.first()
        assertEquals(AuthState.SignedOut, state)
    }

    @Test
    fun whenUserPresent_returnsMappedUserDetailsAndAuthenticatedState() = runBlocking {
        val expectedUser = AuthUser(
            uid = "uid-test-123",
            email = "test@example.com",
            isEmailVerified = true,
            displayName = "Test Kullanıcı"
        )
        val backend = FakeAuthBackend(available = true, user = expectedUser)
        val repository = FirebaseAuthRepository(backend)

        assertEquals(expectedUser, repository.getCurrentUser())
        assertEquals("uid-test-123", repository.getCurrentUid())
        assertEquals("test@example.com", repository.getCurrentEmail())
        assertTrue(repository.isEmailVerified())

        val state = repository.authState.first()
        assertEquals(AuthState.Authenticated(expectedUser), state)
    }

    @Test
    fun authStateFlow_tracksSignInAndSignOutTransitions() = runBlocking {
        val backend = FakeAuthBackend(available = true, user = null)
        val repository = FirebaseAuthRepository(backend)
        val testUser = AuthUser(
            uid = "uid-flow-456",
            email = "kullanici@example.com",
            isEmailVerified = false
        )

        val collected = mutableListOf<AuthState>()
        val job = launch {
            repository.authState.take(3).toList(collected)
        }

        backend.listenerRegistered.await()
        backend.emitUser(testUser)
        val signOutResult = repository.signOut()
        assertEquals(AuthActionResult.Success, signOutResult)

        job.join()

        assertEquals(3, collected.size)
        assertEquals(AuthState.SignedOut, collected[0])
        assertEquals(AuthState.Authenticated(testUser), collected[1])
        assertEquals(AuthState.SignedOut, collected[2])
        assertNull(repository.getCurrentUser())
    }

    @Test
    fun signInWithEmail_validatesInputAndAuthenticates() = runBlocking {
        val backend = FakeAuthBackend()
        val repository = FirebaseAuthRepository(backend)

        val invalidEmail = repository.signInWithEmail("gecersiz-eposta", "123456")
        assertTrue(invalidEmail is AuthUserActionResult.Failure)

        val blankPass = repository.signInWithEmail("test@example.com", "")
        assertTrue(blankPass is AuthUserActionResult.Failure)

        val success = repository.signInWithEmail("  test@example.com  ", "123456")
        assertTrue(success is AuthUserActionResult.Success)
        val user = (success as AuthUserActionResult.Success).user
        assertEquals("test@example.com", user.email)
        assertEquals("test@example.com", backend.lastSignInEmail)
    }

    @Test
    fun signUpWithEmail_validatesPasswordAndTracksVerificationStatus() = runBlocking {
        val backend = FakeAuthBackend(verificationEmailSentOnSignUp = true)
        val repository = FirebaseAuthRepository(backend)

        val shortPass = repository.signUpWithEmail("yeni@example.com", "12345", "Ali")
        assertTrue(shortPass is AuthUserActionResult.Failure)

        val created = repository.signUpWithEmail("yeni@example.com", "GucluSifre1", "  Ayşe Yılmaz ")
        assertTrue(created is AuthUserActionResult.Success)
        val success = created as AuthUserActionResult.Success
        assertEquals("yeni@example.com", success.user.email)
        assertEquals("Ayşe Yılmaz", success.user.displayName)
        assertFalse(success.user.isEmailVerified)
        assertTrue(success.verificationEmailSent)

        // Doğrulama tekrar gönderme ve yenileme
        assertEquals(AuthActionResult.Success, repository.sendEmailVerification())
        assertEquals(1, backend.sendVerificationCallCount)

        backend.reloadedUserOverride = success.user.copy(isEmailVerified = true)
        val reloaded = repository.reloadCurrentUser()
        assertTrue(reloaded is AuthUserActionResult.Success)
        assertTrue((reloaded as AuthUserActionResult.Success).user.isEmailVerified)
    }

    @Test
    fun signInWithGoogleIdToken_rejectsBlankAndAuthenticatesValidToken() = runBlocking {
        val backend = FakeAuthBackend()
        val repository = FirebaseAuthRepository(backend)

        val blankResult = repository.signInWithGoogleIdToken("   ")
        assertTrue(blankResult is AuthUserActionResult.Failure)

        val validResult = repository.signInWithGoogleIdToken("fake-google-id-token")
        assertTrue(validResult is AuthUserActionResult.Success)
        assertEquals("fake-google-id-token", backend.lastGoogleToken)
        assertEquals("google.user@example.com", (validResult as AuthUserActionResult.Success).user.email)
    }

    @Test
    fun sendPasswordResetEmail_validatesAndCallsBackend() = runBlocking {
        val backend = FakeAuthBackend()
        val repository = FirebaseAuthRepository(backend)

        val invalid = repository.sendPasswordResetEmail("hatali")
        assertTrue(invalid is AuthActionResult.Failure)

        val valid = repository.sendPasswordResetEmail(" kullanici@example.com ")
        assertEquals(AuthActionResult.Success, valid)
        assertEquals("kullanici@example.com", backend.lastPasswordResetEmail)
    }

    @Test
    fun inputValidatorAndErrorMapper_returnClearTurkishMessages() {
        assertNotNull(AuthInputValidator.validateEmail(""))
        assertNotNull(AuthInputValidator.validateEmail("abc@"))
        assertNull(AuthInputValidator.validateEmail("ornek.kullanici+1@domain.com"))

        assertNotNull(AuthInputValidator.validateSignUpPassword("12345", "12345"))
        assertNotNull(AuthInputValidator.validateSignUpPassword("123456", "654321"))
        assertNull(AuthInputValidator.validateSignUpPassword("123456", "123456"))

        assertTrue(AuthErrorMapper.mapErrorCode("ERROR_EMAIL_ALREADY_IN_USE")!!.contains("kayıtlı"))
        assertTrue(AuthErrorMapper.mapErrorCode("ERROR_INVALID_CREDENTIAL")!!.contains("hatalı"))
        assertTrue(AuthErrorMapper.mapErrorCode("ERROR_WEAK_PASSWORD")!!.contains("zayıf"))
        assertTrue(AuthErrorMapper.mapErrorCode("ERROR_NETWORK_REQUEST_FAILED")!!.contains("İnternet"))
    }

    @Test
    fun signInAndSignOut_doNotResetFreeDocumentQuota() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(tempFolder.root, "auth_quota_preservation.preferences_pb") }
            )
            val quotaManager = DocumentQuotaManager(DataStoreDocumentQuotaRepository(dataStore))
            val backend = FakeAuthBackend()
            val authRepository = FirebaseAuthRepository(backend)

            // Misafir olarak 2 belge işlensin -> 5'ten 3'e düşmeli
            val doc1 = requireNotNull(DocumentFingerprint.sha256FromText("Belge 1 içeriği"))
            val doc2 = requireNotNull(DocumentFingerprint.sha256FromText("Belge 2 içeriği"))
            assertTrue(quotaManager.processDocumentWithQuota(doc1) { true } is QuotaCommitResult.Consumed)
            assertTrue(quotaManager.processDocumentWithQuota(doc2) { true } is QuotaCommitResult.Consumed)
            assertEquals(3, quotaManager.getCurrentState().remainingDocuments)

            // E-posta ile giriş -> kota sıfırlanmamalı, Premium'a geçmemeli
            val signInRes = authRepository.signInWithEmail("test@example.com", "123456")
            assertTrue(signInRes is AuthUserActionResult.Success)
            assertEquals(3, quotaManager.getCurrentState().remainingDocuments)
            assertEquals(2, quotaManager.getCurrentState().usedDocuments)

            // Google token ile giriş -> kota yine korunmalı
            val googleRes = authRepository.signInWithGoogleIdToken("fake-token-123")
            assertTrue(googleRes is AuthUserActionResult.Success)
            assertEquals(3, quotaManager.getCurrentState().remainingDocuments)
            assertEquals(2, quotaManager.getCurrentState().usedDocuments)

            // Çıkış -> kota yine korunmalı
            assertEquals(AuthActionResult.Success, authRepository.signOut())
            assertEquals(3, quotaManager.getCurrentState().remainingDocuments)
            assertEquals(2, quotaManager.getCurrentState().usedDocuments)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun whenBackendThrowsOnSignOut_returnsFailureSafely() = runBlocking {
        val backend = FakeAuthBackend(available = true, throwOnSignOut = true)
        val repository = FirebaseAuthRepository(backend)

        val result = repository.signOut()
        assertTrue(result is AuthActionResult.Failure)
        val failure = result as AuthActionResult.Failure
        assertTrue(failure.message.isNotBlank())
    }

    @Test
    fun whenBackendUnavailableOrObserveThrows_emitsErrorWithoutCrashing() = runBlocking {
        val unavailableBackend = FakeAuthBackend(available = false)
        val unavailableRepo = FirebaseAuthRepository(unavailableBackend)

        assertFalse(unavailableRepo.isInitialized())
        assertNull(unavailableRepo.getCurrentUser())
        assertTrue(unavailableRepo.authState.first() is AuthState.Error)
        assertTrue(unavailableRepo.signOut() is AuthActionResult.Failure)
        assertTrue(unavailableRepo.signInWithEmail("a@b.com", "123456") is AuthUserActionResult.Failure)
        assertTrue(unavailableRepo.sendPasswordResetEmail("a@b.com") is AuthActionResult.Failure)

        val throwingBackend = FakeAuthBackend(available = true, throwOnObserve = true)
        val throwingRepo = FirebaseAuthRepository(throwingBackend)
        assertTrue(throwingRepo.authState.first() is AuthState.Error)
    }
}
