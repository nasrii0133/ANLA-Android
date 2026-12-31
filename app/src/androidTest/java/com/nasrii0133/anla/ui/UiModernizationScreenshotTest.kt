package com.nasrii0133.anla.ui

import android.graphics.Bitmap
import android.os.Environment
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nasrii0133.anla.analysis.AnalysisSource
import com.nasrii0133.anla.analysis.DifficultTerm
import com.nasrii0133.anla.auth.AuthUser
import com.nasrii0133.anla.billing.BillingErrorCategory
import com.nasrii0133.anla.billing.BillingOfferInfo
import com.nasrii0133.anla.billing.BillingProductInfo
import com.nasrii0133.anla.billing.BillingPurchaseFlowState
import com.nasrii0133.anla.billing.BillingUiState
import com.nasrii0133.anla.compare.CompareDocumentSlot
import com.nasrii0133.anla.compare.DocumentComparisonResult
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.ExtractionMethod
import com.nasrii0133.anla.history.DocumentHistoryItem
import com.nasrii0133.anla.history.HistoryAnalysisStatus
import com.nasrii0133.anla.history.HistoryOwnerScope
import com.nasrii0133.anla.history.HistoryUiState
import com.nasrii0133.anla.navigation.AnlaRoutes
import com.nasrii0133.anla.quota.DocumentFeatureRight
import com.nasrii0133.anla.quota.DocumentFeatureRightsSnapshot
import com.nasrii0133.anla.quota.DocumentFeatureType
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.rag.DocumentChatMessage
import com.nasrii0133.anla.settings.AppThemeMode
import com.nasrii0133.anla.subscription.EntitlementQuotaUiState
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionCatalog
import com.nasrii0133.anla.tts.TtsUiState
import com.nasrii0133.anla.ui.components.AnlaBottomBar
import com.nasrii0133.anla.ui.screens.analysis.AnalysisResultScreen
import com.nasrii0133.anla.ui.screens.documents.DocumentsScreen
import com.nasrii0133.anla.ui.screens.documents.HistoryDetailScreen
import com.nasrii0133.anla.ui.screens.home.HomeScreen
import com.nasrii0133.anla.ui.screens.profile.ProfileScreen
import com.nasrii0133.anla.ui.screens.scan.ScanScreen
import com.nasrii0133.anla.ui.screens.settings.SettingsScreen
import com.nasrii0133.anla.ui.theme.ANLATheme
import com.nasrii0133.anla.viewmodel.AnalysisUiState
import com.nasrii0133.anla.viewmodel.AuthUiState
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * ANLA Premium UI/UX Modernization — Gerçek Android 36 Emülatör BEFORE/AFTER ekran görüntüsü yakalayıcı.
 *
 * - Opt-in çalışır: `-e runUiModernizationShots true -e shotPrefix before|after`
 * - Yalnızca güvenli sentetik demo verileri kullanır (0 canlı Firebase/Gemini çağrısı, 0 gerçek kullanıcı verisi).
 */
