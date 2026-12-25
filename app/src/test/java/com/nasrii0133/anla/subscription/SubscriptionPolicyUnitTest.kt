package com.nasrii0133.anla.subscription

import com.nasrii0133.anla.quota.FREE_PLAN_DOCUMENT_LIMIT
import com.nasrii0133.anla.quota.FreeOnlyEntitlementProvider
import com.nasrii0133.anla.quota.SubscriptionTier
import com.nasrii0133.anla.quota.toLegacySubscriptionTier
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Faz 5.1 — Üyelik modelleri, QuotaPolicyEvaluator ve EntitlementRepository JVM birim testleri.
 * Tamamen deterministiktir; gerçek ağ, Firebase veya Android cihazı gerektirmez.
 */
class SubscriptionPolicyUnitTest {

    private val evaluator = QuotaPolicyEvaluator()
    private val periodStart = 1_760_000_000_000L
    private val nowInsidePeriod = 1_761_000_000_000L
    private val periodEnd = 1_762_592_000_000L

    private fun serverVerifiedPlus(
        userId: String = "uid-plus-1",
        used: Int = 0,
        status: SubscriptionStatus = SubscriptionStatus.ACTIVE,
        cycleId: String = "cycle-2026-12",
        start: Long? = periodStart,
        end: Long? = periodEnd,
        source: EntitlementSource = EntitlementSource.SERVER_VERIFIED
    ): UserEntitlement {
        return UserEntitlement(
            plan = PlanTier.PLUS,
            subscriptionStatus = status,
            userId = userId,
            productId = SubscriptionCatalog.PRODUCT_ID_PLUS,
            periodStartMillis = start,
            periodEndMillis = end,
            autoRenewing = status == SubscriptionStatus.ACTIVE,
            verifiedAtMillis = nowInsidePeriod - 1_000L,
            source = source,
            plusCycleUsedDocuments = used,
            currentCycleId = cycleId
        )
    }

    private fun serverVerifiedPro(
        userId: String = "uid-pro-1",
        status: SubscriptionStatus = SubscriptionStatus.ACTIVE,
        start: Long? = periodStart,
        end: Long? = periodEnd,
        source: EntitlementSource = EntitlementSource.SERVER_VERIFIED
    ): UserEntitlement {
        return UserEntitlement(
            plan = PlanTier.PRO,
            subscriptionStatus = status,
            userId = userId,
            productId = SubscriptionCatalog.PRODUCT_ID_PRO,
            periodStartMillis = start,
            periodEndMillis = end,
            autoRenewing = status == SubscriptionStatus.ACTIVE,
            verifiedAtMillis = nowInsidePeriod - 1_000L,
            source = source
        )
    }

    @Test
    fun s01_freeZeroOfFive_isAllowedWithFiveRemaining() {
        val decision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = UserEntitlement.guestFree(freeUsedDocuments = 0),
                documentHash = "hash-1",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(decision is QuotaDecision.Allowed)
        val allowed = decision as QuotaDecision.Allowed
        assertEquals(PlanTier.FREE, allowed.effectivePlan)
        assertEquals(5, allowed.remainingDocuments)
        assertTrue(allowed.willConsumeQuota)
        assertFalse(allowed.requiresServerConfirmation)
    }

    @Test
    fun s02_freeFourOfFive_isAllowedWithOneRemaining() {
        val decision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = UserEntitlement.guestFree(freeUsedDocuments = 4),
                documentHash = "hash-5",
                knownDocumentHashes = setOf("hash-1", "hash-2", "hash-3", "hash-4"),
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(decision is QuotaDecision.Allowed)
        assertEquals(1, (decision as QuotaDecision.Allowed).remainingDocuments)
    }

    @Test
    fun s03_freeFiveOfFive_reachesLimit() {
        val decision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = UserEntitlement.guestFree(freeUsedDocuments = 5),
                documentHash = "hash-6",
                knownDocumentHashes = setOf("h1", "h2", "h3", "h4", "h5"),
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(decision is QuotaDecision.LimitReached)
        val limit = decision as QuotaDecision.LimitReached
        assertEquals(PlanTier.FREE, limit.effectivePlan)
        assertEquals(5, limit.usedDocuments)
        assertEquals(5, limit.maxDocuments)
    }

