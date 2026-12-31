package com.nasrii0133.anla.billing

import android.app.Activity
import com.nasrii0133.anla.gateway.FirebaseFunctionsErrorMapper
import com.nasrii0133.anla.gateway.GatewayCallableMapper
import com.nasrii0133.anla.gateway.GatewayError
import com.nasrii0133.anla.gateway.GatewayErrorCategory
import com.nasrii0133.anla.gateway.GatewayMigrationAdapter
import com.nasrii0133.anla.gateway.OperationId
import com.nasrii0133.anla.gateway.RemoteEntitlementSnapshot
import com.nasrii0133.anla.gateway.RemoteQuotaSnapshot
import com.nasrii0133.anla.gateway.VerifyGooglePlayPurchaseRequest
import com.nasrii0133.anla.gateway.VerifyGooglePlayPurchaseResult
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.subscription.EntitlementLoadState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiStateMapper
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionCatalog
import com.nasrii0133.anla.subscription.SubscriptionStatus
import com.nasrii0133.anla.subscription.UserEntitlement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * FAZ 6 — Google Play Billing istemci katmanı, sunucu doğrulama akışı,
 * hesap izolasyonu, tekilleştirme, çevrimdışı koruma ve PLUS/PRO/FREE birleşik
 * entitlement doğrulama testleri.
 */
class Phase6BillingAndEntitlementTest {

    private class FakeBillingClientGateway : BillingClientGateway {
        val stateFlow = MutableStateFlow(BillingConnectionState.CONNECTED)
        val updatesFlow = MutableSharedFlow<BillingPurchaseUpdateEvent>(extraBufferCapacity = 16)

        var productsResult: BillingProductsQueryResult = BillingProductsQueryResult.Success(
            products = listOf(
                BillingProductInfo(
                    productId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                    tier = PlanTier.PLUS,
                    title = "ANLA Plus",
                    description = "Aylık 100 belge",
                    offers = listOf(
                        BillingOfferInfo(
                            basePlanId = "plus-monthly",
                            offerToken = "offer_tok_plus",
                            formattedPrice = "₺39,99",
                            priceAmountMicros = 39_990_000L,
                            priceCurrencyCode = "TRY",
                            billingPeriodIso = "P1M"
                        )
                    )
                ),
                BillingProductInfo(
                    productId = SubscriptionCatalog.PRODUCT_ID_PRO,
                    tier = PlanTier.PRO,
                    title = "ANLA Pro",
                    description = "Sınırsız belge",
                    offers = listOf(
                        BillingOfferInfo(
                            basePlanId = "pro-monthly",
                            offerToken = "offer_tok_pro",
                            formattedPrice = "₺79,99",
                            priceAmountMicros = 79_990_000L,
                            priceCurrencyCode = "TRY",
                            billingPeriodIso = "P1M"
                        )
                    )
                )
            )
        )
        var purchasesResult: BillingPurchasesQueryResult = BillingPurchasesQueryResult.Success(emptyList())
        var launchResult: BillingLaunchResult = BillingLaunchResult.Launched
        var lastLaunchRequest: LaunchSubscriptionPurchaseRequest? = null
        var disconnected = false

        override val connectionState: StateFlow<BillingConnectionState> = stateFlow
        override val purchaseUpdates: Flow<BillingPurchaseUpdateEvent> = updatesFlow

        override suspend fun ensureConnected(): BillingConnectionState = stateFlow.value

        override suspend fun querySubscriptionProducts(productIds: List<String>): BillingProductsQueryResult =
            productsResult

        override suspend fun queryActiveSubscriptionPurchases(): BillingPurchasesQueryResult =
            purchasesResult

        override fun launchSubscriptionPurchase(
            activity: Activity,
            request: LaunchSubscriptionPurchaseRequest
        ): BillingLaunchResult {
            lastLaunchRequest = request
            return launchResult
        }

        override fun disconnect() {
            disconnected = true
            stateFlow.value = BillingConnectionState.CLOSED
        }
    }

    private fun serverVerifiedSnapshot(
        uid: String,
        plan: PlanTier,
        status: SubscriptionStatus,
        freeUsed: Int = 3,
        plusUsed: Int = 0
    ): RemoteQuotaSnapshot {
        return RemoteQuotaSnapshot(
            userId = uid,
            plan = plan,
            freeUniqueDocumentLimit = 5,
            consumedUniqueDocuments = freeUsed,
            remainingUniqueDocuments = (5 - freeUsed).coerceAtLeast(0),
            aiEnabled = false,
            verifiedAtMillis = 1_700_000_000_000L,
            entitlement = RemoteEntitlementSnapshot(
                userId = uid,
                plan = plan,
                status = status,
                source = EntitlementSource.SERVER_VERIFIED,
                verifiedAtMillis = 1_700_000_000_000L,
                validUntilMillis = 1_702_600_000_000L,
                autoRenewing = status == SubscriptionStatus.ACTIVE,
                productId = plan.googlePlayProductId,
                plusMonthlyDocumentLimit = 100,
                plusCycleUsedDocuments = plusUsed,
                currentCycleId = if (plan == PlanTier.PLUS) "anla_plus_cycle_1" else null,
                revision = 2L
            )
        )
    }

