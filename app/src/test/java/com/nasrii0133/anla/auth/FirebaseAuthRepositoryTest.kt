package com.nasrii0133.anla.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirebaseAuthRepositoryTest {

    private class FakeAuthBackend(
        var available: Boolean = true,
        var user: AuthUser? = null,
        var throwOnObserve: Boolean = false,
        var throwOnSignOut: Boolean = false
    ) : AuthBackend {

        private val listeners = mutableListOf<(AuthUser?) -> Unit>()
        val listenerRegistered = CompletableDeferred<Unit>()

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

        // Listener kaydı tamamlandıktan sonra giriş ve çıkış olaylarını gönder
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

        val throwingBackend = FakeAuthBackend(available = true, throwOnObserve = true)
        val throwingRepo = FirebaseAuthRepository(throwingBackend)
        assertTrue(throwingRepo.authState.first() is AuthState.Error)
    }
}
