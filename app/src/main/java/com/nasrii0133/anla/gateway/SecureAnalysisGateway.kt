package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionStatus

/**
 * ANLA sunucu yetkili (Firebase Cloud Functions v2 + Firestore) tek yetkili AI analiz geçidi sözleşmesi.
 *
 * GATE 11 kuralı:
 * - İstemci tarafında doğrudan AI SDK veya alternatif yapay zekâ erişim yolu bulunmaz.
 * - Tüm belge analizi, RAG ve karşılaştırma istekleri bu sözleşme üzerinden sunucu geçidine yönlendirilir.
 * - Geçit yapılandırılmadığında veya hata verdiğinde fail-closed davranılır.
 */
interface SecureAnalysisGateway {
    suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult
    suspend fun getQuotaStatus(): RemoteQuotaSnapshot
}

/**
 * Fail-closed sunucu geçidi: Sunucu gateway bu derlemede etkinleştirilmediğinde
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
