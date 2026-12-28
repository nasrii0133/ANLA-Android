package com.nasrii0133.anla.history

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface DocumentHistoryRepository {
    fun observeHistory(
        ownerScope: String,
        query: String = "",
        filter: HistoryDocumentFilter = HistoryDocumentFilter.ALL
    ): Flow<List<DocumentHistoryItem>>

    fun observeTotalCount(ownerScope: String): Flow<Int>

    fun observeItem(ownerScope: String, id: Long): Flow<DocumentHistoryItem?>

    suspend fun getItem(ownerScope: String, id: Long): DocumentHistoryItem?

    suspend fun findByHash(ownerScope: String, documentHash: String): DocumentHistoryItem? = null

    suspend fun saveAnalysis(input: HistorySaveInput): HistorySaveResult

    suspend fun deleteItem(ownerScope: String, id: Long): HistoryDeleteResult

    suspend fun clearAllForOwner(ownerScope: String): HistoryDeleteResult
}

class RoomDocumentHistoryRepository(
    private val dao: DocumentHistoryDao,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.currentTimeMillis() }
) : DocumentHistoryRepository {

    private val writeMutex = Mutex()

    override fun observeHistory(
        ownerScope: String,
        query: String,
        filter: HistoryDocumentFilter
    ): Flow<List<DocumentHistoryItem>> {
        val cleanScope = normalizeScope(ownerScope)
        val normalizedQuery = TurkishSearchNormalizer.normalizeForSearch(query)
        val applyQuery = normalizedQuery.isNotEmpty()
        val applyTypeFilter = !filter.isAll

        val flow = if (!applyQuery && !applyTypeFilter) {
            dao.observeAllForOwner(cleanScope)
        } else {
            dao.observeFiltered(
                ownerScope = cleanScope,
                applyQuery = applyQuery,
                likePattern = TurkishSearchNormalizer.toSqlLikePattern(normalizedQuery),
                applyTypeFilter = applyTypeFilter,
                documentTypes = filter.documentTypes
            )
        }
        return flow.map { list -> list.map { it.toDomainModel() } }
    }

    override fun observeTotalCount(ownerScope: String): Flow<Int> {
        return dao.observeCountForOwner(normalizeScope(ownerScope))
    }

    override fun observeItem(ownerScope: String, id: Long): Flow<DocumentHistoryItem?> {
        return dao.observeById(normalizeScope(ownerScope), id).map { it?.toDomainModel() }
    }

    override suspend fun getItem(ownerScope: String, id: Long): DocumentHistoryItem? {
        return withContext(ioDispatcher) {
            dao.getById(normalizeScope(ownerScope), id)?.toDomainModel()
        }
    }

    override suspend fun findByHash(ownerScope: String, documentHash: String): DocumentHistoryItem? {
        val cleanHash = documentHash.trim().lowercase()
        if (cleanHash.isEmpty()) return null
        return withContext(ioDispatcher) {
            dao.findByHash(normalizeScope(ownerScope), cleanHash)?.toDomainModel()
        }
    }

    override suspend fun saveAnalysis(input: HistorySaveInput): HistorySaveResult {
        val cleanHash = input.documentHash.trim().lowercase()
        if (cleanHash.isEmpty()) {
            return HistorySaveResult.Skipped("Belge parmak izi bulunamadığı için geçmişe kaydedilmedi.")
        }

        val cleanSummary = input.summary.trim()
        val cleanQuickSummary = input.quickSummary.trim()
        if (cleanSummary.isEmpty() && cleanQuickSummary.isEmpty()) {
            return HistorySaveResult.Skipped("Kaydedilecek analiz özeti bulunamadı.")
        }

        val cleanScope = normalizeScope(input.ownerScope)
        val cleanName = input.displayName.trim().ifEmpty { "Adsız Belge" }
        val normalizedName = TurkishSearchNormalizer.normalizeForSearch(cleanName)
        val cleanKeyPoints = input.keyPoints.map { it.trim() }.filter { it.isNotEmpty() }
        val cleanTerms = input.difficultTerms.filter {
            it.term.trim().isNotEmpty() && it.explanation.trim().isNotEmpty()
        }
        val cleanCritical = input.criticalDetails.map { it.trim() }.filter { it.isNotEmpty() }

        return withContext(ioDispatcher) {
            writeMutex.withLock {
                try {
                    val now = clock()
                    val existing = dao.findByHash(cleanScope, cleanHash)
                    if (existing == null) {
                        val entity = DocumentHistoryEntity(
                            ownerScope = cleanScope,
                            documentHash = cleanHash,
                            displayName = cleanName,
                            displayNameNormalized = normalizedName,
                            mimeType = input.mimeType?.trim()?.takeIf { it.isNotEmpty() },
                            documentType = input.documentType,
                            extractionMethod = input.extractionMethod,
                            pageCount = input.pageCount,
                            createdAt = now,
                            updatedAt = now,
                            analysisSource = input.analysisSource,
                            analysisStatus = input.analysisStatus,
                            documentTopic = input.documentTopic.trim(),
                            detectedLanguage = input.detectedLanguage.trim(),
                            summary = cleanSummary,
                            quickSummary = cleanQuickSummary,
                            keyPoints = cleanKeyPoints,
                            difficultTerms = cleanTerms,
                            criticalDetails = cleanCritical,
                            analysisNotice = input.analysisNotice?.trim()?.takeIf { it.isNotEmpty() },
                            schemaVersion = DocumentHistoryItem.CURRENT_HISTORY_SCHEMA_VERSION
                        )
                        val newId = dao.insert(entity)
                        HistorySaveResult.Saved(id = newId, wasUpdated = false)
                    } else {
                        // Aynı belge tekrar işlendiğinde kayıt çoğaltılmaz; mevcut kayıt güncellenir.
                        // Zengin AI analizi varsa, yalnızca hızlı özet üretildiğinde AI alanları ezilmez.
                        val preserveExistingAi = existing.analysisStatus == HistoryAnalysisStatus.COMPLETED_AI &&
                            input.analysisStatus == HistoryAnalysisStatus.COMPLETED_QUICK_SUMMARY

                        val updated = if (preserveExistingAi) {
                            existing.copy(
                                displayName = cleanName,
                                displayNameNormalized = normalizedName,
                                mimeType = input.mimeType?.trim()?.takeIf { it.isNotEmpty() } ?: existing.mimeType,
                                pageCount = input.pageCount ?: existing.pageCount,
                                extractionMethod = input.extractionMethod ?: existing.extractionMethod,
                                quickSummary = cleanQuickSummary.ifEmpty { existing.quickSummary },
                                updatedAt = now
                            )
                        } else {
                            existing.copy(
                                displayName = cleanName,
                                displayNameNormalized = normalizedName,
                                mimeType = input.mimeType?.trim()?.takeIf { it.isNotEmpty() } ?: existing.mimeType,
                                documentType = input.documentType,
                                extractionMethod = input.extractionMethod ?: existing.extractionMethod,
                                pageCount = input.pageCount ?: existing.pageCount,
                                updatedAt = now,
                                analysisSource = input.analysisSource,
                                analysisStatus = input.analysisStatus,
                                documentTopic = input.documentTopic.trim(),
                                detectedLanguage = input.detectedLanguage.trim(),
                                summary = cleanSummary.ifEmpty { existing.summary },
                                quickSummary = cleanQuickSummary.ifEmpty { existing.quickSummary },
                                keyPoints = cleanKeyPoints,
                                difficultTerms = cleanTerms,
                                criticalDetails = cleanCritical,
                                analysisNotice = input.analysisNotice?.trim()?.takeIf { it.isNotEmpty() },
                                schemaVersion = DocumentHistoryItem.CURRENT_HISTORY_SCHEMA_VERSION
                            )
                        }
                        dao.update(updated)
                        HistorySaveResult.Saved(id = existing.id, wasUpdated = true)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    HistorySaveResult.Error(
                        "Analiz sonucu yerel geçmişe kaydedilemedi; mevcut analiz sonucunuz ekranda korunuyor."
                    )
                }
            }
        }
    }

    override suspend fun deleteItem(ownerScope: String, id: Long): HistoryDeleteResult {
        val cleanScope = normalizeScope(ownerScope)
        return withContext(ioDispatcher) {
            writeMutex.withLock {
                try {
                    val deleted = dao.deleteById(cleanScope, id)
                    HistoryDeleteResult.Success(deletedCount = deleted)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    HistoryDeleteResult.Error("Belge geçmişten silinemedi. Lütfen tekrar deneyin.")
                }
            }
        }
    }

    override suspend fun clearAllForOwner(ownerScope: String): HistoryDeleteResult {
        val cleanScope = normalizeScope(ownerScope)
        return withContext(ioDispatcher) {
            writeMutex.withLock {
                try {
                    val deleted = dao.deleteAllForOwner(cleanScope)
                    HistoryDeleteResult.Success(deletedCount = deleted)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    HistoryDeleteResult.Error("Belge geçmişi temizlenemedi. Lütfen tekrar deneyin.")
                }
            }
        }
    }

    private fun normalizeScope(ownerScope: String): String {
        return ownerScope.trim().ifEmpty { HistoryOwnerScope.GUEST }
    }

    companion object {
        fun create(context: Context): RoomDocumentHistoryRepository {
            return RoomDocumentHistoryRepository(
                dao = AnlaDatabase.getInstance(context).documentHistoryDao()
            )
        }
    }
}
