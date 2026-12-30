package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionStatus

/**
 * ANLA sunucu yetkili (Firebase Cloud Functions v2 + Firestore) tek yetkili AI analiz geçidi sözleşmesi.
 *
 * GATE 11 & GATE 12 kuralları:
 * - İstemci tarafında doğrudan AI SDK veya alternatif yapay zekâ erişim yolu bulunmaz.
 * - Tüm belge analizi, RAG ve karşılaştırma istekleri bu sözleşme üzerinden sunucu geçidine yönlendirilir.
 * - Geçit yapılandırılmadığında veya hata verdiğinde fail-closed davranılır.
 */
interface SecureAnalysisGateway {
    suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult
    suspend fun getQuotaStatus(): RemoteQuotaSnapshot

    suspend fun registerDocumentScan(
        request: RegisterDocumentScanRequest
    ): RegisterDocumentScanResult {
        return RegisterDocumentScanResult.Failure(
            operationId = request.operationId,
            error = GatewayError(
                category = GatewayErrorCategory.PROVIDER_UNAVAILABLE,
                userMessage = "Belge tarama kaydı bu geçitte desteklenmiyor.",
                retryable = false
            )
        )
    }

    suspend fun consumeDocumentFeature(
        request: ConsumeDocumentFeatureRequest
    ): ConsumeDocumentFeatureResult {
        return ConsumeDocumentFeatureResult.Failure(
            operationId = request.operationId,
            error = GatewayError(
                category = GatewayErrorCategory.PROVIDER_UNAVAILABLE,
                userMessage = "Belge özellik kaydı bu geçitte desteklenmiyor.",
                retryable = false
            )
        )
    }

    suspend fun verifyGooglePlayPurchase(
        request: VerifyGooglePlayPurchaseRequest
    ): VerifyGooglePlayPurchaseResult {
        return VerifyGooglePlayPurchaseResult.Failure(
            operationId = request.operationId,
            error = GatewayError(
                category = GatewayErrorCategory.BILLING_PROVIDER_UNCONFIGURED,
                userMessage = "Sunucu abonelik doğrulama servisi bu derlemede yapılandırılmamış.",
                retryable = false
            )
        )
    }

    suspend fun deleteAccount(): DeleteAccountGatewayResult {
        return DeleteAccountGatewayResult.Failure(
            GatewayError(
                category = GatewayErrorCategory.PROVIDER_UNAVAILABLE,
                userMessage = "Sunucu hesap silme servisi bu derlemede yapılandırılmamış.",
                retryable = false
            )
        )
    }
}

/**
 * Fail-closed sunucu geçidi: Sunucu gateway bu derlemede kapalıysa
 * canlı ağ çağrısı veya doğrudan istemci AI fallback'i yapmadan güvenli ret döndürür.
 */
class UnconfiguredServerAnalysisGateway : SecureAnalysisGateway {
    override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
        return SecureAnalysisResult.Failure(
            operationId = request.operationId,
            error = GatewayError(
                category = GatewayErrorCategory.KILL_SWITCH_ACTIVE,
                userMessage = "Sunucu tabanlı yapay zekâ servisi bu derlemede etkinleştirilmemiştir.",
                retryable = false
            )
        )
    }

    override suspend fun getQuotaStatus(): RemoteQuotaSnapshot {
        return RemoteQuotaSnapshot(
            userId = null,
            plan = PlanTier.FREE,
            quotaStatus = ServerQuotaStatus.UNAVAILABLE,
            costLimitStatus = CostLimitStatus.KILL_SWITCH_ACTIVE,
            aiEnabled = false,
            entitlement = RemoteEntitlementSnapshot(
                userId = null,
                plan = PlanTier.FREE,
                status = SubscriptionStatus.NONE,
                source = EntitlementSource.UNKNOWN
            )
        )
    }
}

/**
 * Sunucu analiz veya kota yanıtlarından dönen doğrulanmış [RemoteQuotaSnapshot] bilgisini
 * anlık olarak istemci sunucu-yetkili entitlement deposuna senkronize eden dekoratör.
 *
 * Başarısız çağrılarda kota düşürmez; yalnızca sunucu tarafından doğrulanmış başarılı yanıtları aktarır.
 */
class QuotaSyncingSecureAnalysisGateway(
    private val delegate: SecureAnalysisGateway,
    private val onQuotaSnapshot: suspend (RemoteQuotaSnapshot) -> Unit
) : SecureAnalysisGateway {

    override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
        val result = delegate.analyzeDocument(request)
        if (result is SecureAnalysisResult.Success) {
            onQuotaSnapshot(result.quotaSnapshot)
        }
        return result
    }

    override suspend fun getQuotaStatus(): RemoteQuotaSnapshot {
        val snapshot = delegate.getQuotaStatus()
        if (snapshot.entitlement.isAuthoritative) {
            onQuotaSnapshot(snapshot)
        }
        return snapshot
    }

    override suspend fun registerDocumentScan(
        request: RegisterDocumentScanRequest
    ): RegisterDocumentScanResult {
        val result = delegate.registerDocumentScan(request)
        when (result) {
            is RegisterDocumentScanResult.Consumed -> onQuotaSnapshot(result.quotaSnapshot)
            is RegisterDocumentScanResult.AlreadyCounted -> onQuotaSnapshot(result.quotaSnapshot)
            else -> Unit
        }
        return result
    }

    override suspend fun consumeDocumentFeature(
        request: ConsumeDocumentFeatureRequest
    ): ConsumeDocumentFeatureResult {
        val result = delegate.consumeDocumentFeature(request)
        when (result) {
            is ConsumeDocumentFeatureResult.Consumed -> onQuotaSnapshot(result.quotaSnapshot)
            is ConsumeDocumentFeatureResult.AlreadyUsed -> onQuotaSnapshot(result.quotaSnapshot)
            else -> Unit
        }
        return result
    }

    override suspend fun verifyGooglePlayPurchase(
        request: VerifyGooglePlayPurchaseRequest
    ): VerifyGooglePlayPurchaseResult {
        val result = delegate.verifyGooglePlayPurchase(request)
        when (result) {
            is VerifyGooglePlayPurchaseResult.Verified -> onQuotaSnapshot(result.quotaSnapshot)
            is VerifyGooglePlayPurchaseResult.Pending -> onQuotaSnapshot(result.quotaSnapshot)
            is VerifyGooglePlayPurchaseResult.Failure -> Unit
        }
        return result
    }

    override suspend fun deleteAccount(): DeleteAccountGatewayResult {
        return delegate.deleteAccount()
    }
}
