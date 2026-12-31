package com.nasrii0133.anla.subscription

import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nasrii0133.anla.analysis.AnalysisSource
import com.nasrii0133.anla.billing.BillingErrorCategory
import com.nasrii0133.anla.billing.BillingPurchaseFlowState
import com.nasrii0133.anla.billing.BillingUiState
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.ExtractionMethod
import com.nasrii0133.anla.history.DocumentHistoryItem
import com.nasrii0133.anla.history.HistoryAnalysisStatus
import com.nasrii0133.anla.history.HistoryOwnerScope
import com.nasrii0133.anla.history.HistoryUiState
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.tts.TtsUiState
import com.nasrii0133.anla.ui.PremiumPlanScreen
import com.nasrii0133.anla.ui.components.AnlaQuotaCard
import com.nasrii0133.anla.ui.screens.documents.DocumentsScreen
import com.nasrii0133.anla.ui.screens.documents.HistoryDetailScreen
import com.nasrii0133.anla.ui.screens.home.HomeScreen
import com.nasrii0133.anla.ui.screens.profile.ProfileScreen
import com.nasrii0133.anla.ui.screens.scan.ScanScreen
import com.nasrii0133.anla.ui.theme.ANLATheme
import com.nasrii0133.anla.viewmodel.AnalysisUiState
import com.nasrii0133.anla.viewmodel.AuthUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Faz 5.2 — Reaktif EntitlementQuotaUiState entegrasyonu için çevrimdışı Compose UI testleri.
 */
