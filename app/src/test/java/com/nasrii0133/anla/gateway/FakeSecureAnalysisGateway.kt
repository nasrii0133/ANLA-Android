package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.quota.DocumentFeatureRight
import com.nasrii0133.anla.quota.DocumentFeatureType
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
 * Yalnızca JVM birim testleri için (`src/test`) sıfır maliyetli, ağsız, deterministik
 * sahte (Fake) sunucu gateway uygulaması. Üretim APK/AAB derlemelerine dahil edilmez.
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
    private val fileHashAliases = mutableMapOf<String, String>()
    private val featureRightsByDoc = mutableMapOf<String, MutableMap<DocumentFeatureType, DocumentFeatureRight>>()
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

    override suspend fun registerDocumentScan(
        request: RegisterDocumentScanRequest
    ): RegisterDocumentScanResult {
        coroutineContext.ensureActive()
        return mutex.withLock {
            if (userId.isNullOrBlank()) {
                return@withLock RegisterDocumentScanResult.Failure(
                    operationId = request.operationId,
                    error = GatewayError(
                        category = GatewayErrorCategory.UNAUTHENTICATED,
                        userMessage = "Belge kaydı için hesap girişi gereklidir."
                    )
                )
            }
            simulatedError?.let { injected ->
                return@withLock RegisterDocumentScanResult.Failure(
                    operationId = request.operationId,
                    error = injected
                )
            }
            val cleanFp = request.documentFingerprint.trim().lowercase()
            val cleanFileHash = request.sourceFileHash?.trim()?.lowercase()?.takeIf { it.length == 64 }
            val matchedCanonical = when {
                cleanFp in consumedFingerprints -> cleanFp
                cleanFileHash != null && fileHashAliases[cleanFileHash] in consumedFingerprints ->
                    fileHashAliases[cleanFileHash]
                else -> null
            }
            if (matchedCanonical != null) {
                if (cleanFileHash != null) {
                    fileHashAliases[cleanFileHash] = matchedCanonical
                }
                return@withLock RegisterDocumentScanResult.AlreadyCounted(
                    operationId = request.operationId,
                    documentFingerprint = matchedCanonical,
                    featureRights = featureRightsByDoc[matchedCanonical].orEmpty().toMap(),
                    quotaSnapshot = buildSnapshotLocked()
                )
            }
            if (consumedFingerprints.size >= freeLimit) {
                return@withLock RegisterDocumentScanResult.QuotaExhausted(
                    operationId = request.operationId,
                    error = GatewayError(
                        category = GatewayErrorCategory.QUOTA_EXHAUSTED,
                        userMessage = "Ücretsiz plandaki $freeLimit benzersiz belge tarama hakkınız doldu."
                    )
                )
            }
            consumedFingerprints.add(cleanFp)
            if (cleanFileHash != null) {
                fileHashAliases[cleanFileHash] = cleanFp
            }
            val now = clock()
            val map = featureRightsByDoc.getOrPut(cleanFp) { linkedMapOf() }
            map[request.extractionFeature] = DocumentFeatureRight(
                feature = request.extractionFeature,
                limit = 1,
                used = 1,
                lastUsedAtMillis = now
            )
            RegisterDocumentScanResult.Consumed(
                operationId = request.operationId,
                documentFingerprint = cleanFp,
                featureRights = map.toMap(),
                quotaSnapshot = buildSnapshotLocked()
            )
        }
    }

    override suspend fun consumeDocumentFeature(
        request: ConsumeDocumentFeatureRequest
    ): ConsumeDocumentFeatureResult {
        coroutineContext.ensureActive()
        return mutex.withLock {
            if (userId.isNullOrBlank()) {
                return@withLock ConsumeDocumentFeatureResult.Failure(
                    operationId = request.operationId,
                    error = GatewayError(
                        category = GatewayErrorCategory.UNAUTHENTICATED,
                        userMessage = "Özellik hakkı için hesap girişi gereklidir."
                    )
                )
            }
            val cleanFp = request.documentFingerprint.trim().lowercase()
            if (cleanFp !in consumedFingerprints) {
                return@withLock ConsumeDocumentFeatureResult.Failure(
                    operationId = request.operationId,
                    error = GatewayError(
                        category = GatewayErrorCategory.INVALID_REQUEST,
                        userMessage = "Belge henüz kayıtlı değil."
                    )
                )
            }
            val map = featureRightsByDoc.getOrPut(cleanFp) { linkedMapOf() }
            val existing = map[request.feature]
            if (existing?.isUsed == true) {
                return@withLock ConsumeDocumentFeatureResult.AlreadyUsed(
                    operationId = request.operationId,
                    documentFingerprint = cleanFp,
                    feature = request.feature,
                    featureRights = map.toMap(),
                    quotaSnapshot = buildSnapshotLocked()
                )
            }
            map[request.feature] = DocumentFeatureRight(
                feature = request.feature,
                limit = 1,
                used = 1,
                lastUsedAtMillis = clock()
            )
            ConsumeDocumentFeatureResult.Consumed(
                operationId = request.operationId,
                documentFingerprint = cleanFp,
                feature = request.feature,
                featureRights = map.toMap(),
                quotaSnapshot = buildSnapshotLocked()
            )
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

                val structuredJson = when (request.operationType) {
                    GatewayOperationType.DOCUMENT_ANALYSIS ->
                        """{"documentType":"Test Belgesi","detectedLanguage":"Türkçe","summary":"Fake gateway sonucu.","keyPoints":["Madde 1"],"difficultTerms":[]}"""
                    GatewayOperationType.DOCUMENT_RAG ->
                        """{"foundInDocument":true,"answer":"Fake gateway RAG cevabı.","citedSections":["Bölüm 1"],"generalInfoNote":""}"""
                    GatewayOperationType.DOCUMENT_COMPARE ->
                        """{"generalSummary":"Fake gateway karşılaştırma özeti.","commonPoints":["Ortak nokta"],"differences":["Fark 1"],"changedDates":[],"changedAmounts":[],"differentObligations":[],"attentionPoints":[]}"""
                }

                val snapshot = buildSnapshotLocked()
                val success = SecureAnalysisResult.Success(
                    operationId = request.operationId,
                    structuredJson = structuredJson,
                    documentFingerprint = serverFingerprint,
                    provider = "FAKE_SECURE_GATEWAY",
                    model = "gemini-3.5-flash-lite",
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
            policyVersion = 2,
            knownDocumentFingerprints = consumedFingerprints.toSet(),
            documentFeatureRights = featureRightsByDoc.mapValues { it.value.toMap() },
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
