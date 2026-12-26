package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionCatalog
import com.nasrii0133.anla.subscription.SubscriptionStatus

/**
 * ANLA Cloud Functions v2 callable (`getQuotaStatusGateway`, `analyzeDocumentGateway`)
 * istek/yanıt veri sözleşmesi dönüştürücüsü.
 *
 * Güvenlik kuralları:
 * - İstek gövdesine hiçbir zaman yetki, plan, premium, kota veya UID sahteciliği alanı eklenmez.
 * - Sunucu `SERVER_VERIFIED` olarak dönmedikçe istemci tarafında ücretli (PLUS/PRO) yetki üretilmez.
 * - Eksik veya bozuk sunucu yanıtlarında uygulama çökmeden fail-closed hata döner.
 */
object GatewayCallableMapper {

    const val CALLABLE_GET_QUOTA_STATUS: String = "getQuotaStatusGateway"
    const val CALLABLE_ANALYZE_DOCUMENT: String = "analyzeDocumentGateway"

    private const val STATUS_COMPLETED: String = "COMPLETED"
    private const val NEAR_DAILY_LIMIT_RATIO: Double = 0.8

    fun toCallableRequestMap(request: SecureAnalysisRequest): Map<String, Any> {
        val payload = LinkedHashMap<String, Any>()
        payload["operationId"] = request.operationId.value
        payload["operationType"] = request.operationType.name
        payload["text"] = request.text
        request.secondaryText?.takeIf { it.isNotBlank() }?.let {
            payload["secondaryText"] = it
        }
        request.question?.takeIf { it.isNotBlank() }?.let {
            payload["question"] = it
        }
        request.clientDocumentHash?.trim()?.takeIf { it.isNotEmpty() }?.let {
            payload["clientDocumentHash"] = it
        }
        request.locale.trim().takeIf { it.isNotEmpty() }?.let {
            payload["locale"] = it
        }
        request.documentGroupId?.trim()?.takeIf { it.isNotEmpty() }?.let {
            payload["documentGroupId"] = it
        }
        request.chunkIndex?.let { payload["chunkIndex"] = it }
        request.totalChunks?.let { payload["totalChunks"] = it }
        request.isFinalSynthesis?.let { payload["isFinalSynthesis"] = it }
        return payload
    }

    fun parseQuotaSnapshot(raw: Any?): RemoteQuotaSnapshot? {
        val map = asStringMap(raw) ?: return null
        val uid = map.readNonBlankString("uid") ?: return null

        val rawSource = parseEntitlementSource(map.readNonBlankString("entitlementSource"))
        val rawPlan = parsePlanTier(map.readNonBlankString("planTier"))
        val rawStatus = parseSubscriptionStatus(map.readNonBlankString("subscriptionStatus"))

        // İstemci tarafında sahte premium üretmeyi engelle: yalnızca SERVER_VERIFIED ücretli plan taşır.
        val safePlan = if (rawSource == EntitlementSource.SERVER_VERIFIED && rawPlan.isPaidTier) {
            rawPlan
        } else {
            PlanTier.FREE
        }
        val safeStatus = if (safePlan.isPaidTier) rawStatus else SubscriptionStatus.NONE

        val freeLimit = map.readInt("freeUniqueDocumentLimit", SubscriptionCatalog.FREE_DOCUMENT_LIMIT)
            .coerceAtLeast(1)
        val consumed = map.readInt("consumedUniqueDocuments", 0).coerceAtLeast(0)
        val defaultRemaining = (freeLimit - consumed).coerceAtLeast(0)
        val remaining = map.readInt("remainingUniqueDocuments", defaultRemaining)
            .coerceIn(0, freeLimit)

        val dailyReqCount = map.readInt("dailyRequestCount", 0).coerceAtLeast(0)
        val dailyReqLimit = map.readInt("dailyRequestLimit", 20).coerceAtLeast(0)
        val dailyTokCount = map.readInt("dailyTokenCount", 0).coerceAtLeast(0)
        val dailyTokLimit = map.readInt("dailyTokenLimit", 100_000).coerceAtLeast(0)
        val aiEnabled = map.readBoolean("aiEnabled", defaultValue = false)
        val verifiedAtMs = map.readLongOrNull("verifiedAtMs")

        val quotaStatus = deriveQuotaStatus(
            aiEnabled = aiEnabled,
            plan = safePlan,
            remainingFreeDocs = remaining,
            dailyRequestCount = dailyReqCount,
            dailyRequestLimit = dailyReqLimit,
            dailyTokenCount = dailyTokCount,
            dailyTokenLimit = dailyTokLimit
        )
        val costStatus = deriveCostLimitStatus(
            aiEnabled = aiEnabled,
            dailyRequestCount = dailyReqCount,
            dailyRequestLimit = dailyReqLimit,
            dailyTokenCount = dailyTokCount,
            dailyTokenLimit = dailyTokLimit
        )

        return RemoteQuotaSnapshot(
            userId = uid,
            plan = safePlan,
            freeUniqueDocumentLimit = freeLimit,
            consumedUniqueDocuments = consumed,
            remainingUniqueDocuments = remaining,
            dailyRequestCount = dailyReqCount,
            dailyRequestLimit = dailyReqLimit,
            dailyTokenCount = dailyTokCount,
            dailyTokenLimit = dailyTokLimit,
            quotaStatus = quotaStatus,
            costLimitStatus = costStatus,
            aiEnabled = aiEnabled,
            verifiedAtMillis = verifiedAtMs,
            entitlement = RemoteEntitlementSnapshot(
                userId = uid,
                plan = safePlan,
                status = safeStatus,
                source = rawSource,
                verifiedAtMillis = verifiedAtMs
            )
        )
    }

