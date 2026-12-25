package com.nasrii0133.anla.quota

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

val Context.anlaQuotaDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "anla_document_quota"
)

interface DocumentQuotaRepository {
    val quotaStateFlow: Flow<DocumentQuotaState>
    suspend fun getCurrentState(): DocumentQuotaState
    suspend fun canProcessDocument(documentHash: String): QuotaCheckResult
    suspend fun recordSuccessfulDocument(documentHash: String): QuotaCommitResult
}

class DataStoreDocumentQuotaRepository(
    private val dataStore: DataStore<Preferences>,
    private val maxFreeDocuments: Int = FREE_PLAN_DOCUMENT_LIMIT,
    private val entitlementProvider: SubscriptionEntitlementProvider = FreeOnlyEntitlementProvider
) : DocumentQuotaRepository {

    private val writeMutex = Mutex()

    private val safePreferencesFlow: Flow<Preferences> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }

    override val quotaStateFlow: Flow<DocumentQuotaState> = safePreferencesFlow.map { prefs ->
        mapPreferencesToState(prefs)
    }

    override suspend fun getCurrentState(): DocumentQuotaState {
        return mapPreferencesToState(safePreferencesFlow.first())
    }

    override suspend fun canProcessDocument(documentHash: String): QuotaCheckResult {
        val normalizedHash = normalizeHash(documentHash)
            ?: return QuotaCheckResult.InvalidDocument("Geçerli bir belge kimliği oluşturulamadı.")

        return writeMutex.withLock {
            val state = mapPreferencesToState(safePreferencesFlow.first())
            when {
                state.plan == SubscriptionTier.PREMIUM -> QuotaCheckResult.Allowed(
                    documentHash = normalizedHash,
                    alreadyCounted = state.isKnownDocument(normalizedHash),
                    remainingBefore = Int.MAX_VALUE
                )

                state.isKnownDocument(normalizedHash) -> QuotaCheckResult.Allowed(
                    documentHash = normalizedHash,
                    alreadyCounted = true,
                    remainingBefore = state.remainingDocuments
                )

                state.remainingDocuments > 0 -> QuotaCheckResult.Allowed(
                    documentHash = normalizedHash,
                    alreadyCounted = false,
                    remainingBefore = state.remainingDocuments
                )

                else -> QuotaCheckResult.LimitReached(
                    documentHash = normalizedHash,
                    usedDocuments = state.usedDocuments,
                    maxDocuments = state.maxFreeDocuments
                )
            }
        }
    }

    override suspend fun recordSuccessfulDocument(documentHash: String): QuotaCommitResult {
        val normalizedHash = normalizeHash(documentHash)
            ?: return QuotaCommitResult.NotConsumed("Geçerli bir belge kimliği oluşturulamadı.")

        return writeMutex.withLock {
            val tier = entitlementProvider.currentTier()
            var result: QuotaCommitResult = QuotaCommitResult.NotConsumed("Kota güncellenemedi.")

            dataStore.edit { prefs ->
                val existingHashes = sanitizeHashes(prefs[KEY_PROCESSED_DOCUMENT_HASHES])

                if (normalizedHash in existingHashes) {
                    val used = existingHashes.size
                    prefs[KEY_USED_DOCUMENT_COUNT] = used
                    result = QuotaCommitResult.AlreadyCounted(
                        documentHash = normalizedHash,
                        usedDocuments = used,
                        remainingDocuments = computeRemaining(tier, used)
                    )
                    return@edit
                }

                if (tier == SubscriptionTier.FREE && existingHashes.size >= maxFreeDocuments) {
                    prefs[KEY_USED_DOCUMENT_COUNT] = existingHashes.size
                    result = QuotaCommitResult.LimitReached(
                        documentHash = normalizedHash,
                        usedDocuments = existingHashes.size,
                        maxDocuments = maxFreeDocuments
                    )
                    return@edit
                }

                val updatedHashes = existingHashes + normalizedHash
                val updatedCount = updatedHashes.size
                prefs[KEY_PROCESSED_DOCUMENT_HASHES] = updatedHashes
                prefs[KEY_USED_DOCUMENT_COUNT] = updatedCount

                result = QuotaCommitResult.Consumed(
                    documentHash = normalizedHash,
                    usedDocuments = updatedCount,
                    remainingDocuments = computeRemaining(tier, updatedCount)
                )
            }

            result
        }
    }

    private fun mapPreferencesToState(prefs: Preferences): DocumentQuotaState {
        val hashes = sanitizeHashes(prefs[KEY_PROCESSED_DOCUMENT_HASHES])
        return DocumentQuotaState(
            plan = entitlementProvider.currentTier(),
            maxFreeDocuments = maxFreeDocuments,
            processedDocumentHashes = hashes,
            isLoaded = true
        )
    }

    private fun computeRemaining(tier: SubscriptionTier, usedDocuments: Int): Int {
        return if (tier == SubscriptionTier.PREMIUM) {
            Int.MAX_VALUE
        } else {
            (maxFreeDocuments - usedDocuments).coerceAtLeast(0)
        }
    }

    private fun sanitizeHashes(raw: Set<String>?): Set<String> {
        if (raw.isNullOrEmpty()) return emptySet()
        return raw.mapNotNull { normalizeHash(it) }.toSet()
    }

    private fun normalizeHash(hash: String): String? {
        val cleaned = hash.trim().lowercase()
        return cleaned.takeIf { it.isNotEmpty() }
    }

    companion object {
        val KEY_USED_DOCUMENT_COUNT = intPreferencesKey("used_document_count")
        val KEY_PROCESSED_DOCUMENT_HASHES = stringSetPreferencesKey("processed_document_hashes")
    }
}