    @Test
    fun catalogLoad_populatesStorePricesAndFallsBackHonestlyWhenUnavailable() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fakeGateway = FakeBillingClientGateway()
            val authFlow = MutableStateFlow<String?>("uid_catalog")
            val coordinator = SubscriptionPurchaseCoordinator(
                billingGateway = fakeGateway,
                verifyPurchaseOnServer = { error("not used") },
                refreshEntitlementFromServer = {},
                currentEntitlementProvider = { UserEntitlement.signedInFree("uid_catalog") },
                authUserIdFlow = authFlow,
                packageName = "com.nasrii0133.anla",
                scope = scope
            )

            coordinator.loadSubscriptionCatalog()
            val loaded = coordinator.uiState.value
            assertTrue(loaded.hasStoreCatalog)
            assertTrue(loaded.isLiveStorePrice(PlanTier.PLUS))
            assertEquals("₺39,99", loaded.priceLabelFor(PlanTier.PLUS))
            assertEquals("₺79,99", loaded.priceLabelFor(PlanTier.PRO))
            assertNull(loaded.productsUnavailableReason)

            // Play Console ürünleri henüz yayınlanmamışsa referans fiyat + dürüst bilgi mesajı
            fakeGateway.productsResult = BillingProductsQueryResult.Success(
                products = emptyList(),
                missingProductIds = setOf("anla_plus", "anla_pro")
            )
            coordinator.loadSubscriptionCatalog()
            val fallback = coordinator.uiState.value
            assertFalse(fallback.hasStoreCatalog)
            assertFalse(fallback.isLiveStorePrice(PlanTier.PLUS))
            assertEquals(SubscriptionCatalog.PLANNED_PLUS_PRICE_LABEL_TRY, fallback.priceLabelFor(PlanTier.PLUS))
            assertNotNull(fallback.productsUnavailableReason)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun purchaseUpdates_pendingDoesNotGrantEntitlement_andPurchasedRequiresServerVerification() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fakeGateway = FakeBillingClientGateway()
            val authFlow = MutableStateFlow<String?>("uid_buyer")
            var verifyCalls = 0
            val coordinator = SubscriptionPurchaseCoordinator(
                billingGateway = fakeGateway,
                verifyPurchaseOnServer = { req ->
                    verifyCalls += 1
                    VerifyGooglePlayPurchaseResult.Verified(
                        operationId = req.operationId,
                        effectivePlan = PlanTier.PLUS,
                        subscriptionStatus = SubscriptionStatus.ACTIVE,
                        productId = req.productId,
                        validUntilMillis = 1_702_600_000_000L,
                        autoRenewing = true,
                        acknowledgedByServer = true,
                        reusedExistingVerification = false,
                        userMessage = "ANLA Plus doğrulandı.",
                        quotaSnapshot = serverVerifiedSnapshot("uid_buyer", PlanTier.PLUS, SubscriptionStatus.ACTIVE)
                    )
                },
                refreshEntitlementFromServer = {},
                currentEntitlementProvider = { UserEntitlement.signedInFree("uid_buyer") },
                authUserIdFlow = authFlow,
                packageName = "com.nasrii0133.anla",
                scope = scope
            )

            // 1. PENDING satın alma sunucuya yetki yazdırmaz, PendingPayment durumuna geçer
            fakeGateway.updatesFlow.emit(
                BillingPurchaseUpdateEvent.PurchasesReceived(
                    listOf(
                        BillingPurchaseRecord(
                            productId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                            purchaseToken = "tok_pending_abcdef1234567890",
                            purchaseState = BillingPurchaseState.PENDING
                        )
                    )
                )
            )
            delay(30)
            assertEquals(0, verifyCalls)
            assertTrue(coordinator.uiState.value.purchaseFlowState is BillingPurchaseFlowState.PendingPayment)

            // 2. PURCHASED geldiğinde sunucuda doğrulanır
            val purchase = BillingPurchaseRecord(
                productId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                purchaseToken = "tok_active_abcdef1234567890",
                purchaseState = BillingPurchaseState.PURCHASED
            )
            fakeGateway.updatesFlow.emit(BillingPurchaseUpdateEvent.PurchasesReceived(listOf(purchase)))
            delay(30)
            assertEquals(1, verifyCalls)
            val verifiedState = coordinator.uiState.value.purchaseFlowState as BillingPurchaseFlowState.Verified
            assertEquals(PlanTier.PLUS, verifiedState.plan)
            assertEquals(SubscriptionStatus.ACTIVE, verifiedState.status)