    fun parseAnalysisResult(
        expectedOperationId: OperationId,
        raw: Any?
    ): SecureAnalysisResult {
        val map = asStringMap(raw) ?: return invalidServerResponse(
            expectedOperationId,
            "Sunucudan geçersiz analiz yanıtı alındı."
        )

        val status = map.readNonBlankString("status")
        if (status != STATUS_COMPLETED) {
            return invalidServerResponse(
                expectedOperationId,
                "Sunucu analiz işlemi tamamlanmadı."
            )
        }

        val responseOpIdRaw = map.readNonBlankString("operationId")
        val resolvedOpId = if (responseOpIdRaw != null && OperationId.isValid(responseOpIdRaw)) {
            OperationId(responseOpIdRaw)
        } else {
            expectedOperationId
        }

        val structuredJson = map.readNonBlankString("structuredJson")
            ?: return invalidServerResponse(
                resolvedOpId,
                "Sunucu analiz yanıtı boş döndü."
            )
        val documentFingerprint = map.readNonBlankString("documentFingerprint")
            ?: return invalidServerResponse(
                resolvedOpId,
                "Sunucu belge parmak izi doğrulaması eksik."
            )
        val provider = map.readNonBlankString("provider") ?: "SERVER_GATEWAY"
        val model = map.readNonBlankString("model") ?: "unknown"
        val reused = map.readBoolean("reusedExistingResult", defaultValue = false)

        val quotaSnapshot = parseQuotaSnapshot(map["quotaSnapshot"])
            ?: return invalidServerResponse(
                resolvedOpId,
                "Sunucu kota bilgisi yanıtı doğrulanamadı."
            )

        val usage = parseUsageMetadata(map["usage"])

        return SecureAnalysisResult.Success(
            operationId = resolvedOpId,
            structuredJson = structuredJson,
            documentFingerprint = documentFingerprint,
            provider = provider,
            model = model,
            reusedExistingResult = reused,
            usage = usage,
            quotaSnapshot = quotaSnapshot
        )
    }

    private fun parseUsageMetadata(raw: Any?): GatewayTokenUsage {
        val map = asStringMap(raw) ?: return GatewayTokenUsage()
        val prompt = map.readInt("promptTokenCount", 0).coerceAtLeast(0)
        val output = map.readInt("candidatesTokenCount", 0).coerceAtLeast(0)
        val thinking = map.readInt("thoughtsTokenCount", 0).coerceAtLeast(0)
        val computedTotal = prompt + output + thinking
        val total = map.readInt("totalTokenCount", computedTotal).coerceAtLeast(computedTotal)
        return GatewayTokenUsage(
            promptTokens = prompt,
            outputTokens = output,
            thinkingTokens = thinking,
            totalTokens = total
        )
    }

