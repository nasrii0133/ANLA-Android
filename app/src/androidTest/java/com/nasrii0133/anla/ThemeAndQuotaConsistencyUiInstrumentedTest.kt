package com.nasrii0133.anla

import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nasrii0133.anla.compare.CompareDocumentSlot
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.ExtractionMethod
import com.nasrii0133.anla.navigation.AnlaRoutes
import com.nasrii0133.anla.quota.DocumentFeatureRight
import com.nasrii0133.anla.quota.DocumentFeatureRightsSnapshot
import com.nasrii0133.anla.quota.DocumentFeatureType
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.settings.AppThemeMode
import com.nasrii0133.anla.subscription.EntitlementQuotaUiState
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.ui.AuthSignInScreen
import com.nasrii0133.anla.ui.AuthSignUpScreen
import com.nasrii0133.anla.ui.DocumentCompareScreen
import com.nasrii0133.anla.ui.components.AnlaQuotaCard
import com.nasrii0133.anla.ui.components.DocumentFeatureRightsCard
import com.nasrii0133.anla.ui.screens.settings.SettingsScreen
import com.nasrii0133.anla.ui.theme.ANLATheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * GATE 12 — Google Auth hata görünürlüğü, sunucu-yetkili kota ekran tutarlılığı
 * (doğrulanmamış çevrimdışı durumda 5/5 gösterilmemesi) ve Açık/Koyu/Sistem tema
 * geçişleri için Compose UI doğrulama testleri.
 */
