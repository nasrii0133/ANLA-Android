package com.nasrii0133.anla.subscription

import android.graphics.Bitmap
import android.os.Environment
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nasrii0133.anla.analysis.AnalysisSource
import com.nasrii0133.anla.analysis.DifficultTerm
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.ExtractionMethod
import com.nasrii0133.anla.history.DocumentHistoryItem
import com.nasrii0133.anla.history.HistoryAnalysisStatus
import com.nasrii0133.anla.history.HistoryOwnerScope
import com.nasrii0133.anla.history.HistoryUiState
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.tts.TtsUiState
import com.nasrii0133.anla.ui.PremiumPlanScreen
import com.nasrii0133.anla.ui.screens.documents.DocumentsScreen
import com.nasrii0133.anla.ui.screens.documents.HistoryDetailScreen
import com.nasrii0133.anla.ui.screens.home.HomeScreen
import com.nasrii0133.anla.ui.screens.profile.ProfileScreen
import com.nasrii0133.anla.ui.screens.scan.ScanScreen
import com.nasrii0133.anla.ui.theme.ANLATheme
import com.nasrii0133.anla.viewmodel.AnalysisUiState
import com.nasrii0133.anla.viewmodel.AuthUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Faz 5.2 gerçek Android 36 emülatör ekran görüntüleri (opt-in: -e runPhase52Screenshots true).
 *
 * Kullanıcının gerçek DataStore verisini silmeden, izole test fixture durumlarıyla
 * gerçek Compose ekranlarını emülatör üzerinde render ederek yakalar.
 */
