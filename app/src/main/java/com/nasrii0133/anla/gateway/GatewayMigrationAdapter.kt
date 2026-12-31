package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.analysis.AnalysisErrorType
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.subscription.EntitlementLoadState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiStateMapper
import com.nasrii0133.anla.subscription.EntitlementRepository
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionCatalog
import com.nasrii0133.anla.subscription.SubscriptionStatus
import com.nasrii0133.anla.subscription.UserEntitlement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Sunucu yetkili [RemoteQuotaSnapshot] / [RemoteEntitlementSnapshot] modelleri ile
 * Faz 5.2 [EntitlementQuotaUiState] / [UserEntitlement] / [AnalysisErrorType] katmanı
 * arasındaki saf Kotlin dönüşüm ve kaynak önceliği adaptörü.
 *
 * Hedef kaynak önceliği:
 * 1. SERVER_VERIFIED uzak anlık görüntü
 * 2. CACHED_DISPLAY_ONLY önbellek (yalnızca UI gösterimi; ücretli yetki üretmez)
 * 3. LOCAL_FREE çevrimdışı durum
 * 4. UNKNOWN / hata durumu
 */
object GatewayMigrationAdapter {

    fun toUserEntitlement(
        remoteQuota: RemoteQuotaSnapshot,
        isOfflineCacheOnly: Boolean = false
    ): UserEntitlement {
        val remoteEnt = remoteQuota.entitlement
        val cleanUid = (remoteEnt.userId ?: remoteQuota.userId)?.trim()?.takeIf { it.isNotEmpty() }

        if (cleanUid == null) {
            return UserEntitlement.guestFree(
                freeUsedDocuments = remoteQuota.consumedUniqueDocuments.coerceAtLeast(0)
            )
        }

        val resolvedSource = when {
            isOfflineCacheOnly -> EntitlementSource.CACHED_DISPLAY_ONLY
            remoteEnt.source == EntitlementSource.SERVER_VERIFIED -> EntitlementSource.SERVER_VERIFIED
            remoteEnt.source == EntitlementSource.LOCAL_FREE -> EntitlementSource.LOCAL_FREE
            else -> EntitlementSource.UNKNOWN
        }

        // Güvenlik kuralı: SERVER_VERIFIED olmayan hiçbir kaynak Plus/Pro yetkisi aktif edemez.
        val resolvedPlan = if (
            resolvedSource == EntitlementSource.SERVER_VERIFIED &&
            remoteEnt.plan.isPaidTier
        ) {
            remoteEnt.plan
        } else {
            PlanTier.FREE
        }

        val resolvedStatus = when {
            resolvedPlan.isPaidTier -> remoteEnt.status
            resolvedSource == EntitlementSource.SERVER_VERIFIED &&
                (remoteEnt.status == SubscriptionStatus.EXPIRED ||
                    remoteEnt.status == SubscriptionStatus.REVOKED ||
                    remoteEnt.status == SubscriptionStatus.ON_HOLD ||
                    remoteEnt.status == SubscriptionStatus.PAUSED) -> remoteEnt.status
            else -> SubscriptionStatus.NONE
        }

        return UserEntitlement(
            plan = resolvedPlan,
            subscriptionStatus = resolvedStatus,
            userId = cleanUid,
            productId = remoteEnt.productId ?: resolvedPlan.googlePlayProductId,
            periodEndMillis = remoteEnt.validUntilMillis,
            autoRenewing = remoteEnt.autoRenewing,
            verifiedAtMillis = remoteEnt.verifiedAtMillis
                ?: remoteQuota.verifiedAtMillis
                ?: if (resolvedSource == EntitlementSource.SERVER_VERIFIED) System.currentTimeMillis() else null,
            source = resolvedSource,
            freeUsedDocuments = remoteQuota.consumedUniqueDocuments.coerceAtLeast(0),
            plusCycleUsedDocuments = remoteEnt.plusCycleUsedDocuments.coerceAtLeast(0),
            currentCycleId = remoteEnt.currentCycleId
        )
    }

