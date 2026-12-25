package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.quota.DocumentFingerprint
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionCatalog
import com.nasrii0133.anla.subscription.SubscriptionStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext

/**
 * Faz 5.4+ sunucu yetkili (Cloud Functions + Firestore) güvenli AI analiz geçidi sözleşmesi.
 *
 * ÖNEMLİ (Faz 5.3):
 * Mevcut çalışan Firebase AI Logic akışı bu fazda korunur ve üretimde bu arayüze zorunlu
 * geçiş yapılmaz. Bu arayüz yalnızca güvenli soyutlama, test ve kademeli geçiş hazırlığıdır.
 */
interface SecureAnalysisGateway {
    suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult
    suspend fun getQuotaStatus(): RemoteQuotaSnapshot
}

/**
 * Faz 5.3 üretim koruması: Sunucu fonksiyonları henüz deploy edilmediği için
 * canlı ağ çağrısı yapmaz ve güvenli yapılandırma hatası döndürür.
 */
class UnconfiguredServerAnalysisGateway : SecureAnalysisGateway {
    override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
        return SecureAnalysisResult.Failure(
            operationId = request.operationId,
            error = GatewayError(
                category = GatewayErrorCategory.KILL_SWITCH_ACTIVE,
                userMessage = "Sunucu tabanlı AI gateway henüz etkinleştirilmedi.",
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
 * JVM birim testleri ve yerel doğrulama için sıfır maliyetli, ağsız, deterministik
 * sahte (Fake) sunucu gateway uygulaması.
 */
class FakeSecureAnalysisGateway(
    private val userId: String? = "test_uid_1",
    private val freeLimit: Int = SubscriptionCatalog.FREE_DOCUMENT_LIMIT,
    private val dailyRequestLimit: Int = 20,
    private val dailyTokenLimit: Int = 100_000,
    private val clock: () -> Long = { System.currentTimeMillis() }
) : SecureAnalysisGateway {

    private val mutex = Mutex()
    private val consumedFingerprints = mutableSetOf<String>()
    private val completedOperations = mutableMapOf<String, Pair<String, SecureAnalysisResult.Success>>()

    var aiEnabled: Boolean = true
    var simulatedError: GatewayError? = null
    var dailyRequestsUsed: Int = 0
        private set
    var dailyTokensUsed: Int = 0
        private set
    var providerCallCount: Int = 0
        private set

    override suspend fun getQuotaStatus(): RemoteQuotaSnapshot {
        coroutineContext.ensureActive()
        return mutex.withLock {
            buildSnapshotLocked()
        }
    }

    override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
        coroutineContext.ensureActive()

        return try {
            mutex.withLock {
                coroutineContext.ensureActive()

                if (userId.isNullOrBlank()) {
                    return@withLock SecureAnalysisResult.Failure(
                        operationId = request.operationId,
                        error = GatewayError(
                            category = GatewayErrorCategory.UNAUTHENTICATED,
                            userMessage = "Sunucu analizi için hesap girişi gereklidir."
                        )
                    )
                }

                if (!aiEnabled) {
                    return@withLock SecureAnalysisResult.Failure(
                        operationId = request.operationId,
                        error = GatewayError(
                            category = GatewayErrorCategory.KILL_SWITCH_ACTIVE,
                            userMessage = "Yapay zekâ analizi şu anda geçici olarak duraklatılmıştır."
                        )
                    )
                }

                val cleanText = request.text.trim()
                if (cleanText.isBlank()) {
                    return@withLock SecureAnalysisResult.Failure(
                        operationId = request.operationId,
                        error = GatewayError(
                            category = GatewayErrorCategory.INVALID_REQUEST,
                            userMessage = "Analiz edilecek metin boş olamaz."
                        )
                    )
                }

                val serverFingerprint = DocumentFingerprint.sha256FromText(
                    buildString {
                        append(cleanText)
                        request.secondaryText?.trim()?.takeIf { it.isNotEmpty() }?.let {
                            append("\n<<SEP>>\n").append(it)
                        }
                    }
                ) ?: return@withLock SecureAnalysisResult.Failure(
                    operationId = request.operationId,
                    error = GatewayError(
                        category = GatewayErrorCategory.INVALID_REQUEST,
                        userMessage = "Belge parmak izi hesaplanamadı."
                    )
                )

                val canonicalPayloadKey = "${request.operationType}|$serverFingerprint|${request.question.orEmpty().trim()}"
                val existing = completedOperations[request.operationId.value]
                if (existing != null) {
                    if (existing.first != canonicalPayloadKey) {
                        return@withLock SecureAnalysisResult.Failure(
                            operationId = request.operationId,
                            error = GatewayError(
                                category = GatewayErrorCategory.IDEMPOTENCY_CONFLICT,
                                userMessage = "Aynı işlem kimliği farklı içerik ile tekrar kullanılamaz."
                            )
                        )
                    }
                    return@withLock existing.second.copy(
                        reusedExistingResult = true,
                        quotaSnapshot = buildSnapshotLocked()
                    )
                }

                simulatedError?.let { injected ->
                    return@withLock SecureAnalysisResult.Failure(
                        operationId = request.operationId,
                        error = injected
                    )
                }

                if (dailyRequestsUsed >= dailyRequestLimit) {
                    return@withLock SecureAnalysisResult.Failure(
                        operationId = request.operationId,
                        error = GatewayError(
                            category = GatewayErrorCategory.RATE_LIMITED,
                            userMessage = "Günlük istek sınırına ulaşıldı."
                        )
                    )
                }

                val estimatedInput = (cleanText.length / 3) + 500
                if (dailyTokensUsed + estimatedInput > dailyTokenLimit) {
                    return@withLock SecureAnalysisResult.Failure(
                        operationId = request.operationId,
                        error = GatewayError(
                            category = GatewayErrorCategory.TOKEN_BUDGET_EXCEEDED,
                            userMessage = "Günlük token bütçesi aşıldı."
                        )
                    )
                }

                val isKnownDoc = serverFingerprint in consumedFingerprints
                if (!isKnownDoc && consumedFingerprints.size >= freeLimit) {
                    return@withLock SecureAnalysisResult.Failure(
                        operationId = request.operationId,
                        error = GatewayError(
                            category = GatewayErrorCategory.QUOTA_EXHAUSTED,
                            userMessage = "Ücretsiz plandaki $freeLimit farklı belge hakkınız doldu."
                        )
                    )
                }

                providerCallCount += 1
                consumedFingerprints.add(serverFingerprint)
                dailyRequestsUsed += 1
                val outputTokens = 220
                val totalTokens = estimatedInput + outputTokens
                dailyTokensUsed += totalTokens

                val snapshot = buildSnapshotLocked()
                val success = SecureAnalysisResult.Success(
                    operationId = request.operationId,
                    structuredJson = """{"documentType":"Test Belgesi","detectedLanguage":"Türkçe","summary":"Fake gateway sonucu.","keyPoints":["Madde 1"],"difficultTerms":[]}""",
                    documentFingerprint = serverFingerprint,
                    provider = "FAKE_SECURE_GATEWAY",
                    model = "gemini-2.5-flash-lite",
                    reusedExistingResult = false,
                    usage = GatewayTokenUsage(
                        promptTokens = estimatedInput,
                        outputTokens = outputTokens,
                        thinkingTokens = 0,
                        totalTokens = totalTokens
                    ),
                    quotaSnapshot = snapshot
                )
                completedOperations[request.operationId.value] = canonicalPayloadKey to success
                success
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        }
    }

    private fun buildSnapshotLocked(): RemoteQuotaSnapshot {
        val used = consumedFingerprints.size
        val remaining = (freeLimit - used).coerceAtLeast(0)
        val costStatus = when {
            !aiEnabled -> CostLimitStatus.KILL_SWITCH_ACTIVE
            dailyRequestsUsed >= dailyRequestLimit -> CostLimitStatus.DAILY_REQUEST_LIMIT_REACHED
            dailyTokensUsed >= dailyTokenLimit -> CostLimitStatus.DAILY_TOKEN_LIMIT_REACHED
            dailyRequestsUsed >= (dailyRequestLimit * 0.8).toInt() -> CostLimitStatus.NEAR_DAILY_LIMIT
            else -> CostLimitStatus.WITHIN_BUDGET
        }
        val quotaStatus = when {
            !aiEnabled -> ServerQuotaStatus.KILL_SWITCH_ACTIVE
            remaining <= 0 -> ServerQuotaStatus.EXHAUSTED
            dailyRequestsUsed >= dailyRequestLimit -> ServerQuotaStatus.RATE_LIMITED
            dailyTokensUsed >= dailyTokenLimit -> ServerQuotaStatus.TOKEN_BUDGET_EXCEEDED
            else -> ServerQuotaStatus.ACTIVE
        }
        val now = clock()
        return RemoteQuotaSnapshot(
            userId = userId,
            plan = PlanTier.FREE,
            freeUniqueDocumentLimit = freeLimit,
            consumedUniqueDocuments = used,
            remainingUniqueDocuments = remaining,
            dailyRequestCount = dailyRequestsUsed,
            dailyRequestLimit = dailyRequestLimit,
            dailyTokenCount = dailyTokensUsed,
            dailyTokenLimit = dailyTokenLimit,
            quotaStatus = quotaStatus,
            costLimitStatus = costStatus,
            aiEnabled = aiEnabled,
            verifiedAtMillis = now,
            entitlement = RemoteEntitlementSnapshot(
                userId = userId,
                plan = PlanTier.FREE,
                status = SubscriptionStatus.NONE,
                source = if (userId.isNullOrBlank()) EntitlementSource.LOCAL_FREE else EntitlementSource.SERVER_VERIFIED,
                verifiedAtMillis = now
            )
        )
    }
}
