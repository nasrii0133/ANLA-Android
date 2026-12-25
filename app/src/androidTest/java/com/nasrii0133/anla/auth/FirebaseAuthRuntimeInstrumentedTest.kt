package com.nasrii0133.anla.auth

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FirebaseAuthRuntimeInstrumentedTest {

    @Test
    fun firebaseApp_isAutoInitializedWithValidProjectConfig() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val apps = FirebaseApp.getApps(context)

        assertTrue("FirebaseApp otomatik başlatılmış olmalıydı", apps.isNotEmpty())

        val defaultApp = FirebaseApp.getInstance()
        assertNotNull(defaultApp)
        assertEquals("anla-f9e70", defaultApp.options.projectId)
        assertFalse(defaultApp.options.applicationId.isNullOrBlank())
        assertFalse(defaultApp.options.apiKey.isNullOrBlank())
    }

    @Test
    fun firebaseAuthRepository_initializesInSignedOutGuestState() = runBlocking {
        val auth = FirebaseAuth.getInstance()
        assertNotNull(auth)

        val repository = FirebaseAuthRepository.create()
        assertTrue(repository.isInitialized())
        assertNotNull(repository.firebaseAuthOrNull())
        assertNull(repository.getCurrentUser())
        assertNull(repository.getCurrentUid())
        assertNull(repository.getCurrentEmail())
        assertFalse(repository.isEmailVerified())

        val initialState = repository.authState.first()
        assertEquals(AuthState.SignedOut, initialState)

        val signOutResult = repository.signOut()
        assertEquals(AuthActionResult.Success, signOutResult)
    }
}