@RunWith(AndroidJUnit4::class)
class UiModernizationScreenshotTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var prefix: String = "before"

    @Before
    fun requireOptIn() {
        val args = InstrumentationRegistry.getArguments()
        val enabled = args.getString(ARG_RUN_SHOTS).equals("true", ignoreCase = true)
        prefix = args.getString(ARG_SHOT_PREFIX)?.trim()?.lowercase()?.ifBlank { "before" } ?: "before"
        assumeTrue(
            "UI Modernization screenshot yakalama opt-in çalışır (-e $ARG_RUN_SHOTS true).",
            enabled
        )
    }

    private enum class DemoScreen {
        LOGIN,
        REGISTER,
        HOME,
        SCAN,
        PROCESSING,
        ANALYSIS_RESULT,
        QUICK_SUMMARY,
        AI_MAINTENANCE,
        CHAT,
        COMPARE,
        PDF_DETAIL,
        DOCUMENTS,
        PROFILE,
        MEMBERSHIP,
        MEMBERSHIP_PLUS,
        MEMBERSHIP_PRO,
        MEMBERSHIP_VERIFY_ERROR,
        GUEST_HOME,
        SETTINGS,
        QUOTA_EXHAUSTED
    }

    @Test
    fun captureModernizationScreenshots() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "ui_modernization_$prefix")
        if (outDir.exists()) outDir.deleteRecursively()
        outDir.mkdirs()

        val activeScreen = mutableStateOf(DemoScreen.HOME)
        val darkMode = mutableStateOf(false)
        val fontScale = mutableFloatStateOf(1.0f)

        val demoUser = AuthUser(
            uid = "demo-local-only",
            email = "demo.kullanici@example.com",
            isEmailVerified = true,
            displayName = "Deniz Kaya",
            providerIds = listOf("google.com")
        )

        val demoQuota = DocumentQuotaState(
            maxFreeDocuments = 5,
            processedDocumentHashes = setOf("demo-hash-1", "demo-hash-2"),
            isLoaded = true
        )
        val demoEntitlement = EntitlementQuotaUiState(
            isLoading = false,
            activePlan = PlanTier.FREE,
            entitlementSource = EntitlementSource.SERVER_VERIFIED,
            isGuest = false,
            totalDocuments = 5,
            usedDocuments = 2,
            remainingDocuments = 3,
            hasVerifiedQuota = true
        )
        val exhaustedQuota = DocumentQuotaState(
            maxFreeDocuments = 5,
            processedDocumentHashes = setOf("h1", "h2", "h3", "h4", "h5"),
            isLoaded = true
        )
        val exhaustedEntitlement = EntitlementQuotaUiState(
            isLoading = false,
            activePlan = PlanTier.FREE,
            entitlementSource = EntitlementSource.SERVER_VERIFIED,
            isGuest = false,
            totalDocuments = 5,
            usedDocuments = 5,
            remainingDocuments = 0,
            isQuotaExhausted = true,
            hasVerifiedQuota = true
        )

        val demoBillingState = BillingUiState(
            products = mapOf(
                PlanTier.PLUS to BillingProductInfo(
                    productId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                    tier = PlanTier.PLUS,
                    title = "ANLA Plus",
                    description = "Aylık 100 benzersiz belge",
                    offers = listOf(
                        BillingOfferInfo(
                            basePlanId = "anla-plus-monthly",
                            offerId = null,
                            offerToken = "demo-offer-plus",
                            formattedPrice = "39,99 TL",
                            priceAmountMicros = 39_990_000L,
                            priceCurrencyCode = "TRY",
                            billingPeriodIso = "P1M"
                        )
                    )
                ),
                PlanTier.PRO to BillingProductInfo(
                    productId = SubscriptionCatalog.PRODUCT_ID_PRO,
                    tier = PlanTier.PRO,
                    title = "ANLA Pro",
                    description = "Sınırsız belge",
                    offers = listOf(
                        BillingOfferInfo(
                            basePlanId = "anla-pro-monthly",
                            offerId = null,
                            offerToken = "demo-offer-pro",
                            formattedPrice = "79,99 TL",
                            priceAmountMicros = 79_990_000L,
                            priceCurrencyCode = "TRY",
                            billingPeriodIso = "P1M"
                        )
                    )
                )
            )
        )

        val sampleHistory = listOf(
            DocumentHistoryItem(
                id = 1L,
                ownerScope = HistoryOwnerScope.fromUid(demoUser.uid),
                documentHash = "demo-hash-1",
                displayName = "Konut_Kira_Sözleşmesi_2026.pdf",
                mimeType = DocumentType.MIME_PDF,
                documentType = DocumentType.PDF,
                extractionMethod = ExtractionMethod.NATIVE_PDF_TEXT,
                pageCount = 4,
                createdAt = 1_766_600_000_000L,
                updatedAt = 1_766_600_000_000L,
                analysisSource = AnalysisSource.OFFLINE_RULE_BASED,
                analysisStatus = HistoryAnalysisStatus.COMPLETED_QUICK_SUMMARY,
                documentTopic = "Kira Sözleşmesi",
                detectedLanguage = "Türkçe",
                summary = "",
                quickSummary = "12 ay süreli konut kira sözleşmesi. Aylık ödeme her ayın 5'ine kadar yapılır; depozito 1 kira bedelidir.",
                keyPoints = listOf("Süre: 12 ay", "Depozito: 1 kira bedeli", "Ödeme: Her ayın 5'i"),
                difficultTerms = listOf(DifficultTerm("Müteselsil Kefil", "Kiracıyla birlikte borçtan ortak sorumlu kişi.")),
                criticalDetails = listOf("Sözleşme yenileme bildirimi 15 gün öncedir."),
                analysisNotice = null
            ),
            DocumentHistoryItem(
                id = 2L,
                ownerScope = HistoryOwnerScope.fromUid(demoUser.uid),
                documentHash = "demo-hash-2",
                displayName = "Üniversite_Staj_Yönergesi.docx",
                mimeType = DocumentType.MIME_DOCX,
                documentType = DocumentType.DOCX,
                extractionMethod = ExtractionMethod.DOCX_TEXT,
                pageCount = null,
                createdAt = 1_766_500_000_000L,
                updatedAt = 1_766_500_000_000L,
                analysisSource = AnalysisSource.OFFLINE_RULE_BASED,
                analysisStatus = HistoryAnalysisStatus.COMPLETED_QUICK_SUMMARY,
                documentTopic = "Akademik Yönerge",
                detectedLanguage = "Türkçe",
                summary = "",
                quickSummary = "Zorunlu yaz stajı 30 iş günü sürer ve defter teslimi dönem başında yapılır.",
                keyPoints = listOf("30 iş günü zorunlu staj", "Sigorta girişi 10 gün önce"),
                difficultTerms = emptyList(),
                criticalDetails = emptyList(),
                analysisNotice = null
            )
        )

        val demoOcrText = "KONUT KİRA SÖZLEŞMESİ (ÖRNEK DEMO)\n\n" +
            "Madde 1 - Taraflar: Kiraya veren ile kiracı arasında 01.01.2026 başlangıç tarihli 12 aylık konut kira sözleşmesi düzenlenmiştir.\n" +
            "Madde 2 - Ödeme: Aylık kira bedeli her ayın en geç 5. iş günü banka hesabına yatırılır.\n" +
            "Madde 3 - Depozito: Kiracı 1 aylık kira bedeli tutarında güvence bedeli öder; tahliye sırasında hasarsız teslimde iade edilir."

        val demoQuickSummary = "• Belge Türü: Örnek Konut Kira Sözleşmesi (12 ay süreli).\n" +
            "• Ödeme Takvimi: Her ayın en geç 5. iş gününe kadar banka transferi.\n" +
            "• Güvence Bedeli: 1 kira bedeli depozito; hasarsız tahliyede iade edilir."

        val demoFeatureRights = DocumentFeatureRightsSnapshot(
            documentId = "demo-hash-1",
            features = mapOf(
                DocumentFeatureType.OCR_EXTRACTION to DocumentFeatureRight(DocumentFeatureType.OCR_EXTRACTION, used = 1),
                DocumentFeatureType.QUICK_SUMMARY to DocumentFeatureRight(DocumentFeatureType.QUICK_SUMMARY, used = 1, hasSavedResult = true),
                DocumentFeatureType.PDF_EXPORT to DocumentFeatureRight(DocumentFeatureType.PDF_EXPORT, used = 0),
                DocumentFeatureType.AI_ANALYSIS to DocumentFeatureRight(DocumentFeatureType.AI_ANALYSIS, used = 0)
            )
        )

        val demoCompareResult = DocumentComparisonResult(
            generalSummary = "İki örnek sözleşme genel olarak aynı kira koşullarını paylaşır; ancak 2026 sürümünde ödeme günü güncellenmiştir.",
            commonPoints = listOf("Kira süresi her iki belgede 12 ay olarak tanımlıdır.", "Depozito tutarı 1 kira bedelidir."),
            differences = listOf("2025 belgesinde ödeme günü ayın 10'u iken 2026 belgesinde ayın 5'idir."),
            changedDates = listOf("Başlangıç: 01.01.2025 → 01.01.2026"),
            changedAmounts = listOf("Depozito: 1 kira bedeli (aynı)"),
            differentObligations = listOf("2026 sürümüne dijital fatura paylaşımı eklenmiştir."),
            attentionPoints = listOf("Ödeme günü 5 gün öne çekilmiştir.")
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val customDensity = Density(baseDensity.density, fontScale.floatValue)
            CompositionLocalProvider(LocalDensity provides customDensity) {
                ANLATheme(darkTheme = darkMode.value) {
                    val snack = remember { SnackbarHostState() }
                    when (activeScreen.value) {
                        DemoScreen.LOGIN -> AuthSignInScreen(
                            isLoading = false,
                            errorMessage = null,
                            infoMessage = null,
                            onGoogleSignIn = {},
                            onEmailSignIn = { _, _ -> },
                            onNavigateToSignUp = {},
                            onNavigateToForgotPassword = {},
                            onContinueAsGuest = {},
                            onBack = {}
                        )

                        DemoScreen.REGISTER -> AuthSignUpScreen(
                            isLoading = false,
                            errorMessage = null,
                            onSignUp = { _, _, _ -> },
                            onGoogleSignIn = {},
                            onOpenPrivacyPolicy = {},
                            onNavigateToSignIn = {},
                            onBack = {}
                        )

                        DemoScreen.HOME -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { AnlaBottomBar(currentRoute = AnlaRoutes.HOME, onSelectTab = {}) }
                        ) { pad ->
                            Box(modifier = Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding())) {
                                HomeScreen(
                                    currentUser = demoUser,
                                    quotaState = demoQuota,
                                    entitlementState = demoEntitlement,
                                    analysisState = AnalysisUiState(),
                                    recentHistoryItems = sampleHistory,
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

                        DemoScreen.SCAN -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { AnlaBottomBar(currentRoute = AnlaRoutes.SCAN, onSelectTab = {}) }
                        ) { pad ->
                            Box(modifier = Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding())) {
                                ScanScreen(
                                    quotaState = demoQuota,
                                    entitlementState = demoEntitlement,
                                    analysisState = AnalysisUiState(),
                                    onScanWithCamera = {},
                                    onPickFromGallery = {},
                                    onPickFromFiles = {},
                                    onOpenAnalysisResult = {},
                                    onOpenPremium = {}
                                )
                            }
                        }

                        DemoScreen.PROCESSING -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { AnlaBottomBar(currentRoute = AnlaRoutes.SCAN, onSelectTab = {}) }
                        ) { pad ->
                            Box(modifier = Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding())) {
                                ScanScreen(
                                    quotaState = demoQuota,
                                    entitlementState = demoEntitlement,
                                    analysisState = AnalysisUiState(
                                        isProcessingOcr = true,
                                        processingProgress = "Belge metni cihaz içinde OCR ile okunuyor…"
                                    ),
                                    onScanWithCamera = {},
                                    onPickFromGallery = {},
                                    onPickFromFiles = {},
                                    onOpenAnalysisResult = {},
                                    onOpenPremium = {}
                                )
                            }
                        }

                        DemoScreen.ANALYSIS_RESULT,
                        DemoScreen.QUICK_SUMMARY,
                        DemoScreen.AI_MAINTENANCE -> AnalysisResultScreen(
                            analysisState = AnalysisUiState(
                                documentDisplayName = "Konut_Kira_Sözleşmesi_2026.pdf",
                                documentHash = "demo-hash-1",
                                documentType = DocumentType.PDF,
                                extractionMethod = ExtractionMethod.NATIVE_PDF_TEXT,
                                pageCount = 4,
                                recognizedText = demoOcrText,
                                summaryText = if (activeScreen.value == DemoScreen.QUICK_SUMMARY || activeScreen.value == DemoScreen.AI_MAINTENANCE) demoQuickSummary else "",
                                aiError = if (activeScreen.value == DemoScreen.AI_MAINTENANCE) {
                                    "Yapay zekâ analizi şu anda planlı bakım nedeniyle geçici olarak kapalıdır. Çevrimdışı Hızlı Özet ve PDF işlemlerini kullanmaya devam edebilirsiniz."
                                } else null
                            ),
                            ttsState = TtsUiState(),
                            snackbarHostState = snack,
                            onBack = {},
                            onNavigateToScan = {},
                            onGenerateQuickSummary = {},
                            onRunGeminiAnalysis = {},
                            onOpenDocumentChat = {},
                            onTransferToComparison = {},
                            onExportPdf = { _, _, _ -> },
                            onCopyText = { _, _, _, _ -> },
                            onSpeakTts = { _, _ -> },
                            onPauseTts = {},
                            onResumeTts = {},
                            onStopTts = {},
                            onOpenPremium = {},
                            featureRightsSnapshot = demoFeatureRights,
                            aiMaintenanceActive = true
                        )

                        DemoScreen.CHAT -> DocumentChatScreen(
                            documentName = "Konut_Kira_Sözleşmesi_2026.pdf",
                            chunkCount = 4,
                            messages = listOf(
                                DocumentChatMessage(
                                    id = 1L,
                                    isUser = true,
                                    text = "Depozito iade şartları nelerdir?"
                                ),
                                DocumentChatMessage(
                                    id = 2L,
                                    isUser = false,
                                    text = "Yapay zekâ soru-cevap özelliği şu anda bakım modunda olduğu için geçici olarak yanıt üretilemiyor. Bakım tamamlandığında tekrar deneyebilirsiniz.",
                                    isError = true,
                                    retryQuestion = "Depozito iade şartları nelerdir?"
                                )
                            ),
                            isLoading = false,
                            onSendQuestion = {},
                            onRetryQuestion = {},
                            onBack = {}
                        )

                        DemoScreen.COMPARE -> DocumentCompareScreen(
                            doc1 = CompareDocumentSlot(
                                name = "Kira_Sözleşmesi_2025.pdf",
                                text = "Örnek 2025 kira sözleşmesi metni.",
                                status = "PDF metni hazır"
                            ),
                            doc2 = CompareDocumentSlot(
                                name = "Kira_Sözleşmesi_2026.pdf",
                                text = "Örnek 2026 kira sözleşmesi metni.",
                                status = "PDF metni hazır"
                            ),
                            quotaState = demoQuota,
                            entitlementState = demoEntitlement,
                            quotaNotice = null,
                            cameraNotice = null,
                            isComparing = false,
                            comparisonError = null,
                            comparisonResult = demoCompareResult,
                            isExportingPdf = false,
                            snackbarHostState = snack,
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

                        DemoScreen.PDF_DETAIL -> HistoryDetailScreen(
                            item = sampleHistory.first(),
                            isLoading = false,
                            isExportingPdf = false,
                            isDeleting = false,
                            ttsState = TtsUiState(),
                            snackbarHostState = snack,
                            onBack = {},
                            onDeleteItem = {},
                            onExportPdf = { _, _, _ -> },
                            onCopyText = { _, _, _, _ -> },
                            onSpeakTts = { _, _ -> },
                            onPauseTts = {},
                            onResumeTts = {},
                            onStopTts = {},
                            featureRightsSnapshot = demoFeatureRights,
                            aiMaintenanceActive = true
                        )

                        DemoScreen.DOCUMENTS -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { AnlaBottomBar(currentRoute = AnlaRoutes.DOCUMENTS, onSelectTab = {}) }
                        ) { pad ->
                            Box(modifier = Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding())) {
                                DocumentsScreen(
                                    historyState = HistoryUiState(
                                        isLoading = false,
                                        ownerScope = HistoryOwnerScope.fromUid(demoUser.uid),
                                        items = sampleHistory,
                                        totalCountForOwner = sampleHistory.size
                                    ),
                                    analysisState = AnalysisUiState(),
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

                        DemoScreen.PROFILE -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { AnlaBottomBar(currentRoute = AnlaRoutes.PROFILE, onSelectTab = {}) }
                        ) { pad ->
                            Box(modifier = Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding())) {
                                ProfileScreen(
                                    currentUser = demoUser,
                                    quotaState = demoQuota,
                                    entitlementState = demoEntitlement,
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

                        DemoScreen.MEMBERSHIP -> PremiumPlanScreen(
                            quotaState = demoQuota,
                            entitlementState = demoEntitlement,
                            billingState = demoBillingState,
                            isSignedIn = true,
                            onBack = {}
                        )

                        DemoScreen.MEMBERSHIP_PLUS -> PremiumPlanScreen(
                            quotaState = demoQuota,
                            entitlementState = EntitlementQuotaUiState(
                                isLoading = false,
                                activePlan = PlanTier.PLUS,
                                subscriptionStatus = com.nasrii0133.anla.subscription.SubscriptionStatus.ACTIVE,
                                entitlementSource = EntitlementSource.SERVER_VERIFIED,
                                isGuest = false,
                                totalDocuments = 100,
                                usedDocuments = 12,
                                remainingDocuments = 88,
                                hasVerifiedQuota = true
                            ),
                            billingState = demoBillingState.copy(
                                activePlayProductId = SubscriptionCatalog.PRODUCT_ID_PLUS
                            ),
                            isSignedIn = true,
                            onBack = {}
                        )

                        DemoScreen.MEMBERSHIP_PRO -> PremiumPlanScreen(
                            quotaState = demoQuota,
                            entitlementState = EntitlementQuotaUiState(
                                isLoading = false,
                                activePlan = PlanTier.PRO,
                                subscriptionStatus = com.nasrii0133.anla.subscription.SubscriptionStatus.ACTIVE,
                                entitlementSource = EntitlementSource.SERVER_VERIFIED,
                                isGuest = false,
                                totalDocuments = Int.MAX_VALUE,
                                usedDocuments = 0,
                                remainingDocuments = Int.MAX_VALUE,
                                hasVerifiedQuota = true
                            ),
                            billingState = demoBillingState.copy(
                                activePlayProductId = SubscriptionCatalog.PRODUCT_ID_PRO
                            ),
                            isSignedIn = true,
                            onBack = {}
                        )

                        DemoScreen.MEMBERSHIP_VERIFY_ERROR -> PremiumPlanScreen(
                            quotaState = DocumentQuotaState(isLoaded = true),
                            entitlementState = EntitlementQuotaUiState(
                                isLoading = false,
                                activePlan = PlanTier.FREE,
                                entitlementSource = EntitlementSource.SERVER_VERIFIED,
                                isGuest = false,
                                totalDocuments = 5,
                                usedDocuments = 0,
                                remainingDocuments = 5,
                                hasVerifiedQuota = true
                            ),
                            billingState = demoBillingState.copy(
                                activePlayProductId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                                purchaseFlowState = BillingPurchaseFlowState.Error(
                                    category = BillingErrorCategory.PROVIDER_UNCONFIGURED,
                                    message = "Abonelik bilgilerinizi şu anda doğrulayamıyoruz. Lütfen tekrar deneyin.",
                                    retryable = true,
                                    offerRestoreAction = true
                                )
                            ),
                            isSignedIn = true,
                            onBack = {}
                        )

                        DemoScreen.GUEST_HOME -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { AnlaBottomBar(currentRoute = AnlaRoutes.HOME, onSelectTab = {}) }
                        ) { pad ->
                            Box(modifier = Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding())) {
                                HomeScreen(
                                    currentUser = null,
                                    quotaState = DocumentQuotaState(isLoaded = true),
                                    entitlementState = EntitlementQuotaUiState(
                                        isLoading = false,
                                        activePlan = PlanTier.FREE,
                                        isGuest = true,
                                        totalDocuments = 5,
                                        usedDocuments = 0,
                                        remainingDocuments = 5,
                                        hasVerifiedQuota = true
                                    ),
                                    analysisState = AnalysisUiState(),
                                    onScanWithCamera = {},
                                    onPickFromGallery = {},
                                    onPickFromFiles = {},
                                    onOpenComparison = {},
                                    onOpenAnalysisResult = {},
                                    onOpenPremium = {},
                                    onOpenSettings = {},
                                    onOpenSignIn = {}
                                )
                            }
                        }

                        DemoScreen.SETTINGS -> SettingsScreen(
                            themeMode = if (darkMode.value) AppThemeMode.DARK else AppThemeMode.LIGHT,
                            historyCount = sampleHistory.size,
                            onSelectThemeMode = {},
                            onOpenPrivacyPolicy = {},
                            onBack = {}
                        )

                        DemoScreen.QUOTA_EXHAUSTED -> Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            bottomBar = { AnlaBottomBar(currentRoute = AnlaRoutes.HOME, onSelectTab = {}) }
                        ) { pad ->
                            Box(modifier = Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding())) {
                                HomeScreen(
                                    currentUser = demoUser,
                                    quotaState = exhaustedQuota,
                                    entitlementState = exhaustedEntitlement,
                                    analysisState = AnalysisUiState(
                                        quotaNotice = "Ücretsiz plandaki 5 farklı belge işleme hakkınız doldu. Kayıtlı geçmişinizi inceleyebilir veya ANLA Plus/Pro'ya geçebilirsiniz."
                                    ),
                                    recentHistoryItems = sampleHistory,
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
                    }
                }
            }
        }

        fun capture(
            screen: DemoScreen,
            dark: Boolean,
            name: String,
            scale: Float = 1.0f,
            scrollDown: Boolean = false
        ) {
            composeRule.runOnUiThread {
                fontScale.floatValue = scale
                darkMode.value = dark
                activeScreen.value = screen
            }
            if (screen == DemoScreen.PROCESSING) {
                Thread.sleep(700L)
            } else {
                composeRule.waitForIdle()
                Thread.sleep(280L)
            }
            if (scrollDown) {
                InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(
                    "input swipe 540 1900 540 500 320"
                ).close()
                composeRule.waitForIdle()
                Thread.sleep(280L)
            }
            val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            assertNotNull("Screenshot null: $name", bitmap)
            FileOutputStream(File(outDir, "${prefix}_$name.png")).use { out ->
                bitmap!!.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bitmap!!.recycle()
            Log.i("ANLA_UI_MOD_SHOTS", "SAVED ${prefix}_$name.png")
        }

        // Core screens — Light & Dark
        capture(DemoScreen.LOGIN, false, "login_light")
        capture(DemoScreen.LOGIN, true, "login_dark")
        capture(DemoScreen.LOGIN, false, "login_font15_light", scale = 1.5f)
        capture(DemoScreen.REGISTER, false, "register_light")
        capture(DemoScreen.REGISTER, true, "register_dark")
        capture(DemoScreen.HOME, false, "home_light")
        capture(DemoScreen.HOME, true, "home_dark")
        capture(DemoScreen.HOME, false, "home_font15_light", scale = 1.5f)
        capture(DemoScreen.SCAN, false, "scan_light")
        capture(DemoScreen.SCAN, true, "scan_dark")
        capture(DemoScreen.PROCESSING, false, "processing_light")
        capture(DemoScreen.ANALYSIS_RESULT, false, "analysis_result_light")
        capture(DemoScreen.ANALYSIS_RESULT, true, "analysis_result_dark")
        capture(DemoScreen.QUICK_SUMMARY, false, "quick_summary_light", scrollDown = true)
        capture(DemoScreen.AI_MAINTENANCE, false, "ai_maintenance_light", scrollDown = true)
        capture(DemoScreen.CHAT, false, "chat_light")
        capture(DemoScreen.COMPARE, false, "compare_light")
        capture(DemoScreen.COMPARE, true, "compare_dark")
        capture(DemoScreen.PDF_DETAIL, false, "pdf_detail_light")
        capture(DemoScreen.DOCUMENTS, false, "documents_light")
        capture(DemoScreen.DOCUMENTS, true, "documents_dark")
        capture(DemoScreen.PROFILE, false, "profile_light")
        capture(DemoScreen.PROFILE, true, "profile_dark")
        capture(DemoScreen.MEMBERSHIP, false, "membership_light")
        capture(DemoScreen.MEMBERSHIP, true, "membership_dark")
        capture(DemoScreen.MEMBERSHIP_PLUS, false, "membership_plus_light")
        capture(DemoScreen.MEMBERSHIP_PRO, false, "membership_pro_light")
        capture(DemoScreen.MEMBERSHIP_PRO, true, "membership_pro_dark")
        capture(DemoScreen.MEMBERSHIP_VERIFY_ERROR, true, "membership_verify_error_dark")
        capture(DemoScreen.MEMBERSHIP_VERIFY_ERROR, true, "membership_verify_error_scrolled_dark", scrollDown = true)
        capture(DemoScreen.GUEST_HOME, false, "guest_home_light")
        capture(DemoScreen.MEMBERSHIP, false, "membership_font15_light", scale = 1.5f)
        capture(DemoScreen.SETTINGS, false, "settings_light")
        capture(DemoScreen.SETTINGS, true, "settings_dark")
        capture(DemoScreen.QUOTA_EXHAUSTED, false, "quota_exhausted_light")
        capture(DemoScreen.QUOTA_EXHAUSTED, true, "quota_exhausted_dark")

        val savedCount = outDir.listFiles()?.count { it.extension == "png" } ?: 0
        assertTrue("Beklenen screenshot sayısı >= 28, gerçek=$savedCount", savedCount >= 28)
        Log.i("ANLA_UI_MOD_SHOTS", "CAPTURED prefix=$prefix count=$savedCount dir=${outDir.absolutePath}")
    }

    companion object {
        const val ARG_RUN_SHOTS = "runUiModernizationShots"
        const val ARG_SHOT_PREFIX = "shotPrefix"
    }
}
