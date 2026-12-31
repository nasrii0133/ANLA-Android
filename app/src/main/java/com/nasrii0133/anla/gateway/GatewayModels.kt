package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.quota.DocumentFeatureRight
import com.nasrii0133.anla.quota.DocumentFeatureType
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionCatalog
import com.nasrii0133.anla.subscription.SubscriptionStatus
import java.util.UUID

/**
 * Sunucu tarafı idempotency ve çift Gemini çağrısını önleme anahtarı.
 * Her kullanıcı tetiklemesi için benzersiz üretilir; güvenli tekrarlarda korunur.
 */
data class OperationId(val value: String) {
    init {
        require(isValid(value)) {
            "Geçersiz OperationId biçimi: en az 12, en fazla 128 alfanümerik/_/- karakter olmalıdır."
        }
    }

    companion object {
        private val VALID_REGEX = Regex("^[A-Za-z0-9_-]{12,128}$")

        fun isValid(raw: String?): Boolean {
            if (raw.isNullOrBlank()) return false
            return VALID_REGEX.matches(raw.trim())
        }

        fun generate(prefix: String = "anla"): OperationId {
            val cleanPrefix = prefix.replace(Regex("[^A-Za-z0-9_-]"), "").take(12).ifEmpty { "anla" }
            val token = UUID.randomUUID().toString().replace("-", "")
            return OperationId("${cleanPrefix}_$token")
        }
    }
}

enum class GatewayOperationType {
    DOCUMENT_ANALYSIS,
    DOCUMENT_RAG,
    DOCUMENT_COMPARE
}

enum class ServerQuotaStatus {
    ACTIVE,
    EXHAUSTED,
    RATE_LIMITED,
    TOKEN_BUDGET_EXCEEDED,
    GLOBAL_LIMIT_EXCEEDED,
    KILL_SWITCH_ACTIVE,
    UNAVAILABLE
}

enum class CostLimitStatus {
    WITHIN_BUDGET,
    NEAR_DAILY_LIMIT,
    DAILY_REQUEST_LIMIT_REACHED,
    DAILY_TOKEN_LIMIT_REACHED,
    GLOBAL_LIMIT_REACHED,
    KILL_SWITCH_ACTIVE
}

enum class GatewayErrorCategory {
    UNAUTHENTICATED,
    ACCOUNT_DELETED,
    REQUIRES_RECENT_LOGIN,
    EMAIL_VERIFICATION_REQUIRED,
    APP_CHECK_FAILED,
    INVALID_REQUEST,
    PAGE_LIMIT_EXCEEDED,
    QUOTA_EXHAUSTED,
    FEATURE_RIGHT_EXHAUSTED,
    RATE_LIMITED,
    TOKEN_BUDGET_EXCEEDED,
    GLOBAL_LIMIT_EXCEEDED,
    KILL_SWITCH_ACTIVE,
    IDEMPOTENCY_CONFLICT,
    OPERATION_IN_PROGRESS,
    PURCHASE_TOKEN_OWNERSHIP_CONFLICT,
    BILLING_VERIFICATION_FAILED,
    BILLING_PROVIDER_UNCONFIGURED,
    PROVIDER_UNAVAILABLE,
    TIMEOUT,
    NETWORK_OFFLINE,
    SAFETY_BLOCKED,
    CANCELLED,
    UNKNOWN
}

data class GatewayError(
    val category: GatewayErrorCategory,
    val userMessage: String,
    val retryable: Boolean = false,
    val retryAfterSeconds: Int? = null,
    val isAmbiguousTimeout: Boolean = category == GatewayErrorCategory.TIMEOUT
)

data class GatewayTokenUsage(
    val promptTokens: Int = 0,
    val outputTokens: Int = 0,
    val thinkingTokens: Int = 0,
    val totalTokens: Int = promptTokens + outputTokens + thinkingTokens
)

data class RemoteEntitlementSnapshot(
    val userId: String?,
    val plan: PlanTier = PlanTier.FREE,
    val status: SubscriptionStatus = SubscriptionStatus.NONE,
    val source: EntitlementSource = EntitlementSource.UNKNOWN,
    val verifiedAtMillis: Long? = null,
    val validUntilMillis: Long? = null,
    val autoRenewing: Boolean = false,
    val productId: String? = null,
    val plusMonthlyDocumentLimit: Int = SubscriptionCatalog.PLUS_MONTHLY_DOCUMENT_LIMIT,
    val plusCycleUsedDocuments: Int = 0,
    val currentCycleId: String? = null,
    val revision: Long = 0L
) {
    val isAuthoritative: Boolean
        get() = source == EntitlementSource.SERVER_VERIFIED && !userId.isNullOrBlank()
}

