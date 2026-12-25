package com.nasrii0133.anla.subscription

/**
 * Kota değerlendirmesi için saf domain girdisi.
 */
data class QuotaEvaluationRequest(
    val entitlement: UserEntitlement?,
    val documentHash: String?,
    val knownDocumentHashes: Set<String> = emptySet(),
    val knownHashesCycleId: String? = null,
    val operationId: String? = null,
    val completedOperationIds: Set<String> = emptySet(),
    val nowMillis: Long,
    val fairUseConfig: FairUsePolicyConfig = FairUsePolicyConfig(),
    val fairUseUsage: FairUseUsageSnapshot = FairUseUsageSnapshot(),
    val requireServerAuthoritativeForPaid: Boolean = true
)

/**
 * Saf Kotlin kota ve üyelik politikası değerlendiricisi.
 *
 * Android Context, Compose, Firebase, Room veya DataStore bağımlılığı içermez.
 *
 * ÖNEMLİ GÜVENLİK NOTU:
 * Bu sınıf istemci tarafı domain politikasını temsil eder; ücretli Plus/Pro
 * yetkisi ve kota kesintisinin tek yetkili kaynağı değildir. Üretimde sunucu
 * tarafı (Cloud Functions + Firestore) doğrulaması zorunludur.
 */
class QuotaPolicyEvaluator(
    private val freeLimit: Int = SubscriptionCatalog.FREE_DOCUMENT_LIMIT,
    private val plusMonthlyLimit: Int = SubscriptionCatalog.PLUS_MONTHLY_DOCUMENT_LIMIT
) {

    fun evaluateDocumentAccess(request: QuotaEvaluationRequest): QuotaDecision {
        val entitlement = request.entitlement
            ?: return QuotaDecision.TemporarilyUnavailable(
                reason = "Üyelik bilgisi henüz yüklenemedi."
            )

        val normalizedHash = normalizeToken(request.documentHash)
            ?: return QuotaDecision.InvalidRequest("Geçerli bir belge parmak izi (SHA-256) bulunamadı.")

        if (entitlement.freeUsedDocuments < 0 || entitlement.plusCycleUsedDocuments < 0) {
            return QuotaDecision.InvalidRequest("Kullanım sayacı geçersiz bir değer içeriyor.")
        }

        if (request.nowMillis < 0L) {
            return QuotaDecision.InvalidRequest("Geçersiz zaman damgası.")
        }

        val normalizedOpId = normalizeToken(request.operationId)
        val normalizedCompletedOps = request.completedOperationIds.mapNotNull { normalizeToken(it) }.toSet()
        if (normalizedOpId != null && normalizedOpId in normalizedCompletedOps) {
            return QuotaDecision.AlreadyCounted(
                effectivePlan = entitlement.plan,
                remainingDocuments = estimateRemainingOrNull(entitlement)
            )
        }

        if (entitlement.source == EntitlementSource.UNKNOWN) {
            return QuotaDecision.TemporarilyUnavailable(
                reason = "Üyelik kaynağı doğrulanamadı.",
                status = entitlement.subscriptionStatus
            )
        }

        return when (entitlement.plan) {
            PlanTier.FREE -> evaluateFree(entitlement, normalizedHash, request.knownDocumentHashes)
            PlanTier.PLUS -> evaluatePlus(entitlement, normalizedHash, request)
            PlanTier.PRO -> evaluatePro(entitlement, request)
        }
    }

    /**
     * Başarısız veya iptal edilen işlemlerin kota tüketmemesini garanti eden kural.
     */
    fun shouldConsumeQuotaOnCompletion(outcome: ProcessingCompletionOutcome): Boolean {
        return outcome == ProcessingCompletionOutcome.SUCCEEDED
    }

    /**
     * Bir paketin satın alınabilmesi için hesap gereksinimini denetler.
     */
    fun evaluatePurchaseEligibility(
        entitlement: UserEntitlement?,
        targetPlan: PlanTier
    ): QuotaDecision {
        if (!targetPlan.isPaidTier) {
            return QuotaDecision.InvalidRequest("Ücretsiz plan için satın alma işlemi gerekmez.")
        }
        if (entitlement == null || entitlement.isGuest) {
            return QuotaDecision.AccountRequired(requestedPlan = targetPlan)
        }
        return QuotaDecision.Allowed(
            effectivePlan = targetPlan,
            remainingDocuments = SubscriptionCatalog.definitionFor(targetPlan).documentLimit,
            willConsumeQuota = false,
            requiresServerConfirmation = true
        )
    }

    /**
     * Pro paketi için kullanıcı belge kotasından bağımsız teknik hız ve eşzamanlılık kontrolü.
     */
    fun evaluateFairUse(
        config: FairUsePolicyConfig,
        usage: FairUseUsageSnapshot
    ): QuotaDecision.RateLimited? {
        if (usage.activeConcurrentAnalyses < 0 ||
            usage.requestsInCurrentMinute < 0 ||
            usage.operationsToday < 0
        ) {
            return QuotaDecision.RateLimited(
                reason = "Geçersiz teknik kullanım ölçümü nedeniyle istek bekletildi."
            )
        }

        if (usage.activeConcurrentAnalyses >= config.maxConcurrentAnalyses) {
            return QuotaDecision.RateLimited(
                reason = "Aynı anda yalnızca ${config.maxConcurrentAnalyses} aktif analiz yürütülebilir.",
                retryAfterSeconds = 5
            )
        }

        if (usage.requestsInCurrentMinute >= config.maxRequestsPerMinute) {
            return QuotaDecision.RateLimited(
                reason = "Kısa sürede çok fazla yapay zekâ isteği gönderildi. Lütfen kısa bir süre sonra tekrar deneyin.",
                retryAfterSeconds = 60
            )
        }

        if (usage.operationsToday >= config.maxDailyOperations) {
            return QuotaDecision.RateLimited(
                reason = "Günlük teknik adil kullanım tavanına ulaşıldı. Lütfen ertesi gün tekrar deneyin.",
                retryAfterSeconds = 3_600
            )
        }

        return null
    }

    private fun evaluateFree(
        entitlement: UserEntitlement,
        normalizedHash: String,
        knownHashes: Set<String>
    ): QuotaDecision {
        val sanitizedHashes = knownHashes.mapNotNull { normalizeToken(it) }.toSet()
        val effectiveUsed = maxOf(entitlement.freeUsedDocuments, sanitizedHashes.size)
        val remaining = (freeLimit - effectiveUsed).coerceAtLeast(0)

        if (normalizedHash in sanitizedHashes) {
            return QuotaDecision.AlreadyCounted(
                effectivePlan = PlanTier.FREE,
                remainingDocuments = remaining
            )
        }

        if (effectiveUsed >= freeLimit) {
            return QuotaDecision.LimitReached(
                effectivePlan = PlanTier.FREE,
                usedDocuments = effectiveUsed,
                maxDocuments = freeLimit
            )
        }

        return QuotaDecision.Allowed(
            effectivePlan = PlanTier.FREE,
            remainingDocuments = remaining,
            willConsumeQuota = true,
            requiresServerConfirmation = false
        )
    }

    private fun evaluatePlus(
        entitlement: UserEntitlement,
        normalizedHash: String,
        request: QuotaEvaluationRequest
    ): QuotaDecision {
        validatePaidEntitlementAccess(entitlement, request)?.let { denial ->
            return denial
        }

        val isSameCycle = isMatchingBillingCycle(
            entitlementCycleId = entitlement.currentCycleId,
            knownHashesCycleId = request.knownHashesCycleId
        )
        val activeCycleHashes = if (isSameCycle) {
            request.knownDocumentHashes.mapNotNull { normalizeToken(it) }.toSet()
        } else {
            emptySet()
        }

        val effectiveUsed = maxOf(entitlement.plusCycleUsedDocuments, activeCycleHashes.size)
        val remaining = (plusMonthlyLimit - effectiveUsed).coerceAtLeast(0)

        if (normalizedHash in activeCycleHashes) {
            return QuotaDecision.AlreadyCounted(
                effectivePlan = PlanTier.PLUS,
                remainingDocuments = remaining
            )
        }

        if (effectiveUsed >= plusMonthlyLimit) {
            return QuotaDecision.LimitReached(
                effectivePlan = PlanTier.PLUS,
                usedDocuments = effectiveUsed,
                maxDocuments = plusMonthlyLimit,
                cycleResetAtMillis = entitlement.periodEndMillis
            )
        }

        return QuotaDecision.Allowed(
            effectivePlan = PlanTier.PLUS,
            remainingDocuments = remaining,
            willConsumeQuota = true,
            requiresServerConfirmation = true
        )
    }

    private fun evaluatePro(
        entitlement: UserEntitlement,
        request: QuotaEvaluationRequest
    ): QuotaDecision {
        validatePaidEntitlementAccess(entitlement, request)?.let { denial ->
            return denial
        }

        // Pro'da sayısal belge kotası yoktur; yalnızca teknik adil kullanım limiti ayrı değerlendirilir.
        evaluateFairUse(request.fairUseConfig, request.fairUseUsage)?.let { limited ->
            return limited
        }

        return QuotaDecision.Allowed(
            effectivePlan = PlanTier.PRO,
            remainingDocuments = null,
            willConsumeQuota = false,
            requiresServerConfirmation = true
        )
    }

    private fun validatePaidEntitlementAccess(
        entitlement: UserEntitlement,
        request: QuotaEvaluationRequest
    ): QuotaDecision? {
        if (entitlement.isGuest) {
            return QuotaDecision.AccountRequired(requestedPlan = entitlement.plan)
        }

        // Ücretli planlar yerel Free veya yalnızca gösterim önbelleği ile yeni yetki üretemez.
        if (request.requireServerAuthoritativeForPaid && entitlement.source != EntitlementSource.SERVER_VERIFIED) {
            val reason = when (entitlement.source) {
                EntitlementSource.CACHED_DISPLAY_ONLY ->
                    "Üyelik bilgisi yalnızca çevrimdışı önbellekten okunuyor; doğrulama için internet bağlantısı gerekiyor."

                EntitlementSource.LOCAL_FREE ->
                    "Ücretli plan yetkisi yerel cihaz verisiyle doğrulanamaz."

                else ->
                    "Üyelik durumu sunucu tarafından doğrulanamadı."
            }
            return QuotaDecision.TemporarilyUnavailable(
                reason = reason,
                status = entitlement.subscriptionStatus
            )
        }

        // Dönem sınırlarının mantıksal tutarlılığını kontrol et.
        val start = entitlement.periodStartMillis
        val end = entitlement.periodEndMillis
        if (start != null && end != null && end <= start) {
            return QuotaDecision.InvalidRequest("Fatura dönemi bitiş zamanı başlangıçtan büyük olmalıdır.")
        }
        if (start != null && request.nowMillis < start) {
            return QuotaDecision.TemporarilyUnavailable(
                reason = "Abonelik dönemi henüz başlamamış görünüyor.",
                status = entitlement.subscriptionStatus
            )
        }

        val isExpiredByClock = end != null && request.nowMillis >= end

        return when (entitlement.subscriptionStatus) {
            SubscriptionStatus.ACTIVE -> {
                if (isExpiredByClock) {
                    QuotaDecision.EntitlementExpired(
                        previousPlan = entitlement.plan,
                        status = SubscriptionStatus.EXPIRED,
                        expiredAtMillis = end
                    )
                } else {
                    null
                }
            }

            SubscriptionStatus.CANCELLED -> {
                // İptal edilmiş abonelikte mevcut ödeme dönemi sonuna kadar haklar korunur.
                if (end != null && request.nowMillis < end) {
                    null
                } else {
                    QuotaDecision.EntitlementExpired(
                        previousPlan = entitlement.plan,
                        status = SubscriptionStatus.CANCELLED,
                        expiredAtMillis = end
                    )
                }
            }

            SubscriptionStatus.GRACE_PERIOD -> {
                // Ödeme yeniden deneme (grace period) penceresi içinde haklar geçici olarak korunur.
                if (isExpiredByClock) {
                    QuotaDecision.EntitlementExpired(
                        previousPlan = entitlement.plan,
                        status = SubscriptionStatus.EXPIRED,
                        expiredAtMillis = end
                    )
                } else {
                    null
                }
            }

            SubscriptionStatus.ON_HOLD -> QuotaDecision.TemporarilyUnavailable(
                reason = "Abonelik ödemesi beklemede (account hold). Google Play ödeme yönteminizi güncelleyin.",
                status = SubscriptionStatus.ON_HOLD
            )

            SubscriptionStatus.PAUSED -> QuotaDecision.TemporarilyUnavailable(
                reason = "Aboneliğiniz duraklatılmış durumda.",
                status = SubscriptionStatus.PAUSED
            )

            SubscriptionStatus.EXPIRED,
            SubscriptionStatus.REVOKED,
            SubscriptionStatus.NONE -> QuotaDecision.EntitlementExpired(
                previousPlan = entitlement.plan,
                status = entitlement.subscriptionStatus,
                expiredAtMillis = end
            )
        }
    }

    private fun isMatchingBillingCycle(
        entitlementCycleId: String?,
        knownHashesCycleId: String?
    ): Boolean {
        val current = normalizeToken(entitlementCycleId)
        val known = normalizeToken(knownHashesCycleId)
        if (current == null || known == null) return true
        return current == known
    }

    private fun estimateRemainingOrNull(entitlement: UserEntitlement): Int? {
        return when (entitlement.plan) {
            PlanTier.FREE -> (freeLimit - entitlement.freeUsedDocuments.coerceAtLeast(0)).coerceAtLeast(0)
            PlanTier.PLUS -> (plusMonthlyLimit - entitlement.plusCycleUsedDocuments.coerceAtLeast(0)).coerceAtLeast(0)
            PlanTier.PRO -> null
        }
    }

    private fun normalizeToken(raw: String?): String? {
        return raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    }
}