@RunWith(AndroidJUnit4::class)
class Phase52ScreenshotInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun requireOptIn() {
        val enabled = InstrumentationRegistry.getArguments()
            .getString(ARG_RUN_PHASE52_SCREENSHOTS)
            .equals("true", ignoreCase = true)
        assumeTrue(
            "Faz 5.2 ekran görüntüsü yakalama opt-in çalışır (-e $ARG_RUN_PHASE52_SCREENSHOTS true).",
            enabled
        )
    }

    private enum class ScreenSlot {
        HOME_LIGHT,
        HOME_DARK,
        HOME_AFTER_SUCCESS,
        HOME_EXHAUSTED,
        HOME_LOADING,
        HOME_ERROR,
        PREMIUM_LIGHT,
        PREMIUM_PLANNED_LIGHT,
        PREMIUM_DARK,
        DOCS_EXHAUSTED,
        DETAIL_EXHAUSTED,
        SCAN_FREE,
        PROFILE_FREE
    }

    @Test
    fun capturePhase52RealEmulatorScreenshots() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "phase5_2")
        if (outDir.exists()) outDir.deleteRecursively()
        outDir.mkdirs()

        val activeSlot = mutableStateOf(ScreenSlot.HOME_LIGHT)

        val sampleHistory = DocumentHistoryItem(
            id = 1L,
            ownerScope = HistoryOwnerScope.GUEST,
            documentHash = "fixture-pdf-1",
            displayName = "Konut_Kira_Sözleşmesi_2026.pdf",
            mimeType = DocumentType.MIME_PDF,
            documentType = DocumentType.PDF,
            extractionMethod = ExtractionMethod.NATIVE_PDF_TEXT,
            pageCount = 4,
            createdAt = 1_766_600_000_000L,
            updatedAt = 1_766_600_000_000L,
            analysisSource = AnalysisSource.GEMINI_AI,
            analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
            documentTopic = "Kira Sözleşmesi",
            detectedLanguage = "Türkçe",
            summary = "Ücretsiz kota dolduğunda dahi önceden kaydedilmiş analiz özeti çevrimdışı olarak görüntülenebilir.",
            quickSummary = "12 ay süreli kira sözleşmesi.",
            keyPoints = listOf("Kira süresi: 12 ay", "Depozito: 1 kira bedeli"),
            difficultTerms = listOf(DifficultTerm("Müteselsil Kefil", "Borçtan kiracıyla birlikte sorumlu kişi.")),
            criticalDetails = listOf("Ödeme günü: Her ayın 5'i"),
            analysisNotice = null
        )

        composeRule.setContent {
            val slot = activeSlot.value
            val isDark = slot == ScreenSlot.HOME_DARK || slot == ScreenSlot.PREMIUM_DARK
            ANLATheme(darkTheme = isDark) {
                when (slot) {
                    ScreenSlot.HOME_LIGHT,
                    ScreenSlot.HOME_DARK -> {
                        val q = DocumentQuotaState(isLoaded = true)
                        HomeScreen(
                            currentUser = null,
                            quotaState = q,
                            entitlementState = EntitlementQuotaUiState.fromLegacyQuotaState(q),
                            analysisState = AnalysisUiState(),
                            onScanWithCamera = {},
                            onPickFromGallery = {},
                            onPickFromFiles = {},
                            onOpenComparison = {},
                            onOpenAnalysisResult = {},
                            onOpenPremium = {},
                            onOpenSettings = {}
                        )
                    }

                    ScreenSlot.HOME_AFTER_SUCCESS -> {
                        val q = DocumentQuotaState(processedDocumentHashes = setOf("h1"), isLoaded = true)
                        HomeScreen(
                            currentUser = null,
                            quotaState = q,
                            entitlementState = EntitlementQuotaUiState.fromLegacyQuotaState(q),
                            analysisState = AnalysisUiState(),
                            recentHistoryItems = listOf(sampleHistory),
                            onScanWithCamera = {},
                            onPickFromGallery = {},
                            onPickFromFiles = {},
                            onOpenComparison = {},
                            onOpenAnalysisResult = {},
                            onOpenPremium = {},
                            onOpenSettings = {}
                        )
                    }

                    ScreenSlot.HOME_EXHAUSTED -> {
                        val q = DocumentQuotaState(processedDocumentHashes = setOf("1", "2", "3", "4", "5"), isLoaded = true)
                        HomeScreen(
                            currentUser = null,
                            quotaState = q,
                            entitlementState = EntitlementQuotaUiState.fromLegacyQuotaState(q),
                            analysisState = AnalysisUiState(
                                quotaNotice = "Ücretsiz plandaki 5 farklı belge işleme hakkınız doldu. Daha önce işlediğiniz belgeleri ve kayıtlı geçmişinizi açabilirsiniz."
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

                    ScreenSlot.HOME_LOADING -> {
                        HomeScreen(
                            currentUser = null,
                            quotaState = DocumentQuotaState(isLoaded = false),
                            entitlementState = EntitlementQuotaUiState(isLoading = true),
                            analysisState = AnalysisUiState(),
                            onScanWithCamera = {},
                            onPickFromGallery = {},
                            onPickFromFiles = {},
                            onOpenComparison = {},
                            onOpenAnalysisResult = {},
                            onOpenPremium = {},
                            onOpenSettings = {}
                        )
                    }

                    ScreenSlot.HOME_ERROR -> {
                        val q = DocumentQuotaState(processedDocumentHashes = setOf("1"), isLoaded = true)
                        HomeScreen(
                            currentUser = null,
                            quotaState = q,
                            entitlementState = EntitlementQuotaUiState(
                                isLoading = false,
                                activePlan = PlanTier.FREE,
                                totalDocuments = 5,
                                usedDocuments = 1,
                                remainingDocuments = 4,
                                errorMessage = "Üyelik bilgisi şu anda okunamadı. Ücretsiz plan kotası ile devam ediliyor."
                            ),
                            onRetryQuota = {},
                            analysisState = AnalysisUiState(),
                            onScanWithCamera = {},
                            onPickFromGallery = {},
                            onPickFromFiles = {},
                            onOpenComparison = {},
                            onOpenAnalysisResult = {},
                            onOpenPremium = {},
                            onOpenSettings = {}
                        )
                    }

                    ScreenSlot.PREMIUM_LIGHT,
                    ScreenSlot.PREMIUM_PLANNED_LIGHT,
                    ScreenSlot.PREMIUM_DARK -> {
                        val q = DocumentQuotaState(processedDocumentHashes = setOf("1", "2"), isLoaded = true)
                        PremiumPlanScreen(
                            quotaState = q,
                            entitlementState = EntitlementQuotaUiState.fromLegacyQuotaState(q),
                            onBack = {}
                        )
                    }

                    ScreenSlot.DOCS_EXHAUSTED -> {
                        DocumentsScreen(
                            historyState = HistoryUiState(
                                isLoading = false,
                                items = listOf(sampleHistory),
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

                    ScreenSlot.DETAIL_EXHAUSTED -> {
                        HistoryDetailScreen(
                            item = sampleHistory,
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

                    ScreenSlot.SCAN_FREE -> {
                        val q = DocumentQuotaState(processedDocumentHashes = setOf("1"), isLoaded = true)
                        ScanScreen(
                            quotaState = q,
                            entitlementState = EntitlementQuotaUiState.fromLegacyQuotaState(q),
                            analysisState = AnalysisUiState(),
                            onScanWithCamera = {},
                            onPickFromGallery = {},
                            onPickFromFiles = {},
                            onOpenAnalysisResult = {},
                            onOpenPremium = {}
                        )
                    }

                    ScreenSlot.PROFILE_FREE -> {
                        val q = DocumentQuotaState(processedDocumentHashes = setOf("1", "2"), isLoaded = true)
                        ProfileScreen(
                            currentUser = null,
                            quotaState = q,
                            entitlementState = EntitlementQuotaUiState.fromLegacyQuotaState(q),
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
            }
        }

        fun showAndCapture(slot: ScreenSlot, fileName: String, afterRender: (() -> Unit)? = null) {
            composeRule.runOnUiThread { activeSlot.value = slot }
            composeRule.waitForIdle()
            Thread.sleep(350L)
            afterRender?.invoke()
            composeRule.waitForIdle()
            Thread.sleep(250L)
            val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            assertNotNull("Ekran görüntüsü alınamadı: $fileName", bitmap)
            FileOutputStream(File(outDir, fileName)).use { out ->
                bitmap!!.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bitmap!!.recycle()
        }

        showAndCapture(ScreenSlot.HOME_LIGHT, "01_home_free_initial_light.png")
        showAndCapture(ScreenSlot.HOME_DARK, "02_home_free_initial_dark.png")
        showAndCapture(ScreenSlot.HOME_AFTER_SUCCESS, "03_home_quota_after_success.png")
        showAndCapture(ScreenSlot.HOME_EXHAUSTED, "04_home_quota_exhausted.png")
        showAndCapture(ScreenSlot.HOME_LOADING, "05_home_quota_loading.png")
        showAndCapture(ScreenSlot.HOME_ERROR, "06_home_quota_error.png")
        showAndCapture(ScreenSlot.PREMIUM_LIGHT, "07_premium_free_active_light.png")
        showAndCapture(ScreenSlot.PREMIUM_PLANNED_LIGHT, "08_premium_planned_plans_light.png") {
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(
                "input swipe 540 1900 540 600 300"
            ).close()
            Thread.sleep(450L)
            composeRule.onNodeWithText("Plus / Pro Yakında Aktif Olacak").performClick()
        }
        showAndCapture(ScreenSlot.PREMIUM_DARK, "09_premium_planned_plans_dark.png") {
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(
                "input swipe 540 1900 540 600 300"
            ).close()
            Thread.sleep(450L)
        }
        showAndCapture(ScreenSlot.DOCS_EXHAUSTED, "10_documents_access_when_quota_exhausted.png")
        showAndCapture(ScreenSlot.DETAIL_EXHAUSTED, "11_history_detail_when_quota_exhausted.png")
        showAndCapture(ScreenSlot.SCAN_FREE, "12_scan_screen_free.png")
        showAndCapture(ScreenSlot.PROFILE_FREE, "13_profile_free_entitlement.png")

        val count = outDir.listFiles()?.count { it.extension == "png" } ?: 0
        assertEquals(13, count)
        Log.i("ANLA_PHASE52_SHOTS", "PHASE52_SCREENSHOTS_PASS count=$count dir=${outDir.absolutePath}")
    }

    companion object {
        const val ARG_RUN_PHASE52_SCREENSHOTS = "runPhase52Screenshots"
    }
}