            // 3. Mükerrer callback (aynı token) ikinci kez sunucuya gönderilmez (dedup)
            fakeGateway.updatesFlow.emit(BillingPurchaseUpdateEvent.PurchasesReceived(listOf(purchase)))
            delay(30)
            assertEquals(1, verifyCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun userCancelFailureAccountSwitchAndRestoration_areHandledSafely() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fakeGateway = FakeBillingClientGateway()
            val authFlow = MutableStateFlow<String?>("uid_user_a")
            var lastVerifiedUid: String? = null
            var verifyCount = 0

            val coordinator = SubscriptionPurchaseCoordinator(
                billingGateway = fakeGateway,
                verifyPurchaseOnServer = { req ->
                    verifyCount += 1
                    lastVerifiedUid = authFlow.value
                    VerifyGooglePlayPurchaseResult.Verified(
                        operationId = req.operationId,
                        effectivePlan = PlanTier.PRO,
                        subscriptionStatus = SubscriptionStatus.ACTIVE,
                        productId = req.productId,
                        validUntilMillis = 1_702_600_000_000L,
                        autoRenewing = true,
                        acknowledgedByServer = true,
                        reusedExistingVerification = false,
                        userMessage = "ANLA Pro geri yüklendi.",
                        quotaSnapshot = serverVerifiedSnapshot(authFlow.value!!, PlanTier.PRO, SubscriptionStatus.ACTIVE)
                    )
                },
                refreshEntitlementFromServer = {},
                currentEntitlementProvider = { authFlow.value?.let { UserEntitlement.signedInFree(it) } },
                authUserIdFlow = authFlow,
                packageName = "com.nasrii0133.anla",
                scope = scope
            )

            // 1. Kullanıcı iptali
            fakeGateway.updatesFlow.emit(BillingPurchaseUpdateEvent.UserCanceled())
            delay(20)
            assertTrue(coordinator.uiState.value.purchaseFlowState is BillingPurchaseFlowState.Cancelled)

            // 2. Ağ hatası
            fakeGateway.updatesFlow.emit(
                BillingPurchaseUpdateEvent.Error(BillingErrorCategory.NETWORK_OFFLINE, "Çevrimdışı")
            )
            delay(20)
            val err = coordinator.uiState.value.purchaseFlowState as BillingPurchaseFlowState.Error
            assertEquals(BillingErrorCategory.NETWORK_OFFLINE, err.category)
            assertTrue(err.retryable)

            // 3. Geri yükleme (restorePurchases)
            fakeGateway.purchasesResult = BillingPurchasesQueryResult.Success(
                listOf(
                    BillingPurchaseRecord(
                        productId = SubscriptionCatalog.PRODUCT_ID_PRO,
                        purchaseToken = "tok_restore_pro_1234567890ab",
                        purchaseState = BillingPurchaseState.PURCHASED
                    )
                )
            )
            coordinator.restorePurchases(userInitiated = true)
            assertEquals(1, verifyCount)
            assertEquals("uid_user_a", lastVerifiedUid)
            assertEquals("anla_pro", coordinator.uiState.value.activePlayProductId)
            assertTrue(coordinator.uiState.value.purchaseFlowState is BillingPurchaseFlowState.Verified)

            // 4. Hesap değişimi (User A -> User B): önceki hesabın Billing UI durumu ve token önbelleği temizlenir!
            authFlow.value = "uid_user_b"
            delay(30)
            assertEquals(BillingPurchaseFlowState.Idle, coordinator.uiState.value.purchaseFlowState)
            assertNull(coordinator.uiState.value.activePlayProductId)
            assertNull(coordinator.uiState.value.lastRestoreMessage)

            // 5. Çıkış (Misafir): geri yükleme hesap girişi ister
            authFlow.value = null
            delay(20)
            coordinator.restorePurchases(userInitiated = true)
            val guestErr = coordinator.uiState.value.purchaseFlowState as BillingPurchaseFlowState.Error
            assertEquals(BillingErrorCategory.ACCOUNT_REQUIRED, guestErr.category)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun serverVerificationFailure_ownershipConflictAndUnconfiguredFailClosed() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fakeGateway = FakeBillingClientGateway()
            val authFlow = MutableStateFlow<String?>("uid_b")
            var nextError = GatewayError(
                category = GatewayErrorCategory.PURCHASE_TOKEN_OWNERSHIP_CONFLICT,
                userMessage = "Başka hesaba bağlı."
            )
            val coordinator = SubscriptionPurchaseCoordinator(
                billingGateway = fakeGateway,
                verifyPurchaseOnServer = { req ->
                    VerifyGooglePlayPurchaseResult.Failure(req.operationId, nextError)
                },
                refreshEntitlementFromServer = {},
                currentEntitlementProvider = { UserEntitlement.signedInFree("uid_b") },
                authUserIdFlow = authFlow,
                packageName = "com.nasrii0133.anla",
                scope = scope
            )

            fakeGateway.updatesFlow.emit(
                BillingPurchaseUpdateEvent.PurchasesReceived(
                    listOf(
                        BillingPurchaseRecord(
                            productId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                            purchaseToken = "tok_stolen_1234567890abcdef",
                            purchaseState = BillingPurchaseState.PURCHASED
                        )
                    )
                )
            )
            delay(30)
            val conflictState = coordinator.uiState.value.purchaseFlowState as BillingPurchaseFlowState.Error
            assertEquals(BillingErrorCategory.OWNERSHIP_CONFLICT, conflictState.category)
            assertFalse(conflictState.retryable)

            nextError = GatewayError(
                category = GatewayErrorCategory.BILLING_PROVIDER_UNCONFIGURED,
                userMessage = "Sunucu doğrulama kapalı."
            )
            fakeGateway.updatesFlow.emit(
                BillingPurchaseUpdateEvent.PurchasesReceived(
                    listOf(
                        BillingPurchaseRecord(
                            productId = SubscriptionCatalog.PRODUCT_ID_PRO,
                            purchaseToken = "tok_unconf_1234567890abcdef",
                            purchaseState = BillingPurchaseState.PURCHASED
                        )
                    )
                )
            )
            delay(30)
            val unconfState = coordinator.uiState.value.purchaseFlowState as BillingPurchaseFlowState.Error
            assertEquals(BillingErrorCategory.PROVIDER_UNCONFIGURED, unconfState.category)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun gatewayCallableMapper_andEntitlementUiMapper_supportFreePlusProAndExpiredFallback() {
        val rawServerResponse = mapOf(
            "operationId" to "bill_roundtrip_12345",
            "verificationStatus" to "ACTIVE",
            "effectivePlan" to "PLUS",
            "acknowledgedByServer" to true,
            "reusedExistingVerification" to false,
            "productId" to "anla_plus",
            "validUntilMs" to 1_702_600_000_000L,
            "autoRenewing" to true,
            "currentCycleId" to "anla_plus_1702600000000",
            "userMessage" to "ANLA Plus etkinleştirildi.",
            "quotaSnapshot" to mapOf(
                "uid" to "uid_plus_map",
                "planTier" to "PLUS",
                "subscriptionStatus" to "ACTIVE",
                "entitlementSource" to "SERVER_VERIFIED",
                "freeUniqueDocumentLimit" to 5,
                "consumedUniqueDocuments" to 3,
                "remainingUniqueDocuments" to 2,
                "plusMonthlyDocumentLimit" to 100,
                "plusCycleUsedDocuments" to 12,
                "currentCycleId" to "anla_plus_1702600000000",
                "validUntilMs" to 1_702_600_000_000L,
                "autoRenewing" to true,
                "productId" to "anla_plus",
                "aiEnabled" to false,
                "verifiedAtMs" to 1_700_000_000_000L
            )
        )

        val parsed = GatewayCallableMapper.parseVerifyGooglePlayPurchaseResult(
            expectedOperationId = OperationId("bill_roundtrip_12345"),
            raw = rawServerResponse
        )
        assertTrue(parsed is VerifyGooglePlayPurchaseResult.Verified)
        parsed as VerifyGooglePlayPurchaseResult.Verified
        assertEquals(PlanTier.PLUS, parsed.effectivePlan)
        assertEquals(12, parsed.quotaSnapshot.entitlement.plusCycleUsedDocuments)
        assertEquals(3, parsed.quotaSnapshot.consumedUniqueDocuments)

        // UI Mapper PLUS 12/100 -> 88 kalan
        val plusEnt = GatewayMigrationAdapter.toUserEntitlement(parsed.quotaSnapshot)
        val plusUi = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(plusEnt),
            quotaState = DocumentQuotaState(isLoaded = true)
        )
        assertEquals(PlanTier.PLUS, plusUi.activePlan)
        assertEquals(100, plusUi.totalDocuments)
        assertEquals(12, plusUi.usedDocuments)
        assertEquals(88, plusUi.remainingDocuments)

        // Çevrimdışı cache -> asla PLUS yetkisi vermez, FREE'ye düşer (FREE 3/5 korunur)
        val offlineEnt = GatewayMigrationAdapter.toUserEntitlement(
            parsed.quotaSnapshot,
            isOfflineCacheOnly = true
        )
        assertEquals(PlanTier.FREE, offlineEnt.plan)
        assertEquals(EntitlementSource.CACHED_DISPLAY_ONLY, offlineEnt.source)
        assertEquals(3, offlineEnt.freeUsedDocuments)

        // EXPIRED abonelik -> FREE'ye düşer
        val expiredUi = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(
                plusEnt.copy(subscriptionStatus = SubscriptionStatus.EXPIRED)
            ),
            quotaState = DocumentQuotaState(isLoaded = true)
        )
        assertEquals(PlanTier.FREE, expiredUi.activePlan)
        assertEquals(3, expiredUi.usedDocuments)
        assertEquals(2, expiredUi.remainingDocuments)

