package com.nasrii0133.anla.subscription

import com.nasrii0133.anla.quota.DocumentQuotaState

/**
 * Ana ekran, Tarama, Profil ve Premium ekranlarının paylaştığı tek reaktif
 * üyelik ve kota görünüm durumu.
 *
 * Kalan belge hakkı UI katmanında yeniden hesaplanmaz; tek kaynaktan
 * ([EntitlementQuotaUiStateMapper]) üretilir.
 */
data class EntitlementQuotaUiState(
    val isLoading: Boolean = true,
    val activePlan: PlanTier = PlanTier.FREE,
    val subscriptionStatus: SubscriptionStatus = SubscriptionStatus.NONE,
    val entitlementSource: EntitlementSource = EntitlementSource.LOCAL_FREE,
    val isGuest: Boolean = true,
    val totalDocuments: Int = SubscriptionCatalog.FREE_DOCUMENT_LIMIT,
    val usedDocuments: Int = 0,
    val remainingDocuments: Int = 0,
    val isQuotaExhausted: Boolean = false,
    val isOperationInProgress: Boolean = false,
    val errorMessage: String? = null,
    val lastDecisionMessage: String? = null
) {
    val progressFraction: Float
        get() = if (totalDocuments <= 0) {
            0f
        } else {
            (usedDocuments.toFloat() / totalDocuments.toFloat()).coerceIn(0f, 1f)
        }

    companion object {
        fun fromLegacyQuotaState(quotaState: DocumentQuotaState): EntitlementQuotaUiState {
            return EntitlementQuotaUiStateMapper.map(
                entitlementLoadState = EntitlementLoadState.Ready(
                    UserEntitlement.guestFree(freeUsedDocuments = quotaState.usedDocuments)
                ),
                quotaState = quotaState
            )
        }
    }
}

/**
 * [EntitlementLoadState] ve [DocumentQuotaState] akışlarından tek tutarlı
 * [EntitlementQuotaUiState] üreten saf Kotlin eşleyici.
 */
object EntitlementQuotaUiStateMapper {

