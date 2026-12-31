package com.nasrii0133.anla.subscription

import com.nasrii0133.anla.gateway.OperationId
import com.nasrii0133.anla.gateway.RegisterDocumentScanRequest
import com.nasrii0133.anla.gateway.RegisterDocumentScanResult
import com.nasrii0133.anla.history.HistoryOwnerScope
import com.nasrii0133.anla.quota.DocumentFeatureType
import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.quota.DocumentRightsRepository
import com.nasrii0133.anla.quota.PendingDocumentScanRecord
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * ANLA belge-merkezli ana tarama kotası ve üyelik durumu koordinatörü.
 *
 * Temel kural:
 * - 1 benzersiz belge = 1 ana tarama hakkı (FREE toplam 5 benzersiz belge).
 * - Aynı belge tekrarında (canonical content hash veya dosya SHA-256 eşleşmesi) yeni hak düşmez.
 * - Oturum açık kullanıcılarda sunucu (`registerDocumentScanGateway` / `getQuotaStatusGateway`)
 *   nihai otoritedir; çevrimdışı durumlarda bekleyen kayıt kuyruğa alınıp çevrimiçi olunca eşitlenir.
 * - Misafir oturumda yerel DataStore tek kaynaktır ve kullanıcı hesabına sızmaz.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QuotaEntitlementCoordinator(
    private val quotaManager: DocumentQuotaManager,
    private val entitlementRepository: EntitlementRepository,
    private val authUserIdFlow: Flow<String?>,
    private val scope: CoroutineScope,
    private val policyEvaluator: QuotaPolicyEvaluator = QuotaPolicyEvaluator(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    sharingStarted: SharingStarted = SharingStarted.WhileSubscribed(5_000L),
    private val documentRightsRepository: DocumentRightsRepository? = null,
    private val documentScanRegistrar: (suspend (RegisterDocumentScanRequest) -> RegisterDocumentScanResult)? = null,
    private val requireAuthenticatedAccountForRealScans: Boolean = false
) {

    companion object {
        const val GUEST_SIGN_IN_REQUIRED_MESSAGE =
            "5 ücretsiz belge tarama hakkını güvenle kullanmak için Google veya doğrulanmış e-posta hesabınla giriş yap. Misafir olarak uygulamayı incelemeye devam edebilirsin."
    }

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
                    reconcilePendingScansForUser(normalizedUid)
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
                if (!currentUid.isNullOrBlank()) {
                    reconcilePendingScansForUser(currentUid)
                }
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

    fun refreshIfStale(minIntervalMs: Long = 15_000L) {
        val currentUid = latestUserId.value?.trim().orEmpty()
        if (currentUid.isEmpty()) return
        val now = clock()
        if (now - lastServerRefreshAtMillis < minIntervalMs) return
        refresh()
    }

    /**
     * Kamera açılmadan önce mevcut ana tarama kotasını değerlendirir (hak tüketmez).
     * 0/5 dolduğunda yeni kamera taramasını engeller; mevcut belgeler Dosyalar/Geçmiş üzerinden
     * açılmaya ve kullanılmamış özellikleri kullanmaya devam eder.
     */
    suspend fun canStartCameraCapture(): Boolean {
        if (requireAuthenticatedAccountForRealScans && resolveCurrentUserId() == null) {
            lastDecisionMessage.value = GUEST_SIGN_IN_REQUIRED_MESSAGE
            return false
        }
        val currentQuota = quotaManager.getCurrentState()
        val entitlement = fetchSafeEntitlement()
        if (entitlement == null || entitlement.source == EntitlementSource.UNKNOWN) {
            lastDecisionMessage.value = "Üyelik bilgisi doğrulanamadığı için kamera taraması başlatılamadı."
            return false
        }

        val probeEntitlement = resolveEffectiveFreeEntitlement(entitlement, currentQuota.usedDocuments)
        val knownHashesForEval = resolveKnownHashesForUser(entitlement, currentQuota)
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
                lastDecisionMessage.value =
                    "Tarama hakkın kalmadı (${probeDecision.maxDocuments}/${probeDecision.maxDocuments}). " +
                        "Mevcut belgelerinin kullanılmamış özelliklerini kullanmaya devam edebilirsin."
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
     * Belge tarama veya dosya seçimi için erişim kararını değerlendirir (hak tüketmez).
     * Hem [documentHash] hem de opsiyonel [fileHash] üzerinden aynı belge eşleşmesi kontrol edilir.
     */
    suspend fun evaluateDocumentAccess(
        documentHash: String?,
        operationId: String? = null,
        fileHash: String? = null
    ): QuotaDecision {
        if (requireAuthenticatedAccountForRealScans && resolveCurrentUserId() == null) {
            lastDecisionMessage.value = GUEST_SIGN_IN_REQUIRED_MESSAGE
            return QuotaDecision.AccountRequired(requestedPlan = PlanTier.FREE)
        }
        val currentQuota = quotaManager.getCurrentState()
        val entitlement = fetchSafeEntitlement()

        val effectiveEntitlement = entitlement?.let {
            resolveEffectiveFreeEntitlement(it, currentQuota.usedDocuments)
        }
        val knownHashesForEval = resolveKnownHashesForUser(effectiveEntitlement, currentQuota)

        val ownerScope = HistoryOwnerScope.fromUid(resolveCurrentUserId())
        val aliasedCanonicalId = if (documentRightsRepository != null) {
            documentRightsRepository.resolveCanonicalIdForFileHash(ownerScope, fileHash ?: documentHash)
        } else {
            null
        }
        val effectiveHashForLookup = aliasedCanonicalId ?: documentHash

        val decision = policyEvaluator.evaluateDocumentAccess(
            QuotaEvaluationRequest(
                entitlement = effectiveEntitlement,
                documentHash = effectiveHashForLookup,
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
                "Tarama hakkın kalmadı (${decision.maxDocuments}/${decision.maxDocuments}). " +
                    "Mevcut belgelerinin kullanılmamış özelliklerini kullanmaya devam edebilirsin."

            is QuotaDecision.TemporarilyUnavailable -> decision.reason
            is QuotaDecision.AccountRequired -> "Bu plan için ANLA hesabınızla giriş yapmanız gerekir."
            is QuotaDecision.EntitlementExpired -> "Üyelik süreniz sona erdiği için ücretsiz plan kuralları geçerlidir."
            is QuotaDecision.RateLimited -> decision.reason
            is QuotaDecision.InvalidRequest -> decision.reason
        }

        return decision
    }

    /**
     * Belge-merkezli ana tarama kotasının tek tüketim noktası:
     * Yalnızca [ProcessingCompletionOutcome.SUCCEEDED] durumunda ve YENİ benzersiz belge
     * için atomik olarak 1 ana tarama hakkı tüketir.
     *
     * - Aynı belge tekrarında (canonical content hash veya fileHash eşleşmesi): hak düşmez (`AlreadyCounted`).
     * - Hata, iptal, boş belge veya OCR başarısızlığında: 0 hak tüketilir (`NotConsumed`).
     * - Oturum açık kullanıcıda sunucu (`registerDocumentScanGateway`) nihai otoritedir.
     */
    suspend fun registerDocumentScan(
        canonicalDocumentId: String,
        fileHash: String?,
        extractionFeature: DocumentFeatureType,
        outcome: ProcessingCompletionOutcome,
        skipReason: String = "",
        pageCount: Int? = null
    ): QuotaCommitResult {
        if (!policyEvaluator.shouldConsumeQuotaOnCompletion(outcome)) {
            val reason = skipReason.ifBlank {
                when (outcome) {
                    ProcessingCompletionOutcome.FAILED -> "Tarama başarısız oldu; hakkın korunuyor."
                    ProcessingCompletionOutcome.CANCELLED -> "İşlem iptal edildi; hakkın korunuyor."
                    ProcessingCompletionOutcome.SUCCEEDED -> ""
                }
            }
            return quotaManager.skipOnFailureOrCancel(reason)
        }

        val cleanDocId = canonicalDocumentId.trim().lowercase()
        if (cleanDocId.isEmpty()) {
            return quotaManager.skipOnFailureOrCancel("Geçerli belge kimliği oluşturulamadı.")
        }

        val currentUid = resolveCurrentUserId()
        if (requireAuthenticatedAccountForRealScans && currentUid == null) {
            lastDecisionMessage.value = GUEST_SIGN_IN_REQUIRED_MESSAGE
            return QuotaCommitResult.NotConsumed(reason = GUEST_SIGN_IN_REQUIRED_MESSAGE)
        }
        val ownerScope = HistoryOwnerScope.fromUid(currentUid)

        if (currentUid != null && documentScanRegistrar != null) {
            val serverResult = documentScanRegistrar.invoke(
                RegisterDocumentScanRequest(
                    operationId = OperationId.generate("scan"),
                    documentFingerprint = cleanDocId,
                    sourceFileHash = fileHash?.trim()?.lowercase()?.takeIf { it.length == 64 },
                    extractionFeature = extractionFeature,
                    pageCount = pageCount
                )
            )
            return when (serverResult) {
                is RegisterDocumentScanResult.Consumed -> {
                    documentRightsRepository?.registerKnownDocument(
                        ownerScope = ownerScope,
                        canonicalDocumentId = serverResult.documentFingerprint,
                        fileHash = fileHash,
                        extractionFeature = extractionFeature
                    )
                    val snap = serverResult.quotaSnapshot
                    val (effectiveUsed, effectiveRemaining) = when (snap.plan) {
                        PlanTier.PRO -> 0 to Int.MAX_VALUE
                        PlanTier.PLUS -> {
                            val plusLimit = snap.entitlement.plusMonthlyDocumentLimit.coerceAtLeast(1)
                            val plusUsed = snap.entitlement.plusCycleUsedDocuments.coerceIn(0, plusLimit)
                            plusUsed to (plusLimit - plusUsed).coerceAtLeast(0)
                        }
                        PlanTier.FREE -> snap.consumedUniqueDocuments to snap.safeRemainingDocuments
                    }
                    QuotaCommitResult.Consumed(
                        documentHash = serverResult.documentFingerprint,
                        usedDocuments = effectiveUsed,
                        remainingDocuments = effectiveRemaining
                    )
                }

                is RegisterDocumentScanResult.AlreadyCounted -> {
                    documentRightsRepository?.registerKnownDocument(
                        ownerScope = ownerScope,
                        canonicalDocumentId = serverResult.documentFingerprint,
                        fileHash = fileHash,
                        extractionFeature = null
                    )
                    val snap = serverResult.quotaSnapshot
                    val (effectiveUsed, effectiveRemaining) = when (snap.plan) {
                        PlanTier.PRO -> 0 to Int.MAX_VALUE
                        PlanTier.PLUS -> {
                            val plusLimit = snap.entitlement.plusMonthlyDocumentLimit.coerceAtLeast(1)
                            val plusUsed = snap.entitlement.plusCycleUsedDocuments.coerceIn(0, plusLimit)
                            plusUsed to (plusLimit - plusUsed).coerceAtLeast(0)
                        }
                        PlanTier.FREE -> snap.consumedUniqueDocuments to snap.safeRemainingDocuments
                    }
                    QuotaCommitResult.AlreadyCounted(
                        documentHash = serverResult.documentFingerprint,
                        usedDocuments = effectiveUsed,
                        remainingDocuments = effectiveRemaining
                    )
                }

                is RegisterDocumentScanResult.QuotaExhausted -> {
                    val limit = uiState.value.totalDocuments.coerceAtLeast(SubscriptionCatalog.FREE_DOCUMENT_LIMIT)
                    QuotaCommitResult.LimitReached(
                        documentHash = cleanDocId,
                        usedDocuments = limit,
                        maxDocuments = limit
                    )
                }

                is RegisterDocumentScanResult.Failure -> {
                    // Çevrimdışı / geçici sunucu erişim hatası:
                    // Zaten kayıtlı belgeyse hak tüketmeden aç; yeni belgeyse güvenli kuyruğa al ve
                    // sunucu kesin doğrulaması gelmeden sahte SERVER_VERIFIED üretme.
                    val alreadyKnownLocally = documentRightsRepository?.isKnownDocument(
                        ownerScope = ownerScope,
                        canonicalDocumentId = cleanDocId,
                        fileHash = fileHash
                    ) == true
                    val currentUi = uiState.value
                    if (alreadyKnownLocally) {
                        QuotaCommitResult.AlreadyCounted(
                            documentHash = cleanDocId,
                            usedDocuments = currentUi.usedDocuments,
                            remainingDocuments = currentUi.remainingDocuments
                        )
                    } else if (currentUi.hasVerifiedQuota && currentUi.isQuotaExhausted) {
                        QuotaCommitResult.LimitReached(
                            documentHash = cleanDocId,
                            usedDocuments = currentUi.usedDocuments,
                            maxDocuments = currentUi.totalDocuments
                        )
                    } else {
                        documentRightsRepository?.registerKnownDocument(
                            ownerScope = ownerScope,
                            canonicalDocumentId = cleanDocId,
                            fileHash = fileHash,
                            extractionFeature = extractionFeature
                        )
                        documentRightsRepository?.enqueuePendingScan(
                            ownerScope = ownerScope,
                            record = PendingDocumentScanRecord(
                                canonicalDocumentId = cleanDocId,
                                fileHash = fileHash,
                                extractionFeature = extractionFeature
                            )
                        )
                        QuotaCommitResult.NotConsumed(
                            reason = "Çevrimdışı tarama yerel olarak kaydedildi; bağlantı sağlandığında sunucu kotasıyla eşitlenecektir."
                        )
                    }
                }
            }
        }

        // Misafir veya yerel ücretsiz mod: DataStore + DocumentRightsRepository tek kaynaktır.
        val existingAlias = documentRightsRepository?.resolveCanonicalIdForFileHash(ownerScope, fileHash)
        val effectiveGuestDocId = existingAlias ?: cleanDocId
        val commitResult = quotaManager.commitSuccessfulProcessing(effectiveGuestDocId)
        if (commitResult is QuotaCommitResult.Consumed || commitResult is QuotaCommitResult.AlreadyCounted) {
            documentRightsRepository?.registerKnownDocument(
                ownerScope = ownerScope,
                canonicalDocumentId = effectiveGuestDocId,
                fileHash = fileHash,
                extractionFeature = if (commitResult is QuotaCommitResult.Consumed) extractionFeature else null
            )
        }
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

    /**
     * Geriye dönük uyumlu yardımcı yöntem (mevcut birim testleri için korunur).
     */
    suspend fun finishDocumentProcessing(
        documentHash: String,
        outcome: ProcessingCompletionOutcome,
        skipReason: String = ""
    ): QuotaCommitResult {
        return registerDocumentScan(
            canonicalDocumentId = documentHash,
            fileHash = documentHash,
            extractionFeature = DocumentFeatureType.OCR_EXTRACTION,
            outcome = outcome,
            skipReason = skipReason
        )
    }

    suspend fun reconcilePendingScansForUser(uid: String) {
        val cleanUid = uid.trim()
        if (cleanUid.isEmpty() || documentRightsRepository == null || documentScanRegistrar == null) return
        val ownerScope = HistoryOwnerScope.fromUid(cleanUid)
        val pending = documentRightsRepository.getPendingScans(ownerScope)
        if (pending.isEmpty()) return

        for (record in pending) {
            try {
                val res = documentScanRegistrar.invoke(
                    RegisterDocumentScanRequest(
                        operationId = OperationId.generate("sync"),
                        documentFingerprint = record.canonicalDocumentId,
                        sourceFileHash = record.fileHash,
                        extractionFeature = record.extractionFeature
                    )
                )
                if (res is RegisterDocumentScanResult.Consumed ||
                    res is RegisterDocumentScanResult.AlreadyCounted ||
                    res is RegisterDocumentScanResult.QuotaExhausted
                ) {
                    documentRightsRepository.removePendingScan(ownerScope, record.canonicalDocumentId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Çevrimdışıysa bir sonraki yenilemede tekrar denenir.
                break
            }
        }
    }

    private suspend fun resolveCurrentUserId(): String? {
        val observed = latestUserId.value?.trim()?.takeIf { it.isNotEmpty() }
        if (observed != null || hasObservedFirstUser) return observed
        return try {
            authUserIdFlow.first()?.trim()?.takeIf { it.isNotEmpty() }?.also {
                latestUserId.value = it
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun resolveKnownHashesForUser(
        entitlement: UserEntitlement?,
        currentQuota: DocumentQuotaState
    ): Set<String> {
        val currentUid = resolveCurrentUserId()
        val ownerScope = HistoryOwnerScope.fromUid(currentUid)
        val scopedKnown = documentRightsRepository?.getKnownDocumentIds(ownerScope).orEmpty()

        return if (entitlement != null &&
            (entitlement.source == EntitlementSource.SERVER_VERIFIED || !entitlement.isGuest)
        ) {
            // Oturum açık hesapta misafir yerel DataStore hash'leri hesaba sızmaz;
            // yalnızca bu UID'nin sunucudan eşitlenmiş / kayıtlı parmak izleri kullanılır.
            scopedKnown
        } else {
            currentQuota.processedDocumentHashes + scopedKnown
        }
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
