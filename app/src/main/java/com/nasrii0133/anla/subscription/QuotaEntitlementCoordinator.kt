package com.nasrii0133.anla.subscription

import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.quota.QuotaCommitResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * [DocumentQuotaManager] (DataStore tek gerçek ücretsiz kota kaynağı),
 * [EntitlementRepository] (üyelik durumu) ve [QuotaPolicyEvaluator] (saf politika motoru)
 * arasındaki koordinasyonu yöneten saf Kotlin sınıfı.
 *
 * İkinci bir kota sayacı tutmaz; Android Context veya Compose bağımlılığı içermez.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QuotaEntitlementCoordinator(
    private val quotaManager: DocumentQuotaManager,
    private val entitlementRepository: EntitlementRepository,
    private val authUserIdFlow: Flow<String?>,
    private val scope: CoroutineScope,
    private val policyEvaluator: QuotaPolicyEvaluator = QuotaPolicyEvaluator(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    sharingStarted: SharingStarted = SharingStarted.WhileSubscribed(5_000L)
) {

    private val refreshTrigger = MutableStateFlow(0)
    private val operationInProgress = MutableStateFlow(false)
    private val lastDecisionMessage = MutableStateFlow<String?>(null)
    private val latestUserId = MutableStateFlow<String?>(null)

    private var previousObservedUserId: String? = null
    private var hasObservedFirstUser: Boolean = false

    val quotaState: StateFlow<DocumentQuotaState> = quotaManager.quotaStateFlow
        .catch {
            emit(DocumentQuotaState(isLoaded = true))
        }
        .stateIn(
            scope = scope,
            started = sharingStarted,
            initialValue = DocumentQuotaState(isLoaded = false)
        )

    private val entitlementLoadState: StateFlow<EntitlementLoadState> = combine(
        authUserIdFlow.distinctUntilChanged(),
        refreshTrigger
    ) { uid, _ ->
        uid
    }.onEach { uid ->
        val normalizedUid = uid?.trim()?.takeIf { it.isNotEmpty() }
        if (hasObservedFirstUser && previousObservedUserId != normalizedUid) {
            val prev = previousObservedUserId
            previousObservedUserId = normalizedUid
            latestUserId.value = normalizedUid
            entitlementRepository.clearCachedEntitlementForUserSwitch(prev)
        } else {
            hasObservedFirstUser = true
            previousObservedUserId = normalizedUid
            latestUserId.value = normalizedUid
        }
    }.flatMapLatest { uid ->
        entitlementRepository.observeEntitlement(uid)
            .catch {
                emit(
                    EntitlementLoadState.Error(
                        message = "Üyelik bilgisi şu anda okunamadı. Ücretsiz plan kotası ile devam ediliyor."
                    )
                )
            }
    }.stateIn(
        scope = scope,
        started = sharingStarted,
        initialValue = EntitlementLoadState.Loading
    )

    val uiState: StateFlow<EntitlementQuotaUiState> = combine(
        entitlementLoadState,
        quotaState,
        operationInProgress,
        lastDecisionMessage
    ) { loadState, quota, inProgress, decisionMsg ->
        EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = loadState,
            quotaState = quota,
            isOperationInProgress = inProgress,
            lastDecisionMessage = decisionMsg
        )
    }.stateIn(
        scope = scope,
        started = sharingStarted,
        initialValue = EntitlementQuotaUiState(isLoading = true)
    )

    fun setOperationInProgress(inProgress: Boolean) {
        operationInProgress.value = inProgress
    }

    fun clearDecisionMessage() {
        lastDecisionMessage.value = null
    }

    fun refresh() {
        val currentUid = latestUserId.value
        scope.launch {
            try {
                entitlementRepository.refreshEntitlement(currentUid)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Hata durumu observeEntitlement / refreshTrigger üzerinden güvenle yönetilir.
            } finally {
                refreshTrigger.value += 1
            }
        }
    }

    /**
     * Kamera açılmadan önce mevcut kota ve üyelik durumunu değerlendirir.
     * Kota dolduysa veya üyelik kaynağı geçersizse kamerayı başlatmaz.
     */
    suspend fun canStartCameraCapture(): Boolean {
        val currentQuota = quotaManager.getCurrentState()
        val entitlement = fetchSafeEntitlement()
        if (entitlement == null || entitlement.source == EntitlementSource.UNKNOWN) {
            lastDecisionMessage.value = "Üyelik bilgisi doğrulanamadığı için kamera taraması başlatılamadı."
            return false
        }

        // Üretimde yalnızca FREE yerel kotası değerlendirilir; kota dolduysa yeni tarama engellenir.
        val probeDecision = policyEvaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = entitlement.copy(freeUsedDocuments = currentQuota.usedDocuments),
                documentHash = "__camera_capture_probe__",
                knownDocumentHashes = currentQuota.processedDocumentHashes,
                nowMillis = clock(),
                requireServerAuthoritativeForPaid = true
            )
        )

        return when (probeDecision) {
            is QuotaDecision.Allowed,
            is QuotaDecision.AlreadyCounted -> {
                lastDecisionMessage.value = null
                true
            }

            is QuotaDecision.LimitReached -> {
                lastDecisionMessage.value = "Ücretsiz plandaki ${probeDecision.maxDocuments} farklı belge işleme hakkınız doldu. " +
                    "Yeni kamera taraması yerine daha önce işlediğiniz belgeleri galeriden tekrar açabilir veya planlanan paket seçeneklerini inceleyebilirsiniz."
                false
            }

            is QuotaDecision.TemporarilyUnavailable -> {
                lastDecisionMessage.value = probeDecision.reason
                false
            }

            is QuotaDecision.EntitlementExpired -> {
                lastDecisionMessage.value = "Üyelik süreniz dolduğu için ücretsiz plan sınırları geçerlidir."
                false
            }

            is QuotaDecision.AccountRequired -> {
                lastDecisionMessage.value = "Bu plan için hesap girişi gereklidir."
                false
            }

            is QuotaDecision.RateLimited -> {
                lastDecisionMessage.value = probeDecision.reason
                false
            }

            is QuotaDecision.InvalidRequest -> {
                lastDecisionMessage.value = probeDecision.reason
                false
            }
        }
    }

    /**
     * Belge işleme başlamadan önce [QuotaPolicyEvaluator] ile kesin karar üretir.
     * Aynı SHA-256 tekrarında [QuotaDecision.AlreadyCounted], kota dolu yeni belgede
     * [QuotaDecision.LimitReached] döndürür.
     */
    suspend fun evaluateDocumentAccess(
        documentHash: String?,
        operationId: String? = null
    ): QuotaDecision {
        val currentQuota = quotaManager.getCurrentState()
        val entitlement = fetchSafeEntitlement()

        val effectiveEntitlement = entitlement?.let {
            if (it.plan == PlanTier.FREE) {
                it.copy(freeUsedDocuments = currentQuota.usedDocuments)
            } else {
                it
            }
        }

        val decision = policyEvaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = effectiveEntitlement,
                documentHash = documentHash,
                knownDocumentHashes = currentQuota.processedDocumentHashes,
                operationId = operationId,
                nowMillis = clock(),
                requireServerAuthoritativeForPaid = true
            )
        )

        lastDecisionMessage.value = when (decision) {
            is QuotaDecision.Allowed,
            is QuotaDecision.AlreadyCounted -> null

            is QuotaDecision.LimitReached ->
                "Ücretsiz plandaki ${decision.maxDocuments} farklı belge işleme hakkınız doldu. " +
                    "Daha önce işlediğiniz belgeleri tekrar açabilir veya planlanan paket seçeneklerini inceleyebilirsiniz."

            is QuotaDecision.TemporarilyUnavailable -> decision.reason
            is QuotaDecision.AccountRequired -> "Bu plan için ANLA hesabınızla giriş yapmanız gerekir."
            is QuotaDecision.EntitlementExpired -> "Üyelik süreniz sona erdiği için ücretsiz plan kuralları geçerlidir."
            is QuotaDecision.RateLimited -> decision.reason
            is QuotaDecision.InvalidRequest -> decision.reason
        }

        return decision
    }

    /**
     * İşlem sonucuna göre yalnızca [ProcessingCompletionOutcome.SUCCEEDED] durumunda
     * tek gerçek kaynak olan [DocumentQuotaManager] üzerinden kotayı tüketir.
     */
    suspend fun finishDocumentProcessing(
        documentHash: String,
        outcome: ProcessingCompletionOutcome,
        skipReason: String = ""
    ): QuotaCommitResult {
        if (!policyEvaluator.shouldConsumeQuotaOnCompletion(outcome)) {
            val reason = skipReason.ifBlank {
                when (outcome) {
                    ProcessingCompletionOutcome.FAILED -> "Belge işleme başarısız olduğu için kota düşülmedi."
                    ProcessingCompletionOutcome.CANCELLED -> "İşlem iptal edildiği için kota düşülmedi."
                    ProcessingCompletionOutcome.SUCCEEDED -> ""
                }
            }
            return quotaManager.skipOnFailureOrCancel(reason)
        }

        val commitResult = quotaManager.commitSuccessfulProcessing(documentHash)
        if (commitResult is QuotaCommitResult.Consumed) {
            try {
                entitlementRepository.refreshEntitlement(latestUserId.value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Yenileme hatası başarılı kota kaydını bozmaz.
            }
        }
        return commitResult
    }

    private suspend fun fetchSafeEntitlement(): UserEntitlement? {
        return try {
            entitlementRepository.getCurrentEntitlement(latestUserId.value)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Repository hatası asla Premium yetkisi üretmez; güvenli FREE geri dönüşü sağlar.
            val currentUid = latestUserId.value
            val used = try {
                quotaManager.getCurrentState().usedDocuments
            } catch (_: Exception) {
                0
            }
            if (currentUid.isNullOrBlank()) {
                UserEntitlement.guestFree(freeUsedDocuments = used)
            } else {
                UserEntitlement.signedInFree(
                    userId = currentUid,
                    freeUsedDocuments = used,
                    source = EntitlementSource.LOCAL_FREE
                )
            }
        }
    }
}