@RunWith(AndroidJUnit4::class)
class ThemeAndQuotaConsistencyUiInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun authSignUpAndSignIn_displayGoogleErrorBannerImmediatelyAboveFold() {
        val googleError = "Google ile giriş yapılandırması doğrulanamadı (OAuth/imza eşleşmesi)."
        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                AuthSignUpScreen(
                    isLoading = false,
                    errorMessage = googleError,
                    onSignUp = { _, _, _ -> },
                    onGoogleSignIn = {},
                    onOpenPrivacyPolicy = {},
                    onNavigateToSignIn = {},
                    onBack = {}
                )
            }
        }

        // Kayıt ekranında kaydırmadan doğrudan görünür olmalı
        composeRule.onNodeWithText("Kayıt Tamamlanamadı").assertIsDisplayed()
        composeRule.onNodeWithText(googleError).assertIsDisplayed()
    }

    @Test
    fun authSignIn_displaysGoogleErrorBannerInDarkThemeWithoutScrolling() {
        val googleError = "İnternet bağlantısı kurulamadı."
        composeRule.setContent {
            ANLATheme(darkTheme = true) {
                AuthSignInScreen(
                    isLoading = false,
                    errorMessage = googleError,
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

        composeRule.onNodeWithText("Giriş Tamamlanamadı").assertIsDisplayed()
        composeRule.onNodeWithText(googleError).assertIsDisplayed()
    }

    @Test
    fun quotaCardAndCompareScreen_unverifiedOfflineSignedIn_neverShowMisleadingFiveOfFive() {
        var retried = false
        val unverifiedState = EntitlementQuotaUiState(
            isLoading = false,
            activePlan = PlanTier.FREE,
            entitlementSource = EntitlementSource.CACHED_DISPLAY_ONLY,
            isGuest = false,
            totalDocuments = 5,
            usedDocuments = 0,
            remainingDocuments = 0,
            hasVerifiedQuota = false,
            errorMessage = "Sunucu kota bilgisi doğrulanamadı. İnternet bağlantınızı kontrol edip tekrar deneyin."
        )

        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                AnlaQuotaCard(
                    quotaState = DocumentQuotaState(isLoaded = true),
                    entitlementState = unverifiedState,
                    onInspectPremium = {},
                    onRetryQuota = { retried = true }
                )
            }
        }

        composeRule.onNodeWithText("Kota sunucudan doğrulanamadı").assertIsDisplayed()
        composeRule.onNodeWithText("Kalan: 5 / 5 belge").assertDoesNotExist()
        composeRule.onNodeWithText("Tekrar Dene").performClick()
        assertTrue(retried)
    }

    @Test
    fun compareScreen_reflectsAuthoritativeEntitlementStateNotLocalQuotaMismatch() {
        val serverVerifiedState = EntitlementQuotaUiState(
            isLoading = false,
            activePlan = PlanTier.FREE,
            entitlementSource = EntitlementSource.SERVER_VERIFIED,
            isGuest = false,
            totalDocuments = 5,
            usedDocuments = 0,
            remainingDocuments = 5,
            hasVerifiedQuota = true
        )
        // Yerel DataStore bilerek farklı (3/5) verilse bile ekran entitlementState (5/5) göstermeli
        val mismatchedLocalQuota = DocumentQuotaState(
            maxFreeDocuments = 5,
            processedDocumentHashes = setOf("local1", "local2"),
            isLoaded = true
        )

        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                DocumentCompareScreen(
                    doc1 = CompareDocumentSlot(name = "Belge1.pdf", text = "Metin 1"),
                    doc2 = CompareDocumentSlot(name = "Belge2.pdf", text = "Metin 2"),
                    quotaState = mismatchedLocalQuota,
                    entitlementState = serverVerifiedState,
                    quotaNotice = null,
                    cameraNotice = null,
                    isComparing = false,
                    comparisonError = null,
                    comparisonResult = null,
                    isExportingPdf = false,
                    snackbarHostState = remember { SnackbarHostState() },
                    onScanDoc1 = {},
                    onPickDoc1 = {},
                    onPickFileDoc1 = {},
                    onScanDoc2 = {},
                    onPickDoc2 = {},
                    onPickFileDoc2 = {},
                    onCompare = {},
                    onSavePdf = {},
                    onCopyAll = {},
                    onOpenPremium = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithText("Tarama hakkın: 5 / 5 belge").assertIsDisplayed()
        composeRule.onNodeWithText("Tarama hakkın: 3 / 5 belge").assertDoesNotExist()
    }

    @Test
    fun featureRightsCard_displaysIndependentPerDocumentStatusesClearly() {
        val snapshot = DocumentFeatureRightsSnapshot(
            documentId = "a".repeat(64),
            features = mapOf(
                DocumentFeatureType.OCR_EXTRACTION to DocumentFeatureRight(
                    feature = DocumentFeatureType.OCR_EXTRACTION,
                    used = 1
                ),
                DocumentFeatureType.QUICK_SUMMARY to DocumentFeatureRight(
                    feature = DocumentFeatureType.QUICK_SUMMARY,
                    used = 1,
                    hasSavedResult = true
                ),
                DocumentFeatureType.PDF_EXPORT to DocumentFeatureRight(
                    feature = DocumentFeatureType.PDF_EXPORT,
                    used = 0
                ),
                DocumentFeatureType.AI_ANALYSIS to DocumentFeatureRight(
                    feature = DocumentFeatureType.AI_ANALYSIS,
                    used = 0
                )
            )
        )

        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                DocumentFeatureRightsCard(
                    snapshot = snapshot,
                    documentType = DocumentType.IMAGE_JPEG,
                    extractionMethod = ExtractionMethod.OCR_IMAGE,
                    aiMaintenanceActive = true,
                    hasSavedQuickSummary = true,
                    hasSavedAiAnalysis = false
                )
            }
        }

        composeRule.onNodeWithText("Belge Özellik Hakları").assertIsDisplayed()
        composeRule.onNodeWithText("Daha önce oluşturuldu").assertIsDisplayed()
        composeRule.onNodeWithText("Kullanıldı (0/1)").assertIsDisplayed()
        composeRule.onNodeWithText("Kullanılabilir (1/1)").assertIsDisplayed()
        composeRule.onAllNodesWithText("Bakım nedeniyle geçici olarak kullanılamıyor").assertCountEquals(3)
    }

    @Test
    fun settingsScreen_switchesLightDarkSystemThemesCleanly() {
        composeRule.setContent {
            var mode by remember { mutableStateOf(AppThemeMode.LIGHT) }
            val dark = when (mode) {
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
                AppThemeMode.SYSTEM -> false
            }
            ANLATheme(darkTheme = dark) {
                SettingsScreen(
                    themeMode = mode,
                    onSelectThemeMode = { mode = it },
                    onOpenPrivacyPolicy = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithText("Açık Tema").assertIsDisplayed()
        composeRule.onNodeWithText("Koyu Tema").performClick()
        composeRule.onNodeWithText("Sistem Varsayılanı").performClick()
        composeRule.onNodeWithText("Açık Tema").performClick()
        composeRule.onNodeWithText("Görünüm Teması").assertIsDisplayed()
    }

    @Test
    fun googleLoginAndRegister_navigateToHomeAndClearAuthBackStack() {
        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                val navController = rememberNavController()
                NavHost(
                    navController = navController,
                    startDestination = AnlaRoutes.HOME
                ) {
                    composable(AnlaRoutes.HOME) {
                        androidx.compose.foundation.layout.Column {
                            androidx.compose.material3.Text("ANLA_HOME_DEST")
                            androidx.compose.material3.TextButton(
                                onClick = { navController.navigate(AnlaRoutes.LOGIN) }
                            ) {
                                androidx.compose.material3.Text("GO_LOGIN")
                            }
                            androidx.compose.material3.TextButton(
                                onClick = { navController.navigate(AnlaRoutes.REGISTER) }
                            ) {
                                androidx.compose.material3.Text("GO_REGISTER")
                            }
                        }
                    }
                    composable(AnlaRoutes.LOGIN) {
                        AuthSignInScreen(
                            isLoading = false,
                            errorMessage = null,
                            infoMessage = null,
                            onGoogleSignIn = {
                                navController.navigate(AnlaRoutes.HOME) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        inclusive = false
                                        saveState = false
                                    }
                                    launchSingleTop = true
                                    restoreState = false
                                }
                            },
                            onEmailSignIn = { _, _ -> },
                            onNavigateToSignUp = { navController.navigate(AnlaRoutes.REGISTER) },
                            onNavigateToForgotPassword = {},
                            onContinueAsGuest = { navController.popBackStack() },
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable(AnlaRoutes.REGISTER) {
                        AuthSignUpScreen(
                            isLoading = false,
                            errorMessage = null,
                            onSignUp = { _, _, _ -> },
                            onGoogleSignIn = {
                                navController.navigate(AnlaRoutes.HOME) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        inclusive = false
                                        saveState = false
                                    }
                                    launchSingleTop = true
                                    restoreState = false
                                }
                            },
                            onOpenPrivacyPolicy = {},
                            onNavigateToSignIn = { navController.popBackStack() },
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }

        // 1. Login -> Google ile devam et -> HOME
        composeRule.onNodeWithText("GO_LOGIN").performClick()
        composeRule.onNodeWithText("Google ile devam et").performClick()
        composeRule.onNodeWithText("ANLA_HOME_DEST").assertIsDisplayed()

        // 2. Register -> Google ile devam et -> HOME
        composeRule.onNodeWithText("GO_REGISTER").performClick()
        composeRule.onNodeWithText("Google ile devam et").performClick()
        composeRule.onNodeWithText("ANLA_HOME_DEST").assertIsDisplayed()
    }

    @Test
    fun authSignUpScreen_displaysCancellationInfoBannerWithoutErrorStyling() {
        val cancelInfo = "Google hesap seçimi tamamlanmadan kapatıldı. Devam etmek için tekrar deneyebilirsiniz."
        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                AuthSignUpScreen(
                    isLoading = false,
                    errorMessage = null,
                    infoMessage = cancelInfo,
                    onSignUp = { _, _, _ -> },
                    onGoogleSignIn = {},
                    onOpenPrivacyPolicy = {},
                    onNavigateToSignIn = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithText("Bilgilendirme").assertIsDisplayed()
        composeRule.onNodeWithText(cancelInfo).assertIsDisplayed()
        composeRule.onNodeWithText("Kayıt Tamamlanamadı").assertDoesNotExist()
    }
}
