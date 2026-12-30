package com.nasrii0133.anla.billing

import android.app.Activity
import com.nasrii0133.anla.gateway.GatewayErrorCategory
import com.nasrii0133.anla.gateway.OperationId
import com.nasrii0133.anla.gateway.VerifyGooglePlayPurchaseRequest
import com.nasrii0133.anla.gateway.VerifyGooglePlayPurchaseResult
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.QuotaDecision
import com.nasrii0133.anla.subscription.QuotaPolicyEvaluator
import com.nasrii0133.anla.subscription.SubscriptionCatalog
import com.nasrii0133.anla.subscription.SubscriptionStatus
import com.nasrii0133.anla.subscription.UserEntitlement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * FAZ 6 — Google Play Billing satın alma, geri yükleme, yükseltme/düşürme ve
 * sunucu doğrulaması koordinatörü.
 *
 * Güvenlik garantileri:
 * 1. İstemci `PurchasesUpdatedListener` çağrısı TEK BAŞINA premium yetki VERMEZ.
 *    Her `PURCHASED` kaydı mutlaka sunucu [verifyPurchaseOnServer] ucuna gönderilir;
 *    yetki yalnızca sunucu `SERVER_VERIFIED` yanıtı ile güncellenir.
 * 2. Misafir kullanıcılar satın alma başlatamaz ([QuotaDecision.AccountRequired]).
 * 3. Hesap değişiminde (User A -> User B veya çıkış) tüm bekleyen/önbelleklenmiş
 *    satın alma durumları temizlenir; önceki hesabın satın alma durumu sızmaz.
 * 4. Mükerrer Play Billing callback'leri SHA-256 token özetiyle tekilleştirilir
 *    (ham purchaseToken loglanmaz ve kalıcı saklanmaz).
 */
