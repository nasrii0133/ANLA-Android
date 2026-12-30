package com.nasrii0133.anla.security

import com.nasrii0133.anla.createTestPreferencesDataStore
import com.nasrii0133.anla.gateway.RegisterDocumentScanResult
import com.nasrii0133.anla.gateway.RemoteQuotaSnapshot
import com.nasrii0133.anla.quota.DataStoreDocumentQuotaRepository
import com.nasrii0133.anla.quota.DocumentFeatureType
import com.nasrii0133.anla.quota.DocumentFingerprint
import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.quota.QuotaCommitResult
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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * ANLA V12 — Misafir Kota Bypass Koruması (A2), Cihaz İçi Hesap Silme Temizliği (A7)
 * ve V12 UI / Metin Bütünlüğü JVM Birim Testleri.
 */
class V12SecurityAndUiHardeningUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun guestMode_withRequireAuthEnabled_cannotBypassQuotaByClearingDataStore() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file1 = File(tempFolder.root, "guest_bypass_1.preferences_pb")
            val quotaManager1 = DocumentQuotaManager(
                DataStoreDocumentQuotaRepository(createTestPreferencesDataStore(file1, scope))
            )
            val authFlow = MutableStateFlow<String?>(null)
            val coordinator = QuotaEntitlementCoordinator(
                quotaManager = quotaManager1,
                entitlementRepository = LocalFreeEntitlementRepository(
                    freeUsedCountProvider = { quotaManager1.getCurrentState().usedDocuments }
                ),
                authUserIdFlow = authFlow,
                scope = scope,
                sharingStarted = SharingStarted.Eagerly,
                requireAuthenticatedAccountForRealScans = true
            )

            // Misafir kullanıcı kamera veya belge taraması başlatamaz (DataStore 5/5 bile olsa!)
            assertFalse(coordinator.canStartCameraCapture())
            val docHash = requireNotNull(DocumentFingerprint.sha256FromText("Misafir Bypass Denemesi"))
            assertEquals(
                QuotaDecision.AccountRequired(requestedPlan = PlanTier.FREE),
                coordinator.evaluateDocumentAccess(docHash)
            )

            val commit = coordinator.registerDocumentScan(
                canonicalDocumentId = docHash,
                fileHash = docHash,
                extractionFeature = DocumentFeatureType.OCR_EXTRACTION,
                outcome = ProcessingCompletionOutcome.SUCCEEDED
            )
            assertTrue(commit is QuotaCommitResult.NotConsumed)
            assertEquals(0, quotaManager1.getCurrentState().usedDocuments)

            // Uygulama verileri silinip yeni DataStore açılsa dahi misafir oturumunda ücretsiz tarama açılmaz
            val file2 = File(tempFolder.root, "guest_bypass_cleared.preferences_pb")
            val quotaManager2 = DocumentQuotaManager(
                DataStoreDocumentQuotaRepository(createTestPreferencesDataStore(file2, scope))
            )
            val coordinatorAfterClear = QuotaEntitlementCoordinator(
                quotaManager = quotaManager2,
                entitlementRepository = LocalFreeEntitlementRepository(
                    freeUsedCountProvider = { quotaManager2.getCurrentState().usedDocuments }
                ),
                authUserIdFlow = MutableStateFlow(null),
                scope = scope,
                sharingStarted = SharingStarted.Eagerly,
                requireAuthenticatedAccountForRealScans = true
            )
            assertFalse(coordinatorAfterClear.canStartCameraCapture())
            assertEquals(
                QuotaDecision.AccountRequired(requestedPlan = PlanTier.FREE),
                coordinatorAfterClear.evaluateDocumentAccess(docHash)
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun authenticatedAccount_withRequireAuthEnabled_succeedsViaServerAuthoritativeRegistrar() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = File(tempFolder.root, "auth_scan_ok.preferences_pb")
            val quotaManager = DocumentQuotaManager(
                DataStoreDocumentQuotaRepository(createTestPreferencesDataStore(file, scope))
            )
            val authFlow = MutableStateFlow<String?>("uid_verified_v12")
            var registrarCalls = 0
            val coordinator = QuotaEntitlementCoordinator(
                quotaManager = quotaManager,
                entitlementRepository = LocalFreeEntitlementRepository(
                    freeUsedCountProvider = { 0 }
                ),
                authUserIdFlow = authFlow,
                scope = scope,
                sharingStarted = SharingStarted.Eagerly,
                requireAuthenticatedAccountForRealScans = true,
                documentScanRegistrar = { req ->
                    registrarCalls += 1
                    RegisterDocumentScanResult.Consumed(
                        operationId = req.operationId,
                        documentFingerprint = req.documentFingerprint,
                        featureRights = emptyMap(),
                        quotaSnapshot = RemoteQuotaSnapshot(
                            userId = "uid_verified_v12",
                            plan = PlanTier.FREE,
                            freeUniqueDocumentLimit = 5,
                            consumedUniqueDocuments = 1,
                            remainingUniqueDocuments = 4,
                            dailyRequestCount = 0,
                            dailyRequestLimit = 20,
                            dailyTokenCount = 0,
                            dailyTokenLimit = 50_000,
                            aiEnabled = false,
                            verifiedAtMillis = 1_770_000_000_000L
                        )
                    )
                }
            )

            assertTrue(coordinator.canStartCameraCapture())
            val docHash = requireNotNull(DocumentFingerprint.sha256FromText("Doğrulanmış Kullanıcı Belgesi"))
            val commit = coordinator.registerDocumentScan(
                canonicalDocumentId = docHash,
                fileHash = docHash,
                extractionFeature = DocumentFeatureType.PDF_PROCESSING,
                outcome = ProcessingCompletionOutcome.SUCCEEDED
            )
            assertTrue(commit is QuotaCommitResult.Consumed)
            assertEquals(1, registrarCalls)
            assertEquals(4, (commit as QuotaCommitResult.Consumed).remainingDocuments)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun localAccountCleanupHelper_purgesTemporaryDocumentCachesAndLeavesUnrelatedFilesIntact() {
        val cacheRoot = tempFolder.newFolder("app_cache")
        val pdfDir = File(cacheRoot, "pdf_input").apply { mkdirs() }
        val camDir = File(cacheRoot, "camera").apply { mkdirs() }
        val exportDir = File(cacheRoot, "exports").apply { mkdirs() }
        val otherDir = File(cacheRoot, "mlkit_models").apply { mkdirs() }

        val pdfTemp = File(pdfDir, "anla_pdf_1234.pdf").apply { writeText("temp pdf") }
        val camTemp = File(camDir, "capture_01.jpg").apply { writeText("temp img") }
        val expTemp = File(exportDir, "summary.pdf").apply { writeText("temp export") }
        val rootPrefixed = File(cacheRoot, "anla_cam_999.jpg").apply { writeText("root temp") }
        val unrelated = File(otherDir, "model.tflite").apply { writeText("keep me") }

        val deletedCount = LocalAccountCleanupHelper.purgeTemporaryDocumentCaches(cacheRoot)
        assertEquals(4, deletedCount)
        assertFalse(pdfTemp.exists())
        assertFalse(camTemp.exists())
        assertFalse(expTemp.exists())
        assertFalse(rootPrefixed.exists())
        assertTrue("İlgisiz ML Kit model önbelleği korunmalı", unrelated.exists())
    }
}
