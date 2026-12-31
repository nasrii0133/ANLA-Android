package com.nasrii0133.anla.v14

import com.nasrii0133.anla.analysis.AnalysisOutcome
import com.nasrii0133.anla.analysis.GeminiDocumentAnalyzer
import com.nasrii0133.anla.createTestPreferencesDataStore
import com.nasrii0133.anla.gateway.FakeSecureAnalysisGateway
import com.nasrii0133.anla.gateway.SecureAnalysisGateway
import com.nasrii0133.anla.gateway.SecureAnalysisRequest
import com.nasrii0133.anla.gateway.SecureAnalysisResult
import com.nasrii0133.anla.quota.DataStoreDocumentQuotaRepository
import com.nasrii0133.anla.quota.DocumentFeatureType
import com.nasrii0133.anla.quota.DocumentFingerprint
import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.quota.QuotaCommitResult
import com.nasrii0133.anla.settings.PickerDisclosureState
import com.nasrii0133.anla.settings.ThemePreferenceRepository
import com.nasrii0133.anla.subscription.LocalFreeEntitlementRepository
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.ProcessingCompletionOutcome
import com.nasrii0133.anla.subscription.QuotaDecision
import com.nasrii0133.anla.subscription.QuotaEntitlementCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * ANLA V14 — Gerçek Kullanıcı Geri Bildirimleri (ANLA-FB-001, ANLA-FB-002, ANLA-FB-003)
 * Doğrulama ve Regresyon Birim Testleri.
 */
class V14FeedbackAndUxSimplificationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun fb001_guestUserCanCompleteFiveFreeScansWithoutLogin_andSixthIsBlocked() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = File(tempFolder.root, "fb001_guest_five_scans.preferences_pb")
            val quotaManager = DocumentQuotaManager(
                DataStoreDocumentQuotaRepository(createTestPreferencesDataStore(file, scope))
            )
            val authFlow = MutableStateFlow<String?>(null)
            val coordinator = QuotaEntitlementCoordinator(
                quotaManager = quotaManager,
                entitlementRepository = LocalFreeEntitlementRepository(
                    freeUsedCountProvider = { quotaManager.getCurrentState().usedDocuments }
                ),
                authUserIdFlow = authFlow,
                scope = scope,
                sharingStarted = SharingStarted.Eagerly,
                requireAuthenticatedAccountForRealScans = false
            )

            // 1) Başarısız veya iptal edilen taramalar hak tüketmez
            val failedDoc = requireNotNull(DocumentFingerprint.sha256FromText("Okunamayan belge"))
            val failedResult = coordinator.registerDocumentScan(
                canonicalDocumentId = failedDoc,
                fileHash = failedDoc,
                extractionFeature = DocumentFeatureType.OCR_EXTRACTION,
                outcome = ProcessingCompletionOutcome.FAILED
            )
            assertTrue(failedResult is QuotaCommitResult.NotConsumed)
            assertEquals(0, quotaManager.getCurrentState().usedDocuments)

            // 2) Giriş yapmadan 5 benzersiz belge taraması başarıyla tamamlanır
            for (i in 1..5) {
                assertTrue("Tarama $i öncesinde kamera açılabilmeli", coordinator.canStartCameraCapture())
                val docId = requireNotNull(DocumentFingerprint.sha256FromText("Benzersiz Belge #$i"))
                val commit = coordinator.registerDocumentScan(
                    canonicalDocumentId = docId,
                    fileHash = docId,
                    extractionFeature = DocumentFeatureType.OCR_EXTRACTION,
                    outcome = ProcessingCompletionOutcome.SUCCEEDED
                )
                assertTrue("Tarama $i Consumed olmalı", commit is QuotaCommitResult.Consumed)
                val consumed = commit as QuotaCommitResult.Consumed
                assertEquals(5 - i, consumed.remainingDocuments)
            }

            // 3) 5. taramadan sonra 6. yeni belge için kamera/tarama paywall sınırına takılır
            assertFalse("5/5 sonrası 6. kamera taraması kapalı olmalı", coordinator.canStartCameraCapture())
            val sixthDoc = requireNotNull(DocumentFingerprint.sha256FromText("Altıncı Yeni Belge"))
            assertTrue(coordinator.evaluateDocumentAccess(sixthDoc) is QuotaDecision.LimitReached)

            val sixthCommit = coordinator.registerDocumentScan(
                canonicalDocumentId = sixthDoc,
                fileHash = sixthDoc,
                extractionFeature = DocumentFeatureType.OCR_EXTRACTION,
                outcome = ProcessingCompletionOutcome.SUCCEEDED
            )
            assertTrue(sixthCommit is QuotaCommitResult.LimitReached)

            // 4) Daha önce taranan 1. belge tekrar seçildiğinde hak düşmez ve reddedilmez
            val firstDoc = requireNotNull(DocumentFingerprint.sha256FromText("Benzersiz Belge #1"))
            val repeatDecision = coordinator.evaluateDocumentAccess(firstDoc)
            assertTrue("Mevcut belge tekrarında AlreadyCounted olmalı", repeatDecision is QuotaDecision.AlreadyCounted)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun fb002_pickerDisclosurePreferencesPersistPhotoAndFileSeparately() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = File(tempFolder.root, "fb002_picker_disclosure.preferences_pb")
            val repo = ThemePreferenceRepository(createTestPreferencesDataStore(file, scope))

            val initial = repo.pickerDisclosureFlow.first()
            assertEquals(PickerDisclosureState(false, false), initial)

            repo.markPhotoPickerInfoSeen()
            val afterPhoto = repo.pickerDisclosureFlow.first()
            assertTrue(afterPhoto.hasSeenPhotoPickerInfo)
            assertFalse(afterPhoto.hasSeenFilePickerInfo)

            repo.markFilePickerInfoSeen()
            val afterBoth = repo.pickerDisclosureFlow.first()
            assertTrue(afterBoth.hasSeenPhotoPickerInfo)
            assertTrue(afterBoth.hasSeenFilePickerInfo)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun fb002_manifestDeclaresZeroBroadStorageOrMediaPermissions() {
        val manifestFile = findRepoFile("app/src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml bulunmalı", manifestFile.exists())
        val content = manifestFile.readText()

        val forbiddenPermissions = listOf(
            "READ_EXTERNAL_STORAGE",
            "WRITE_EXTERNAL_STORAGE",
            "READ_MEDIA_IMAGES",
            "READ_MEDIA_VIDEO",
            "READ_MEDIA_VISUAL_USER_SELECTED",
            "MANAGE_EXTERNAL_STORAGE"
        )
        forbiddenPermissions.forEach { perm ->
            assertFalse(
                "Manifest geniş depolama/galeri izni ($perm) içermemeli",
                content.contains(perm)
            )
        }
        assertTrue("Kontekstüel CAMERA izni korunmalı", content.contains("android.permission.CAMERA"))
    }

    @Test
    fun fb003_aiAnalyzerReportsCrispRealProgressStagesWithoutFakePercentages() = runBlocking {
        val delegate = FakeSecureAnalysisGateway(userId = "fb003_uid")
        val plainTextGateway = object : SecureAnalysisGateway by delegate {
            override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
                return SecureAnalysisResult.Success(
                    operationId = request.operationId,
                    structuredJson = "Kira sözleşmesi özeti hazırlandı.",
                    documentFingerprint = request.clientDocumentHash ?: "a".repeat(64),
                    provider = "MOCK",
                    model = "gemini-3.5-flash-lite",
                    reusedExistingResult = false,
                    quotaSnapshot = delegate.getQuotaStatus()
                )
            }
        }
        val analyzer = GeminiDocumentAnalyzer(gateway = plainTextGateway)
        val stages = mutableListOf<String>()

        val outcome = analyzer.analyze(
            text = "Kısa test sözleşme içeriği.",
            activePlan = PlanTier.PLUS,
            pageCount = 2,
            onProgress = { stages.add(it) }
        )

        assertTrue(outcome is AnalysisOutcome.Success)
        assertTrue("En az bir gerçek aşama bildirilmeli", stages.isNotEmpty())
        assertTrue("AI analiz ediyor aşaması bildirilmeli", stages.any { it.contains("AI analiz ediyor") })
        stages.forEach { stage ->
            assertFalse("Sahte yüzde bilgisi olmamalı: $stage", stage.contains("%"))
        }
    }

    private fun findRepoFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("..", relativePath)
        )
        return candidates.firstOrNull { it.exists() } ?: File(relativePath)
    }
}