    @Test
    fun s04_sameDocumentRepeat_doesNotConsumeQuota() {
        val decision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = UserEntitlement.guestFree(freeUsedDocuments = 5),
                documentHash = "  HASH-1  ",
                knownDocumentHashes = setOf("hash-1", "h2", "h3", "h4", "h5"),
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(decision is QuotaDecision.AlreadyCounted)
        assertEquals(0, (decision as QuotaDecision.AlreadyCounted).remainingDocuments)
    }

    @Test
    fun s05_newDocument_marksWillConsumeQuota() {
        val decision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = UserEntitlement.guestFree(freeUsedDocuments = 2),
                documentHash = "brand-new-hash",
                knownDocumentHashes = setOf("old-1", "old-2"),
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(decision is QuotaDecision.Allowed)
        val allowed = decision as QuotaDecision.Allowed
        assertTrue(allowed.willConsumeQuota)
        assertEquals(3, allowed.remainingDocuments)
    }

    @Test
    fun s06_failedProcessing_doesNotConsumeQuota() {
        assertFalse(evaluator.shouldConsumeQuotaOnCompletion(ProcessingCompletionOutcome.FAILED))
        assertTrue(evaluator.shouldConsumeQuotaOnCompletion(ProcessingCompletionOutcome.SUCCEEDED))
    }

    @Test
    fun s07_cancelledProcessing_doesNotConsumeQuota() {
        assertFalse(evaluator.shouldConsumeQuotaOnCompletion(ProcessingCompletionOutcome.CANCELLED))
    }

    @Test
    fun s08_plusZeroOfHundred_isAllowedWithHundredRemaining() {
        val decision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(used = 0),
                documentHash = "doc-1",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(decision is QuotaDecision.Allowed)
        val allowed = decision as QuotaDecision.Allowed
        assertEquals(PlanTier.PLUS, allowed.effectivePlan)
        assertEquals(100, allowed.remainingDocuments)
        assertTrue(allowed.willConsumeQuota)
        assertTrue(allowed.requiresServerConfirmation)
    }

    @Test
    fun s09_plusNinetyNineOfHundred_isAllowedWithOneRemaining() {
        val decision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(used = 99),
                documentHash = "doc-100",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(decision is QuotaDecision.Allowed)
        assertEquals(1, (decision as QuotaDecision.Allowed).remainingDocuments)
    }

    @Test
    fun s10_plusHundredOfHundred_reachesLimitWithResetTimestamp() {
        val decision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(used = 100),
                documentHash = "doc-101",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(decision is QuotaDecision.LimitReached)
        val limit = decision as QuotaDecision.LimitReached
        assertEquals(PlanTier.PLUS, limit.effectivePlan)
        assertEquals(100, limit.usedDocuments)
        assertEquals(100, limit.maxDocuments)
        assertEquals(periodEnd, limit.cycleResetAtMillis)
    }

    @Test
    fun s11_plusSameCycleSameHash_isAlreadyCounted() {
        val decision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(used = 40, cycleId = "cycle-2026-12"),
                documentHash = "doc-same",
                knownDocumentHashes = setOf("doc-same"),
                knownHashesCycleId = "cycle-2026-12",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(decision is QuotaDecision.AlreadyCounted)
        assertEquals(60, (decision as QuotaDecision.AlreadyCounted).remainingDocuments)
    }

    @Test
    fun s12_plusNewCycleSameHash_isCountedAsNewInNewCycle() {
        val decision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(used = 0, cycleId = "cycle-2027-01"),
                documentHash = "doc-same",
                knownDocumentHashes = setOf("doc-same"),
                knownHashesCycleId = "cycle-2026-12",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(decision is QuotaDecision.Allowed)
        val allowed = decision as QuotaDecision.Allowed
        assertEquals(100, allowed.remainingDocuments)
        assertTrue(allowed.willConsumeQuota)
    }

    @Test
    fun s13_pro_hasNoNumericDocumentQuota() {
        val decision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPro(),
                documentHash = "doc-500",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(decision is QuotaDecision.Allowed)
        val allowed = decision as QuotaDecision.Allowed
        assertEquals(PlanTier.PRO, allowed.effectivePlan)
        assertNull(allowed.remainingDocuments)
        assertFalse(allowed.willConsumeQuota)
        assertTrue(allowed.requiresServerConfirmation)
    }