data class RemoteQuotaSnapshot(
    val userId: String?,
    val plan: PlanTier = PlanTier.FREE,
    val freeUniqueDocumentLimit: Int = SubscriptionCatalog.FREE_DOCUMENT_LIMIT,
    val consumedUniqueDocuments: Int = 0,
    val remainingUniqueDocuments: Int = (freeUniqueDocumentLimit - consumedUniqueDocuments).coerceAtLeast(0),
    val dailyRequestCount: Int = 0,
    val dailyRequestLimit: Int = 20,
    val dailyTokenCount: Int = 0,
    val dailyTokenLimit: Int = 100_000,
    val quotaStatus: ServerQuotaStatus = ServerQuotaStatus.ACTIVE,
    val costLimitStatus: CostLimitStatus = CostLimitStatus.WITHIN_BUDGET,
    val aiEnabled: Boolean = true,
    val verifiedAtMillis: Long? = null,
    val policyVersion: Int = 2,
    val maxPagesPerDocument: Int = SubscriptionCatalog.maxPagesFor(plan),
    val emailVerificationRequired: Boolean = false,
    val knownDocumentFingerprints: Set<String> = emptySet(),
    val documentFeatureRights: Map<String, Map<DocumentFeatureType, DocumentFeatureRight>> = emptyMap(),
    val entitlement: RemoteEntitlementSnapshot = RemoteEntitlementSnapshot(
        userId = userId,
        plan = plan,
        status = SubscriptionStatus.NONE,
        source = if (userId.isNullOrBlank()) EntitlementSource.LOCAL_FREE else EntitlementSource.SERVER_VERIFIED,
        verifiedAtMillis = verifiedAtMillis
    )
) {
    val safeRemainingDocuments: Int
        get() = remainingUniqueDocuments.coerceIn(0, freeUniqueDocumentLimit.coerceAtLeast(0))
}

data class SecureAnalysisRequest(
    val operationId: OperationId,
    val operationType: GatewayOperationType,
    val text: String,
    val secondaryText: String? = null,
    val question: String? = null,
    val clientDocumentHash: String? = null,
    val secondaryClientDocumentHash: String? = null,
    val locale: String = "tr-TR",
    val documentGroupId: String? = null,
    val chunkIndex: Int? = null,
    val totalChunks: Int? = null,
    val isFinalSynthesis: Boolean? = null,
    val pageCount: Int? = null
)

sealed interface GatewayQuotaResult {
    data class Success(val snapshot: RemoteQuotaSnapshot) : GatewayQuotaResult
    data class Failure(val error: GatewayError) : GatewayQuotaResult
}

data class RegisterDocumentScanRequest(
    val operationId: OperationId,
    val documentFingerprint: String,
    val sourceFileHash: String? = null,
    val extractionFeature: DocumentFeatureType,
    val pageCount: Int? = null
)

sealed interface RegisterDocumentScanResult {
    data class Consumed(
        val operationId: OperationId,
        val documentFingerprint: String,
        val featureRights: Map<DocumentFeatureType, DocumentFeatureRight>,
        val quotaSnapshot: RemoteQuotaSnapshot
    ) : RegisterDocumentScanResult

    data class AlreadyCounted(
        val operationId: OperationId,
        val documentFingerprint: String,
        val featureRights: Map<DocumentFeatureType, DocumentFeatureRight>,
        val quotaSnapshot: RemoteQuotaSnapshot
    ) : RegisterDocumentScanResult

    data class QuotaExhausted(
        val operationId: OperationId,
        val error: GatewayError
    ) : RegisterDocumentScanResult

    data class Failure(
        val operationId: OperationId,
        val error: GatewayError
    ) : RegisterDocumentScanResult
}

/**
 * Sunucu yetkili hesap silme (`deleteAccountGateway`) sonucu.
 * Kişisel veriler ve Firebase Auth hesabı sunucuda silinirken, ücretsiz hak suistimalini
 * önleyen gizlilik korumalı kota kimlik defteri korunur.
 */
sealed interface DeleteAccountGatewayResult {
    data class Success(
        val deletedPersonalData: Boolean,
        val quotaHistoryPreservedForAntiAbuse: Boolean,
        val hadActiveGooglePlaySubscription: Boolean,
        val deletedAtMillis: Long?
    ) : DeleteAccountGatewayResult

    data class RequiresRecentLogin(val message: String) : DeleteAccountGatewayResult

    data class Failure(val error: GatewayError) : DeleteAccountGatewayResult
}

data class ConsumeDocumentFeatureRequest(
    val operationId: OperationId,
    val documentFingerprint: String,
    val feature: DocumentFeatureType
)

sealed interface ConsumeDocumentFeatureResult {
    data class Consumed(
        val operationId: OperationId,
        val documentFingerprint: String,
        val feature: DocumentFeatureType,
        val featureRights: Map<DocumentFeatureType, DocumentFeatureRight>,
        val quotaSnapshot: RemoteQuotaSnapshot
    ) : ConsumeDocumentFeatureResult

    data class AlreadyUsed(
        val operationId: OperationId,
        val documentFingerprint: String,
        val feature: DocumentFeatureType,
        val featureRights: Map<DocumentFeatureType, DocumentFeatureRight>,
        val quotaSnapshot: RemoteQuotaSnapshot
    ) : ConsumeDocumentFeatureResult

    data class Failure(
        val operationId: OperationId,
        val error: GatewayError
    ) : ConsumeDocumentFeatureResult
}

