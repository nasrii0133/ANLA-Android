package com.nasrii0133.anla.billing

import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionCatalog
import com.nasrii0133.anla.subscription.SubscriptionStatus

/**
 * FAZ 6 — Google Play Billing istemci bağlantı yaşam döngüsü durumları.
 */
enum class BillingConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    UNAVAILABLE,
    CLOSED
}

/**
 * Google Play abonelik teklif (base plan / offer) ayrıntısı.
 * Fiyat her zaman Play `ProductDetails` nesnesinden alınır.
 */
data class BillingOfferInfo(
    val basePlanId: String,
    val offerId: String? = null,
    val offerToken: String,
    val formattedPrice: String,
    val priceAmountMicros: Long,
    val priceCurrencyCode: String,
    val billingPeriodIso: String
)

/**
 * Google Play Store üzerinden sorgulanan abonelik ürünü (`anla_plus`, `anla_pro`).
 */
data class BillingProductInfo(
    val productId: String,
    val tier: PlanTier,
    val title: String,
    val description: String,
    val offers: List<BillingOfferInfo>
) {
    val primaryOffer: BillingOfferInfo?
        get() = offers.firstOrNull { it.offerId == null } ?: offers.firstOrNull()

    val displayPrice: String
        get() = primaryOffer?.formattedPrice
            ?: SubscriptionCatalog.definitionFor(tier).plannedMonthlyPriceLabelTry
}

enum class BillingPurchaseState {
    PURCHASED,
    PENDING,
    UNSPECIFIED
}

/**
 * Play Billing SDK'dan gelen satın alma kaydının soyutlanmış domain temsili.
 *
 * Güvenlik kuralı: [purchaseToken] ve [orderId] asla [toString] çıktısında görünmez.
 * İstemci bu kaydı tek başına yetki olarak kullanmaz; her zaman sunucuya doğrulama için gönderir.
 */
data class BillingPurchaseRecord(
    val productId: String,
    val purchaseToken: String,
    val orderId: String? = null,
    val purchaseState: BillingPurchaseState,
    val purchaseTimeMillis: Long = 0L,
    val isAcknowledged: Boolean = false,
    val isAutoRenewing: Boolean = false,
    val obfuscatedAccountId: String? = null
) {
    override fun toString(): String {
        return "BillingPurchaseRecord(productId=$productId, state=$purchaseState, acknowledged=$isAcknowledged, autoRenewing=$isAutoRenewing, token=<REDACTED>)"
    }
}

enum class BillingErrorCategory {
    USER_CANCELED,
    NETWORK_OFFLINE,
    SERVICE_UNAVAILABLE,
    SERVICE_DISCONNECTED,
    ITEM_UNAVAILABLE,
    ITEM_ALREADY_OWNED,
    DEVELOPER_ERROR,
    BILLING_UNAVAILABLE,
    VERIFICATION_FAILED,
    ACCOUNT_REQUIRED,
    OWNERSHIP_CONFLICT,
    PROVIDER_UNCONFIGURED,
    UNKNOWN
}

enum class SubscriptionUpgradeMode {
    WITH_TIME_PRORATION,
    CHARGE_PRORATED_PRICE,
    WITHOUT_PRORATION,
    CHARGE_FULL_PRICE,
    DEFERRED
}

data class LaunchSubscriptionPurchaseRequest(
    val productId: String,
    val offerToken: String,
    val obfuscatedAccountId: String,
    val oldPurchaseToken: String? = null,
    val replacementMode: SubscriptionUpgradeMode? = null
) {
    override fun toString(): String {
        return "LaunchSubscriptionPurchaseRequest(productId=$productId, hasOldToken=${!oldPurchaseToken.isNullOrBlank()}, replacementMode=$replacementMode)"
    }
}

sealed interface BillingProductsQueryResult {
    data class Success(
        val products: List<BillingProductInfo>,
        val missingProductIds: Set<String> = emptySet()
    ) : BillingProductsQueryResult

    data class Failure(
        val category: BillingErrorCategory,
        val userMessage: String
    ) : BillingProductsQueryResult
}

sealed interface BillingPurchasesQueryResult {
    data class Success(val purchases: List<BillingPurchaseRecord>) : BillingPurchasesQueryResult
    data class Failure(
        val category: BillingErrorCategory,
        val userMessage: String
    ) : BillingPurchasesQueryResult
}

sealed interface BillingLaunchResult {
    data object Launched : BillingLaunchResult
    data class AlreadyOwned(val message: String) : BillingLaunchResult
    data class Failure(
        val category: BillingErrorCategory,
        val userMessage: String
    ) : BillingLaunchResult
}

sealed interface BillingPurchaseUpdateEvent {
    data class PurchasesReceived(val purchases: List<BillingPurchaseRecord>) : BillingPurchaseUpdateEvent
    data class UserCanceled(val message: String = "Satın alma işlemi iptal edildi.") : BillingPurchaseUpdateEvent
    data class AlreadyOwned(val message: String = "Bu abonelik hesabınızda zaten aktif görünüyor; durumunuz eşitleniyor.") : BillingPurchaseUpdateEvent
    data class Error(
        val category: BillingErrorCategory,
        val userMessage: String
    ) : BillingPurchaseUpdateEvent
}

sealed interface BillingPurchaseFlowState {
    data object Idle : BillingPurchaseFlowState
    data class Launching(val tier: PlanTier) : BillingPurchaseFlowState
    data class PendingPayment(
        val productId: String?,
        val message: String
    ) : BillingPurchaseFlowState

    data class VerifyingWithServer(val productId: String?) : BillingPurchaseFlowState
    data class Verified(
        val plan: PlanTier,
        val status: SubscriptionStatus,
        val message: String
    ) : BillingPurchaseFlowState

    data class Cancelled(val message: String) : BillingPurchaseFlowState
    data class Error(
        val category: BillingErrorCategory,
        val message: String,
        val retryable: Boolean = false,
        val offerRestoreAction: Boolean = false
    ) : BillingPurchaseFlowState
}

/**
 * Premium ve Profil ekranlarının tükettiği tek reaktif Google Play Billing UI durumu.
 */
data class BillingUiState(
    val connectionState: BillingConnectionState = BillingConnectionState.DISCONNECTED,
    val isLoadingProducts: Boolean = false,
    val isRestoringPurchases: Boolean = false,
    val products: Map<PlanTier, BillingProductInfo> = emptyMap(),
    val productsUnavailableReason: String? = null,
    val purchaseFlowState: BillingPurchaseFlowState = BillingPurchaseFlowState.Idle,
    val lastRestoreMessage: String? = null,
    val activePlayProductId: String? = null
) {
    val hasStoreCatalog: Boolean
        get() = products.isNotEmpty()

    val isBusy: Boolean
        get() = isLoadingProducts ||
            isRestoringPurchases ||
            purchaseFlowState is BillingPurchaseFlowState.Launching ||
            purchaseFlowState is BillingPurchaseFlowState.VerifyingWithServer

    fun priceLabelFor(tier: PlanTier): String {
        return products[tier]?.displayPrice
            ?: SubscriptionCatalog.definitionFor(tier).plannedMonthlyPriceLabelTry
    }

    fun isLiveStorePrice(tier: PlanTier): Boolean {
        return products[tier]?.primaryOffer != null
    }
}