    @Test
    fun s14_proTechnicalFairUseLimits_evaluatedSeparatelyFromDocumentQuota() {
        val concurrentBlocked = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPro(),
                documentHash = "doc-1",
                nowMillis = nowInsidePeriod,
                fairUseUsage = FairUseUsageSnapshot(activeConcurrentAnalyses = 1)
            )
        )
        assertTrue(concurrentBlocked is QuotaDecision.RateLimited)

        val minuteBlocked = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPro(),
                documentHash = "doc-2",
                nowMillis = nowInsidePeriod,
                fairUseUsage = FairUseUsageSnapshot(requestsInCurrentMinute = 5)
            )
        )
        assertTrue(minuteBlocked is QuotaDecision.RateLimited)

        val dailyBlocked = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPro(),
                documentHash = "doc-3",
                nowMillis = nowInsidePeriod,
                fairUseUsage = FairUseUsageSnapshot(operationsToday = 150)
            )
        )
        assertTrue(dailyBlocked is QuotaDecision.RateLimited)
    }

    @Test
    fun s15_expiredEntitlement_returnsEntitlementExpired() {
        val expiredByStatus = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(status = SubscriptionStatus.EXPIRED),
                documentHash = "doc-1",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(expiredByStatus is QuotaDecision.EntitlementExpired)

        val expiredByClock = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(status = SubscriptionStatus.ACTIVE, end = periodEnd),
                documentHash = "doc-1",
                nowMillis = periodEnd + 1_000L
            )
        )
        assertTrue(expiredByClock is QuotaDecision.EntitlementExpired)
    }

    @Test
    fun s16_cancelledSubscriptionWithinPaidPeriod_remainsAllowedUntilPeriodEnd() {
        val whileValid = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(status = SubscriptionStatus.CANCELLED, used = 10, end = periodEnd),
                documentHash = "doc-11",
                nowMillis = periodEnd - 1_000L
            )
        )
        assertTrue(whileValid is QuotaDecision.Allowed)

        val afterEnd = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(status = SubscriptionStatus.CANCELLED, used = 10, end = periodEnd),
                documentHash = "doc-12",
                nowMillis = periodEnd
            )
        )
        assertTrue(afterEnd is QuotaDecision.EntitlementExpired)
    }

    @Test
    fun s17_gracePeriod_allowsDuringWindowAndExpiresAfterEnd() {
        val inGrace = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPro(status = SubscriptionStatus.GRACE_PERIOD, end = periodEnd),
                documentHash = "doc-grace",
                nowMillis = periodEnd - 500L
            )
        )
        assertTrue(inGrace is QuotaDecision.Allowed)

        val pastGrace = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPro(status = SubscriptionStatus.GRACE_PERIOD, end = periodEnd),
                documentHash = "doc-grace-2",
                nowMillis = periodEnd + 500L
            )
        )
        assertTrue(pastGrace is QuotaDecision.EntitlementExpired)
    }

    @Test
    fun s18_onHoldAndPaused_returnTemporarilyUnavailable() {
        val onHold = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(status = SubscriptionStatus.ON_HOLD),
                documentHash = "doc-1",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(onHold is QuotaDecision.TemporarilyUnavailable)
        assertEquals(SubscriptionStatus.ON_HOLD, (onHold as QuotaDecision.TemporarilyUnavailable).status)

        val paused = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(status = SubscriptionStatus.PAUSED),
                documentHash = "doc-2",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(paused is QuotaDecision.TemporarilyUnavailable)
        assertEquals(SubscriptionStatus.PAUSED, (paused as QuotaDecision.TemporarilyUnavailable).status)
    }

    @Test
    fun s19_revokedSubscription_returnsEntitlementExpired() {
        val revoked = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPro(status = SubscriptionStatus.REVOKED),
                documentHash = "doc-revoked",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(revoked is QuotaDecision.EntitlementExpired)
        assertEquals(SubscriptionStatus.REVOKED, (revoked as QuotaDecision.EntitlementExpired).status)
    }

    @Test
    fun s20_accountRequiredPlans_blockGuestForAccessAndPurchase() {
        val guestPlus = UserEntitlement(
            plan = PlanTier.PLUS,
            subscriptionStatus = SubscriptionStatus.ACTIVE,
            userId = null,
            source = EntitlementSource.SERVER_VERIFIED
        )
        val accessDecision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = guestPlus,
                documentHash = "doc-1",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(accessDecision is QuotaDecision.AccountRequired)

        val purchasePlus = evaluator.evaluatePurchaseEligibility(UserEntitlement.guestFree(), PlanTier.PLUS)
        val purchasePro = evaluator.evaluatePurchaseEligibility(UserEntitlement.guestFree(), PlanTier.PRO)
        val purchaseSignedIn = evaluator.evaluatePurchaseEligibility(
            UserEntitlement.signedInFree("uid-123"),
            PlanTier.PLUS
        )
        assertTrue(purchasePlus is QuotaDecision.AccountRequired)
        assertTrue(purchasePro is QuotaDecision.AccountRequired)
        assertTrue(purchaseSignedIn is QuotaDecision.Allowed)
    }

    @Test
    fun s21_guestFreeBehavior_worksWithoutAccount() {
        val guest = UserEntitlement.guestFree(freeUsedDocuments = 1)
        assertTrue(guest.isGuest)
        val decision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = guest,
                documentHash = "guest-doc-2",
                knownDocumentHashes = setOf("guest-doc-1"),
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(decision is QuotaDecision.Allowed)
        assertEquals(4, (decision as QuotaDecision.Allowed).remainingDocuments)
    }

    @Test
    fun s22_differentUidSwitch_isolatesEntitlementState() = runBlocking {
        var usedCount = 2
        val repo = LocalFreeEntitlementRepository(freeUsedCountProvider = { usedCount })

        val userA = repo.getCurrentEntitlement("uid-A")
        assertEquals("uid-A", userA.userId)
        assertEquals(PlanTier.FREE, userA.plan)
        assertEquals(2, userA.freeUsedDocuments)

        usedCount = 0
        val userB = repo.getCurrentEntitlement("uid-B")
        assertEquals("uid-B", userB.userId)
        assertEquals(PlanTier.FREE, userB.plan)
        assertEquals(0, userB.freeUsedDocuments)

        val guestState = repo.observeEntitlement(null).first() as EntitlementLoadState.Ready
        assertTrue(guestState.entitlement.isGuest)
        assertEquals(PlanTier.FREE, guestState.entitlement.plan)
    }

    @Test
    fun s23_previousUserCache_clearedOnUserSwitch() = runBlocking {
        val repo = LocalFreeEntitlementRepository(freeUsedCountProvider = { 3 })
        repo.getCurrentEntitlement("uid-old")
        val beforeClear = repo.observeEntitlement("uid-old").first() as EntitlementLoadState.Ready
        assertEquals(3, beforeClear.entitlement.freeUsedDocuments)

        repo.clearCachedEntitlementForUserSwitch("uid-old")
        val afterClear = repo.observeEntitlement("uid-old").first() as EntitlementLoadState.Ready
        assertEquals(0, afterClear.entitlement.freeUsedDocuments)
    }

    @Test
    fun s24_nullAndMissingEntitlementData_handledSafely() {
        val nullEntitlement = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = null,
                documentHash = "doc-1",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(nullEntitlement is QuotaDecision.TemporarilyUnavailable)

        val blankHash = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = UserEntitlement.guestFree(),
                documentHash = "   ",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(blankHash is QuotaDecision.InvalidRequest)
    }

    @Test
    fun s25_unknownEntitlementSource_isDeniedSafely() {
        val decision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = UserEntitlement.guestFree().copy(source = EntitlementSource.UNKNOWN),
                documentHash = "doc-1",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(decision is QuotaDecision.TemporarilyUnavailable)
    }

    @Test
    fun s26_cachedDisplayOnlyAndLocalFree_cannotGrantAuthoritativePaidAccess() {
        val cachedPlus = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(source = EntitlementSource.CACHED_DISPLAY_ONLY),
                documentHash = "doc-1",
                nowMillis = nowInsidePeriod,
                requireServerAuthoritativeForPaid = true
            )
        )
        assertTrue(cachedPlus is QuotaDecision.TemporarilyUnavailable)

        val spoofedLocalPro = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPro(source = EntitlementSource.LOCAL_FREE),
                documentHash = "doc-2",
                nowMillis = nowInsidePeriod,
                requireServerAuthoritativeForPaid = true
            )
        )
        assertTrue(spoofedLocalPro is QuotaDecision.TemporarilyUnavailable)
    }

    @Test
    fun s27_billingPeriodBoundaries_enforcedAccurately() {
        val beforeStart = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(start = periodStart, end = periodEnd),
                documentHash = "doc-1",
                nowMillis = periodStart - 1L
            )
        )
        assertTrue(beforeStart is QuotaDecision.TemporarilyUnavailable)

        val exactStart = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(start = periodStart, end = periodEnd),
                documentHash = "doc-1",
                nowMillis = periodStart
            )
        )
        assertTrue(exactStart is QuotaDecision.Allowed)

        val exactEnd = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(start = periodStart, end = periodEnd),
                documentHash = "doc-1",
                nowMillis = periodEnd
            )
        )
        assertTrue(exactEnd is QuotaDecision.EntitlementExpired)

        val invertedPeriod = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(start = periodEnd, end = periodStart),
                documentHash = "doc-1",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(invertedPeriod is QuotaDecision.InvalidRequest)
    }

    @Test
    fun s28_duplicateOperationId_isIdempotentAlreadyCounted() {
        val decision = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(used = 100),
                documentHash = "brand-new-hash",
                operationId = "op-req-42",
                completedOperationIds = setOf("OP-REQ-42"),
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(decision is QuotaDecision.AlreadyCounted)
    }

    @Test
    fun s29_invalidUsageCountsAndTimestamps_rejectedSafely() {
        val negFree = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = UserEntitlement(plan = PlanTier.FREE, freeUsedDocuments = -1),
                documentHash = "doc-1",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(negFree is QuotaDecision.InvalidRequest)

        val negPlus = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = serverVerifiedPlus(used = -5),
                documentHash = "doc-1",
                nowMillis = nowInsidePeriod
            )
        )
        assertTrue(negPlus is QuotaDecision.InvalidRequest)

        val negTime = evaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = UserEntitlement.guestFree(),
                documentHash = "doc-1",
                nowMillis = -10L
            )
        )
        assertTrue(negTime is QuotaDecision.InvalidRequest)
    }

    @Test
    fun s30_legacyFreePremiumCompatibility_andCatalogDefinitions() {
        assertEquals(5, FREE_PLAN_DOCUMENT_LIMIT)
        assertEquals(PlanTier.FREE, SubscriptionTier.FREE.toPlanTier())
        assertEquals(PlanTier.PLUS, SubscriptionTier.PREMIUM.toPlanTier())
        assertEquals(SubscriptionTier.FREE, PlanTier.FREE.toLegacySubscriptionTier())
        assertEquals(SubscriptionTier.PREMIUM, PlanTier.PLUS.toLegacySubscriptionTier())
        assertEquals(SubscriptionTier.PREMIUM, PlanTier.PRO.toLegacySubscriptionTier())
        assertEquals(SubscriptionTier.FREE, FreeOnlyEntitlementProvider.currentTier())

        assertEquals(PlanTier.PLUS, SubscriptionCatalog.tierForProductId("anla_plus"))
        assertEquals(PlanTier.PRO, SubscriptionCatalog.tierForProductId("anla_pro"))
        assertNull(SubscriptionCatalog.tierForProductId("unknown_sku"))
        assertEquals("39,99 TL/ay", SubscriptionCatalog.plusPlan.plannedMonthlyPriceLabelTry)
        assertEquals("79,99 TL/ay", SubscriptionCatalog.proPlan.plannedMonthlyPriceLabelTry)
        assertNotNull(SubscriptionCatalog.definitionFor(PlanTier.PRO))
    }

    @Test
    fun s31_userEntitlementPrivacyInvariant_hasNoSensitiveFields() {
        val fieldNames = UserEntitlement::class.java.declaredFields.map { it.name.lowercase() }
        val forbidden = listOf("purchasetoken", "token", "apikey", "password", "secret", "email")
        forbidden.forEach { bad ->
            assertFalse(
                "UserEntitlement hassas alan içermemeli: $bad (alanlar: $fieldNames)",
                fieldNames.any { it.contains(bad) }
            )
        }
    }
}