        // PRO abonelik -> sınırsız
        val proSnap = serverVerifiedSnapshot("uid_pro_map", PlanTier.PRO, SubscriptionStatus.ACTIVE)
        val proUi = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(GatewayMigrationAdapter.toUserEntitlement(proSnap)),
            quotaState = DocumentQuotaState(isLoaded = true)
        )
        assertEquals(PlanTier.PRO, proUi.activePlan)
        assertFalse(proUi.isQuotaExhausted)
    }

    @Test
    fun securityGuarantees_redactPurchaseTokensHashObfuscatedIdsAndMapServerErrors() {
        val secretToken = "very_secret_purchase_token_9876543210"
        val rec = BillingPurchaseRecord(
            productId = "anla_plus",
            purchaseToken = secretToken,
            orderId = "GPA.1234-5678-9012-34567",
            purchaseState = BillingPurchaseState.PURCHASED
        )
        assertFalse("BillingPurchaseRecord.toString ham token sızdırmamalı", rec.toString().contains(secretToken))
        assertFalse("BillingPurchaseRecord.toString ham orderId sızdırmamalı", rec.toString().contains("GPA.1234"))

        val req = VerifyGooglePlayPurchaseRequest(
            operationId = OperationId.generate("bill"),
            packageName = "com.nasrii0133.anla",
            productId = "anla_plus",
            purchaseToken = secretToken
        )
        assertFalse("VerifyGooglePlayPurchaseRequest.toString ham token sızdırmamalı", req.toString().contains(secretToken))

        val obfA = BillingAccountHashHelper.obfuscatedAccountIdForUid("uid_alice")
        val obfB = BillingAccountHashHelper.obfuscatedAccountIdForUid("uid_bob")
        assertEquals(64, obfA.length)
        assertNotEquals(obfA, obfB)
        assertFalse(obfA.contains("uid_alice"))

        val url = BillingAccountHashHelper.buildPlaySubscriptionManagementUrl("com.nasrii0133.anla", "anla_plus")
        assertEquals("https://play.google.com/store/account/subscriptions?sku=anla_plus&package=com.nasrii0133.anla", url)

        val mappedConflict = FirebaseFunctionsErrorMapper.mapStructuredError(
            functionsCodeName = "PERMISSION_DENIED",
            rawMessage = "Bu Google Play satın alma kaydı başka bir ANLA hesabına bağlıdır.",
            details = mapOf("gatewayCode" to "PURCHASE_TOKEN_OWNERSHIP_CONFLICT", "retryable" to false)
        )
        assertEquals(GatewayErrorCategory.PURCHASE_TOKEN_OWNERSHIP_CONFLICT, mappedConflict.category)
        assertFalse(mappedConflict.retryable)

        // İstemci kaynak kodunda client-side acknowledgePurchase çağrısı bulunmamalı (yalnızca sunucu onaylar)
        var cursor: File? = File(System.getProperty("user.dir") ?: ".")
        var repoRoot: File? = null
        repeat(6) {
            val d = cursor ?: return@repeat
            if (File(d, "settings.gradle.kts").exists()) {
                repoRoot = d
                return@repeat
            }
            cursor = d.parentFile
        }
        val billingDir = File(requireNotNull(repoRoot), "app/src/main/java/com/nasrii0133/anla/billing")
        billingDir.listFiles()?.forEach { file ->
            if (file.extension == "kt") {
                val content = file.readText()
                assertFalse(
                    "${file.name} istemci tarafında tek başına acknowledgePurchase çağırmamalı",
                    content.contains("billingClient.acknowledgePurchase")
                )
            }
        }
    }

    @Test
    fun syncPurchasesIfStale_throttlesForegroundResumeAndResetsOnAccountSwitch() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var fakeClock = 100_000L
            val fakeGateway = FakeBillingClientGateway()
            fakeGateway.purchasesResult = BillingPurchasesQueryResult.Success(
                listOf(
                    BillingPurchaseRecord(
                        productId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                        purchaseToken = "tok_resume_sync_1234567890ab",
                        purchaseState = BillingPurchaseState.PURCHASED
                    )
                )
            )
            val authFlow = MutableStateFlow<String?>("uid_resume_1")
            var verifyCalls = 0
            val coordinator = SubscriptionPurchaseCoordinator(
                billingGateway = fakeGateway,
                verifyPurchaseOnServer = { req ->
                    verifyCalls += 1
                    VerifyGooglePlayPurchaseResult.Verified(
                        operationId = req.operationId,
                        effectivePlan = PlanTier.PLUS,
                        subscriptionStatus = SubscriptionStatus.ACTIVE,
                        productId = req.productId,
                        validUntilMillis = 1_702_600_000_000L,
                        autoRenewing = true,
                        acknowledgedByServer = true,
                        reusedExistingVerification = false,
                        userMessage = "Senkronize edildi.",
                        quotaSnapshot = serverVerifiedSnapshot(authFlow.value!!, PlanTier.PLUS, SubscriptionStatus.ACTIVE)
                    )
                },
                refreshEntitlementFromServer = {},
                currentEntitlementProvider = { authFlow.value?.let { UserEntitlement.signedInFree(it) } },
                authUserIdFlow = authFlow,
                packageName = "com.nasrii0133.anla",
                scope = scope,
                clock = { fakeClock }
            )

            // İlk resume -> senkronize eder
            coordinator.syncPurchasesIfStale(minIntervalMs = 30_000L)
            delay(30)
            assertEquals(1, verifyCalls)

            // 10 saniye sonra tekrar resume -> throttle edilir
            fakeClock += 10_000L
            coordinator.syncPurchasesIfStale(minIntervalMs = 30_000L)
            delay(20)
            assertEquals(1, verifyCalls)

            // Hesap değişimi (User 1 -> User 2) -> throttle sıfırlanır, yeni hesap için tekrar senkronize olur
            authFlow.value = "uid_resume_2"
            delay(20)
            coordinator.syncPurchasesIfStale(minIntervalMs = 30_000L)
            delay(30)
            assertEquals(2, verifyCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun upgradeAndDowngrade_enforceAcknowledgedGuardAndUseOfficialReplacementModes() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fakeGateway = FakeBillingClientGateway()
            val authFlow = MutableStateFlow<String?>("uid_upgrade_guard")
            var serverFailAuth = true
            var verifyCalls = 0
            val coordinator = SubscriptionPurchaseCoordinator(
                billingGateway = fakeGateway,
                verifyPurchaseOnServer = { req ->
                    verifyCalls += 1
                    if (serverFailAuth) {
                        VerifyGooglePlayPurchaseResult.Failure(
                            operationId = req.operationId,
                            error = GatewayError(
                                category = GatewayErrorCategory.BILLING_PROVIDER_UNCONFIGURED,
                                userMessage = "Google Play sunucu erişim yetkisi eksik.",
                                retryable = false
                            )
                        )
                    } else {
                        val tier = SubscriptionCatalog.tierForProductId(req.productId) ?: PlanTier.PLUS
                        VerifyGooglePlayPurchaseResult.Verified(
                            operationId = req.operationId,
                            effectivePlan = tier,
                            subscriptionStatus = SubscriptionStatus.ACTIVE,
                            productId = req.productId,
                            validUntilMillis = 1_702_600_000_000L,
                            autoRenewing = true,
                            acknowledgedByServer = true,
                            reusedExistingVerification = false,
                            userMessage = "Doğrulandı.",
                            quotaSnapshot = serverVerifiedSnapshot("uid_upgrade_guard", tier, SubscriptionStatus.ACTIVE)
                        )
                    }
                },
                refreshEntitlementFromServer = {},
                currentEntitlementProvider = { UserEntitlement.signedInFree("uid_upgrade_guard") },
                authUserIdFlow = authFlow,
                packageName = "com.nasrii0133.anla",
                scope = scope
            )
            coordinator.loadSubscriptionCatalog()
            val dummyActivity = Activity()

            // 1. Onaylanmamış (isAcknowledged=false) PLUS varken PRO yükseltmesi denendiğinde:
            // Önce sunucu doğrulaması denenir; 401/403 olursa Play'e doomed upgrade gönderilmez!
            fakeGateway.purchasesResult = BillingPurchasesQueryResult.Success(
                listOf(
                    BillingPurchaseRecord(
                        productId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                        purchaseToken = "tok_unack_plus_1234567890",
                        purchaseState = BillingPurchaseState.PURCHASED,
                        isAcknowledged = false,
                        isAutoRenewing = true
                    )
                )
            )
            val blocked = coordinator.startSubscriptionPurchase(dummyActivity, PlanTier.PRO)
            assertTrue(blocked is BillingPurchaseFlowState.Error)
            assertTrue((blocked as BillingPurchaseFlowState.Error).offerRestoreAction)
            assertNull("Onaylanmamış PLUS ile Play upgrade ekranı açılmamalı", fakeGateway.lastLaunchRequest)
            assertEquals(1, verifyCalls)

            // 2. Onaylanmış (isAcknowledged=true) PLUS -> PRO yükseltmesi WITH_TIME_PRORATION kullanır
            serverFailAuth = false
            fakeGateway.purchasesResult = BillingPurchasesQueryResult.Success(
                listOf(
                    BillingPurchaseRecord(
                        productId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                        purchaseToken = "tok_ack_plus_1234567890",
                        purchaseState = BillingPurchaseState.PURCHASED,
                        isAcknowledged = true,
                        isAutoRenewing = true
                    )
                )
            )
            val launchedUpgrade = coordinator.startSubscriptionPurchase(dummyActivity, PlanTier.PRO)
            assertTrue(launchedUpgrade is BillingPurchaseFlowState.Launching)
            assertEquals("tok_ack_plus_1234567890", fakeGateway.lastLaunchRequest?.oldPurchaseToken)
            assertEquals(SubscriptionUpgradeMode.WITH_TIME_PRORATION, fakeGateway.lastLaunchRequest?.replacementMode)

            // 3. Onaylanmış, otomatik yenilenen PRO -> PLUS düşürmesi DEFERRED kullanır
            fakeGateway.lastLaunchRequest = null
            fakeGateway.purchasesResult = BillingPurchasesQueryResult.Success(
                listOf(
                    BillingPurchaseRecord(
                        productId = SubscriptionCatalog.PRODUCT_ID_PRO,
                        purchaseToken = "tok_ack_pro_9876543210",
                        purchaseState = BillingPurchaseState.PURCHASED,
                        isAcknowledged = true,
                        isAutoRenewing = true
                    )
                )
            )
            val launchedDowngrade = coordinator.startSubscriptionPurchase(dummyActivity, PlanTier.PLUS)
            assertTrue(launchedDowngrade is BillingPurchaseFlowState.Launching)
            assertEquals("tok_ack_pro_9876543210", fakeGateway.lastLaunchRequest?.oldPurchaseToken)
            assertEquals(SubscriptionUpgradeMode.DEFERRED, fakeGateway.lastLaunchRequest?.replacementMode)

            // 4. Hem PLUS hem PRO aktifken Restore çağrıldığında PRO en son doğrulanıp aktif kalır
            fakeGateway.purchasesResult = BillingPurchasesQueryResult.Success(
                listOf(
                    BillingPurchaseRecord(
                        productId = SubscriptionCatalog.PRODUCT_ID_PRO,
                        purchaseToken = "tok_both_pro_1234567890",
                        purchaseState = BillingPurchaseState.PURCHASED,
                        isAcknowledged = false,
                        isAutoRenewing = true
                    ),
                    BillingPurchaseRecord(
                        productId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                        purchaseToken = "tok_both_plus_1234567890",
                        purchaseState = BillingPurchaseState.PURCHASED,
                        isAcknowledged = false,
                        isAutoRenewing = true
                    )
                )
            )
            coordinator.restorePurchases(userInitiated = true)
            val finalState = coordinator.uiState.value.purchaseFlowState as BillingPurchaseFlowState.Verified
            assertEquals(PlanTier.PRO, finalState.plan)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun premiumPlanDisplayState_neverShowsFreeWhenPlaySubscriptionDetectedAndVerificationPendingOrFailed() {
        val freeEntitlement = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(UserEntitlement.signedInFree("uid_reconcile")),
            quotaState = DocumentQuotaState(isLoaded = true)
        )

        // 1. Hiç Play aboneliği yok -> FREE
        assertEquals(
            PremiumPlanDisplayState.FREE,
            resolvePremiumPlanDisplayState(freeEntitlement, BillingUiState())
        )

        // 2. Google Play'de anla_plus algılandı ve sunucu doğrulaması sürüyor -> VERIFICATION_PENDING (ASLA FREE değil!)
        assertEquals(
            PremiumPlanDisplayState.VERIFICATION_PENDING,
            resolvePremiumPlanDisplayState(
                freeEntitlement,
                BillingUiState(
                    activePlayProductId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                    purchaseFlowState = BillingPurchaseFlowState.VerifyingWithServer(SubscriptionCatalog.PRODUCT_ID_PLUS)
                )
            )
        )

        // 3. Google Play'de anla_plus algılandı ancak doğrulama hata verdi -> VERIFICATION_FAILED (ASLA FREE değil!)
        assertEquals(
            PremiumPlanDisplayState.VERIFICATION_FAILED,
            resolvePremiumPlanDisplayState(
                freeEntitlement,
                BillingUiState(
                    activePlayProductId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                    purchaseFlowState = BillingPurchaseFlowState.Error(
                        category = BillingErrorCategory.PROVIDER_UNCONFIGURED,
                        message = "Abonelik bilgilerinizi şu anda doğrulayamıyoruz. Lütfen tekrar deneyin.",
                        retryable = true,
                        offerRestoreAction = true
                    )
                )
            )
        )

        // 4. Farklı ANLA hesabına bağlı abonelik -> ACCOUNT_MISMATCH
        assertEquals(
            PremiumPlanDisplayState.ACCOUNT_MISMATCH,
            resolvePremiumPlanDisplayState(
                freeEntitlement,
                BillingUiState(
                    activePlayProductId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                    purchaseFlowState = BillingPurchaseFlowState.Error(
                        category = BillingErrorCategory.OWNERSHIP_CONFLICT,
                        message = "Bu abonelik farklı bir ANLA hesabıyla ilişkilendirilmiş olabilir."
                    )
                )
            )
        )

        // 5. Pending ödeme -> PURCHASE_PENDING
        assertEquals(
            PremiumPlanDisplayState.PURCHASE_PENDING,
            resolvePremiumPlanDisplayState(
                freeEntitlement,
                BillingUiState(
                    activePlayProductId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                    purchaseFlowState = BillingPurchaseFlowState.PendingPayment(
                        productId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                        message = "Ödeme onayı bekleniyor."
                    )
                )
            )
        )

        // 6. Sunucu doğrulamalı PLUS ve PRO aktif durumları
        val plusUi = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(
                GatewayMigrationAdapter.toUserEntitlement(
                    serverVerifiedSnapshot("uid_plus", PlanTier.PLUS, SubscriptionStatus.ACTIVE)
                )
            ),
            quotaState = DocumentQuotaState(isLoaded = true)
        )
        assertEquals(
            PremiumPlanDisplayState.PLUS_ACTIVE,
            resolvePremiumPlanDisplayState(plusUi, BillingUiState(activePlayProductId = SubscriptionCatalog.PRODUCT_ID_PLUS))
        )

        val proUi = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(
                GatewayMigrationAdapter.toUserEntitlement(
                    serverVerifiedSnapshot("uid_pro", PlanTier.PRO, SubscriptionStatus.ACTIVE)
                )
            ),
            quotaState = DocumentQuotaState(isLoaded = true)
        )
        assertEquals(
            PremiumPlanDisplayState.PRO_ACTIVE,
            resolvePremiumPlanDisplayState(proUi, BillingUiState(activePlayProductId = SubscriptionCatalog.PRODUCT_ID_PRO))
        )

        // 7. Süresi dolmuş abonelik -> SUBSCRIPTION_EXPIRED
        val expiredUi = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(
                GatewayMigrationAdapter.toUserEntitlement(
                    serverVerifiedSnapshot("uid_exp", PlanTier.PLUS, SubscriptionStatus.EXPIRED)
                )
            ),
            quotaState = DocumentQuotaState(isLoaded = true)
        )
        assertEquals(
            PremiumPlanDisplayState.SUBSCRIPTION_EXPIRED,
            resolvePremiumPlanDisplayState(expiredUi, BillingUiState())
        )

        // 8. Billing kullanılamıyor -> BILLING_UNAVAILABLE
        assertEquals(
            PremiumPlanDisplayState.BILLING_UNAVAILABLE,
            resolvePremiumPlanDisplayState(
                freeEntitlement,
                BillingUiState(connectionState = BillingConnectionState.UNAVAILABLE)
            )
        )
    }

    @Test
    fun billingErrorSanitization_hidesRawInfrastructureAuthJargonFromEndUsers() {
        val sanitized = FirebaseFunctionsErrorMapper.mapStructuredError(
            functionsCodeName = "FAILED_PRECONDITION",
            rawMessage = "Google Play sunucu doğrulama yetkisi doğrulanamadı.",
            details = mapOf("gatewayCode" to "BILLING_PROVIDER_UNCONFIGURED", "retryable" to true)
        )
        assertEquals(GatewayErrorCategory.BILLING_PROVIDER_UNCONFIGURED, sanitized.category)
        assertFalse(sanitized.userMessage.contains("sunucu doğrulama yetkisi"))
        assertEquals(
            "Abonelik bilgilerinizi şu anda doğrulayamıyoruz. Lütfen tekrar deneyin.",
            sanitized.userMessage
        )
    }
}
