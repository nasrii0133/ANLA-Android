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
    private val activePlayPurchasesByProduct = mutableMapOf<String, BillingPurchaseRecord>()

    private var currentUid: String? = null
    private var hasInitializedUser: Boolean = false
    private var lastSilentSyncAtMillis: Long = 0L
    @Volatile
    private var isPurchaseStartInFlight: Boolean = false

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
        // Çift tıklama / eşzamanlı başlatma koruması (launchBillingFlow döndükten sonra kilitli kalmaz)
        if (isPurchaseStartInFlight ||
            _uiState.value.purchaseFlowState is BillingPurchaseFlowState.VerifyingWithServer ||
            _uiState.value.isRestoringPurchases
        ) {
            return _uiState.value.purchaseFlowState
        }
        isPurchaseStartInFlight = true
        return try {
            startSubscriptionPurchaseInternal(activity, targetTier)
        } finally {
            isPurchaseStartInFlight = false
        }
    }

    private suspend fun startSubscriptionPurchaseInternal(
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

        // 1. Satın alma veya plan değişikliği başlatmadan ÖNCE Google Play'deki güncel aktif
        // abonelikleri tazele (bayat önbellek veya çift abonelik riskini ortadan kaldırır).
        when (val liveQuery = billingGateway.queryActiveSubscriptionPurchases()) {
            is BillingPurchasesQueryResult.Success -> {
                cacheActivePlayPurchases(liveQuery.purchases)
            }
            is BillingPurchasesQueryResult.Failure -> Unit
        }

        // 2. Hedef paket Google Play hesabında zaten mevcutsa yeni ödeme ekranı açmadan kurtar/doğrula
        val existingSameProduct = activePlayPurchasesByProduct[product.productId]
        if (existingSameProduct != null) {
            if (existingSameProduct.purchaseState == BillingPurchaseState.PENDING) {
                val pending = BillingPurchaseFlowState.PendingPayment(
                    productId = existingSameProduct.productId,
                    message = "Bu abonelik için ödeme onayı Google Play tarafından bekleniyor. Ödeme tamamlandığında otomatik etkinleşecektir."
                )
                _uiState.update { it.copy(purchaseFlowState = pending) }
                return pending
            }
            if (existingSameProduct.purchaseState == BillingPurchaseState.PURCHASED) {
                val verified = processSinglePurchase(
                    purchase = existingSameProduct,
                    expectedUid = uid,
                    allowReverifyKnown = true
                )
                if (verified) {
                    refreshEntitlementFromServer()
                }
                return _uiState.value.purchaseFlowState
            }
        }

        // 3. Aktif başka bir ANLA aboneliği (PLUS <-> PRO geçişi) varsa durumunu ve onayını denetle
        var existingOtherPurchase = activePlayPurchasesByProduct.values
            .firstOrNull { it.productId != product.productId && it.purchaseToken.isNotBlank() }

        if (existingOtherPurchase != null) {
            if (existingOtherPurchase.purchaseState == BillingPurchaseState.PENDING) {
                val err = BillingPurchaseFlowState.Error(
                    category = BillingErrorCategory.VERIFICATION_FAILED,
                    message = "Mevcut aboneliğinizin ödeme onayı bekleniyor. Ödeme tamamlandığında plan değişikliği yapabilirsiniz.",
                    retryable = false,
                    offerRestoreAction = true
                )
                _uiState.update { it.copy(purchaseFlowState = err) }
                return err
            }

            // KRİTİK GOOGLE PLAY KURALI: Mevcut abonelik henüz onaylanmamışsa (isAcknowledged=false)
            // Google Play yükseltme/düşürmeyi "Aboneliğiniz değiştirilemez." hatasıyla reddeder.
            // Önce sunucuda doğrulayıp onaylamayı (acknowledge) dene; onaylanmazsa plan değişimini durdur.
            if (existingOtherPurchase.purchaseState == BillingPurchaseState.PURCHASED &&
                !existingOtherPurchase.isAcknowledged
            ) {
                val acknowledgedNow = processSinglePurchase(
                    purchase = existingOtherPurchase,
                    expectedUid = uid,
                    allowReverifyKnown = true
                )
                if (!acknowledgedNow) {
                    return _uiState.value.purchaseFlowState
                }
                refreshEntitlementFromServer()
                when (val refreshed = billingGateway.queryActiveSubscriptionPurchases()) {
                    is BillingPurchasesQueryResult.Success -> {
                        cacheActivePlayPurchases(refreshed.purchases)
                        existingOtherPurchase = activePlayPurchasesByProduct.values
                            .firstOrNull { it.productId != product.productId && it.purchaseToken.isNotBlank() }
                    }
                    is BillingPurchasesQueryResult.Failure -> Unit
                }
                if (existingOtherPurchase != null && !existingOtherPurchase.isAcknowledged) {
                    val err = BillingPurchaseFlowState.Error(
                        category = BillingErrorCategory.VERIFICATION_FAILED,
                        message = "Mevcut aboneliğinizin Google Play onayı henüz tamamlanmadı. Birkaç saniye sonra 'Satın Alımları Geri Yükle' ile kontrol edip plan değişimini tekrar deneyin.",
                        retryable = true,
                        offerRestoreAction = true
                    )
                    _uiState.update { it.copy(purchaseFlowState = err) }
                    return err
                }
            }
        }

        // Google Play Billing Library 8.0.0 resmi plan geçiş modları:
        // - PLUS -> PRO yükseltme: WITH_TIME_PRORATION (anında PRO aktif + kalan PLUS süresi mahsup,
        //   ayrı abonelik ürünlerinde evrensel uyumlu)
        // - PRO -> PLUS düşürme: DEFERRED (aktif yenilenen abonelikte dönem sonuna kadar PRO korunur,
        //   sonraki yenilemede PLUS'a geçilir; iptal edilmişse WITH_TIME_PRORATION)
        val replacementMode = if (existingOtherPurchase != null) {
            if (targetTier == PlanTier.PRO) {
                SubscriptionUpgradeMode.WITH_TIME_PRORATION
            } else if (existingOtherPurchase.isAutoRenewing) {
                SubscriptionUpgradeMode.DEFERRED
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
                oldPurchaseToken = existingOtherPurchase?.purchaseToken,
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
                    launchResult.category == BillingErrorCategory.NETWORK_OFFLINE,
                offerRestoreAction = launchResult.category == BillingErrorCategory.DEVELOPER_ERROR ||
                    launchResult.category == BillingErrorCategory.ITEM_ALREADY_OWNED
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
                    val supportedPurchases = query.purchases
                        .filter { SubscriptionCatalog.tierForProductId(it.productId) != null }
                        // Birden fazla aktif abonelik varsa PRO en son doğrulanır ki en yüksek hak aktif kalsın
                        .sortedBy { if (it.productId == SubscriptionCatalog.PRODUCT_ID_PRO) 1 else 0 }
                    cacheActivePlayPurchases(supportedPurchases)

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
                        if (verifiedAny) {
                            refreshEntitlementFromServer()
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
                cacheActivePlayPurchases(event.purchases)
                var verifiedAny = false
                for (purchase in event.purchases) {
                    val ok = processSinglePurchase(
                        purchase = purchase,
                        expectedUid = uid,
                        allowReverifyKnown = false
                    )
                    if (ok) verifiedAny = true
                }
                if (verifiedAny) {
                    refreshEntitlementFromServer()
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
                        GatewayErrorCategory.NETWORK_OFFLINE,
                        GatewayErrorCategory.PROVIDER_UNAVAILABLE,
                        GatewayErrorCategory.TIMEOUT ->
                            BillingErrorCategory.NETWORK_OFFLINE
                        GatewayErrorCategory.UNAUTHENTICATED ->
                            BillingErrorCategory.ACCOUNT_REQUIRED
                        else -> BillingErrorCategory.VERIFICATION_FAILED
                    }
                    val offerRestore = mappedCategory == BillingErrorCategory.PROVIDER_UNCONFIGURED ||
                        mappedCategory == BillingErrorCategory.NETWORK_OFFLINE ||
                        mappedCategory == BillingErrorCategory.VERIFICATION_FAILED
                    val safeUserMessage = when (mappedCategory) {
                        BillingErrorCategory.OWNERSHIP_CONFLICT ->
                            "Bu abonelik farklı bir ANLA hesabıyla ilişkilendirilmiş olabilir."
                        BillingErrorCategory.PROVIDER_UNCONFIGURED ->
                            "Abonelik bilgilerinizi şu anda doğrulayamıyoruz. Lütfen tekrar deneyin."
                        else -> sanitizeBillingErrorMessage(result.error.userMessage)
                    }
                    _uiState.update {
                        it.copy(
                            purchaseFlowState = BillingPurchaseFlowState.Error(
                                category = mappedCategory,
                                message = safeUserMessage,
                                retryable = result.error.retryable ||
                                    mappedCategory == BillingErrorCategory.PROVIDER_UNCONFIGURED ||
                                    mappedCategory == BillingErrorCategory.NETWORK_OFFLINE,
                                offerRestoreAction = offerRestore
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
            activePlayPurchasesByProduct.clear()
        }
        lastSilentSyncAtMillis = 0L
        _uiState.update {
            it.copy(
                isRestoringPurchases = false,
                purchaseFlowState = BillingPurchaseFlowState.Idle,
                lastRestoreMessage = null,
                activePlayProductId = null,
                detectedPlayPurchaseAcknowledged = null
            )
        }
    }

    private fun cacheActivePlayPurchases(purchases: List<BillingPurchaseRecord>) {
        activePlayPurchasesByProduct.clear()
        val validPurchases = purchases.filter {
            (it.purchaseState == BillingPurchaseState.PURCHASED ||
                it.purchaseState == BillingPurchaseState.PENDING) &&
                SubscriptionCatalog.tierForProductId(it.productId) != null
        }
        validPurchases.forEach { purchase ->
            activePlayPurchasesByProduct[purchase.productId] = purchase
        }
        val highestDetected = validPurchases
            .sortedByDescending { if (it.productId == SubscriptionCatalog.PRODUCT_ID_PRO) 2 else 1 }
            .firstOrNull()
        _uiState.update {
            it.copy(
                activePlayProductId = highestDetected?.productId,
                detectedPlayPurchaseAcknowledged = highestDetected?.isAcknowledged
            )
        }
    }

    private fun sanitizeBillingErrorMessage(raw: String): String {
        val clean = raw.trim()
        val lower = clean.lowercase()
        val leaksInfra = lower.contains("sunucu doğrulama yetkisi") ||
            lower.contains("erişim yetkisi") ||
            lower.contains("doğrulama izni") ||
            lower.contains("androidpublisher") ||
            lower.contains("http 401") ||
            lower.contains("http 403")
        return if (clean.isEmpty() || leaksInfra) {
            "Abonelik bilgilerinizi şu anda doğrulayamıyoruz. Lütfen tekrar deneyin."
        } else {
            clean
        }
    }

    private fun tierDisplayName(tier: PlanTier): String = when (tier) {
        PlanTier.FREE -> "Ücretsiz"
        PlanTier.PLUS -> "Plus"
        PlanTier.PRO -> "Pro"
    }
}
