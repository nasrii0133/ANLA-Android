package com.nasrii0133.anla.subscription

import com.nasrii0133.anla.createTestPreferencesDataStore
import com.nasrii0133.anla.quota.DataStoreDocumentQuotaRepository
import com.nasrii0133.anla.quota.DocumentFingerprint
import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.quota.QuotaCommitResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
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

/**
 * Faz 5.2 — EntitlementRepository, QuotaPolicyEvaluator, DocumentQuotaManager ve
 * QuotaEntitlementCoordinator entegrasyonu için deterministik JVM birim testleri.
 *
 * Yalnızca test kaynak setinde bulunan sahte repository'ler kullanılır; gerçek ağ,
 * Firebase veya Google Play Billing bağlantısı yoktur.
 */
class EntitlementIntegrationUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeEntitlementRepository(
        initialState: EntitlementLoadState = EntitlementLoadState.Ready(UserEntitlement.guestFree()),
        var currentEntitlementOverride: UserEntitlement? = null,
        var throwOnGet: Boolean = false,
        var throwOnObserve: Boolean = false,
        var throwCancellationOnGet: Boolean = false
    ) : EntitlementRepository {
        val stateFlow = MutableStateFlow(initialState)
        val clearedPreviousUids = mutableListOf<String?>()
        var refreshCount: Int = 0

        override fun observeEntitlement(userId: String?): Flow<EntitlementLoadState> {
            if (throwOnObserve) {
                return flow { throw IllegalStateException("Simulated observe error") }
            }
            return stateFlow
        }

        override suspend fun getCurrentEntitlement(userId: String?): UserEntitlement {
            if (throwCancellationOnGet) throw CancellationException("Cancelled")
            if (throwOnGet) throw IllegalStateException("Simulated repo error")
            return currentEntitlementOverride ?: when (val s = stateFlow.value) {
                is EntitlementLoadState.Ready -> s.entitlement
                is EntitlementLoadState.Error -> s.cachedEntitlement ?: UserEntitlement.guestFree()
                EntitlementLoadState.Loading -> UserEntitlement.guestFree()
            }
        }

        override suspend fun refreshEntitlement(userId: String?): EntitlementLoadState {
            refreshCount += 1
            return stateFlow.value
        }

        override suspend fun clearCachedEntitlementForUserSwitch(previousUserId: String?) {
            clearedPreviousUids.add(previousUserId)
        }
    }

    private fun createIsolatedQuotaManager(
        fileName: String,
        scope: CoroutineScope
    ): DocumentQuotaManager {
        val file = File(tempFolder.root, fileName)
        val dataStore = createTestPreferencesDataStore(file, scope)
        return DocumentQuotaManager(DataStoreDocumentQuotaRepository(dataStore))
    }

    @Test
    fun mapper_loadingState_preventsFalseFiveOfFiveFlash() {
        val unloadingQuota = DocumentQuotaState(isLoaded = false)
        val mapped = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(UserEntitlement.guestFree()),
            quotaState = unloadingQuota
        )
        assertTrue(mapped.isLoading)
        assertEquals(PlanTier.FREE, mapped.activePlan)
        assertEquals(0, mapped.remainingDocuments)

        val loadingEntitlement = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Loading,
            quotaState = DocumentQuotaState(isLoaded = true)
        )
        assertTrue(loadingEntitlement.isLoading)
    }

    @Test
    fun mapper_freeProgressStates_zeroOneFourFiveAndNonNegative() {
        fun stateWithUsed(count: Int): EntitlementQuotaUiState {
            val hashes = (1..count).map { "h$it" }.toSet()
            return EntitlementQuotaUiStateMapper.map(
                entitlementLoadState = EntitlementLoadState.Ready(UserEntitlement.guestFree(count)),
                quotaState = DocumentQuotaState(processedDocumentHashes = hashes, isLoaded = true)
            )
        }

        val s0 = stateWithUsed(0)
        assertFalse(s0.isLoading)
        assertEquals(5, s0.remainingDocuments)
        assertFalse(s0.isQuotaExhausted)

        val s1 = stateWithUsed(1)
        assertEquals(4, s1.remainingDocuments)

        val s4 = stateWithUsed(4)
        assertEquals(1, s4.remainingDocuments)

        val s5 = stateWithUsed(5)
        assertEquals(0, s5.remainingDocuments)
        assertTrue(s5.isQuotaExhausted)

        val sOver = stateWithUsed(8)
        assertEquals(0, sOver.remainingDocuments)
        assertTrue(sOver.isQuotaExhausted)
    }

    @Test
    fun mapper_errorUnknownAndCachedDisplayOnly_neverGrantPremium() {
        val loadedQuota = DocumentQuotaState(processedDocumentHashes = setOf("h1", "h2"), isLoaded = true)

        val errorUi = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Error("Sunucu hatası"),
            quotaState = loadedQuota
        )
        assertEquals(PlanTier.FREE, errorUi.activePlan)
        assertEquals(3, errorUi.remainingDocuments)
        assertNotNull(errorUi.errorMessage)

        val unknownUi = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(
                UserEntitlement(plan = PlanTier.PRO, source = EntitlementSource.UNKNOWN, userId = "u1")
            ),
            quotaState = loadedQuota
        )
        assertEquals(PlanTier.FREE, unknownUi.activePlan)
        assertNotNull(unknownUi.errorMessage)

        val cachedDisplayPlus = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(
                UserEntitlement(
                    plan = PlanTier.PLUS,
                    subscriptionStatus = SubscriptionStatus.ACTIVE,
                    userId = "u1",
                    source = EntitlementSource.CACHED_DISPLAY_ONLY
                )
            ),
            quotaState = loadedQuota
        )
        assertEquals(PlanTier.FREE, cachedDisplayPlus.activePlan)
        assertEquals(3, cachedDisplayPlus.remainingDocuments)
    }

    @Test
    fun coordinator_fullLifecycle_newRepeatFailureCancelAndExhaustion() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val quotaManager = createIsolatedQuotaManager("coord_life.preferences_pb", scope)
            val entitlementRepo = LocalFreeEntitlementRepository(
                freeUsedCountProvider = { quotaManager.getCurrentState().usedDocuments }
            )
            val authFlow = MutableStateFlow<String?>(null)
            val coordinator = QuotaEntitlementCoordinator(
                quotaManager = quotaManager,
                entitlementRepository = entitlementRepo,
                authUserIdFlow = authFlow,
                scope = scope,
                sharingStarted = SharingStarted.Eagerly
            )

            // 1. Yeni belge izni ve başarılı tüketim (5 -> 4)
            val doc1 = requireNotNull(DocumentFingerprint.sha256FromText("Belge 1"))
            val dec1 = coordinator.evaluateDocumentAccess(doc1)
            assertTrue(dec1 is QuotaDecision.Allowed)
            val commit1 = coordinator.finishDocumentProcessing(doc1, ProcessingCompletionOutcome.SUCCEEDED)
            assertTrue(commit1 is QuotaCommitResult.Consumed)
            assertEquals(4, (commit1 as QuotaCommitResult.Consumed).remainingDocuments)

            // 2. Aynı belge tekrar seçildiğinde hak düşmez
            val decRepeat = coordinator.evaluateDocumentAccess(doc1)
            assertTrue(decRepeat is QuotaDecision.AlreadyCounted)
            val commitRepeat = coordinator.finishDocumentProcessing(doc1, ProcessingCompletionOutcome.SUCCEEDED)
            assertTrue(commitRepeat is QuotaCommitResult.AlreadyCounted)
            assertEquals(1, quotaManager.getCurrentState().usedDocuments)

            // 3. Başarısız OCR ve iptal hak düşürmez
            val docFail = requireNotNull(DocumentFingerprint.sha256FromText("Basarisiz Belge"))
            val commitFail = coordinator.finishDocumentProcessing(docFail, ProcessingCompletionOutcome.FAILED)
            assertTrue(commitFail is QuotaCommitResult.NotConsumed)
            val commitCancel = coordinator.finishDocumentProcessing(docFail, ProcessingCompletionOutcome.CANCELLED)
            assertTrue(commitCancel is QuotaCommitResult.NotConsumed)
            assertEquals(1, quotaManager.getCurrentState().usedDocuments)

            // 4. Kalan 4 yeni belgeyi tüket -> 5/5 kota dolu
            for (i in 2..5) {
                val h = requireNotNull(DocumentFingerprint.sha256FromText("Belge $i"))
                assertTrue(coordinator.evaluateDocumentAccess(h) is QuotaDecision.Allowed)
                assertTrue(coordinator.finishDocumentProcessing(h, ProcessingCompletionOutcome.SUCCEEDED) is QuotaCommitResult.Consumed)
            }
            assertEquals(5, quotaManager.getCurrentState().usedDocuments)
            assertFalse(coordinator.canStartCameraCapture())

            // 5. Kota doluyken 6. yeni belge engellenir, önceki belge tekrar açılabilir
            val doc6 = requireNotNull(DocumentFingerprint.sha256FromText("Altinci Belge"))
            assertTrue(coordinator.evaluateDocumentAccess(doc6) is QuotaDecision.LimitReached)
            assertTrue(coordinator.evaluateDocumentAccess(doc1) is QuotaDecision.AlreadyCounted)

            // 6. Geçersiz/boş belge kimliği reddedilir
            assertTrue(coordinator.evaluateDocumentAccess("   ") is QuotaDecision.InvalidRequest)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun coordinator_concurrentProcessing_neverDoubleCountsOrGoesNegative() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val quotaManager = createIsolatedQuotaManager("coord_conc.preferences_pb", scope)
            val entitlementRepo = LocalFreeEntitlementRepository(
                freeUsedCountProvider = { quotaManager.getCurrentState().usedDocuments }
            )
            val coordinator = QuotaEntitlementCoordinator(
                quotaManager = quotaManager,
                entitlementRepository = entitlementRepo,
                authUserIdFlow = MutableStateFlow(null),
                scope = scope,
                sharingStarted = SharingStarted.Eagerly
            )

            val sameHash = requireNotNull(DocumentFingerprint.sha256FromText("Paralel Ayni Belge"))
            val sameResults = (1..8).map {
                async(Dispatchers.IO) {
                    coordinator.finishDocumentProcessing(sameHash, ProcessingCompletionOutcome.SUCCEEDED)
                }
            }.awaitAll()
            assertEquals(1, sameResults.count { it is QuotaCommitResult.Consumed })
            assertEquals(7, sameResults.count { it is QuotaCommitResult.AlreadyCounted })

            // Farklı 10 belge paralel gönderilse bile toplam kullanım 5'i aşmamalı ve kalan >= 0 kalmalı
            val diffResults = (1..10).map { idx ->
                async(Dispatchers.IO) {
                    val h = requireNotNull(DocumentFingerprint.sha256FromText("Paralel Farkli #$idx"))
                    coordinator.finishDocumentProcessing(h, ProcessingCompletionOutcome.SUCCEEDED)
                }
            }.awaitAll()
            assertEquals(4, diffResults.count { it is QuotaCommitResult.Consumed })
            assertEquals(6, diffResults.count { it is QuotaCommitResult.LimitReached })
            val finalQuota = quotaManager.getCurrentState()
            assertEquals(5, finalQuota.usedDocuments)
            assertEquals(0, finalQuota.remainingDocuments)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun coordinator_userSwitchAndErrors_neverGrantPremiumAndClearPreviousCache() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val quotaManager = createIsolatedQuotaManager("coord_auth.preferences_pb", scope)
            val fakeRepo = FakeEntitlementRepository(
                initialState = EntitlementLoadState.Ready(UserEntitlement.guestFree())
            )
            val authFlow = MutableStateFlow<String?>(null)
            val coordinator = QuotaEntitlementCoordinator(
                quotaManager = quotaManager,
                entitlementRepository = fakeRepo,
                authUserIdFlow = authFlow,
                scope = scope,
                sharingStarted = SharingStarted.Eagerly
            )

            // Başlangıçta misafir FREE
            val readyGuest = coordinator.uiState.first { !it.isLoading }
            assertEquals(PlanTier.FREE, readyGuest.activePlan)
            assertTrue(readyGuest.isGuest)

            // Kullanıcı A giriş -> önceki misafir kapsamı temizlenir, Premium oluşmaz
            fakeRepo.stateFlow.value = EntitlementLoadState.Ready(UserEntitlement.signedInFree("uid-A"))
            authFlow.value = "uid-A"
            val readyUserA = coordinator.uiState.first { !it.isLoading && !it.isGuest }
            assertEquals(PlanTier.FREE, readyUserA.activePlan)

            // Kullanıcı B geçişi -> uid-A temizlenir
            fakeRepo.stateFlow.value = EntitlementLoadState.Ready(UserEntitlement.signedInFree("uid-B"))
            authFlow.value = "uid-B"
            coordinator.uiState.first { !it.isLoading }
            // Çıkış -> misafire dönüş, Premium oluşmaz
            fakeRepo.stateFlow.value = EntitlementLoadState.Ready(UserEntitlement.guestFree())
            authFlow.value = null
            val backGuest = coordinator.uiState.first { !it.isLoading && it.isGuest }
            assertEquals(PlanTier.FREE, backGuest.activePlan)
            assertTrue(fakeRepo.clearedPreviousUids.contains("uid-A") || fakeRepo.clearedPreviousUids.contains(null))

            // Repository hata durumunda Premium verilmez, retry çalışır
            fakeRepo.stateFlow.value = EntitlementLoadState.Error("Geçici okuma hatası")
            val errUi = coordinator.uiState.first { it.errorMessage != null }
            assertEquals(PlanTier.FREE, errUi.activePlan)
            assertNull(errUi.lastDecisionMessage)

            fakeRepo.stateFlow.value = EntitlementLoadState.Ready(UserEntitlement.guestFree())
            coordinator.refresh()
            val recoveredUi = coordinator.uiState.first { it.errorMessage == null && !it.isLoading }
            assertEquals(PlanTier.FREE, recoveredUi.activePlan)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun coordinator_cancellationPropagatedAndCachedDisplayOnlyBlocked() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val quotaManager = createIsolatedQuotaManager("coord_sec.preferences_pb", scope)
            val fakeRepo = FakeEntitlementRepository(
                currentEntitlementOverride = UserEntitlement(
                    plan = PlanTier.PLUS,
                    subscriptionStatus = SubscriptionStatus.ACTIVE,
                    userId = "uid-1",
                    source = EntitlementSource.CACHED_DISPLAY_ONLY
                )
            )
            val coordinator = QuotaEntitlementCoordinator(
                quotaManager = quotaManager,
                entitlementRepository = fakeRepo,
                authUserIdFlow = MutableStateFlow("uid-1"),
                scope = scope,
                sharingStarted = SharingStarted.Eagerly
            )

            // Cached display-only yetki işlem izni veremez
            val decision = coordinator.evaluateDocumentAccess("doc-cached-1")
            assertTrue(decision is QuotaDecision.TemporarilyUnavailable)

            // CancellationException yutulmamalı
            fakeRepo.throwCancellationOnGet = true
            var cancelled = false
            try {
                coordinator.evaluateDocumentAccess("doc-cancel")
            } catch (_: CancellationException) {
                cancelled = true
            }
            assertTrue(cancelled)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun coordinator_persistsFreeQuotaAcrossRestartWithDataStore() = runBlocking {
        val sharedFile = File(tempFolder.root, "coord_restart.preferences_pb")
        val doc1 = requireNotNull(DocumentFingerprint.sha256FromText("Restart Belge 1"))
        val doc2 = requireNotNull(DocumentFingerprint.sha256FromText("Restart Belge 2"))

        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds1 = createTestPreferencesDataStore(sharedFile, scope1)
            val qm1 = DocumentQuotaManager(DataStoreDocumentQuotaRepository(ds1))
            val coord1 = QuotaEntitlementCoordinator(
                quotaManager = qm1,
                entitlementRepository = LocalFreeEntitlementRepository { qm1.getCurrentState().usedDocuments },
                authUserIdFlow = MutableStateFlow(null),
                scope = scope1,
                sharingStarted = SharingStarted.Eagerly
            )
            coord1.finishDocumentProcessing(doc1, ProcessingCompletionOutcome.SUCCEEDED)
            coord1.finishDocumentProcessing(doc2, ProcessingCompletionOutcome.SUCCEEDED)
            assertEquals(2, qm1.getCurrentState().usedDocuments)
        } finally {
            scope1.coroutineContext[Job]?.cancelAndJoin()
        }

        // Yeniden açılışta aynı DataStore dosyası 3/5 kalan hak ile gelmeli
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds2 = createTestPreferencesDataStore(sharedFile, scope2)
            val qm2 = DocumentQuotaManager(DataStoreDocumentQuotaRepository(ds2))
            val coord2 = QuotaEntitlementCoordinator(
                quotaManager = qm2,
                entitlementRepository = LocalFreeEntitlementRepository { qm2.getCurrentState().usedDocuments },
                authUserIdFlow = MutableStateFlow(null),
                scope = scope2,
                sharingStarted = SharingStarted.Eagerly
            )
            val restoredUi = coord2.uiState.first { !it.isLoading }
            assertEquals(PlanTier.FREE, restoredUi.activePlan)
            assertEquals(2, restoredUi.usedDocuments)
            assertEquals(3, restoredUi.remainingDocuments)
            assertTrue(coord2.evaluateDocumentAccess(doc1) is QuotaDecision.AlreadyCounted)
        } finally {
            scope2.cancel()
        }
    }

    @Test
    fun localFreeRepository_productionNeverProducesPaidOrServerVerified() = runBlocking {
        val repo = LocalFreeEntitlementRepository(freeUsedCountProvider = { 2 })
        val guest = repo.getCurrentEntitlement(null)
        val signedIn = repo.getCurrentEntitlement("firebase-uid-999")

        assertEquals(PlanTier.FREE, guest.plan)
        assertEquals(EntitlementSource.LOCAL_FREE, guest.source)
        assertEquals(SubscriptionStatus.NONE, guest.subscriptionStatus)

        assertEquals(PlanTier.FREE, signedIn.plan)
        assertEquals(EntitlementSource.LOCAL_FREE, signedIn.source)
        assertEquals(SubscriptionStatus.NONE, signedIn.subscriptionStatus)
        assertFalse(signedIn.isServerVerified)

        // Katalog fiyat tutarlılığı (eski 24,99 TL yok)
        assertEquals("39,99 TL/ay", SubscriptionCatalog.PLANNED_PLUS_PRICE_LABEL_TRY)
        assertEquals("79,99 TL/ay", SubscriptionCatalog.PLANNED_PRO_PRICE_LABEL_TRY)
    }
}
