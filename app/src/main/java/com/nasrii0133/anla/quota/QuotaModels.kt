package com.nasrii0133.anla.quota

import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionCatalog

const val FREE_PLAN_DOCUMENT_LIMIT = SubscriptionCatalog.FREE_DOCUMENT_LIMIT

/**
 * Mevcut DataStore kota katmanıyla geriye dönük uyumu koruyan eski iki seviyeli enum.
 * Yeni üyelik ve politika katmanı [PlanTier] (FREE / PLUS / PRO) kullanır.
 */
enum class SubscriptionTier {
    FREE,
    PREMIUM;

    fun toPlanTier(): PlanTier = when (this) {
        FREE -> PlanTier.FREE
        PREMIUM -> PlanTier.PLUS
    }
}

fun PlanTier.toLegacySubscriptionTier(): SubscriptionTier = when (this) {
    PlanTier.FREE -> SubscriptionTier.FREE
    PlanTier.PLUS,
    PlanTier.PRO -> SubscriptionTier.PREMIUM
}

data class DocumentQuotaState(
    val plan: SubscriptionTier = SubscriptionTier.FREE,
    val maxFreeDocuments: Int = FREE_PLAN_DOCUMENT_LIMIT,
    val processedDocumentHashes: Set<String> = emptySet(),
    val isLoaded: Boolean = false
) {
    val usedDocuments: Int
        get() = processedDocumentHashes.size

    val remainingDocuments: Int
        get() = if (plan == SubscriptionTier.PREMIUM) {
            Int.MAX_VALUE
        } else {
            (maxFreeDocuments - usedDocuments).coerceAtLeast(0)
        }

    val isQuotaExhausted: Boolean
        get() = plan == SubscriptionTier.FREE && remainingDocuments <= 0

    fun isKnownDocument(documentHash: String): Boolean {
        val normalized = documentHash.trim().lowercase()
        return normalized.isNotEmpty() && normalized in processedDocumentHashes
    }
}

sealed interface QuotaCheckResult {
    data class Allowed(
        val documentHash: String,
        val alreadyCounted: Boolean,
        val remainingBefore: Int
    ) : QuotaCheckResult

    data class LimitReached(
        val documentHash: String,
        val usedDocuments: Int,
        val maxDocuments: Int
    ) : QuotaCheckResult

    data class InvalidDocument(val reason: String) : QuotaCheckResult
}

sealed interface QuotaCommitResult {
    data class Consumed(
        val documentHash: String,
        val usedDocuments: Int,
        val remainingDocuments: Int
    ) : QuotaCommitResult

    data class AlreadyCounted(
        val documentHash: String,
        val usedDocuments: Int,
        val remainingDocuments: Int
    ) : QuotaCommitResult

    data class LimitReached(
        val documentHash: String,
        val usedDocuments: Int,
        val maxDocuments: Int
    ) : QuotaCommitResult

    data class NotConsumed(val reason: String) : QuotaCommitResult
}

interface SubscriptionEntitlementProvider {
    fun currentTier(): SubscriptionTier
}

/**
 * İlk aşamada doğrulanmış Google Play / sunucu aboneliği bulunmadığından
 * kota hiçbir yerel anahtar veya sahte satın alma ile atlanamaz.
 */
object FreeOnlyEntitlementProvider : SubscriptionEntitlementProvider {
    override fun currentTier(): SubscriptionTier = SubscriptionTier.FREE
}