    fun map(
        entitlementLoadState: EntitlementLoadState,
        quotaState: DocumentQuotaState,
        isOperationInProgress: Boolean = false,
        lastDecisionMessage: String? = null
    ): EntitlementQuotaUiState {
        if (!quotaState.isLoaded || entitlementLoadState is EntitlementLoadState.Loading) {
            return EntitlementQuotaUiState(
                isLoading = true,
                activePlan = PlanTier.FREE,
                subscriptionStatus = SubscriptionStatus.NONE,
                entitlementSource = EntitlementSource.LOCAL_FREE,
                totalDocuments = quotaState.maxFreeDocuments.coerceAtLeast(1),
                usedDocuments = 0,
                remainingDocuments = 0,
                isQuotaExhausted = false,
                isOperationInProgress = isOperationInProgress,
                errorMessage = null,
                lastDecisionMessage = lastDecisionMessage
            )
        }

        val maxFree = quotaState.maxFreeDocuments.coerceAtLeast(1)
        val usedFree = quotaState.usedDocuments.coerceAtLeast(0)
        val remainingFree = (maxFree - usedFree).coerceAtLeast(0)
        val freeExhausted = remainingFree <= 0

        return when (entitlementLoadState) {
            EntitlementLoadState.Loading -> EntitlementQuotaUiState(
                isLoading = true,
                totalDocuments = maxFree,
                isOperationInProgress = isOperationInProgress
            )

            is EntitlementLoadState.Error -> {
                // Hata durumunda asla sahte Premium verilmez; mevcut yerel FREE kotası korunur.
                EntitlementQuotaUiState(
                    isLoading = false,
                    activePlan = PlanTier.FREE,
                    subscriptionStatus = SubscriptionStatus.NONE,
                    entitlementSource = EntitlementSource.LOCAL_FREE,
                    isGuest = entitlementLoadState.cachedEntitlement?.isGuest ?: true,
                    totalDocuments = maxFree,
                    usedDocuments = usedFree.coerceAtMost(maxFree),
                    remainingDocuments = remainingFree,
                    isQuotaExhausted = freeExhausted,
                    isOperationInProgress = isOperationInProgress,
                    errorMessage = entitlementLoadState.message.ifBlank {
                        "Üyelik bilgisi doğrulanamadı. Ücretsiz plan kotasıyla devam ediliyor."
                    },
                    lastDecisionMessage = lastDecisionMessage
                )
            }

            is EntitlementLoadState.Ready -> {
                val entitlement = entitlementLoadState.entitlement
                // Güvenlik kuralı: Sunucu doğrulamalı olmayan hiçbir kaynak ücretli planı aktif göstermez.
                val effectivePlan = if (
                    entitlement.plan.isPaidTier &&
                    entitlement.source == EntitlementSource.SERVER_VERIFIED &&
                    !entitlement.isGuest &&
                    (entitlement.subscriptionStatus == SubscriptionStatus.ACTIVE ||
                        entitlement.subscriptionStatus == SubscriptionStatus.GRACE_PERIOD ||
                        entitlement.subscriptionStatus == SubscriptionStatus.CANCELLED)
                ) {
                    entitlement.plan
                } else {
                    PlanTier.FREE
                }

                when (effectivePlan) {
                    PlanTier.FREE -> EntitlementQuotaUiState(
                        isLoading = false,
                        activePlan = PlanTier.FREE,
                        subscriptionStatus = SubscriptionStatus.NONE,
                        entitlementSource = if (entitlement.source == EntitlementSource.UNKNOWN) {
                            EntitlementSource.UNKNOWN
                        } else {
                            EntitlementSource.LOCAL_FREE
                        },
                        isGuest = entitlement.isGuest,
                        totalDocuments = maxFree,
                        usedDocuments = usedFree.coerceAtMost(maxFree),
                        remainingDocuments = remainingFree,
                        isQuotaExhausted = freeExhausted,
                        isOperationInProgress = isOperationInProgress,
                        errorMessage = if (entitlement.source == EntitlementSource.UNKNOWN) {
                            "Üyelik kaynağı doğrulanamadı."
                        } else {
                            null
                        },
                        lastDecisionMessage = lastDecisionMessage
                    )

                    PlanTier.PLUS -> {
                        val plusMax = SubscriptionCatalog.PLUS_MONTHLY_DOCUMENT_LIMIT
                        val plusUsed = entitlement.plusCycleUsedDocuments.coerceAtLeast(0)
                        val plusRemaining = (plusMax - plusUsed).coerceAtLeast(0)
                        EntitlementQuotaUiState(
                            isLoading = false,
                            activePlan = PlanTier.PLUS,
                            subscriptionStatus = entitlement.subscriptionStatus,
                            entitlementSource = entitlement.source,
                            isGuest = false,
                            totalDocuments = plusMax,
                            usedDocuments = plusUsed.coerceAtMost(plusMax),
                            remainingDocuments = plusRemaining,
                            isQuotaExhausted = plusRemaining <= 0,
                            isOperationInProgress = isOperationInProgress,
                            errorMessage = null,
                            lastDecisionMessage = lastDecisionMessage
                        )
                    }

                    PlanTier.PRO -> EntitlementQuotaUiState(
                        isLoading = false,
                        activePlan = PlanTier.PRO,
                        subscriptionStatus = entitlement.subscriptionStatus,
                        entitlementSource = entitlement.source,
                        isGuest = false,
                        totalDocuments = 0,
                        usedDocuments = 0,
                        remainingDocuments = Int.MAX_VALUE,
                        isQuotaExhausted = false,
                        isOperationInProgress = isOperationInProgress,
                        errorMessage = null,
                        lastDecisionMessage = lastDecisionMessage
                    )
                }
            }
        }
    }
}
