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
    private var activeAutoRefreshJob: kotlinx.coroutines.Job? = null
    private var lastServerRefreshAtMillis: Long = 0L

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
        val userChanged = hasObservedFirstUser && previousObservedUserId != normalizedUid
        if (userChanged) {
            val prev = previousObservedUserId
            previousObservedUserId = normalizedUid
            latestUserId.value = normalizedUid
            entitlementRepository.clearCachedEntitlementForUserSwitch(prev)
        } else {
            hasObservedFirstUser = true
            previousObservedUserId = normalizedUid
            latestUserId.value = normalizedUid
        }
        if (normalizedUid != null) {
            activeAutoRefreshJob?.cancel()
            activeAutoRefreshJob = scope.launch {
                try {
                    entitlementRepository.refreshEntitlement(normalizedUid)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Sunucu yenileme hatası observeEntitlement akışı üzerinden güvenle yönetilir.
                }
            }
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
        lastServerRefreshAtMillis = clock()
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
     * Uygulama ön plana döndüğünde (ON_RESUME) oturum açık kullanıcı için sunucu
     * kotasını makul bekleme aralığıyla yeniler; gereksiz ağ trafiği üretmez.
     */
    fun refreshIfStale(minIntervalMs: Long = 15_000L) {
        val currentUid = latestUserId.value?.trim().orEmpty()
        if (currentUid.isEmpty()) return
        val now = clock()
        if (now - lastServerRefreshAtMillis < minIntervalMs) return
        refresh()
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

        // GATE 12: SERVER_VERIFIED durumda sunucu kotası nihai otoritedir; yerel veri silinse dahi
        // sunucu kullanım sayısı korunur ve misafir yerel DataStore hash'leri hesaba sızmaz.
        val probeEntitlement = resolveEffectiveFreeEntitlement(entitlement, currentQuota.usedDocuments)
        val knownHashesForEval = if (entitlement.source == EntitlementSource.SERVER_VERIFIED || !entitlement.isGuest) {
            emptySet()
        } else {
            currentQuota.processedDocumentHashes
        }
        val probeDecision = policyEvaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = probeEntitlement,
                documentHash = "__camera_capture_probe__",
                knownDocumentHashes = knownHashesForEval,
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
            resolveEffectiveFreeEntitlement(it, currentQuota.usedDocuments)
        }
        val knownHashesForEval = if (effectiveEntitlement != null &&
            (effectiveEntitlement.source == EntitlementSource.SERVER_VERIFIED || !effectiveEntitlement.isGuest)
        ) {
            emptySet()
        } else {
            currentQuota.processedDocumentHashes
        }

        val decision = policyEvaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = effectiveEntitlement,
                documentHash = documentHash,
                knownDocumentHashes = knownHashesForEval,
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
     * kota güncellemesini yönetir.
     *
     * - Oturum açık ve sunucu yetkili modda (ör. [com.nasrii0133.anla.gateway.FutureServerEntitlementRepository]):
     *   Cihaz içi OCR / dosya okuma / karşılaştırma belgesi yükleme işlemleri yerel DataStore sayacını
     *   tüketmez; tek yetkili kota tüketimi sunucudaki `analyzeDocumentGateway` atomik commit'idir.
     * - Misafir veya yerel ücretsiz modda: [DocumentQuotaManager] (DataStore) tek kaynaktır.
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

        if (isSignedInServerAuthoritative()) {
            return QuotaCommitResult.NotConsumed(
                reason = "Kota yalnızca sunucu doğrulamalı yapay zekâ işlemlerinde tüketilir."
            )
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

    private fun isSignedInServerAuthoritative(): Boolean {
        val currentUid = latestUserId.value?.trim().orEmpty()
        if (currentUid.isEmpty()) return false
        return entitlementRepository is com.nasrii0133.anla.gateway.FutureServerEntitlementRepository
    }

    private fun resolveEffectiveFreeEntitlement(
        entitlement: UserEntitlement,
        localUsedDocuments: Int
    ): UserEntitlement {
        if (entitlement.plan != PlanTier.FREE) return entitlement
        val safeLocalUsed = localUsedDocuments.coerceAtLeast(0)
        val authoritativeUsed = when (entitlement.source) {
            EntitlementSource.SERVER_VERIFIED -> entitlement.freeUsedDocuments.coerceAtLeast(0)
            EntitlementSource.CACHED_DISPLAY_ONLY -> if (!entitlement.isGuest) {
                entitlement.freeUsedDocuments.coerceAtLeast(0)
            } else {
                maxOf(entitlement.freeUsedDocuments.coerceAtLeast(0), safeLocalUsed)
            }
            EntitlementSource.LOCAL_FREE,
            EntitlementSource.UNKNOWN -> safeLocalUsed
        }
        return entitlement.copy(freeUsedDocuments = authoritativeUsed)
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