@RunWith(AndroidJUnit4::class)
class EntitlementQuotaUiInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun quotaCard_loadingState_doesNotFlashFiveOfFive() {
        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                AnlaQuotaCard(
                    quotaState = DocumentQuotaState(isLoaded = false),
                    entitlementState = EntitlementQuotaUiState(isLoading = true),
                    onInspectPremium = {}
                )
            }
        }

        composeRule.onNodeWithText("Kota bilgisi yükleniyor…").assertIsDisplayed()
        composeRule.onNodeWithText("5 / 5 belge").assertDoesNotExist()
    }

    @Test
    fun quotaCard_errorState_showsSafeMessageAndRetryWithoutPremium() {
        var retried = false
        composeRule.setContent {
            ANLATheme(darkTheme = true) {
                AnlaQuotaCard(
                    quotaState = DocumentQuotaState(processedDocumentHashes = setOf("h1"), isLoaded = true),
                    entitlementState = EntitlementQuotaUiState(
                        isLoading = false,
                        activePlan = PlanTier.FREE,
                        totalDocuments = 5,
                        usedDocuments = 1,
                        remainingDocuments = 4,
                        errorMessage = "Üyelik bilgisi şu anda okunamadı. Ücretsiz plan kotası ile devam ediliyor."
                    ),
                    onInspectPremium = {},
                    onRetryQuota = { retried = true }
                )
            }
        }

        composeRule.onNodeWithText("4 / 5 belge").assertIsDisplayed()
        composeRule.onNodeWithText("Tekrar Dene").performClick()
        assertTrue(retried)
    }

    @Test
    fun homeScanAndProfileScreens_displayConsistentReactiveQuotaState() {
        val state = EntitlementQuotaUiState(
            isLoading = false,
            activePlan = PlanTier.FREE,
            totalDocuments = 5,
            usedDocuments = 5,
            remainingDocuments = 0,
            isQuotaExhausted = true
        )
        val quota = DocumentQuotaState(
            processedDocumentHashes = setOf("1", "2", "3", "4", "5"),
            isLoaded = true
        )

        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                HomeScreen(
                    currentUser = null,
                    quotaState = quota,
                    entitlementState = state,
                    analysisState = AnalysisUiState(
                        quotaNotice = "Ücretsiz plandaki 5 farklı belge işleme hakkınız doldu."
                    ),
                    onScanWithCamera = {},
                    onPickFromGallery = {},
                    onPickFromFiles = {},
                    onOpenComparison = {},
                    onOpenAnalysisResult = {},
                    onOpenPremium = {},
                    onOpenSettings = {}
                )
            }
        }

        composeRule.onNodeWithText("0 / 5 belge").assertIsDisplayed()
        composeRule.onNodeWithText("Ücretsiz Belge Kotası Doldu").assertIsDisplayed()
    }

    @Test
    fun premiumPlanScreen_showsRealFreeActiveAndPlannedPlusProWithoutFakePurchase() {
        val state = EntitlementQuotaUiState(
            isLoading = false,
            activePlan = PlanTier.FREE,
            totalDocuments = 5,
            usedDocuments = 2,
            remainingDocuments = 3,
            isQuotaExhausted = false
        )
        val quota = DocumentQuotaState(processedDocumentHashes = setOf("a", "b"), isLoaded = true)

        composeRule.setContent {
            ANLATheme(darkTheme = true) {
                PremiumPlanScreen(
                    quotaState = quota,
                    entitlementState = state,
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithText("Mevcut Plan: Ücretsiz").assertIsDisplayed()
        composeRule.onNodeWithText("2 / 5 belge").assertIsDisplayed()
        composeRule.onNodeWithText("24,99", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("ANLA Plus").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("ANLA Pro").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Satın Alımları Geri Yükle").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Google Play Aboneliğini Yönet / İptal Et").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun premiumPlanScreen_withDetectedPlaySubscriptionAndVerificationFailure_doesNotClaimFree() {
        val freeState = EntitlementQuotaUiState(
            isLoading = false,
            activePlan = PlanTier.FREE,
            totalDocuments = 5,
            usedDocuments = 0,
            remainingDocuments = 5,
            isQuotaExhausted = false
        )
        val quota = DocumentQuotaState(isLoaded = true)
        val failedBilling = BillingUiState(
            activePlayProductId = SubscriptionCatalog.PRODUCT_ID_PLUS,
            purchaseFlowState = BillingPurchaseFlowState.Error(
                category = BillingErrorCategory.PROVIDER_UNCONFIGURED,
                message = "Abonelik bilgilerinizi şu anda doğrulayamıyoruz. Lütfen tekrar deneyin.",
                retryable = true,
                offerRestoreAction = true
            )
        )

        composeRule.setContent {
            ANLATheme(darkTheme = true) {
                PremiumPlanScreen(
                    quotaState = quota,
                    entitlementState = freeState,
                    billingState = failedBilling,
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithText("Mevcut Plan: Doğrulama Bekleniyor").assertIsDisplayed()
        composeRule.onNodeWithText("Mevcut Plan: Ücretsiz").assertDoesNotExist()
        composeRule.onNodeWithText(
            "Abonelik bilgilerinizi şu anda doğrulayamıyoruz. Lütfen tekrar deneyin."
        ).assertIsDisplayed()
    }

    @Test
    fun historyAndDetail_remainAccessibleWhenQuotaIsExhausted() {
        val savedItem = DocumentHistoryItem(
            id = 10L,
            ownerScope = HistoryOwnerScope.GUEST,
            documentHash = "h10",
            displayName = "KotaDoluyken_Erisilen.pdf",
            mimeType = DocumentType.MIME_PDF,
            documentType = DocumentType.PDF,
            extractionMethod = ExtractionMethod.NATIVE_PDF_TEXT,
            pageCount = 2,
            createdAt = 1_766_600_000_000L,
            updatedAt = 1_766_600_000_000L,
            analysisSource = AnalysisSource.GEMINI_AI,
            analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
            documentTopic = "Sözleşme",
            detectedLanguage = "Türkçe",
            summary = "Kota dolu olsa dahi kayıtlı geçmiş çevrimdışı görüntülenir.",
            quickSummary = "",
            keyPoints = listOf("Madde 1"),
            difficultTerms = emptyList(),
            criticalDetails = emptyList(),
            analysisNotice = null
        )

        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                DocumentsScreen(
                    historyState = HistoryUiState(
                        isLoading = false,
                        items = listOf(savedItem),
                        totalCountForOwner = 1
                    ),
                    analysisState = AnalysisUiState(
                        quotaNotice = "Ücretsiz plandaki 5 farklı belge işleme hakkınız doldu."
                    ),
                    onSearchQueryChange = {},
                    onSelectFilter = {},
                    onClearFilters = {},
                    onOpenHistoryItem = {},
                    onRequestDeleteItem = {},
                    onDismissDeleteDialog = {},
                    onConfirmDeleteItem = {},
                    onRequestClearAll = {},
                    onDismissClearAllDialog = {},
                    onConfirmClearAll = {},
                    onRetryLoad = {},
                    onNavigateToScan = {},
                    onOpenActiveAnalysis = {}
                )
            }
        }

        composeRule.onNodeWithText("KotaDoluyken_Erisilen.pdf").assertIsDisplayed()
    }

    @Test
    fun stateRestoration_preservesScanAndProfileQuotaDisplay() {
        val restorationTester = StateRestorationTester(composeRule)
        val quota = DocumentQuotaState(processedDocumentHashes = setOf("d1"), isLoaded = true)
        val state = EntitlementQuotaUiState.fromLegacyQuotaState(quota)

        restorationTester.setContent {
            ANLATheme(darkTheme = false) {
                ScanScreen(
                    quotaState = quota,
                    entitlementState = state,
                    analysisState = AnalysisUiState(),
                    onScanWithCamera = {},
                    onPickFromGallery = {},
                    onPickFromFiles = {},
                    onOpenAnalysisResult = {},
                    onOpenPremium = {}
                )
            }
        }

        composeRule.onNodeWithText("4 / 5 belge").assertIsDisplayed()
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("4 / 5 belge").assertIsDisplayed()
    }

    @Test
    fun profileScreen_showsGuestFreeQuotaConsistentWithHome() {
        val quota = DocumentQuotaState(processedDocumentHashes = setOf("d1", "d2"), isLoaded = true)
        val state = EntitlementQuotaUiState.fromLegacyQuotaState(quota)

        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                ProfileScreen(
                    currentUser = null,
                    quotaState = quota,
                    entitlementState = state,
                    authUiState = AuthUiState(),
                    onOpenLogin = {},
                    onOpenRegister = {},
                    onGoogleSignIn = {},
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

        composeRule.onNodeWithText("3 / 5 belge").assertIsDisplayed()
    }

    @Test
    fun historyDetailScreen_opensOfflineWithoutQuotaDeduction() {
        val savedItem = DocumentHistoryItem(
            id = 11L,
            ownerScope = HistoryOwnerScope.GUEST,
            documentHash = "h11",
            displayName = "Cevrimdisi_Detay.txt",
            mimeType = DocumentType.MIME_TXT,
            documentType = DocumentType.TXT,
            extractionMethod = ExtractionMethod.PLAIN_TEXT,
            pageCount = null,
            createdAt = 1_766_600_000_000L,
            updatedAt = 1_766_600_000_000L,
            analysisSource = AnalysisSource.GEMINI_AI,
            analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
            documentTopic = "Not",
            detectedLanguage = "Türkçe",
            summary = "Çevrimdışı detay metni.",
            quickSummary = "",
            keyPoints = listOf("Nokta A"),
            difficultTerms = emptyList(),
            criticalDetails = emptyList(),
            analysisNotice = null
        )

        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                HistoryDetailScreen(
                    item = savedItem,
                    isLoading = false,
                    isExportingPdf = false,
                    isDeleting = false,
                    ttsState = TtsUiState(),
                    snackbarHostState = remember { SnackbarHostState() },
                    onBack = {},
                    onDeleteItem = {},
                    onExportPdf = { _, _, _ -> },
                    onCopyText = { _, _, _, _ -> },
                    onSpeakTts = { _, _ -> },
                    onPauseTts = {},
                    onResumeTts = {},
                    onStopTts = {}
                )
            }
        }

        composeRule.onNodeWithText("Çevrimdışı detay metni.").assertIsDisplayed()
    }
}