/**
 * FAZ 6 — Google Play satın alma belirtecini sunucu tarafında (Google Play Developer API)
 * doğrulamak için istek sözleşmesi.
 *
 * Güvenlik kuralı: [purchaseToken] asla toString() çıktısında veya loglarda açığa çıkarılmaz.
 */
data class VerifyGooglePlayPurchaseRequest(
    val operationId: OperationId,
    val packageName: String,
    val productId: String,
    val purchaseToken: String,
    val basePlanId: String? = null,
    val orderId: String? = null
) {
    override fun toString(): String {
        return "VerifyGooglePlayPurchaseRequest(operationId=${operationId.value}, packageName=$packageName, productId=$productId, purchaseToken=<REDACTED>, basePlanId=$basePlanId)"
    }
}

sealed interface VerifyGooglePlayPurchaseResult {
    data class Verified(
        val operationId: OperationId,
        val effectivePlan: PlanTier,
        val subscriptionStatus: SubscriptionStatus,
        val productId: String?,
        val validUntilMillis: Long?,
        val autoRenewing: Boolean,
        val acknowledgedByServer: Boolean,
        val reusedExistingVerification: Boolean,
        val userMessage: String,
        val quotaSnapshot: RemoteQuotaSnapshot
    ) : VerifyGooglePlayPurchaseResult

    data class Pending(
        val operationId: OperationId,
        val productId: String?,
        val userMessage: String,
        val quotaSnapshot: RemoteQuotaSnapshot
    ) : VerifyGooglePlayPurchaseResult

    data class Failure(
        val operationId: OperationId,
        val error: GatewayError
    ) : VerifyGooglePlayPurchaseResult
}

sealed interface GatewayCallUiState<out T> {
    data object Idle : GatewayCallUiState<Nothing>
    data object Loading : GatewayCallUiState<Nothing>
    data class Success<T>(val data: T) : GatewayCallUiState<T>
    data class Error(val error: GatewayError) : GatewayCallUiState<Nothing>
}

class GatewayCallException(
    val error: GatewayError,
    cause: Throwable? = null
) : Exception(error.userMessage, cause)

sealed interface SecureAnalysisResult {
    data class Success(
        val operationId: OperationId,
        val structuredJson: String,
        val documentFingerprint: String,
        val provider: String,
        val model: String,
        val reusedExistingResult: Boolean = false,
        val usage: GatewayTokenUsage = GatewayTokenUsage(),
        val quotaSnapshot: RemoteQuotaSnapshot
    ) : SecureAnalysisResult

    data class Failure(
        val operationId: OperationId,
        val error: GatewayError
    ) : SecureAnalysisResult
}

/**
 * Çift Gemini çağrısı ve beklenmeyen fatura oluşumunu önleyen güvenli tekrar politikası.
 * Belirsiz zaman aşımı (TIMEOUT), kota dolumu, kill switch ve idempotency çakışmasında
 * otomatik tekrar ASLA yapılmaz.
 */
object GatewayRetryPolicy {
    const val MAX_TRANSIENT_ATTEMPTS: Int = 2

    fun shouldAutoRetry(error: GatewayError, attemptNumber: Int): Boolean {
        if (attemptNumber >= MAX_TRANSIENT_ATTEMPTS) return false
        if (error.isAmbiguousTimeout) return false
        if (!error.retryable) return false

        return when (error.category) {
            GatewayErrorCategory.PROVIDER_UNAVAILABLE -> true
            GatewayErrorCategory.TIMEOUT,
            GatewayErrorCategory.QUOTA_EXHAUSTED,
            GatewayErrorCategory.FEATURE_RIGHT_EXHAUSTED,
            GatewayErrorCategory.RATE_LIMITED,
            GatewayErrorCategory.TOKEN_BUDGET_EXCEEDED,
            GatewayErrorCategory.GLOBAL_LIMIT_EXCEEDED,
            GatewayErrorCategory.KILL_SWITCH_ACTIVE,
            GatewayErrorCategory.IDEMPOTENCY_CONFLICT,
            GatewayErrorCategory.OPERATION_IN_PROGRESS,
            GatewayErrorCategory.PURCHASE_TOKEN_OWNERSHIP_CONFLICT,
            GatewayErrorCategory.BILLING_VERIFICATION_FAILED,
            GatewayErrorCategory.BILLING_PROVIDER_UNCONFIGURED,
            GatewayErrorCategory.UNAUTHENTICATED,
            GatewayErrorCategory.ACCOUNT_DELETED,
            GatewayErrorCategory.REQUIRES_RECENT_LOGIN,
            GatewayErrorCategory.EMAIL_VERIFICATION_REQUIRED,
            GatewayErrorCategory.APP_CHECK_FAILED,
            GatewayErrorCategory.INVALID_REQUEST,
            GatewayErrorCategory.PAGE_LIMIT_EXCEEDED,
            GatewayErrorCategory.NETWORK_OFFLINE,
            GatewayErrorCategory.SAFETY_BLOCKED,
            GatewayErrorCategory.CANCELLED,
            GatewayErrorCategory.UNKNOWN -> false
        }
    }
}