    private fun deriveQuotaStatus(
        aiEnabled: Boolean,
        plan: PlanTier,
        remainingFreeDocs: Int,
        dailyRequestCount: Int,
        dailyRequestLimit: Int,
        dailyTokenCount: Int,
        dailyTokenLimit: Int
    ): ServerQuotaStatus = when {
        !aiEnabled -> ServerQuotaStatus.KILL_SWITCH_ACTIVE
        plan == PlanTier.FREE && remainingFreeDocs <= 0 -> ServerQuotaStatus.EXHAUSTED
        dailyRequestLimit > 0 && dailyRequestCount >= dailyRequestLimit -> ServerQuotaStatus.RATE_LIMITED
        dailyTokenLimit > 0 && dailyTokenCount >= dailyTokenLimit -> ServerQuotaStatus.TOKEN_BUDGET_EXCEEDED
        else -> ServerQuotaStatus.ACTIVE
    }

    private fun deriveCostLimitStatus(
        aiEnabled: Boolean,
        dailyRequestCount: Int,
        dailyRequestLimit: Int,
        dailyTokenCount: Int,
        dailyTokenLimit: Int
    ): CostLimitStatus = when {
        !aiEnabled -> CostLimitStatus.KILL_SWITCH_ACTIVE
        dailyRequestLimit > 0 && dailyRequestCount >= dailyRequestLimit -> CostLimitStatus.DAILY_REQUEST_LIMIT_REACHED
        dailyTokenLimit > 0 && dailyTokenCount >= dailyTokenLimit -> CostLimitStatus.DAILY_TOKEN_LIMIT_REACHED
        (dailyRequestLimit > 0 && dailyRequestCount >= (dailyRequestLimit * NEAR_DAILY_LIMIT_RATIO).toInt()) ||
            (dailyTokenLimit > 0 && dailyTokenCount >= (dailyTokenLimit * NEAR_DAILY_LIMIT_RATIO).toInt()) ->
            CostLimitStatus.NEAR_DAILY_LIMIT
        else -> CostLimitStatus.WITHIN_BUDGET
    }

    private fun invalidServerResponse(
        operationId: OperationId,
        userMessage: String
    ): SecureAnalysisResult.Failure = SecureAnalysisResult.Failure(
        operationId = operationId,
        error = GatewayError(
            category = GatewayErrorCategory.PROVIDER_UNAVAILABLE,
            userMessage = userMessage,
            retryable = false
        )
    )

    private fun parsePlanTier(raw: String?): PlanTier = when (raw?.uppercase()) {
        "PLUS" -> PlanTier.PLUS
        "PRO" -> PlanTier.PRO
        else -> PlanTier.FREE
    }

    private fun parseSubscriptionStatus(raw: String?): SubscriptionStatus = when (raw?.uppercase()) {
        "ACTIVE" -> SubscriptionStatus.ACTIVE
        "GRACE_PERIOD" -> SubscriptionStatus.GRACE_PERIOD
        "ON_HOLD" -> SubscriptionStatus.ON_HOLD
        "PAUSED" -> SubscriptionStatus.PAUSED
        "CANCELLED" -> SubscriptionStatus.CANCELLED
        "EXPIRED" -> SubscriptionStatus.EXPIRED
        "REVOKED" -> SubscriptionStatus.REVOKED
        else -> SubscriptionStatus.NONE
    }

    private fun parseEntitlementSource(raw: String?): EntitlementSource = when (raw?.uppercase()) {
        "SERVER_VERIFIED" -> EntitlementSource.SERVER_VERIFIED
        "LOCAL_FREE" -> EntitlementSource.LOCAL_FREE
        "CACHED_DISPLAY_ONLY" -> EntitlementSource.CACHED_DISPLAY_ONLY
        else -> EntitlementSource.UNKNOWN
    }

    private fun asStringMap(raw: Any?): Map<String, Any?>? {
        if (raw !is Map<*, *>) return null
        val out = LinkedHashMap<String, Any?>(raw.size)
        for ((k, v) in raw) {
            if (k is String) {
                out[k] = v
            }
        }
        return out
    }

    private fun Map<String, Any?>.readNonBlankString(key: String): String? {
        val value = this[key] as? String ?: return null
        return value.trim().takeIf { it.isNotEmpty() }
    }

    private fun Map<String, Any?>.readInt(key: String, defaultValue: Int): Int {
        return when (val v = this[key]) {
            is Number -> v.toInt()
            else -> defaultValue
        }
    }

    private fun Map<String, Any?>.readLongOrNull(key: String): Long? {
        return when (val v = this[key]) {
            is Number -> v.toLong()
            else -> null
        }
    }

    private fun Map<String, Any?>.readBoolean(key: String, defaultValue: Boolean): Boolean {
        return when (val v = this[key]) {
            is Boolean -> v
            else -> defaultValue
        }
    }
}
