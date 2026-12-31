package com.nasrii0133.anla.subscription

/**
 * ANLA üyelik katmanları (Faz 5.1 domain modeli).
 */
enum class PlanTier {
    FREE,
    PLUS,
    PRO;

    val requiresAccount: Boolean
        get() = this != FREE

    val isPaidTier: Boolean
        get() = this != FREE

    val googlePlayProductId: String?
        get() = when (this) {
            FREE -> null
            PLUS -> SubscriptionCatalog.PRODUCT_ID_PLUS
            PRO -> SubscriptionCatalog.PRODUCT_ID_PRO
        }
}

/**
 * Uygulama içi abonelik yaşam döngüsü durumları.
 *
 * Google Play Developer API durumlarıyla birebir eşleştiği varsayılmaz;
 * Faz 5.5'te sunucu tarafında açık bir mapping katmanı ile bu değerlere dönüştürülecektir.
 */
enum class SubscriptionStatus {
    NONE,
    ACTIVE,
    GRACE_PERIOD,
    ON_HOLD,
    PAUSED,
    CANCELLED,
    EXPIRED,
    REVOKED
}

/**
 * Üyelik bilgisinin güvenilirlik ve kaynak türü.
 *
 * [CACHED_DISPLAY_ONLY] yalnızca çevrimdışı bilgilendirme amaçlıdır;
 * sunucu gerektiren yeni ücretli işlemlerde tek başına yetki vermez.
 */
enum class EntitlementSource {
    LOCAL_FREE,
    SERVER_VERIFIED,
    CACHED_DISPLAY_ONLY,
    UNKNOWN
}

/**
 * Onaylanan paket tanımları ve ürün kimlikleri.
 *
 * Fiyat metinleri yalnızca planlanan referans değerlerdir; gerçek satın alma
 * akışında Google Play Billing ProductDetails fiyatları esas alınacaktır.
 */
object SubscriptionCatalog {
    const val FREE_DOCUMENT_LIMIT: Int = 5
    const val PLUS_MONTHLY_DOCUMENT_LIMIT: Int = 100

    /** Tek belge başına maksimum sayfa limitleri (aylık belge hakkından bağımsızdır). */
    const val FREE_MAX_PAGES_PER_DOCUMENT: Int = 5
    const val PLUS_MAX_PAGES_PER_DOCUMENT: Int = 30
    const val PRO_MAX_PAGES_PER_DOCUMENT: Int = 100

    const val PRODUCT_ID_PLUS: String = "anla_plus"
    const val PRODUCT_ID_PRO: String = "anla_pro"

    const val PLANNED_FREE_PRICE_LABEL_TRY: String = "0 TL"
    const val PLANNED_PLUS_PRICE_LABEL_TRY: String = "39,99 TL/ay"
    const val PLANNED_PRO_PRICE_LABEL_TRY: String = "79,99 TL/ay"

    data class PlanProductDefinition(
        val tier: PlanTier,
        val googlePlayProductId: String?,
        val plannedMonthlyPriceLabelTry: String,
        val documentLimit: Int?,
        val maxPagesPerDocument: Int,
        val requiresAccount: Boolean,
        val isMonthlyCycle: Boolean
    )

    val freePlan = PlanProductDefinition(
        tier = PlanTier.FREE,
        googlePlayProductId = null,
        plannedMonthlyPriceLabelTry = PLANNED_FREE_PRICE_LABEL_TRY,
        documentLimit = FREE_DOCUMENT_LIMIT,
        maxPagesPerDocument = FREE_MAX_PAGES_PER_DOCUMENT,
        requiresAccount = false,
        isMonthlyCycle = false
    )

    val plusPlan = PlanProductDefinition(
        tier = PlanTier.PLUS,
        googlePlayProductId = PRODUCT_ID_PLUS,
        plannedMonthlyPriceLabelTry = PLANNED_PLUS_PRICE_LABEL_TRY,
        documentLimit = PLUS_MONTHLY_DOCUMENT_LIMIT,
        maxPagesPerDocument = PLUS_MAX_PAGES_PER_DOCUMENT,
        requiresAccount = true,
        isMonthlyCycle = true
    )

    val proPlan = PlanProductDefinition(
        tier = PlanTier.PRO,
        googlePlayProductId = PRODUCT_ID_PRO,
        plannedMonthlyPriceLabelTry = PLANNED_PRO_PRICE_LABEL_TRY,
        documentLimit = null,
        maxPagesPerDocument = PRO_MAX_PAGES_PER_DOCUMENT,
        requiresAccount = true,
        isMonthlyCycle = true
    )

    val allPlans: List<PlanProductDefinition> = listOf(freePlan, plusPlan, proPlan)

    fun definitionFor(tier: PlanTier): PlanProductDefinition = when (tier) {
        PlanTier.FREE -> freePlan
        PlanTier.PLUS -> plusPlan
        PlanTier.PRO -> proPlan
    }

    fun maxPagesFor(tier: PlanTier): Int = definitionFor(tier).maxPagesPerDocument

    fun tierForProductId(productId: String?): PlanTier? = when (productId?.trim()?.lowercase()) {
        PRODUCT_ID_PLUS -> PlanTier.PLUS
        PRODUCT_ID_PRO -> PlanTier.PRO
        else -> null
    }
}

