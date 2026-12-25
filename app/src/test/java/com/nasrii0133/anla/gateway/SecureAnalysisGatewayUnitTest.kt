package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.analysis.AnalysisErrorType
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.subscription.EntitlementLoadState
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SecureAnalysisGatewayUnitTest {

    @Test
    fun operationId_validatesFormatAndGeneratesUniqueKeys() {
        val op1 = OperationId.generate("doc")
        val op2 = OperationId.generate("doc")
        assertTrue(OperationId.isValid(op1.value))
        assertNotEquals(op1.value, op2.value)
        assertFalse(OperationId.isValid("short"))
        assertFalse(OperationId.isValid("invalid spaces!!123456"))
    }

    @Test
    fun fakeGateway_consumesUniqueDocumentQuotaAndReusesSlotForSameDocument() = runBlocking {
        val gateway = FakeSecureAnalysisGateway(userId = "uid_1", freeLimit = 5)

        val first = gateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate(),
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = "Kira sözleşmesi aylık bedeli 15.000 TL'dir."
            )
        )
        assertTrue(first is SecureAnalysisResult.Success)
        first as SecureAnalysisResult.Success
        assertEquals(1, first.quotaSnapshot.consumedUniqueDocuments)
        assertEquals(4, first.quotaSnapshot.safeRemainingDocuments)
        assertEquals(1, gateway.providerCallCount)

        // Aynı metin farklı işlem kimliği ile tekrar analiz edildiğinde benzersiz belge hakkı düşmez
        val repeat = gateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate(),
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = "  Kira sözleşmesi   aylık bedeli 15.000 TL'dir.  "
            )
        )
        assertTrue(repeat is SecureAnalysisResult.Success)
        repeat as SecureAnalysisResult.Success
        assertEquals(first.documentFingerprint, repeat.documentFingerprint)
        assertEquals(1, repeat.quotaSnapshot.consumedUniqueDocuments)
        assertEquals(4, repeat.quotaSnapshot.safeRemainingDocuments)
        assertEquals(2, repeat.quotaSnapshot.dailyRequestCount)
    }

    @Test
    fun fakeGateway_enforcesIdempotencyAndRejectsPayloadMismatch() = runBlocking {
        val gateway = FakeSecureAnalysisGateway(userId = "uid_idem")
        val fixedOpId = OperationId("op_idempotency_0001")

        val req = SecureAnalysisRequest(
            operationId = fixedOpId,
            operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
            text = "Belge içeriği A"
        )

        val res1 = gateway.analyzeDocument(req) as SecureAnalysisResult.Success
        assertFalse(res1.reusedExistingResult)
        assertEquals(1, gateway.providerCallCount)

        val res2 = gateway.analyzeDocument(req) as SecureAnalysisResult.Success
        assertTrue(res2.reusedExistingResult)
        assertEquals(1, gateway.providerCallCount)

        val conflict = gateway.analyzeDocument(req.copy(text = "Farklı Belge B"))
        assertTrue(conflict is SecureAnalysisResult.Failure)
        assertEquals(
            GatewayErrorCategory.IDEMPOTENCY_CONFLICT,
            (conflict as SecureAnalysisResult.Failure).error.category
        )
    }

    @Test
    fun fakeGateway_killSwitchBlocksWithZeroProviderCalls() = runBlocking {
        val gateway = FakeSecureAnalysisGateway(userId = "uid_kill")
        gateway.aiEnabled = false

        val result = gateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate(),
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = "Örnek fatura metni"
            )
        )
        assertTrue(result is SecureAnalysisResult.Failure)
        assertEquals(
            GatewayErrorCategory.KILL_SWITCH_ACTIVE,
            (result as SecureAnalysisResult.Failure).error.category
        )
        assertEquals(0, gateway.providerCallCount)
    }

    @Test
    fun fakeGateway_enforcesFiveUniqueDocumentQuotaExhaustion() = runBlocking {
        val gateway = FakeSecureAnalysisGateway(userId = "uid_quota", freeLimit = 5)
        for (idx in 1..5) {
            val res = gateway.analyzeDocument(
                SecureAnalysisRequest(
                    operationId = OperationId.generate(),
                    operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                    text = "Benzersiz belge numarası $idx"
                )
            )
            assertTrue(res is SecureAnalysisResult.Success)
        }

        val sixth = gateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate(),
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = "Altıncı benzersiz belge"
            )
        )
        assertTrue(sixth is SecureAnalysisResult.Failure)
        assertEquals(
            GatewayErrorCategory.QUOTA_EXHAUSTED,
            (sixth as SecureAnalysisResult.Failure).error.category
        )
        assertEquals(0, gateway.getQuotaStatus().safeRemainingDocuments)
    }

    @Test
    fun retryPolicy_neverAutoRetriesAmbiguousTimeoutOrHardLimits() {
        val timeoutErr = GatewayError(
            category = GatewayErrorCategory.TIMEOUT,
            userMessage = "Zaman aşımı",
            retryable = true
        )
        assertFalse(GatewayRetryPolicy.shouldAutoRetry(timeoutErr, attemptNumber = 1))

        val quotaErr = GatewayError(
            category = GatewayErrorCategory.QUOTA_EXHAUSTED,
            userMessage = "Kota doldu",
            retryable = true
        )
        assertFalse(GatewayRetryPolicy.shouldAutoRetry(quotaErr, attemptNumber = 1))

        val killSwitchErr = GatewayError(
            category = GatewayErrorCategory.KILL_SWITCH_ACTIVE,
            userMessage = "Duraklatıldı",
            retryable = true
        )
        assertFalse(GatewayRetryPolicy.shouldAutoRetry(killSwitchErr, attemptNumber = 1))

        val transientErr = GatewayError(
            category = GatewayErrorCategory.PROVIDER_UNAVAILABLE,
            userMessage = "Geçici hata",
            retryable = true
        )
        assertTrue(GatewayRetryPolicy.shouldAutoRetry(transientErr, attemptNumber = 1))
        assertFalse(GatewayRetryPolicy.shouldAutoRetry(transientErr, attemptNumber = 2))
    }

    @Test
    fun errorMapping_mapsAllGatewayCategoriesSafely() {
        assertEquals(
            AnalysisErrorType.APP_CHECK_FAILED,
            GatewayMigrationAdapter.toAnalysisErrorType(
                GatewayError(GatewayErrorCategory.APP_CHECK_FAILED, "App Check hatası")
            )
        )
        assertEquals(
            AnalysisErrorType.NO_INTERNET,
            GatewayMigrationAdapter.toAnalysisErrorType(
                GatewayError(GatewayErrorCategory.NETWORK_OFFLINE, "İnternet yok")
            )
        )
        assertEquals(
            AnalysisErrorType.TIMEOUT,
            GatewayMigrationAdapter.toAnalysisErrorType(
                GatewayError(GatewayErrorCategory.TIMEOUT, "Zaman aşımı")
            )
        )
        assertEquals(
            AnalysisErrorType.RATE_LIMITED,
            GatewayMigrationAdapter.toAnalysisErrorType(
                GatewayError(GatewayErrorCategory.TOKEN_BUDGET_EXCEEDED, "Token bütçesi")
            )
        )
        assertEquals(
            AnalysisErrorType.CONFIGURATION_ERROR,
            GatewayMigrationAdapter.toAnalysisErrorType(
                GatewayError(GatewayErrorCategory.KILL_SWITCH_ACTIVE, "Bakım modu")
            )
        )
        assertEquals(
            AnalysisErrorType.SAFETY_BLOCKED,
            GatewayMigrationAdapter.toAnalysisErrorType(
                GatewayError(GatewayErrorCategory.SAFETY_BLOCKED, "Güvenlik engeli")
            )
        )
    }

    @Test
    fun migrationAdapter_serverAuthoritativeSnapshotOverridesStaleLocalQuota() {
        val localStale = DocumentQuotaState(
            maxFreeDocuments = 5,
            processedDocumentHashes = setOf("local_1"),
            isLoaded = true
        )
        val serverSnapshot = RemoteQuotaSnapshot(
            userId = "uid_auth_1",
            plan = PlanTier.FREE,
            freeUniqueDocumentLimit = 5,
            consumedUniqueDocuments = 4,
            remainingUniqueDocuments = 1,
            quotaStatus = ServerQuotaStatus.ACTIVE,
            entitlement = RemoteEntitlementSnapshot(
                userId = "uid_auth_1",
                plan = PlanTier.FREE,
                status = SubscriptionStatus.NONE,
                source = EntitlementSource.SERVER_VERIFIED,
                verifiedAtMillis = 1_700_000_000_000L
            )
        )

        val uiState = GatewayMigrationAdapter.resolveUiState(
            remoteSnapshot = serverSnapshot,
            localFallbackQuota = localStale,
            isOfflineDisplayOnly = false
        )

        assertFalse(uiState.isLoading)
        assertEquals(4, uiState.usedDocuments)
        assertEquals(1, uiState.remainingDocuments)
        assertEquals(PlanTier.FREE, uiState.activePlan)
    }

    @Test
    fun migrationAdapter_offlineDisplayOnlyNeverGrantsPaidEntitlement() {
        val remotePlus = RemoteQuotaSnapshot(
            userId = "uid_paid_test",
            plan = PlanTier.PLUS,
            consumedUniqueDocuments = 3,
            remainingUniqueDocuments = 2,
            entitlement = RemoteEntitlementSnapshot(
                userId = "uid_paid_test",
                plan = PlanTier.PLUS,
                status = SubscriptionStatus.ACTIVE,
                source = EntitlementSource.SERVER_VERIFIED,
                verifiedAtMillis = 1_700_000_000_000L
            )
        )

        val offlineEntitlement = GatewayMigrationAdapter.toUserEntitlement(
            remoteQuota = remotePlus,
            isOfflineCacheOnly = true
        )
        assertEquals(PlanTier.FREE, offlineEntitlement.plan)
        assertEquals(EntitlementSource.CACHED_DISPLAY_ONLY, offlineEntitlement.source)
        assertEquals(SubscriptionStatus.NONE, offlineEntitlement.subscriptionStatus)
    }

    @Test
    fun futureServerEntitlementRepository_isolatesUsersAndDowngradesOfflineErrors() = runBlocking {
        val gateways = mapOf(
            "user_a" to FakeSecureAnalysisGateway(userId = "user_a"),
            "user_b" to object : SecureAnalysisGateway {
                override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
                    throw IOException("offline")
                }

                override suspend fun getQuotaStatus(): RemoteQuotaSnapshot {
                    throw IOException("offline")
                }
            }
        )

        val repo = FutureServerEntitlementRepository(
            gatewayProvider = { uid -> gateways.getValue(uid) },
            localFreeUsedProvider = { 2 }
        )

        val stateA = repo.refreshEntitlement("user_a")
        assertTrue(stateA is EntitlementLoadState.Ready)
        assertEquals("user_a", (stateA as EntitlementLoadState.Ready).entitlement.userId)
        assertEquals(EntitlementSource.SERVER_VERIFIED, stateA.entitlement.source)

        // Kullanıcı değişiminde önceki kullanıcının önbelleği temizlenir
        repo.clearCachedEntitlementForUserSwitch("user_a")
        val afterClearA = repo.observeEntitlement("user_a").first()
        assertTrue(afterClearA is EntitlementLoadState.Loading)

        // Çevrimdışı hata durumunda ücretli plan verilmez; CACHED_DISPLAY_ONLY FREE döner
        val stateB = repo.refreshEntitlement("user_b")
        assertTrue(stateB is EntitlementLoadState.Error)
        val cachedB = (stateB as EntitlementLoadState.Error).cachedEntitlement
        assertEquals(PlanTier.FREE, cachedB?.plan)
        assertEquals(EntitlementSource.CACHED_DISPLAY_ONLY, cachedB?.source)
        assertEquals(2, cachedB?.freeUsedDocuments)
    }

    @Test
    fun fakeGateway_propagatesCoroutineCancellation() = runBlocking {
        val gateway = FakeSecureAnalysisGateway(userId = "uid_cancel")
        var caughtCancel = false
        try {
            kotlinx.coroutines.coroutineScope {
                cancel("test cancel")
                gateway.getQuotaStatus()
            }
        } catch (_: CancellationException) {
            caughtCancel = true
        }
        assertTrue(caughtCancel)
    }

    @Test
    fun unconfiguredServerGateway_failsClosedWithoutNetworkCall() = runBlocking {
        val unconfigured = UnconfiguredServerAnalysisGateway()
        val result = unconfigured.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate(),
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = "Örnek belge"
            )
        )
        assertTrue(result is SecureAnalysisResult.Failure)
        assertEquals(
            GatewayErrorCategory.KILL_SWITCH_ACTIVE,
            (result as SecureAnalysisResult.Failure).error.category
        )
        val quota = unconfigured.getQuotaStatus()
        assertFalse(quota.aiEnabled)
        assertEquals(ServerQuotaStatus.UNAVAILABLE, quota.quotaStatus)
    }

    @Test
    fun fakeGateway_supportsRagAndCompareAndEnforcesDailyLimits() = runBlocking {
        val gateway = FakeSecureAnalysisGateway(
            userId = "uid_rag_cmp",
            freeLimit = 5,
            dailyRequestLimit = 2,
            dailyTokenLimit = 50_000
        )

        val rag = gateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate("rag"),
                operationType = GatewayOperationType.DOCUMENT_RAG,
                text = "Madde 5: Cayma süresi 14 gündür.",
                question = "Cayma süresi kaç gündür?"
            )
        )
        assertTrue(rag is SecureAnalysisResult.Success)

        val cmp = gateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate("cmp"),
                operationType = GatewayOperationType.DOCUMENT_COMPARE,
                text = "Sözleşme 1: 12 ay",
                secondaryText = "Sözleşme 2: 24 ay"
            )
        )
        assertTrue(cmp is SecureAnalysisResult.Success)
        assertEquals(CostLimitStatus.DAILY_REQUEST_LIMIT_REACHED, gateway.getQuotaStatus().costLimitStatus)

        val third = gateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate("rag"),
                operationType = GatewayOperationType.DOCUMENT_RAG,
                text = "Madde 5: Cayma süresi 14 gündür.",
                question = "Tekrar soru?"
            )
        )
        assertTrue(third is SecureAnalysisResult.Failure)
        assertEquals(
            GatewayErrorCategory.RATE_LIMITED,
            (third as SecureAnalysisResult.Failure).error.category
        )
    }

    @Test
    fun fakeGateway_rejectsGuestAndBlankTextWithZeroProviderCalls() = runBlocking {
        val guestGateway = FakeSecureAnalysisGateway(userId = null)
        val guestRes = guestGateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate(),
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = "Misafir belge denemesi"
            )
        )
        assertTrue(guestRes is SecureAnalysisResult.Failure)
        assertEquals(
            GatewayErrorCategory.UNAUTHENTICATED,
            (guestRes as SecureAnalysisResult.Failure).error.category
        )
        assertEquals(0, guestGateway.providerCallCount)

        val authGateway = FakeSecureAnalysisGateway(userId = "uid_blank")
        val blankRes = authGateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate(),
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = "   \t\n  "
            )
        )
        assertTrue(blankRes is SecureAnalysisResult.Failure)
        assertEquals(
            GatewayErrorCategory.INVALID_REQUEST,
            (blankRes as SecureAnalysisResult.Failure).error.category
        )
        assertEquals(0, authGateway.providerCallCount)
    }

    @Test
    fun migrationAdapter_exposesTurkishDecisionMessagesForKillSwitchAndCostLimits() {
        val localQuota = DocumentQuotaState(maxFreeDocuments = 5, isLoaded = true)
        val killSwitchSnapshot = RemoteQuotaSnapshot(
            userId = "uid_ks",
            aiEnabled = false,
            quotaStatus = ServerQuotaStatus.KILL_SWITCH_ACTIVE,
            costLimitStatus = CostLimitStatus.KILL_SWITCH_ACTIVE
        )
        val ksState = GatewayMigrationAdapter.resolveUiState(killSwitchSnapshot, localQuota)
        assertTrue(ksState.lastDecisionMessage?.contains("duraklatılmıştır") == true)

        val globalLimitSnapshot = RemoteQuotaSnapshot(
            userId = "uid_gl",
            aiEnabled = true,
            quotaStatus = ServerQuotaStatus.GLOBAL_LIMIT_EXCEEDED,
            costLimitStatus = CostLimitStatus.GLOBAL_LIMIT_REACHED
        )
        val glState = GatewayMigrationAdapter.resolveUiState(globalLimitSnapshot, localQuota)
        assertTrue(glState.lastDecisionMessage?.contains("kapasitesine") == true)
    }

    @Test
    fun gatewayModeResolver_blocksEmulatorInReleaseAndPreservesLegacyDefault() {
        val releaseEmulatorAttempt = AiGatewayModeResolver.resolveSafeConfig(
            requestedMode = AiGatewayMode.EMULATOR,
            isDebugBuild = false
        )
        assertEquals(AiGatewayMode.LEGACY_CLIENT, releaseEmulatorAttempt.mode)
        assertFalse(releaseEmulatorAttempt.isEmulatorConfigured)
        assertEquals(null, releaseEmulatorAttempt.emulatorHost)

        val releaseProdDisabled = AiGatewayModeResolver.resolveSafeConfig(
            requestedMode = AiGatewayMode.PRODUCTION_SERVER,
            isDebugBuild = false,
            productionServerEnabled = false
        )
        assertEquals(AiGatewayMode.LEGACY_CLIENT, releaseProdDisabled.mode)

        val debugEmulator = AiGatewayModeResolver.resolveSafeConfig(
            requestedMode = AiGatewayMode.EMULATOR,
            isDebugBuild = true
        )
        assertEquals(AiGatewayMode.EMULATOR, debugEmulator.mode)
        assertTrue(debugEmulator.isEmulatorConfigured)
        assertEquals("europe-west1", debugEmulator.region)
        assertTrue(debugEmulator.callableTimeoutMillis > 60_000L)
    }
}