class SubscriptionPurchaseCoordinator(
    private val billingGateway: BillingClientGateway,
    private val verifyPurchaseOnServer: suspend (VerifyGooglePlayPurchaseRequest) -> VerifyGooglePlayPurchaseResult,
    private val refreshEntitlementFromServer: suspend () -> Unit,
    private val currentEntitlementProvider: suspend () -> UserEntitlement?,
    private val authUserIdFlow: Flow<String?>,
    private val packageName: String,
    private val scope: CoroutineScope,
    private val policyEvaluator: QuotaPolicyEvaluator = QuotaPolicyEvaluator(),
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val verificationMutex = Mutex()
    private val inFlightTokenHashes = mutableSetOf<String>()
    private val verifiedTokenHashesByUid = mutableMapOf<String, MutableSet<String>>()
    private val activePlayPurchaseTokensByProduct = mutableMapOf<String, String>()

    private var currentUid: String? = null
    private var hasInitializedUser: Boolean = false
    private var lastSilentSyncAtMillis: Long = 0L

    private val _uiState = MutableStateFlow(BillingUiState())
    val uiState: StateFlow<BillingUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            billingGateway.connectionState.collect { connState ->
                _uiState.update { it.copy(connectionState = connState) }
            }
        }

        scope.launch {
            billingGateway.purchaseUpdates.collect { event ->
                handlePurchaseUpdateEvent(event)
            }
        }

        scope.launch {
            authUserIdFlow.distinctUntilChanged().collect { uid ->
                val cleanUid = uid?.trim()?.takeIf { it.isNotEmpty() }
                val userSwitched = hasInitializedUser && currentUid != cleanUid
                hasInitializedUser = true
                if (userSwitched) {
                    resetStateForAccountSwitch(previousUid = currentUid)
                }
                currentUid = cleanUid
            }
        }
    }

    suspend fun loadSubscriptionCatalog() {
        if (_uiState.value.isLoadingProducts) return
        _uiState.update {
            it.copy(
                isLoadingProducts = true,
                productsUnavailableReason = null
            )
        }
        try {
            val productIds = listOf(
                SubscriptionCatalog.PRODUCT_ID_PLUS,
                SubscriptionCatalog.PRODUCT_ID_PRO
            )
            when (val result = billingGateway.querySubscriptionProducts(productIds)) {
                is BillingProductsQueryResult.Success -> {
                    val mapped = result.products.associateBy { it.tier }
                    val unavailableReason = when {
                        mapped.isEmpty() ->
                            "Google Play Store abonelik ürünleri henüz mağazada etkinleştirilmedi. Planlanan referans fiyatlar gösterilmektedir."
                        result.missingProductIds.isNotEmpty() ->
                            "Bazı abonelik ürünleri Google Play kataloğunda henüz görünmüyor."
                        else -> null
                    }
                    _uiState.update {
                        it.copy(
                            isLoadingProducts = false,
                            products = mapped,
                            productsUnavailableReason = unavailableReason
                        )
                    }
                }

                is BillingProductsQueryResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isLoadingProducts = false,
                            productsUnavailableReason = result.userMessage
                        )
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _uiState.update {
                it.copy(
                    isLoadingProducts = false,
                    productsUnavailableReason = "Google Play ürün kataloğu şu anda yüklenemedi."
                )
            }
        }
    }

    /**
     * Plus veya Pro abonelik satın alma akışını başlatır.
     * Misafir oturumu, eksik mağaza kataloğu ve mevcut aktif abonelikten yükseltme/düşürme
     * durumlarını güvenli biçimde yönetir.
     */
    suspend fun startSubscriptionPurchase(
        activity: Activity,
        targetTier: PlanTier
    ): BillingPurchaseFlowState {
        val uid = currentUid?.trim()?.takeIf { it.isNotEmpty() }
        val currentEnt = currentEntitlementProvider()
        val effectiveEnt = currentEnt ?: uid?.let { UserEntitlement.signedInFree(it) }

        when (val eligibility = policyEvaluator.evaluatePurchaseEligibility(effectiveEnt, targetTier)) {
            is QuotaDecision.AccountRequired -> {
                val err = BillingPurchaseFlowState.Error(
                    category = BillingErrorCategory.ACCOUNT_REQUIRED,
                    message = "ANLA ${tierDisplayName(targetTier)} aboneliği için önce Google veya e-posta hesabınızla giriş yapmanız gerekir.",
                    retryable = false
                )
                _uiState.update { it.copy(purchaseFlowState = err) }
                return err
            }

            is QuotaDecision.InvalidRequest -> {
                val err = BillingPurchaseFlowState.Error(
                    category = BillingErrorCategory.DEVELOPER_ERROR,
                    message = eligibility.reason,
                    retryable = false
                )
                _uiState.update { it.copy(purchaseFlowState = err) }
                return err
            }

            else -> Unit
        }

        if (uid == null) {
            val err = BillingPurchaseFlowState.Error(
                category = BillingErrorCategory.ACCOUNT_REQUIRED,
                message = "Abonelik satın almadan önce hesabınızla giriş yapmanız gerekir.",
                retryable = false
            )
            _uiState.update { it.copy(purchaseFlowState = err) }
            return err
        }

        // Katalog henüz yüklenmediyse başlatmadan önce Play Store'dan çek
        if (_uiState.value.products[targetTier] == null) {
            loadSubscriptionCatalog()
        }

        val product = _uiState.value.products[targetTier]
        val offer = product?.primaryOffer
        if (product == null || offer == null) {
            val err = BillingPurchaseFlowState.Error(
                category = BillingErrorCategory.ITEM_UNAVAILABLE,
                message = "ANLA ${tierDisplayName(targetTier)} paketi Google Play Store üzerinde henüz satışa açılmadı. Şu anda ücret tahsil edilmez.",
                retryable = false
            )
            _uiState.update { it.copy(purchaseFlowState = err) }
            return err
        }

        // Aktif başka bir ANLA aboneliği varsa yükseltme/düşürme (SubscriptionUpdateParams) hazırla
        val existingOtherEntry = activePlayPurchaseTokensByProduct.entries
            .firstOrNull { it.key != product.productId && it.value.isNotBlank() }
        val replacementMode = if (existingOtherEntry != null) {
            if (targetTier == PlanTier.PRO) {
                SubscriptionUpgradeMode.CHARGE_PRORATED_PRICE
            } else {
                SubscriptionUpgradeMode.WITH_TIME_PRORATION
            }
        } else {
            null
        }

        _uiState.update {
            it.copy(purchaseFlowState = BillingPurchaseFlowState.Launching(targetTier))
        }

        val launchResult = billingGateway.launchSubscriptionPurchase(
            activity = activity,
            request = LaunchSubscriptionPurchaseRequest(
                productId = product.productId,
                offerToken = offer.offerToken,
                obfuscatedAccountId = BillingAccountHashHelper.obfuscatedAccountIdForUid(uid),
                oldPurchaseToken = existingOtherEntry?.value,
                replacementMode = replacementMode
            )
        )

        val nextState = when (launchResult) {
            BillingLaunchResult.Launched -> BillingPurchaseFlowState.Launching(targetTier)
            is BillingLaunchResult.AlreadyOwned -> {
                scope.launch { restorePurchases(userInitiated = true) }
                BillingPurchaseFlowState.VerifyingWithServer(product.productId)
            }
            is BillingLaunchResult.Failure -> BillingPurchaseFlowState.Error(
                category = launchResult.category,
                message = launchResult.userMessage,
                retryable = launchResult.category == BillingErrorCategory.SERVICE_DISCONNECTED ||
                    launchResult.category == BillingErrorCategory.SERVICE_UNAVAILABLE ||
                    launchResult.category == BillingErrorCategory.NETWORK_OFFLINE
            )
        }
        _uiState.update { it.copy(purchaseFlowState = nextState) }
        return nextState
    }

    /**
     * Mevcut aktif Google Play satın alımlarını sorgular ve sunucuda yeniden doğrular.
     * Uygulama yeniden başlatıldığında (process death) veya "Satın Alımları Geri Yükle"
     * tıklandığında güvenli şekilde çalışır.
     */
    suspend fun restorePurchases(userInitiated: Boolean = true) {
        val uid = currentUid?.trim()?.takeIf { it.isNotEmpty() }
        if (uid == null) {
            if (userInitiated) {
                _uiState.update {
                    it.copy(
                        lastRestoreMessage = "Satın alımlarınızı geri yüklemek için önce ANLA hesabınızla giriş yapın.",
                        purchaseFlowState = BillingPurchaseFlowState.Error(
                            category = BillingErrorCategory.ACCOUNT_REQUIRED,
                            message = "Satın alımları geri yüklemek için hesap girişi gereklidir.",
                            retryable = false
                        )
                    )
                }
            }
            return
        }

        if (_uiState.value.isRestoringPurchases) return
        _uiState.update {
            it.copy(
                isRestoringPurchases = true,
                lastRestoreMessage = if (userInitiated) "Google Play abonelikleri kontrol ediliyor…" else it.lastRestoreMessage
            )
        }

        try {
            when (val query = billingGateway.queryActiveSubscriptionPurchases()) {
                is BillingPurchasesQueryResult.Success -> {
                    val supportedPurchases = query.purchases.filter {
                        SubscriptionCatalog.tierForProductId(it.productId) != null
                    }
                    cacheActivePlayTokens(supportedPurchases)

                    if (supportedPurchases.isEmpty()) {
                        refreshEntitlementFromServer()
                        if (userInitiated) {
                            _uiState.update {
                                it.copy(
                                    lastRestoreMessage = "Bu Google Play hesabında aktif ANLA aboneliği bulunamadı.",
                                    activePlayProductId = null
                                )
                            }
                        }
                    } else {
                        var verifiedAny = false
                        for (purchase in supportedPurchases) {
                            val ok = processSinglePurchase(
                                purchase = purchase,
                                expectedUid = uid,
                                allowReverifyKnown = userInitiated
                            )
                            if (ok) verifiedAny = true
                        }
                        if (userInitiated && verifiedAny) {
                            _uiState.update {
                                it.copy(lastRestoreMessage = "Abonelik durumunuz Google Play ve sunucu üzerinden eşitlendi.")
                            }
                        }
                    }
                }

                is BillingPurchasesQueryResult.Failure -> {
                    if (userInitiated) {
                        _uiState.update {
                            it.copy(
                                lastRestoreMessage = query.userMessage,
                                purchaseFlowState = BillingPurchaseFlowState.Error(
                                    category = query.category,
                                    message = query.userMessage,
                                    retryable = query.category == BillingErrorCategory.NETWORK_OFFLINE ||
                                        query.category == BillingErrorCategory.SERVICE_DISCONNECTED
                                )
                            )
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (userInitiated) {
                _uiState.update {
                    it.copy(
                        lastRestoreMessage = "Abonelikler geri yüklenirken beklenmeyen bir hata oluştu."
                    )
                }
            }
        } finally {
            _uiState.update { it.copy(isRestoringPurchases = false) }
        }
    }

    /**
     * Uygulama ön plana geldiğinde veya süreç yeniden başlatıldığında bekleyen/aktif
     * Google Play satın alımlarını aşırı çağrı üretmeden sessizce eşitler.
     */
    fun syncPurchasesIfStale(minIntervalMs: Long = 30_000L) {
        val uid = currentUid?.trim().orEmpty()
        if (uid.isEmpty()) return
        val now = clock()
        if (now - lastSilentSyncAtMillis < minIntervalMs) return
        lastSilentSyncAtMillis = now
        scope.launch {
            restorePurchases(userInitiated = false)
        }
    }

    fun clearPurchaseFeedback() {
        _uiState.update {
            it.copy(
                purchaseFlowState = BillingPurchaseFlowState.Idle,
                lastRestoreMessage = null
            )
        }
    }

    fun buildManageSubscriptionUrl(activeProductId: String? = _uiState.value.activePlayProductId): String {
        return BillingAccountHashHelper.buildPlaySubscriptionManagementUrl(
            packageName = packageName,
            productId = activeProductId
        )
    }

    fun close() {
        billingGateway.disconnect()
    }

    private suspend fun handlePurchaseUpdateEvent(event: BillingPurchaseUpdateEvent) {
        when (event) {
            is BillingPurchaseUpdateEvent.UserCanceled -> {
                _uiState.update {
                    it.copy(purchaseFlowState = BillingPurchaseFlowState.Cancelled(event.message))
                }
            }

            is BillingPurchaseUpdateEvent.AlreadyOwned -> {
                _uiState.update {
                    it.copy(purchaseFlowState = BillingPurchaseFlowState.VerifyingWithServer(null))
                }
                restorePurchases(userInitiated = true)
            }

            is BillingPurchaseUpdateEvent.Error -> {
                _uiState.update {
                    it.copy(
                        purchaseFlowState = BillingPurchaseFlowState.Error(
                            category = event.category,
                            message = event.userMessage,
                            retryable = event.category == BillingErrorCategory.NETWORK_OFFLINE ||
                                event.category == BillingErrorCategory.SERVICE_DISCONNECTED ||
                                event.category == BillingErrorCategory.SERVICE_UNAVAILABLE
                        )
                    )
                }
            }

            is BillingPurchaseUpdateEvent.PurchasesReceived -> {
                val uid = currentUid?.trim()?.takeIf { it.isNotEmpty() }
                if (uid == null) {
                    _uiState.update {
                        it.copy(
                            purchaseFlowState = BillingPurchaseFlowState.Error(
                                category = BillingErrorCategory.ACCOUNT_REQUIRED,
                                message = "Satın almayı doğrulamak için ANLA hesabınızla oturum açık olmalıdır.",
                                retryable = false
                            )
                        )
                    }
                    return
                }
                cacheActivePlayTokens(event.purchases)
                for (purchase in event.purchases) {
                    processSinglePurchase(
                        purchase = purchase,
                        expectedUid = uid,
                        allowReverifyKnown = false
                    )
                }
            }
        }
    }

    private suspend fun processSinglePurchase(
        purchase: BillingPurchaseRecord,
        expectedUid: String,
        allowReverifyKnown: Boolean
    ): Boolean {
        val tier = SubscriptionCatalog.tierForProductId(purchase.productId) ?: return false

        // PENDING satın almalar ASLA yerel yetki vermez; ödeme onaylanana kadar beklenir.
        if (purchase.purchaseState == BillingPurchaseState.PENDING) {
            _uiState.update {
                it.copy(
                    purchaseFlowState = BillingPurchaseFlowState.PendingPayment(
                        productId = purchase.productId,
                        message = "Ödemeniz Google Play tarafından bekleniyor. Ödeme onaylandığında aboneliğiniz sunucu doğrulamasıyla otomatik etkinleşecektir."
                    )
                )
            }
            return false
        }

        if (purchase.purchaseState != BillingPurchaseState.PURCHASED) {
            return false
        }

        val tokenHash = BillingAccountHashHelper.hashPurchaseToken(purchase.purchaseToken)
        val shouldProceed = verificationMutex.withLock {
            if (tokenHash in inFlightTokenHashes) {
                return@withLock false
            }
            val alreadyVerified = verifiedTokenHashesByUid[expectedUid]?.contains(tokenHash) == true
            if (alreadyVerified && !allowReverifyKnown) {
                return@withLock false
            }
            inFlightTokenHashes.add(tokenHash)
            true
        }

        if (!shouldProceed) {
            return false
        }

        _uiState.update {
            it.copy(
                purchaseFlowState = BillingPurchaseFlowState.VerifyingWithServer(purchase.productId),
                activePlayProductId = purchase.productId
            )
        }

        return try {
            val basePlanId = _uiState.value.products[tier]?.primaryOffer?.basePlanId
            val result = verifyPurchaseOnServer(
                VerifyGooglePlayPurchaseRequest(
                    operationId = OperationId.generate("bill"),
                    packageName = packageName,
                    productId = purchase.productId,
                    purchaseToken = purchase.purchaseToken,
                    basePlanId = basePlanId,
                    orderId = purchase.orderId
                )
            )

            // Hesap doğrulama sırasında değiştiyse eski hesaba ait yanıt yeni hesaba uygulanmaz!
            if (currentUid?.trim() != expectedUid) {
                return false
            }

            when (result) {
                is VerifyGooglePlayPurchaseResult.Verified -> {
                    verificationMutex.withLock {
                        verifiedTokenHashesByUid.getOrPut(expectedUid) { mutableSetOf() }.add(tokenHash)
                    }
                    val verifiedAuthoritative = result.quotaSnapshot.entitlement.source == EntitlementSource.SERVER_VERIFIED
                    if (!verifiedAuthoritative) {
                        _uiState.update {
                            it.copy(
                                purchaseFlowState = BillingPurchaseFlowState.Error(
                                    category = BillingErrorCategory.VERIFICATION_FAILED,
                                    message = "Sunucu üyelik doğrulama kaynağı teyit edilemedi.",
                                    retryable = true
                                )
                            )
                        }
                        return false
                    }
                    val nextFlowState = if (result.effectivePlan.isPaidTier &&
                        (result.subscriptionStatus == SubscriptionStatus.ACTIVE ||
                            result.subscriptionStatus == SubscriptionStatus.GRACE_PERIOD ||
                            result.subscriptionStatus == SubscriptionStatus.CANCELLED)
                    ) {
                        BillingPurchaseFlowState.Verified(
                            plan = result.effectivePlan,
                            status = result.subscriptionStatus,
                            message = result.userMessage
                        )
                    } else {
                        BillingPurchaseFlowState.Error(
                            category = BillingErrorCategory.VERIFICATION_FAILED,
                            message = result.userMessage,
                            retryable = false
                        )
                    }
                    _uiState.update {
                        it.copy(
                            purchaseFlowState = nextFlowState,
                            activePlayProductId = if (result.effectivePlan.isPaidTier) {
                                result.productId ?: purchase.productId
                            } else {
                                null
                            }
                        )
                    }
                    true
                }

                is VerifyGooglePlayPurchaseResult.Pending -> {
                    _uiState.update {
                        it.copy(
                            purchaseFlowState = BillingPurchaseFlowState.PendingPayment(
                                productId = result.productId ?: purchase.productId,
                                message = result.userMessage
                            )
                        )
                    }
                    false
                }

                is VerifyGooglePlayPurchaseResult.Failure -> {
                    val mappedCategory = when (result.error.category) {
                        GatewayErrorCategory.PURCHASE_TOKEN_OWNERSHIP_CONFLICT ->
                            BillingErrorCategory.OWNERSHIP_CONFLICT
                        GatewayErrorCategory.BILLING_PROVIDER_UNCONFIGURED ->
                            BillingErrorCategory.PROVIDER_UNCONFIGURED
                        GatewayErrorCategory.NETWORK_OFFLINE ->
                            BillingErrorCategory.NETWORK_OFFLINE
                        GatewayErrorCategory.UNAUTHENTICATED ->
                            BillingErrorCategory.ACCOUNT_REQUIRED
                        else -> BillingErrorCategory.VERIFICATION_FAILED
                    }
                    _uiState.update {
                        it.copy(
                            purchaseFlowState = BillingPurchaseFlowState.Error(
                                category = mappedCategory,
                                message = result.error.userMessage,
                                retryable = result.error.retryable ||
                                    mappedCategory == BillingErrorCategory.NETWORK_OFFLINE
                            )
                        )
                    }
                    false
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _uiState.update {
                it.copy(
                    purchaseFlowState = BillingPurchaseFlowState.Error(
                        category = BillingErrorCategory.VERIFICATION_FAILED,
                        message = "Satın alma sunucu doğrulaması sırasında beklenmeyen bir hata oluştu.",
                        retryable = true
                    )
                )
            }
            false
        } finally {
            verificationMutex.withLock {
                inFlightTokenHashes.remove(tokenHash)
            }
        }
    }

    private suspend fun resetStateForAccountSwitch(previousUid: String?) {
        verificationMutex.withLock {
            inFlightTokenHashes.clear()
            if (!previousUid.isNullOrBlank()) {
                verifiedTokenHashesByUid.remove(previousUid)
            }
            activePlayPurchaseTokensByProduct.clear()
        }
        lastSilentSyncAtMillis = 0L
        _uiState.update {
            it.copy(
                isRestoringPurchases = false,
                purchaseFlowState = BillingPurchaseFlowState.Idle,
                lastRestoreMessage = null,
                activePlayProductId = null
            )
        }
    }

    private fun cacheActivePlayTokens(purchases: List<BillingPurchaseRecord>) {
        activePlayPurchaseTokensByProduct.clear()
        purchases.filter {
            it.purchaseState == BillingPurchaseState.PURCHASED &&
                SubscriptionCatalog.tierForProductId(it.productId) != null
        }.forEach { purchase ->
            activePlayPurchaseTokensByProduct[purchase.productId] = purchase.purchaseToken
        }
    }

    private fun tierDisplayName(tier: PlanTier): String = when (tier) {
        PlanTier.FREE -> "Ücretsiz"
        PlanTier.PLUS -> "Plus"
        PlanTier.PRO -> "Pro"
    }
}
