package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.quota.DocumentFeatureRight
import com.nasrii0133.anla.quota.DocumentFeatureType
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
    const val CALLABLE_REGISTER_DOCUMENT_SCAN: String = "registerDocumentScanGateway"
    const val CALLABLE_CONSUME_DOCUMENT_FEATURE: String = "consumeDocumentFeatureGateway"
    const val CALLABLE_VERIFY_GOOGLE_PLAY_PURCHASE: String = "verifyGooglePlayPurchaseGateway"
    const val CALLABLE_DELETE_ACCOUNT: String = "deleteAccountGateway"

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
        request.secondaryClientDocumentHash?.trim()?.takeIf { it.isNotEmpty() }?.let {
            payload["secondaryClientDocumentHash"] = it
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
        request.pageCount?.takeIf { it > 0 }?.let { payload["pageCount"] = it }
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
        val validUntilMs = map.readLongOrNull("validUntilMs")
        val autoRenewing = map.readBoolean("autoRenewing", defaultValue = false)
        val productId = map.readNonBlankString("productId")
        val plusLimit = map.readInt("plusMonthlyDocumentLimit", SubscriptionCatalog.PLUS_MONTHLY_DOCUMENT_LIMIT)
            .coerceAtLeast(1)
        val plusUsed = map.readInt("plusCycleUsedDocuments", 0).coerceAtLeast(0)
        val currentCycleId = map.readNonBlankString("currentCycleId")
        val entitlementRevision = map.readLongOrNull("entitlementRevision") ?: 0L
        val policyVersion = map.readInt("policyVersion", 1)
        val defaultMaxPages = SubscriptionCatalog.maxPagesFor(safePlan)
        val maxPagesPerDocument = map.readInt("maxPagesPerDocument", defaultMaxPages)
            .coerceIn(1, SubscriptionCatalog.PRO_MAX_PAGES_PER_DOCUMENT)
        val emailVerificationRequired = map.readBoolean("emailVerificationRequired", defaultValue = false)
        val knownFingerprints = parseStringSet(map["knownDocumentFingerprints"])
        val docFeatureRights = parseDocumentFeatureRightsByDoc(map["documentFeatureRights"])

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
            policyVersion = policyVersion,
            maxPagesPerDocument = maxPagesPerDocument,
            emailVerificationRequired = emailVerificationRequired,
            knownDocumentFingerprints = knownFingerprints,
            documentFeatureRights = docFeatureRights,
            entitlement = RemoteEntitlementSnapshot(
                userId = uid,
                plan = safePlan,
                status = safeStatus,
                source = rawSource,
                verifiedAtMillis = verifiedAtMs,
                validUntilMillis = validUntilMs,
                autoRenewing = autoRenewing,
                productId = productId ?: safePlan.googlePlayProductId,
                plusMonthlyDocumentLimit = plusLimit,
                plusCycleUsedDocuments = plusUsed,
                currentCycleId = currentCycleId,
                revision = entitlementRevision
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

    fun toRegisterDocumentScanMap(request: RegisterDocumentScanRequest): Map<String, Any> {
        val payload = LinkedHashMap<String, Any>()
        payload["operationId"] = request.operationId.value
        payload["documentFingerprint"] = request.documentFingerprint.trim().lowercase()
        request.sourceFileHash?.trim()?.lowercase()?.takeIf { it.length == 64 }?.let {
            payload["sourceFileHash"] = it
        }
        payload["extractionFeature"] = request.extractionFeature.serverKey
        request.pageCount?.takeIf { it > 0 }?.let { payload["pageCount"] = it }
        return payload
    }

    fun parseRegisterDocumentScanResult(
        expectedOperationId: OperationId,
        raw: Any?
    ): RegisterDocumentScanResult {
        val map = asStringMap(raw) ?: return RegisterDocumentScanResult.Failure(
            operationId = expectedOperationId,
            error = GatewayError(
                category = GatewayErrorCategory.PROVIDER_UNAVAILABLE,
                userMessage = "Sunucu belge tarama yanıtı doğrulanamadı.",
                retryable = false
            )
        )
        val status = map.readNonBlankString("status")
        val docFp = map.readNonBlankString("documentFingerprint")
        val quotaSnapshot = parseQuotaSnapshot(map["quotaSnapshot"])
        if (status == null || docFp == null || quotaSnapshot == null) {
            return RegisterDocumentScanResult.Failure(
                operationId = expectedOperationId,
                error = GatewayError(
                    category = GatewayErrorCategory.PROVIDER_UNAVAILABLE,
                    userMessage = "Sunucu belge tarama yanıtı eksik.",
                    retryable = false
                )
            )
        }
        val rights = parseFeatureRightsMap(map["featureRights"])
        return when (status) {
            "CONSUMED" -> RegisterDocumentScanResult.Consumed(
                operationId = expectedOperationId,
                documentFingerprint = docFp,
                featureRights = rights,
                quotaSnapshot = quotaSnapshot
            )

            "ALREADY_COUNTED" -> RegisterDocumentScanResult.AlreadyCounted(
                operationId = expectedOperationId,
                documentFingerprint = docFp,
                featureRights = rights,
                quotaSnapshot = quotaSnapshot
            )

            else -> RegisterDocumentScanResult.Failure(
                operationId = expectedOperationId,
                error = GatewayError(
                    category = GatewayErrorCategory.PROVIDER_UNAVAILABLE,
                    userMessage = "Bilinmeyen sunucu tarama durumu.",
                    retryable = false
                )
            )
        }
    }

    fun toConsumeDocumentFeatureMap(request: ConsumeDocumentFeatureRequest): Map<String, Any> {
        return linkedMapOf(
            "operationId" to request.operationId.value,
            "documentFingerprint" to request.documentFingerprint.trim().lowercase(),
            "featureKey" to request.feature.serverKey
        )
    }

    fun parseConsumeDocumentFeatureResult(
        expectedOperationId: OperationId,
        expectedFeature: DocumentFeatureType,
        raw: Any?
    ): ConsumeDocumentFeatureResult {
        val map = asStringMap(raw) ?: return ConsumeDocumentFeatureResult.Failure(
            operationId = expectedOperationId,
            error = GatewayError(
                category = GatewayErrorCategory.PROVIDER_UNAVAILABLE,
                userMessage = "Sunucu özellik hakkı yanıtı doğrulanamadı.",
                retryable = false
            )
        )
        val status = map.readNonBlankString("status")
        val docFp = map.readNonBlankString("documentFingerprint")
        val quotaSnapshot = parseQuotaSnapshot(map["quotaSnapshot"])
        if (status == null || docFp == null || quotaSnapshot == null) {
            return ConsumeDocumentFeatureResult.Failure(
                operationId = expectedOperationId,
                error = GatewayError(
                    category = GatewayErrorCategory.PROVIDER_UNAVAILABLE,
                    userMessage = "Sunucu özellik hakkı yanıtı eksik.",
                    retryable = false
                )
            )
        }
        val rights = parseFeatureRightsMap(map["featureRights"])
        return when (status) {
            "CONSUMED" -> ConsumeDocumentFeatureResult.Consumed(
                operationId = expectedOperationId,
                documentFingerprint = docFp,
                feature = expectedFeature,
                featureRights = rights,
                quotaSnapshot = quotaSnapshot
            )

            "ALREADY_USED" -> ConsumeDocumentFeatureResult.AlreadyUsed(
                operationId = expectedOperationId,
                documentFingerprint = docFp,
                feature = expectedFeature,
                featureRights = rights,
                quotaSnapshot = quotaSnapshot
            )

            else -> ConsumeDocumentFeatureResult.Failure(
                operationId = expectedOperationId,
                error = GatewayError(
                    category = GatewayErrorCategory.PROVIDER_UNAVAILABLE,
                    userMessage = "Bilinmeyen özellik hakkı durumu.",
                    retryable = false
                )
            )
        }
    }

    fun toVerifyGooglePlayPurchaseMap(request: VerifyGooglePlayPurchaseRequest): Map<String, Any> {
        val payload = LinkedHashMap<String, Any>()
        payload["operationId"] = request.operationId.value
        payload["packageName"] = request.packageName.trim()
        payload["productId"] = request.productId.trim().lowercase()
        payload["purchaseToken"] = request.purchaseToken.trim()
        request.basePlanId?.trim()?.takeIf { it.isNotEmpty() }?.let {
            payload["basePlanId"] = it
        }
        request.orderId?.trim()?.takeIf { it.isNotEmpty() }?.let {
            payload["orderId"] = it
        }
        return payload
    }

    fun parseVerifyGooglePlayPurchaseResult(
        expectedOperationId: OperationId,
        raw: Any?
    ): VerifyGooglePlayPurchaseResult {
        val map = asStringMap(raw) ?: return VerifyGooglePlayPurchaseResult.Failure(
            operationId = expectedOperationId,
            error = GatewayError(
                category = GatewayErrorCategory.BILLING_VERIFICATION_FAILED,
                userMessage = "Sunucu satın alma doğrulama yanıtı okunamadı.",
                retryable = false
            )
        )
        val statusRaw = map.readNonBlankString("verificationStatus")?.uppercase()
        val quotaSnapshot = parseQuotaSnapshot(map["quotaSnapshot"])
        if (statusRaw == null || quotaSnapshot == null) {
            return VerifyGooglePlayPurchaseResult.Failure(
                operationId = expectedOperationId,
                error = GatewayError(
                    category = GatewayErrorCategory.BILLING_VERIFICATION_FAILED,
                    userMessage = "Sunucu abonelik doğrulama yanıtı eksik.",
                    retryable = false
                )
            )
        }

        val responseOpIdRaw = map.readNonBlankString("operationId")
        val resolvedOpId = if (responseOpIdRaw != null && OperationId.isValid(responseOpIdRaw)) {
            OperationId(responseOpIdRaw)
        } else {
            expectedOperationId
        }
        val productId = map.readNonBlankString("productId")
        val userMessage = map.readNonBlankString("userMessage")
            ?: "Abonelik durumunuz sunucu tarafından güncellendi."

        if (statusRaw == "PENDING") {
            return VerifyGooglePlayPurchaseResult.Pending(
                operationId = resolvedOpId,
                productId = productId,
                userMessage = userMessage,
                quotaSnapshot = quotaSnapshot
            )
        }

        if (statusRaw == "INVALID") {
            return VerifyGooglePlayPurchaseResult.Failure(
                operationId = resolvedOpId,
                error = GatewayError(
                    category = GatewayErrorCategory.BILLING_VERIFICATION_FAILED,
                    userMessage = userMessage,
                    retryable = false
                )
            )
        }

        val effectivePlan = if (quotaSnapshot.entitlement.isAuthoritative) {
            parsePlanTier(map.readNonBlankString("effectivePlan"))
        } else {
            PlanTier.FREE
        }
        val subscriptionStatus = parseSubscriptionStatus(statusRaw)
        val validUntilMillis = map.readLongOrNull("validUntilMs")
        val autoRenewing = map.readBoolean("autoRenewing", defaultValue = false)
        val acknowledgedByServer = map.readBoolean("acknowledgedByServer", defaultValue = false)
        val reusedExisting = map.readBoolean("reusedExistingVerification", defaultValue = false)

        return VerifyGooglePlayPurchaseResult.Verified(
            operationId = resolvedOpId,
            effectivePlan = effectivePlan,
            subscriptionStatus = subscriptionStatus,
            productId = productId,
            validUntilMillis = validUntilMillis,
            autoRenewing = autoRenewing,
            acknowledgedByServer = acknowledgedByServer,
            reusedExistingVerification = reusedExisting,
            userMessage = userMessage,
            quotaSnapshot = quotaSnapshot
        )
    }

    private fun parseStringSet(raw: Any?): Set<String> {
        val list = raw as? List<*> ?: return emptySet()
        return list.mapNotNull { (it as? String)?.trim()?.lowercase()?.takeIf { s -> s.isNotEmpty() } }.toSet()
    }

    private fun parseDocumentFeatureRightsByDoc(
        raw: Any?
    ): Map<String, Map<DocumentFeatureType, DocumentFeatureRight>> {
        val outer = asStringMap(raw) ?: return emptyMap()
        val result = LinkedHashMap<String, Map<DocumentFeatureType, DocumentFeatureRight>>()
        for ((docIdRaw, value) in outer) {
            val docId = docIdRaw.trim().lowercase().takeIf { it.isNotEmpty() } ?: continue
            result[docId] = parseFeatureRightsMap(value)
        }
        return result
    }

    private fun parseFeatureRightsMap(raw: Any?): Map<DocumentFeatureType, DocumentFeatureRight> {
        val map = asStringMap(raw) ?: return emptyMap()
        val out = LinkedHashMap<DocumentFeatureType, DocumentFeatureRight>()
        for ((key, entry) in map) {
            val feature = DocumentFeatureType.fromServerKey(key) ?: continue
            val entryMap = asStringMap(entry) ?: continue
            val limit = entryMap.readInt("limit", DocumentFeatureType.DEFAULT_LIMIT_PER_DOCUMENT)
                .coerceAtLeast(1)
            val used = entryMap.readInt("used", 0).coerceIn(0, limit)
            val lastUsed = entryMap.readLongOrNull("lastUsedAtMs")
            out[feature] = DocumentFeatureRight(
                feature = feature,
                limit = limit,
                used = used,
                lastUsedAtMillis = lastUsed
            )
        }
        return out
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

    fun parseDeleteAccountResult(raw: Any?): DeleteAccountGatewayResult {
        val map = asStringMap(raw) ?: return DeleteAccountGatewayResult.Failure(
            GatewayError(
                category = GatewayErrorCategory.PROVIDER_UNAVAILABLE,
                userMessage = "Hesap silme sunucu yanıtı doğrulanamadı.",
                retryable = false
            )
        )
        val status = map.readNonBlankString("status")
        if (status != "DELETED") {
            return DeleteAccountGatewayResult.Failure(
                GatewayError(
                    category = GatewayErrorCategory.PROVIDER_UNAVAILABLE,
                    userMessage = "Hesap silme işlemi sunucuda tamamlanamadı.",
                    retryable = false
                )
            )
        }
        return DeleteAccountGatewayResult.Success(
            deletedPersonalData = map.readBoolean("deletedPersonalData", defaultValue = true),
            quotaHistoryPreservedForAntiAbuse = map.readBoolean(
                "quotaHistoryPreservedForAntiAbuse",
                defaultValue = true
            ),
            hadActiveGooglePlaySubscription = map.readBoolean(
                "hadActiveGooglePlaySubscription",
                defaultValue = false
            ),
            deletedAtMillis = map.readLongOrNull("deletedAtMs")
        )
    }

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
