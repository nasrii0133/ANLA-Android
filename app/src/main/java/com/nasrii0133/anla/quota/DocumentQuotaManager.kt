package com.nasrii0133.anla.quota

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

class DocumentQuotaManager(
    private val repository: DocumentQuotaRepository
) {
    val quotaStateFlow: Flow<DocumentQuotaState> = repository.quotaStateFlow

    suspend fun getCurrentState(): DocumentQuotaState = repository.getCurrentState()

    suspend fun checkBeforeProcessing(documentHash: String): QuotaCheckResult {
        return repository.canProcessDocument(documentHash)
    }

    suspend fun commitSuccessfulProcessing(documentHash: String): QuotaCommitResult {
        return repository.recordSuccessfulDocument(documentHash)
    }

    fun skipOnFailureOrCancel(reason: String): QuotaCommitResult {
        return QuotaCommitResult.NotConsumed(reason)
    }

    /**
     * Kota kontrolünü işlem başlamadan önce uygular; yalnızca işlem başarıyla
     * tamamlandığında (true döndüğünde) hak düşer. Hata veya iptal durumunda hak düşmez.
     */
    suspend fun processDocumentWithQuota(
        documentHash: String,
        processOperation: suspend () -> Boolean
    ): QuotaCommitResult {
        when (val check = checkBeforeProcessing(documentHash)) {
            is QuotaCheckResult.InvalidDocument -> {
                return QuotaCommitResult.NotConsumed(check.reason)
            }

            is QuotaCheckResult.LimitReached -> {
                return QuotaCommitResult.LimitReached(
                    documentHash = check.documentHash,
                    usedDocuments = check.usedDocuments,
                    maxDocuments = check.maxDocuments
                )
            }

            is QuotaCheckResult.Allowed -> Unit
        }

        val succeeded = try {
            processOperation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return skipOnFailureOrCancel("İşlem başarısız olduğu için kota düşülmedi.")
        }

        return if (succeeded) {
            commitSuccessfulProcessing(documentHash)
        } else {
            skipOnFailureOrCancel("Belgeden okunabilir içerik çıkarılamadığı için kota düşülmedi.")
        }
    }

    companion object {
        fun create(context: Context): DocumentQuotaManager {
            val appContext = context.applicationContext
            val repository = DataStoreDocumentQuotaRepository(
                dataStore = appContext.anlaQuotaDataStore,
                maxFreeDocuments = FREE_PLAN_DOCUMENT_LIMIT,
                entitlementProvider = FreeOnlyEntitlementProvider
            )
            return DocumentQuotaManager(repository)
        }
    }
}
