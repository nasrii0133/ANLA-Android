package com.nasrii0133.anla.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.nasrii0133.anla.subscription.SubscriptionCatalog
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * Gerçek Google Play Billing Library 8.0.0 (`billing-ktx:8.0.0`) istemci uygulaması.
 *
 * - `enablePendingPurchases(PendingPurchasesParams)` + `enableAutoServiceReconnection()` kullanır.
 * - `ProductDetails` nesnelerini ürün kimliğine göre güvenli bellek içi önbellekte tutar.
 * - `PurchasesUpdatedListener` üzerinden gelen güncellemeleri [purchaseUpdates] akışına aktarır.
 * - İstemci tarafında `acknowledgePurchase` ile tek başına yetki vermez; doğrulama ve
 *   onaylama sunucu (`verifyGooglePlayPurchaseGateway` → Google Play Developer API) sorumluluğundadır.
 */
class GooglePlayBillingClientGateway(
    applicationContext: Context
) : BillingClientGateway {

    private val appContext = applicationContext.applicationContext
    private val connectMutex = Mutex()
    private val cachedProductDetails = ConcurrentHashMap<String, ProductDetails>()

    private val _connectionState = MutableStateFlow(BillingConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<BillingConnectionState> = _connectionState.asStateFlow()

    private val _purchaseUpdates = MutableSharedFlow<BillingPurchaseUpdateEvent>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val purchaseUpdates: Flow<BillingPurchaseUpdateEvent> = _purchaseUpdates.asSharedFlow()

    private val purchasesUpdatedListener = PurchasesUpdatedListener { billingResult, purchases ->
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val mapped = purchases.orEmpty().mapNotNull { mapPurchaseRecord(it) }
                _purchaseUpdates.tryEmit(BillingPurchaseUpdateEvent.PurchasesReceived(mapped))
            }

            BillingClient.BillingResponseCode.USER_CANCELED -> {
                _purchaseUpdates.tryEmit(
                    BillingPurchaseUpdateEvent.UserCanceled(
                        "Satın alma işlemi kullanıcı tarafından iptal edildi."
                    )
                )
            }

            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                _purchaseUpdates.tryEmit(
                    BillingPurchaseUpdateEvent.AlreadyOwned(
                        "Bu abonelik hesabınızda zaten aktif görünüyor; durumunuz sunucuyla eşitleniyor."
                    )
                )
            }

            else -> {
                val (category, message) = mapBillingError(billingResult)
                _purchaseUpdates.tryEmit(BillingPurchaseUpdateEvent.Error(category, message))
            }
        }
    }

    private val billingClient: BillingClient = BillingClient.newBuilder(appContext)
        .setListener(purchasesUpdatedListener)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .enablePrepaidPlans()
                .build()
        )
        .enableAutoServiceReconnection()
        .build()

    override suspend fun ensureConnected(): BillingConnectionState {
        if (billingClient.isReady) {
            _connectionState.value = BillingConnectionState.CONNECTED
            return BillingConnectionState.CONNECTED
        }

        return connectMutex.withLock {
            if (billingClient.isReady) {
                _connectionState.value = BillingConnectionState.CONNECTED
                return@withLock BillingConnectionState.CONNECTED
            }
            _connectionState.value = BillingConnectionState.CONNECTING

            val deferred = CompletableDeferred<BillingConnectionState>()
            try {
                billingClient.startConnection(object : BillingClientStateListener {
                    override fun onBillingSetupFinished(billingResult: BillingResult) {
                        val nextState = when (billingResult.responseCode) {
                            BillingClient.BillingResponseCode.OK -> BillingConnectionState.CONNECTED
                            BillingClient.BillingResponseCode.BILLING_UNAVAILABLE,
                            BillingClient.BillingResponseCode.FEATURE_NOT_SUPPORTED ->
                                BillingConnectionState.UNAVAILABLE
                            else -> BillingConnectionState.DISCONNECTED
                        }
                        _connectionState.value = nextState
                        if (!deferred.isCompleted) {
                            deferred.complete(nextState)
                        }
                    }

                    override fun onBillingServiceDisconnected() {
                        _connectionState.value = BillingConnectionState.DISCONNECTED
                        if (!deferred.isCompleted) {
                            deferred.complete(BillingConnectionState.DISCONNECTED)
                        }
                    }
                })
            } catch (_: Exception) {
                _connectionState.value = BillingConnectionState.UNAVAILABLE
                if (!deferred.isCompleted) {
                    deferred.complete(BillingConnectionState.UNAVAILABLE)
                }
            }

            deferred.await()
        }
    }

    override suspend fun querySubscriptionProducts(
        productIds: List<String>
    ): BillingProductsQueryResult {
        val cleanIds = productIds.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        if (cleanIds.isEmpty()) {
            return BillingProductsQueryResult.Success(emptyList(), emptySet())
        }

        val state = ensureConnected()
        if (state != BillingConnectionState.CONNECTED) {
            return BillingProductsQueryResult.Failure(
                category = if (state == BillingConnectionState.UNAVAILABLE) {
                    BillingErrorCategory.BILLING_UNAVAILABLE
                } else {
                    BillingErrorCategory.SERVICE_DISCONNECTED
                },
                userMessage = "Google Play Faturalandırma hizmetine şu anda ulaşılamıyor."
            )
        }

        val productList = cleanIds.map { productId ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(productId)
                .setProductType(BillingClient.ProductType.SUBS)
                .build()
        }
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productList)
            .build()

        return suspendCancellableCoroutine { cont: CancellableContinuation<BillingProductsQueryResult> ->
            billingClient.queryProductDetailsAsync(params) { billingResult, queryResult ->
                if (!cont.isActive) return@queryProductDetailsAsync
                if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
                    val (cat, msg) = mapBillingError(billingResult)
                    cont.resume(BillingProductsQueryResult.Failure(cat, msg))
                    return@queryProductDetailsAsync
                }

                val detailsList = queryResult.productDetailsList
                val mappedProducts = detailsList.mapNotNull { details ->
                    val tier = SubscriptionCatalog.tierForProductId(details.productId) ?: return@mapNotNull null
                    cachedProductDetails[details.productId] = details
                    val offers = details.subscriptionOfferDetails.orEmpty().mapNotNull { offer ->
                        val pricingPhase = offer.pricingPhases.pricingPhaseList.lastOrNull()
                            ?: return@mapNotNull null
                        BillingOfferInfo(
                            basePlanId = offer.basePlanId,
                            offerId = offer.offerId,
                            offerToken = offer.offerToken,
                            formattedPrice = pricingPhase.formattedPrice,
                            priceAmountMicros = pricingPhase.priceAmountMicros,
                            priceCurrencyCode = pricingPhase.priceCurrencyCode,
                            billingPeriodIso = pricingPhase.billingPeriod
                        )
                    }
                    BillingProductInfo(
                        productId = details.productId,
                        tier = tier,
                        title = details.name.ifBlank { details.title },
                        description = details.description,
                        offers = offers
                    )
                }

                val foundIds = mappedProducts.map { it.productId }.toSet()
                val missing = cleanIds.filterNot { it in foundIds }.toSet()
                cont.resume(
                    BillingProductsQueryResult.Success(
                        products = mappedProducts,
                        missingProductIds = missing
                    )
                )
            }
        }
    }

    override suspend fun queryActiveSubscriptionPurchases(): BillingPurchasesQueryResult {
        val state = ensureConnected()
        if (state != BillingConnectionState.CONNECTED) {
            return BillingPurchasesQueryResult.Failure(
                category = if (state == BillingConnectionState.UNAVAILABLE) {
                    BillingErrorCategory.BILLING_UNAVAILABLE
                } else {
                    BillingErrorCategory.SERVICE_DISCONNECTED
                },
                userMessage = "Aktif Google Play abonelikleri şu anda sorgulanamıyor."
            )
        }

        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()

        return suspendCancellableCoroutine { cont ->
            billingClient.queryPurchasesAsync(params) { billingResult, purchases ->
                if (!cont.isActive) return@queryPurchasesAsync
                if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
                    val (cat, msg) = mapBillingError(billingResult)
                    cont.resume(BillingPurchasesQueryResult.Failure(cat, msg))
                    return@queryPurchasesAsync
                }
                val mapped = purchases.mapNotNull { mapPurchaseRecord(it) }
                cont.resume(BillingPurchasesQueryResult.Success(mapped))
            }
        }
    }

    override fun launchSubscriptionPurchase(
        activity: Activity,
        request: LaunchSubscriptionPurchaseRequest
    ): BillingLaunchResult {
        if (!billingClient.isReady) {
            return BillingLaunchResult.Failure(
                category = BillingErrorCategory.SERVICE_DISCONNECTED,
                userMessage = "Google Play bağlantısı hazır değil. Lütfen tekrar deneyin."
            )
        }

        val details = cachedProductDetails[request.productId]
            ?: return BillingLaunchResult.Failure(
                category = BillingErrorCategory.ITEM_UNAVAILABLE,
                userMessage = "Seçilen abonelik paketi Google Play kataloğunda henüz aktif değil."
            )

        val productDetailsParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .setOfferToken(request.offerToken)
            .build()

        val flowBuilder = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productDetailsParams))
            .setObfuscatedAccountId(request.obfuscatedAccountId)

        if (!request.oldPurchaseToken.isNullOrBlank()) {
            val replacementMode = when (request.replacementMode) {
                SubscriptionUpgradeMode.CHARGE_PRORATED_PRICE ->
                    BillingFlowParams.SubscriptionUpdateParams.ReplacementMode.CHARGE_PRORATED_PRICE
                SubscriptionUpgradeMode.WITHOUT_PRORATION ->
                    BillingFlowParams.SubscriptionUpdateParams.ReplacementMode.WITHOUT_PRORATION
                SubscriptionUpgradeMode.CHARGE_FULL_PRICE ->
                    BillingFlowParams.SubscriptionUpdateParams.ReplacementMode.CHARGE_FULL_PRICE
                SubscriptionUpgradeMode.DEFERRED ->
                    BillingFlowParams.SubscriptionUpdateParams.ReplacementMode.DEFERRED
                SubscriptionUpgradeMode.WITH_TIME_PRORATION, null ->
                    BillingFlowParams.SubscriptionUpdateParams.ReplacementMode.WITH_TIME_PRORATION
            }
            val updateParams = BillingFlowParams.SubscriptionUpdateParams.newBuilder()
                .setOldPurchaseToken(request.oldPurchaseToken)
                .setSubscriptionReplacementMode(replacementMode)
                .build()
            flowBuilder.setSubscriptionUpdateParams(updateParams)
        }

        val result = billingClient.launchBillingFlow(activity, flowBuilder.build())
        return when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> BillingLaunchResult.Launched
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> BillingLaunchResult.AlreadyOwned(
                "Bu abonelik hesabınızda zaten aktif görünüyor; durumunuz eşitleniyor."
            )
            else -> {
                val (cat, msg) = mapBillingError(result)
                BillingLaunchResult.Failure(cat, msg)
            }
        }
    }

    override fun disconnect() {
        cachedProductDetails.clear()
        try {
            if (billingClient.isReady) {
                billingClient.endConnection()
            }
        } catch (_: Exception) {
            // Kapanış hataları güvenli şekilde yoksayılır.
        } finally {
            _connectionState.value = BillingConnectionState.CLOSED
        }
    }

    private fun mapPurchaseRecord(purchase: Purchase): BillingPurchaseRecord? {
        val productId = purchase.products.firstOrNull()?.trim()?.lowercase() ?: return null
        val token = purchase.purchaseToken.trim().takeIf { it.isNotEmpty() } ?: return null
        val state = when (purchase.purchaseState) {
            Purchase.PurchaseState.PURCHASED -> BillingPurchaseState.PURCHASED
            Purchase.PurchaseState.PENDING -> BillingPurchaseState.PENDING
            else -> BillingPurchaseState.UNSPECIFIED
        }
        return BillingPurchaseRecord(
            productId = productId,
            purchaseToken = token,
            orderId = purchase.orderId,
            purchaseState = state,
            purchaseTimeMillis = purchase.purchaseTime,
            isAcknowledged = purchase.isAcknowledged,
            isAutoRenewing = purchase.isAutoRenewing,
            obfuscatedAccountId = purchase.accountIdentifiers?.obfuscatedAccountId
        )
    }

    companion object {
        internal fun mapBillingResponseCode(responseCode: Int): Pair<BillingErrorCategory, String> {
            return when (responseCode) {
                BillingClient.BillingResponseCode.USER_CANCELED ->
                    BillingErrorCategory.USER_CANCELED to "Satın alma işlemi iptal edildi."
                BillingClient.BillingResponseCode.NETWORK_ERROR ->
                    BillingErrorCategory.NETWORK_OFFLINE to "İnternet bağlantısı kurulamadı. Bağlantınızı kontrol edip tekrar deneyin."
                BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE ->
                    BillingErrorCategory.SERVICE_UNAVAILABLE to "Google Play hizmeti geçici olarak kullanılamıyor. Lütfen daha sonra tekrar deneyin."
                BillingClient.BillingResponseCode.SERVICE_DISCONNECTED ->
                    BillingErrorCategory.SERVICE_DISCONNECTED to "Google Play bağlantısı kesildi. Lütfen tekrar deneyin."
                BillingClient.BillingResponseCode.BILLING_UNAVAILABLE,
                BillingClient.BillingResponseCode.FEATURE_NOT_SUPPORTED ->
                    BillingErrorCategory.BILLING_UNAVAILABLE to "Bu cihazda veya Google Play hesabında abonelik faturalandırması kullanılamıyor."
                BillingClient.BillingResponseCode.ITEM_UNAVAILABLE ->
                    BillingErrorCategory.ITEM_UNAVAILABLE to "Bu abonelik paketi Google Play Store üzerinde henüz etkin değil."
                BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED ->
                    BillingErrorCategory.ITEM_ALREADY_OWNED to "Bu abonelik hesabınızda zaten aktif görünüyor."
                BillingClient.BillingResponseCode.DEVELOPER_ERROR ->
                    BillingErrorCategory.DEVELOPER_ERROR to "Abonelik geçişi şu anda yapılamıyor. Mevcut aboneliğinizin onaylandığından emin olup 'Satın Alımları Geri Yükle' ile tekrar deneyin."
                else ->
                    BillingErrorCategory.UNKNOWN to "Google Play satın alma işlemi tamamlanamadı. Lütfen daha sonra tekrar deneyin."
            }
        }

        private fun mapBillingError(result: BillingResult): Pair<BillingErrorCategory, String> {
            return mapBillingResponseCode(result.responseCode)
        }
    }
}