/**
 * Kullanıcının üyelik ve dönem kullanım durumunu temsil eden gizlilik dostu domain modeli.
 *
 * Güvenlik ilkesi gereği purchaseToken, API anahtarı, parola veya e-posta gibi
 * hassas alanlar bu modelde tutulmaz.
 */
data class UserEntitlement(
    val plan: PlanTier = PlanTier.FREE,
    val subscriptionStatus: SubscriptionStatus = SubscriptionStatus.NONE,
    val userId: String? = null,
    val productId: String? = null,
    val periodStartMillis: Long? = null,
    val periodEndMillis: Long? = null,
    val autoRenewing: Boolean = false,
    val verifiedAtMillis: Long? = null,
    val source: EntitlementSource = EntitlementSource.LOCAL_FREE,
    val freeUsedDocuments: Int = 0,
    val plusCycleUsedDocuments: Int = 0,
    val currentCycleId: String? = null
) {
    val isGuest: Boolean
        get() = userId.isNullOrBlank()

    val isServerVerified: Boolean
        get() = source == EntitlementSource.SERVER_VERIFIED

    companion object {
        fun guestFree(freeUsedDocuments: Int = 0): UserEntitlement {
            return UserEntitlement(
                plan = PlanTier.FREE,
                subscriptionStatus = SubscriptionStatus.NONE,
                userId = null,
                source = EntitlementSource.LOCAL_FREE,
                freeUsedDocuments = freeUsedDocuments.coerceAtLeast(0)
            )
        }

        fun signedInFree(
            userId: String,
            freeUsedDocuments: Int = 0,
            source: EntitlementSource = EntitlementSource.LOCAL_FREE,
            verifiedAtMillis: Long? = null
        ): UserEntitlement {
            return UserEntitlement(
                plan = PlanTier.FREE,
                subscriptionStatus = SubscriptionStatus.NONE,
                userId = userId.trim().takeIf { it.isNotEmpty() },
                source = source,
                freeUsedDocuments = freeUsedDocuments.coerceAtLeast(0),
                verifiedAtMillis = verifiedAtMillis
            )
        }
    }
}

/**
 * Pro paketi için kullanıcı belge kotasından ayrı tutulan yapılandırılabilir teknik adil kullanım ayarları.
 * Başlangıç öneri değerleridir; canlı ölçüm olmadan kesinleştirilmemiştir.
 */
data class FairUsePolicyConfig(
    val maxConcurrentAnalyses: Int = DEFAULT_MAX_CONCURRENT_ANALYSES,
    val maxRequestsPerMinute: Int = DEFAULT_MAX_REQUESTS_PER_MINUTE,
    val maxDailyOperations: Int = DEFAULT_MAX_DAILY_OPERATIONS,
    val maxDocumentChars: Int = DEFAULT_MAX_DOCUMENT_CHARS,
    val maxDocumentChunks: Int = DEFAULT_MAX_DOCUMENT_CHUNKS
) {
    companion object {
        const val DEFAULT_MAX_CONCURRENT_ANALYSES: Int = 1
        const val DEFAULT_MAX_REQUESTS_PER_MINUTE: Int = 5
        const val DEFAULT_MAX_DAILY_OPERATIONS: Int = 150
        const val DEFAULT_MAX_DOCUMENT_CHARS: Int = 180_000
        const val DEFAULT_MAX_DOCUMENT_CHUNKS: Int = 10
    }
}

/**
 * Pro teknik hız / eşzamanlılık denetimi için anlık kullanım özeti.
 */
data class FairUseUsageSnapshot(
    val activeConcurrentAnalyses: Int = 0,
    val requestsInCurrentMinute: Int = 0,
    val operationsToday: Int = 0
)

/**
 * Belge işleme / analiz sonucunun kota tüketimine etkisini belirleyen sonuç türü.
 */
enum class ProcessingCompletionOutcome {
    SUCCEEDED,
    FAILED,
    CANCELLED
}

/**
 * Kota ve üyelik politikası değerlendirme sonucu.
 *
 * Her karar dalı yalnızca kendi ilgili alanlarını taşıdığı için düz enum yerine
 * sealed interface tercih edilmiştir.
 */
sealed interface QuotaDecision {
    data class Allowed(
        val effectivePlan: PlanTier,
        val remainingDocuments: Int?,
        val willConsumeQuota: Boolean,
        val requiresServerConfirmation: Boolean
    ) : QuotaDecision

    data class AlreadyCounted(
        val effectivePlan: PlanTier,
        val remainingDocuments: Int?
    ) : QuotaDecision

    data class LimitReached(
        val effectivePlan: PlanTier,
        val usedDocuments: Int,
        val maxDocuments: Int,
        val cycleResetAtMillis: Long? = null
    ) : QuotaDecision

    data class AccountRequired(
        val requestedPlan: PlanTier
    ) : QuotaDecision

    data class EntitlementExpired(
        val previousPlan: PlanTier,
        val status: SubscriptionStatus,
        val expiredAtMillis: Long? = null
    ) : QuotaDecision

    data class TemporarilyUnavailable(
        val reason: String,
        val status: SubscriptionStatus? = null
    ) : QuotaDecision

    data class RateLimited(
        val reason: String,
        val retryAfterSeconds: Int? = null
    ) : QuotaDecision

    data class InvalidRequest(
        val reason: String
    ) : QuotaDecision
}