    /**
     * Sunucu anlık görüntüsü ile yerel DataStore durumunu güvenli öncelik sırasıyla
     * mevcut Faz 5.2 [EntitlementQuotaUiState] modeline eşler.
     */
    fun resolveUiState(
        remoteSnapshot: RemoteQuotaSnapshot?,
        localFallbackQuota: DocumentQuotaState,
        isOfflineDisplayOnly: Boolean = false,
        isOperationInProgress: Boolean = false
    ): EntitlementQuotaUiState {
        if (remoteSnapshot == null) {
            return EntitlementQuotaUiStateMapper.map(
                entitlementLoadState = EntitlementLoadState.Ready(
                    UserEntitlement.guestFree(freeUsedDocuments = localFallbackQuota.usedDocuments)
                ),
                quotaState = localFallbackQuota,
                isOperationInProgress = isOperationInProgress
            )
        }

        val mappedEntitlement = toUserEntitlement(
            remoteQuota = remoteSnapshot,
            isOfflineCacheOnly = isOfflineDisplayOnly
        )

        val maxLimit = remoteSnapshot.freeUniqueDocumentLimit.coerceAtLeast(1)
        val clampedUsed = remoteSnapshot.consumedUniqueDocuments.coerceIn(0, maxLimit)
        val syntheticQuotaHashes = (1..clampedUsed).map { idx -> "server_doc_slot_$idx" }.toSet()

        val authoritativeQuotaState = DocumentQuotaState(
            maxFreeDocuments = maxLimit,
            processedDocumentHashes = syntheticQuotaHashes,
            isLoaded = true
        )

        val decisionMessage = when {
            !remoteSnapshot.aiEnabled || remoteSnapshot.quotaStatus == ServerQuotaStatus.KILL_SWITCH_ACTIVE ->
                "Yapay zekâ servisi şu anda geçici olarak duraklatılmıştır."
            remoteSnapshot.quotaStatus == ServerQuotaStatus.GLOBAL_LIMIT_EXCEEDED ->
                "Sistem günlük yapay zekâ kapasitesine ulaştı. Lütfen daha sonra tekrar deneyin."
            remoteSnapshot.quotaStatus == ServerQuotaStatus.TOKEN_BUDGET_EXCEEDED ->
                "Günlük yapay zekâ token bütçenize ulaştınız."
            remoteSnapshot.quotaStatus == ServerQuotaStatus.RATE_LIMITED ->
                "Kısa sürede çok fazla istek gönderildi. Lütfen bekleyip tekrar deneyin."
            else -> null
        }

        return EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = EntitlementLoadState.Ready(mappedEntitlement),
            quotaState = authoritativeQuotaState,
            isOperationInProgress = isOperationInProgress,
            lastDecisionMessage = decisionMessage
        )
    }

    fun toAnalysisErrorType(error: GatewayError): AnalysisErrorType {
        return when (error.category) {
            GatewayErrorCategory.UNAUTHENTICATED,
            GatewayErrorCategory.ACCOUNT_DELETED,
            GatewayErrorCategory.APP_CHECK_FAILED -> AnalysisErrorType.APP_CHECK_FAILED
            GatewayErrorCategory.REQUIRES_RECENT_LOGIN,
            GatewayErrorCategory.EMAIL_VERIFICATION_REQUIRED -> AnalysisErrorType.CONFIGURATION_ERROR
            GatewayErrorCategory.INVALID_REQUEST,
            GatewayErrorCategory.PAGE_LIMIT_EXCEEDED,
            GatewayErrorCategory.IDEMPOTENCY_CONFLICT -> AnalysisErrorType.UNKNOWN
            GatewayErrorCategory.QUOTA_EXHAUSTED,
            GatewayErrorCategory.FEATURE_RIGHT_EXHAUSTED,
            GatewayErrorCategory.RATE_LIMITED,
            GatewayErrorCategory.TOKEN_BUDGET_EXCEEDED,
            GatewayErrorCategory.GLOBAL_LIMIT_EXCEEDED -> AnalysisErrorType.RATE_LIMITED
            GatewayErrorCategory.KILL_SWITCH_ACTIVE -> AnalysisErrorType.CONFIGURATION_ERROR
            GatewayErrorCategory.OPERATION_IN_PROGRESS,
            GatewayErrorCategory.BILLING_VERIFICATION_FAILED,
            GatewayErrorCategory.BILLING_PROVIDER_UNCONFIGURED,
            GatewayErrorCategory.PROVIDER_UNAVAILABLE -> AnalysisErrorType.SERVER_ERROR
            GatewayErrorCategory.PURCHASE_TOKEN_OWNERSHIP_CONFLICT -> AnalysisErrorType.CONFIGURATION_ERROR
            GatewayErrorCategory.TIMEOUT -> AnalysisErrorType.TIMEOUT
            GatewayErrorCategory.NETWORK_OFFLINE -> AnalysisErrorType.NO_INTERNET
            GatewayErrorCategory.SAFETY_BLOCKED -> AnalysisErrorType.SAFETY_BLOCKED
            GatewayErrorCategory.CANCELLED,
            GatewayErrorCategory.UNKNOWN -> AnalysisErrorType.UNKNOWN
        }
    }
}

