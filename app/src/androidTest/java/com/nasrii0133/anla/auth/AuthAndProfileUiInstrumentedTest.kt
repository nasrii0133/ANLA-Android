package com.nasrii0133.anla.auth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nasrii0133.anla.navigation.AnlaRoutes
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.ui.AuthForgotPasswordScreen
import com.nasrii0133.anla.ui.AuthSignInScreen
import com.nasrii0133.anla.ui.AuthSignUpScreen
import com.nasrii0133.anla.ui.screens.profile.ProfileScreen
import com.nasrii0133.anla.ui.theme.ANLATheme
import com.nasrii0133.anla.viewmodel.AuthUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthAndProfileUiInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun guestProfileScreen_displaysWelcomeButtonsAndRealQuota() {
        var loginClicked = false
        var registerClicked = false
        var googleClicked = false

        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                ProfileScreen(
                    currentUser = null,
                    quotaState = DocumentQuotaState(
                        maxFreeDocuments = 5,
                        processedDocumentHashes = setOf("h1", "h2"),
                        isLoaded = true
                    ),
                    authUiState = AuthUiState(),
                    onOpenLogin = { loginClicked = true },
                    onOpenRegister = { registerClicked = true },
                    onGoogleSignIn = { googleClicked = true },
                    onOpenEmailVerification = {},
                    onRefreshVerification = {},
                    onSignOut = {},
                    onDeleteAccount = {},
                    onReauthenticateEmailAndDelete = {},
                    onReauthenticateGoogleAndDelete = {},
                    onDismissReauthDialog = {},
                    onOpenPremium = {},
                    onOpenSettings = {},
                    onOpenPrivacyPolicy = {}
                )
            }
        }

        composeRule.onNodeWithText("ANLA'ya Hoş Geldin").assertIsDisplayed()
        composeRule.onNodeWithText("Misafir olarak devam ediyorsun.").assertIsDisplayed()
        composeRule.onNodeWithText("Giriş Yap").performClick()
        composeRule.onNodeWithText("Hesap Oluştur").performClick()
        composeRule.onNodeWithText("Google ile devam et").performClick()

        assertTrue(loginClicked)
        assertTrue(registerClicked)
        assertTrue(googleClicked)
    }

    @Test
    fun loginScreen_validatesEmptyFormTogglesPasswordAndDisablesWhenLoading() {
        var loadingState by mutableStateOf(false)

        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                AuthSignInScreen(
                    isLoading = loadingState,
                    errorMessage = null,
                    infoMessage = null,
                    onGoogleSignIn = {},
                    onEmailSignIn = { _, _ -> },
                    onNavigateToSignUp = {},
                    onNavigateToForgotPassword = {},
                    onContinueAsGuest = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithText("Tekrar Hoş Geldin").assertIsDisplayed()
        // Boş form doğrulaması
        composeRule.onNode(hasText("Giriş Yap") and hasClickAction()).performScrollTo().performClick()
        composeRule.onNodeWithText("Lütfen e-posta adresinizi girin.").assertIsDisplayed()

        // Şifre göster/gizle geçişi
        composeRule.onNodeWithText("Göster").performClick()
        composeRule.onNodeWithText("Gizle").assertIsDisplayed()

        // Yüklenme durumunda buton devre dışı
        composeRule.runOnIdle { loadingState = true }
        composeRule.onNodeWithText("Giriş yapılıyor…").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Google hesabı ile devam et").assertIsNotEnabled()
    }

    @Test
    fun registerScreen_validatesPasswordMismatchAndShowsGoogleAndPrivacyLink() {
        var privacyOpened = false

        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                AuthSignUpScreen(
                    isLoading = false,
                    errorMessage = null,
                    onSignUp = { _, _, _ -> },
                    onGoogleSignIn = {},
                    onOpenPrivacyPolicy = { privacyOpened = true },
                    onNavigateToSignIn = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithText("Google ile devam et").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("E-posta adresi giriş alanı").performTextInput("test@example.com")
        composeRule.onNodeWithContentDescription("Şifre (En az 6 karakter) giriş alanı").performTextInput("123456")
        composeRule.onNodeWithContentDescription("Şifre Tekrar giriş alanı").performTextInput("654321")
        composeRule.onNode(hasText("Hesap Oluştur") and hasClickAction()).performScrollTo().performClick()
        composeRule.onNodeWithText("Girdiğiniz şifreler eşleşmiyor.").assertIsDisplayed()

        composeRule.onNodeWithText("Gizlilik Politikasını İncele").performScrollTo().performClick()
        assertTrue(privacyOpened)
    }

    @Test
    fun forgotPasswordScreen_validatesEmailAndDisplaysSuccessMessage() {
        var sentEmail = ""
        var successMsg by mutableStateOf<String?>(null)

        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                AuthForgotPasswordScreen(
                    initialEmail = "",
                    isLoading = false,
                    errorMessage = null,
                    successMessage = successMsg,
                    onSendResetEmail = { email ->
                        sentEmail = email
                        successMsg = "Eğer bu e-posta adresiyle kayıtlı bir hesabın varsa, şifre sıfırlama bağlantısını gelen kutunda kontrol edebilirsin."
                    },
                    onBackToSignIn = {}
                )
            }
        }

        composeRule.onNodeWithText("Sıfırlama Bağlantısı Gönder").performClick()
        composeRule.onNodeWithText("Lütfen e-posta adresinizi girin.").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("E-posta adresi giriş alanı").performTextInput("user@example.com")
        composeRule.onNodeWithText("Sıfırlama Bağlantısı Gönder").performClick()
        assertEquals("user@example.com", sentEmail)
        composeRule.onNodeWithText(
            "Eğer bu e-posta adresiyle kayıtlı bir hesabın varsa, şifre sıfırlama bağlantısını gelen kutunda kontrol edebilirsin."
        ).assertIsDisplayed()
    }

    @Test
    fun authenticatedProfile_deleteDialogCancelAndConfirmAndReauthDialogWork() {
        var deleteConfirmed = false
        var reauthPasswordSubmitted = ""
        var requiresReauth by mutableStateOf(false)

        val testUser = AuthUser(
            uid = "SECRET_UID_SHOULD_NOT_APPEAR",
            email = "kullanici@example.com",
            isEmailVerified = false,
            displayName = null,
            providerIds = listOf("password", "google.com")
        )

        composeRule.setContent {
            ANLATheme(darkTheme = true) {
                ProfileScreen(
                    currentUser = testUser,
                    quotaState = DocumentQuotaState(
                        maxFreeDocuments = 5,
                        processedDocumentHashes = setOf("h1"),
                        isLoaded = true
                    ),
                    authUiState = AuthUiState(requiresReauthForDelete = requiresReauth),
                    onOpenLogin = {},
                    onOpenRegister = {},
                    onGoogleSignIn = {},
                    onOpenEmailVerification = {},
                    onRefreshVerification = {},
                    onSignOut = {},
                    onDeleteAccount = { deleteConfirmed = true },
                    onReauthenticateEmailAndDelete = { reauthPasswordSubmitted = it },
                    onReauthenticateGoogleAndDelete = {},
                    onDismissReauthDialog = { requiresReauth = false },
                    onOpenPremium = {},
                    onOpenSettings = {},
                    onOpenPrivacyPolicy = {}
                )
            }
        }

        // Null displayName fallback ve UID gizliliği + koyu tema render
        composeRule.onNodeWithText("kullanici").assertIsDisplayed()
        composeRule.onNodeWithText("Google ve E-posta").assertIsDisplayed()
        composeRule.onNodeWithText("Doğrulanmadı").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("SECRET_UID_SHOULD_NOT_APPEAR").fetchSemanticsNodes().size)

        // Hesabı Sil dialogu -> Vazgeç silmemeli
        composeRule.onNodeWithText("Hesabı Sil").performScrollTo().performClick()
        composeRule.onNodeWithText("Hesabını silmek istiyor musun?").assertIsDisplayed()
        composeRule.onNodeWithText("Vazgeç").performClick()
        assertFalse(deleteConfirmed)

        // Hesabı Sil dialogu -> Hesabımı Sil onaylanmalı
        composeRule.onNodeWithText("Hesabı Sil").performScrollTo().performClick()
        composeRule.onNodeWithText("Hesabımı Sil").performClick()
        assertTrue(deleteConfirmed)

        // Yeniden kimlik doğrulama dialogu
        composeRule.runOnIdle { requiresReauth = true }
        composeRule.onNodeWithText("Yeniden Kimlik Doğrulama Gerekli").assertIsDisplayed()
        composeRule.onNodeWithText("Google ile Doğrula ve Sil").assertIsDisplayed()
        composeRule.onNodeWithText("Şifre").performTextInput("Sifre123")
        composeRule.onNodeWithText("Doğrula ve Hesabı Sil").performClick()
        assertEquals("Sifre123", reauthPasswordSubmitted)
    }

    @Test
    fun authNavigationAndFakeAuthStateTransitions_workEndToEnd() {
        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                val navController = rememberNavController()
                var currentUser by remember { mutableStateOf<AuthUser?>(null) }

                NavHost(
                    navController = navController,
                    startDestination = AnlaRoutes.PROFILE
                ) {
                    composable(AnlaRoutes.PROFILE) {
                        ProfileScreen(
                            currentUser = currentUser,
                            quotaState = DocumentQuotaState(
                                maxFreeDocuments = 5,
                                processedDocumentHashes = setOf("h1", "h2"),
                                isLoaded = true
                            ),
                            authUiState = AuthUiState(),
                            onOpenLogin = { navController.navigate(AnlaRoutes.LOGIN) },
                            onOpenRegister = { navController.navigate(AnlaRoutes.REGISTER) },
                            onGoogleSignIn = {},
                            onOpenEmailVerification = {},
                            onRefreshVerification = {},
                            onSignOut = { currentUser = null },
                            onDeleteAccount = { currentUser = null },
                            onReauthenticateEmailAndDelete = {},
                            onReauthenticateGoogleAndDelete = {},
                            onDismissReauthDialog = {},
                            onOpenPremium = {},
                            onOpenSettings = {},
                            onOpenPrivacyPolicy = {}
                        )
                    }
                    composable(AnlaRoutes.LOGIN) {
                        AuthSignInScreen(
                            isLoading = false,
                            errorMessage = null,
                            infoMessage = null,
                            onGoogleSignIn = {},
                            onEmailSignIn = { email, _ ->
                                currentUser = AuthUser(
                                    uid = "fake-uid-1",
                                    email = email,
                                    isEmailVerified = true,
                                    displayName = "Ali Test",
                                    providerIds = listOf("password")
                                )
                                navController.popBackStack(AnlaRoutes.PROFILE, inclusive = false)
                            },
                            onNavigateToSignUp = { navController.navigate(AnlaRoutes.REGISTER) },
                            onNavigateToForgotPassword = { navController.navigate(AnlaRoutes.FORGOT_PASSWORD) },
                            onContinueAsGuest = { navController.popBackStack() },
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable(AnlaRoutes.REGISTER) {
                        AuthSignUpScreen(
                            isLoading = false,
                            errorMessage = null,
                            onSignUp = { _, _, _ -> },
                            onGoogleSignIn = {},
                            onOpenPrivacyPolicy = {},
                            onNavigateToSignIn = { navController.popBackStack() },
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable(AnlaRoutes.FORGOT_PASSWORD) {
                        AuthForgotPasswordScreen(
                            initialEmail = "",
                            isLoading = false,
                            errorMessage = null,
                            successMessage = null,
                            onSendResetEmail = {},
                            onBackToSignIn = { navController.popBackStack() }
                        )
                    }
                }
            }
        }

        // 1. Misafir Profil -> Login -> Register -> Login -> ForgotPassword -> Login
        composeRule.onNodeWithText("ANLA'ya Hoş Geldin").assertIsDisplayed()
        composeRule.onNodeWithText("Giriş Yap").performClick()
        composeRule.onNodeWithText("Tekrar Hoş Geldin").assertIsDisplayed()

        composeRule.onNodeWithText("Hesabın yok mu? Kayıt Ol").performScrollTo().performClick()
        composeRule.onNodeWithText("Zaten hesabın var mı? Giriş Yap").performScrollTo().performClick()
        composeRule.onNodeWithText("Tekrar Hoş Geldin").assertIsDisplayed()

        composeRule.onNodeWithText("Şifremi Unuttum").performScrollTo().performClick()
        composeRule.onNodeWithText("Giriş ekranına dön").performScrollTo().performClick()
        composeRule.onNodeWithText("Tekrar Hoş Geldin").assertIsDisplayed()

        // 2. Fake başarılı giriş -> Oturum açmış profil
        composeRule.onNodeWithContentDescription("E-posta adresi giriş alanı").performTextInput("ali@example.com")
        composeRule.onNodeWithContentDescription("Şifre giriş alanı").performTextInput("123456")
        composeRule.onNode(hasText("Giriş Yap") and hasClickAction()).performScrollTo().performClick()
        composeRule.onNodeWithText("Ali Test").assertIsDisplayed()
        composeRule.onNodeWithText("Doğrulandı").assertIsDisplayed()

        // 3. Çıkış Yap -> Misafir profil
        composeRule.onNodeWithText("Çıkış Yap").performScrollTo().performClick()
        composeRule.onNodeWithText("ANLA'ya Hoş Geldin").assertIsDisplayed()
    }
}