/**
 * Faz 5.4+ sunucu doğrulamalı [EntitlementRepository] geçiş uygulaması.
 *
 * - Kimliği doğrulanmış kullanıcı için [SecureAnalysisGateway.getQuotaStatus] sonucunu kullanır.
 * - Çevrimdışı/hata durumunda varsa önbelleği yalnızca [EntitlementSource.CACHED_DISPLAY_ONLY]
 *   ve FREE plan sınırında sunar; asla sahte Plus/Pro yetkisi vermez.
 * - Kullanıcı değişiminde önceki kullanıcının önbelleğini temizler.
 */
class FutureServerEntitlementRepository(
    private val gatewayProvider: (String) -> SecureAnalysisGateway,
    private val localFreeUsedProvider: suspend () -> Int = { 0 },
    private val onServerSnapshotSynced: (suspend (String, RemoteQuotaSnapshot) -> Unit)? = null
) : EntitlementRepository {

    private val mutex = Mutex()
    private val scopedCache = MutableStateFlow<Map<String, EntitlementLoadState>>(emptyMap())
    private val remoteSnapshots = MutableStateFlow<Map<String, RemoteQuotaSnapshot>>(emptyMap())

    override fun observeEntitlement(userId: String?): Flow<EntitlementLoadState> {
        val key = scopeKey(userId)
        return scopedCache.map { map ->
            map[key] ?: defaultInitialState(userId)
        }
    }

    fun observeRemoteQuotaSnapshot(userId: String?): Flow<RemoteQuotaSnapshot?> {
        val key = scopeKey(userId)
        return remoteSnapshots.map { it[key] }
    }

    /**
     * Başarılı bir sunucu analiz veya kota çağrısından dönen doğrulanmış [RemoteQuotaSnapshot]
     * sonucunu ek bir ağ çağrısı yapmadan reaktif duruma yansıtır.
     */
    suspend fun applyServerQuotaSnapshot(snapshot: RemoteQuotaSnapshot) {
        val cleanUid = (snapshot.entitlement.userId ?: snapshot.userId)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return
        val key = scopeKey(cleanUid)
        val mapped = GatewayMigrationAdapter.toUserEntitlement(
            remoteQuota = snapshot,
            isOfflineCacheOnly = false
        )
        val ready = EntitlementLoadState.Ready(mapped)
        mutex.withLock {
            scopedCache.value = scopedCache.value + (key to ready)
            remoteSnapshots.value = remoteSnapshots.value + (key to snapshot)
        }
        onServerSnapshotSynced?.invoke(cleanUid, snapshot)
    }

    override suspend fun getCurrentEntitlement(userId: String?): UserEntitlement {
        val cleanUid = userId?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanUid == null) {
            val localUsed = localFreeUsedProvider().coerceAtLeast(0)
            return UserEntitlement.guestFree(freeUsedDocuments = localUsed)
        }

        val state = refreshEntitlement(cleanUid)
        return when (state) {
            is EntitlementLoadState.Ready -> state.entitlement
            is EntitlementLoadState.Error -> state.cachedEntitlement
                ?: UserEntitlement.signedInFree(
                    userId = cleanUid,
                    freeUsedDocuments = localFreeUsedProvider().coerceAtLeast(0),
                    source = EntitlementSource.CACHED_DISPLAY_ONLY
                )
            EntitlementLoadState.Loading -> UserEntitlement.signedInFree(
                userId = cleanUid,
                freeUsedDocuments = localFreeUsedProvider().coerceAtLeast(0),
                source = EntitlementSource.CACHED_DISPLAY_ONLY
            )
        }
    }

    override suspend fun refreshEntitlement(userId: String?): EntitlementLoadState {
        val cleanUid = userId?.trim()?.takeIf { it.isNotEmpty() }
        val key = scopeKey(cleanUid)

        if (cleanUid == null) {
            val guest = UserEntitlement.guestFree(freeUsedDocuments = localFreeUsedProvider().coerceAtLeast(0))
            val ready = EntitlementLoadState.Ready(guest)
            mutex.withLock { scopedCache.value = scopedCache.value + (key to ready) }
            return ready
        }

        return try {
            val snapshot = gatewayProvider(cleanUid).getQuotaStatus()
            if (snapshot.emailVerificationRequired && snapshot.plan == PlanTier.FREE) {
                val pendingVerification = UserEntitlement.signedInFree(
                    userId = cleanUid,
                    freeUsedDocuments = 0,
                    source = EntitlementSource.CACHED_DISPLAY_ONLY
                ).copy(verifiedAtMillis = null)
                val errState = EntitlementLoadState.Error(
                    message = "Ücretsiz tarama hakkınızı kullanmak için önce e-posta adresinizi doğrulayın.",
                    cachedEntitlement = pendingVerification
                )
                mutex.withLock {
                    scopedCache.value = scopedCache.value + (key to errState)
                    remoteSnapshots.value = remoteSnapshots.value + (key to snapshot)
                }
                return errState
            }
            val mapped = GatewayMigrationAdapter.toUserEntitlement(
                remoteQuota = snapshot,
                isOfflineCacheOnly = false
            )
            val ready = EntitlementLoadState.Ready(mapped)
            mutex.withLock {
                scopedCache.value = scopedCache.value + (key to ready)
                remoteSnapshots.value = remoteSnapshots.value + (key to snapshot)
            }
            onServerSnapshotSynced?.invoke(cleanUid, snapshot)
            ready
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            val localUsed = localFreeUsedProvider().coerceAtLeast(0)
            val previous = when (val prevState = scopedCache.value[key]) {
                is EntitlementLoadState.Ready -> prevState.entitlement
                is EntitlementLoadState.Error -> prevState.cachedEntitlement
                else -> null
            }
            val safeCachedUsed = maxOf(previous?.freeUsedDocuments ?: 0, localUsed)
            val displayOnlyCache = if (previous != null && previous.verifiedAtMillis != null) {
                // Oturum içinde daha önce sunucu doğrulaması alınmışsa son doğrulanmış kullanım korunur.
                previous.copy(
                    plan = PlanTier.FREE,
                    subscriptionStatus = SubscriptionStatus.NONE,
                    source = EntitlementSource.CACHED_DISPLAY_ONLY,
                    freeUsedDocuments = safeCachedUsed
                )
            } else {
                // Oturum açık kullanıcı için sunucuya hiç erişilemediyse yanıltıcı 5/5 gösterilmemesi için
                // verifiedAtMillis = null ile doğrulanmamış durum işaretlenir.
                UserEntitlement.signedInFree(
                    userId = cleanUid,
                    freeUsedDocuments = safeCachedUsed,
                    source = EntitlementSource.CACHED_DISPLAY_ONLY
                ).copy(verifiedAtMillis = null)
            }
            val errMessage = if (displayOnlyCache.verifiedAtMillis != null) {
                "Sunucu kota bilgisi yenilenemedi; son doğrulanmış kullanım gösteriliyor."
            } else {
                "Sunucu kota bilgisi doğrulanamadı. İnternet bağlantınızı kontrol edip tekrar deneyin."
            }
            val errState = EntitlementLoadState.Error(
                message = errMessage,
                cachedEntitlement = displayOnlyCache
            )
            mutex.withLock { scopedCache.value = scopedCache.value + (key to errState) }
            errState
        }
    }

    override suspend fun clearCachedEntitlementForUserSwitch(previousUserId: String?) {
        val prevKey = scopeKey(previousUserId)
        mutex.withLock {
            scopedCache.value = scopedCache.value - prevKey
            remoteSnapshots.value = remoteSnapshots.value - prevKey
        }
    }

    private fun defaultInitialState(userId: String?): EntitlementLoadState {
        val cleanUid = userId?.trim()?.takeIf { it.isNotEmpty() }
        return if (cleanUid == null) {
            EntitlementLoadState.Ready(UserEntitlement.guestFree())
        } else {
            EntitlementLoadState.Loading
        }
    }

    private fun scopeKey(userId: String?): String {
        val clean = userId?.trim().orEmpty()
        return if (clean.isEmpty()) "guest" else "user:$clean"
    }
}
