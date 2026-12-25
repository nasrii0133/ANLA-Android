package com.nasrii0133.anla.history

import com.nasrii0133.anla.analysis.AnalysisSource
import com.nasrii0133.anla.analysis.DifficultTerm
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.ExtractionMethod
import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.quota.DocumentQuotaRepository
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.quota.QuotaCheckResult
import com.nasrii0133.anla.quota.QuotaCommitResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Faz 4 — Room kalıcı belge geçmişi JVM birim testleri (25 senaryo).
 */
class DocumentHistoryUnitTest {

    private class FakeDocumentHistoryDao(
        var failNextWrite: Boolean = false,
        var failNextDelete: Boolean = false
    ) : DocumentHistoryDao {
        private var nextId = 1L
        private val rows = MutableStateFlow<List<DocumentHistoryEntity>>(emptyList())

        override suspend fun insert(entity: DocumentHistoryEntity): Long {
            if (failNextWrite) {
                failNextWrite = false
                throw IllegalStateException("Simulated SQLite write error")
            }
            val current = rows.value
            val duplicate = current.any {
                it.ownerScope == entity.ownerScope && it.documentHash == entity.documentHash
            }
            if (duplicate) throw IllegalStateException("UNIQUE constraint failed")
            val id = if (entity.id > 0L) entity.id else nextId++
            rows.value = current + entity.copy(id = id)
            return id
        }

        override suspend fun update(entity: DocumentHistoryEntity): Int {
            if (failNextWrite) {
                failNextWrite = false
                throw IllegalStateException("Simulated SQLite update error")
            }
            val current = rows.value
            val index = current.indexOfFirst { it.id == entity.id }
            if (index < 0) return 0
            val mutable = current.toMutableList()
            mutable[index] = entity
            rows.value = mutable
            return 1
        }

        override suspend fun findByHash(ownerScope: String, documentHash: String): DocumentHistoryEntity? {
            return rows.value.firstOrNull {
                it.ownerScope == ownerScope && it.documentHash == documentHash
            }
        }

        override suspend fun getById(ownerScope: String, id: Long): DocumentHistoryEntity? {
            return rows.value.firstOrNull { it.ownerScope == ownerScope && it.id == id }
        }

        override fun observeById(ownerScope: String, id: Long): Flow<DocumentHistoryEntity?> {
            return rows.map { list -> list.firstOrNull { it.ownerScope == ownerScope && it.id == id } }
        }

        override fun observeAllForOwner(ownerScope: String): Flow<List<DocumentHistoryEntity>> {
            return rows.map { list ->
                list.filter { it.ownerScope == ownerScope }
                    .sortedWith(compareByDescending<DocumentHistoryEntity> { it.updatedAt }.thenByDescending { it.id })
            }
        }

        override fun observeFiltered(
            ownerScope: String,
            applyQuery: Boolean,
            likePattern: String,
            applyTypeFilter: Boolean,
            documentTypes: List<DocumentType>
        ): Flow<List<DocumentHistoryEntity>> {
            val regex = sqlLikeToRegex(likePattern)
            return rows.map { list ->
                list.filter { entity ->
                    entity.ownerScope == ownerScope &&
                        (!applyQuery || regex.matches(entity.displayNameNormalized)) &&
                        (!applyTypeFilter || entity.documentType in documentTypes)
                }.sortedWith(compareByDescending<DocumentHistoryEntity> { it.updatedAt }.thenByDescending { it.id })
            }
        }

        override suspend fun deleteById(ownerScope: String, id: Long): Int {
            if (failNextDelete) {
                failNextDelete = false
                throw IllegalStateException("Simulated SQLite delete error")
            }
            val before = rows.value.size
            rows.value = rows.value.filterNot { it.ownerScope == ownerScope && it.id == id }
            return before - rows.value.size
        }

        override suspend fun deleteAllForOwner(ownerScope: String): Int {
            if (failNextDelete) {
                failNextDelete = false
                throw IllegalStateException("Simulated SQLite clear error")
            }
            val before = rows.value.size
            rows.value = rows.value.filterNot { it.ownerScope == ownerScope }
            return before - rows.value.size
        }

        override suspend fun countForOwner(ownerScope: String): Int {
            return rows.value.count { it.ownerScope == ownerScope }
        }

        override fun observeCountForOwner(ownerScope: String): Flow<Int> {
            return rows.map { list -> list.count { it.ownerScope == ownerScope } }
        }

        private fun sqlLikeToRegex(pattern: String): Regex {
            val sb = StringBuilder("^")
            var i = 0
            while (i < pattern.length) {
                val ch = pattern[i]
                when {
                    ch == '\\' && i + 1 < pattern.length -> {
                        sb.append(Regex.escape(pattern[i + 1].toString()))
                        i += 2
                    }

                    ch == '%' -> {
                        sb.append(".*")
                        i++
                    }

                    ch == '_' -> {
                        sb.append('.')
                        i++
                    }

                    else -> {
                        sb.append(Regex.escape(ch.toString()))
                        i++
                    }
                }
            }
            sb.append('$')
            return Regex(sb.toString(), RegexOption.DOT_MATCHES_ALL)
        }
    }

    private class InMemoryQuotaRepo : DocumentQuotaRepository {
        private val state = MutableStateFlow(DocumentQuotaState(isLoaded = true))
        override val quotaStateFlow: Flow<DocumentQuotaState> = state
        override suspend fun getCurrentState(): DocumentQuotaState = state.value

        override suspend fun canProcessDocument(documentHash: String): QuotaCheckResult {
            val cur = state.value
            val normalized = documentHash.trim().lowercase()
            return if (cur.isKnownDocument(normalized) || cur.remainingDocuments > 0) {
                QuotaCheckResult.Allowed(normalized, cur.isKnownDocument(normalized), cur.remainingDocuments)
            } else {
                QuotaCheckResult.LimitReached(normalized, cur.usedDocuments, cur.maxFreeDocuments)
            }
        }

        override suspend fun recordSuccessfulDocument(documentHash: String): QuotaCommitResult {
            val cur = state.value
            val normalized = documentHash.trim().lowercase()
            if (cur.isKnownDocument(normalized)) {
                return QuotaCommitResult.AlreadyCounted(normalized, cur.usedDocuments, cur.remainingDocuments)
            }
            val updated = cur.copy(processedDocumentHashes = cur.processedDocumentHashes + normalized)
            state.value = updated
            return QuotaCommitResult.Consumed(normalized, updated.usedDocuments, updated.remainingDocuments)
        }
    }

    private fun sampleInput(
        ownerScope: String = HistoryOwnerScope.GUEST,
        hash: String = "a".repeat(64),
        name: String = "Örnek_Sözleşme.pdf",
        type: DocumentType = DocumentType.PDF,
        status: HistoryAnalysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
        summary: String = "Bu belge sözleşme şartlarını sade Türkçe ile açıklar."
    ): HistorySaveInput {
        return HistorySaveInput(
            ownerScope = ownerScope,
            documentHash = hash,
            displayName = name,
            mimeType = "application/pdf",
            documentType = type,
            extractionMethod = ExtractionMethod.NATIVE_PDF_TEXT,
            pageCount = 4,
            analysisSource = if (status == HistoryAnalysisStatus.COMPLETED_AI) {
                AnalysisSource.GEMINI_AI
            } else {
                AnalysisSource.OFFLINE_RULE_BASED
            },
            analysisStatus = status,
            documentTopic = "Hizmet Sözleşmesi",
            detectedLanguage = "Türkçe",
            summary = summary,
            quickSummary = "Kısa yerel özet.",
            keyPoints = listOf("Madde 1 geçerli", "Ödeme süresi 15 gün"),
            difficultTerms = listOf(DifficultTerm("Mücbir Sebep", "Kontrol dışı olağanüstü durum")),
            criticalDetails = listOf("Son tarih: 30 Aralık 2026"),
            analysisNotice = null
        )
    }

    @Test
    fun t01_entityCreation_setsExpectedFieldsAndDefaults() {
        val entity = DocumentHistoryEntity(
            ownerScope = HistoryOwnerScope.GUEST,
            documentHash = "abc123",
            displayName = "Fatura.png",
            displayNameNormalized = TurkishSearchNormalizer.normalizeForSearch("Fatura.png"),
            documentType = DocumentType.IMAGE_PNG,
            createdAt = 1000L,
            updatedAt = 2000L,
            analysisSource = AnalysisSource.GEMINI_AI,
            analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
            summary = "Özet"
        )
        assertEquals(0L, entity.id)
        assertEquals("fatura.png", entity.displayNameNormalized)
        assertEquals(DocumentHistoryItem.CURRENT_HISTORY_SCHEMA_VERSION, entity.schemaVersion)
    }

    @Test
    fun t02_modelConversion_mapsEntityToDomainAndAnalysisResult() {
        val entity = DocumentHistoryEntity(
            id = 7L,
            ownerScope = HistoryOwnerScope.fromUid("uid-1"),
            documentHash = "h1",
            displayName = "Rapor.pdf",
            displayNameNormalized = "rapor.pdf",
            mimeType = DocumentType.MIME_PDF,
            documentType = DocumentType.PDF,
            extractionMethod = ExtractionMethod.MIXED_PDF,
            pageCount = 12,
            createdAt = 100L,
            updatedAt = 200L,
            analysisSource = AnalysisSource.GEMINI_AI,
            analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
            documentTopic = "Faaliyet Raporu",
            detectedLanguage = "Türkçe",
            summary = "Özet metin",
            quickSummary = "Hızlı",
            keyPoints = listOf("Nokta 1"),
            difficultTerms = listOf(DifficultTerm("KVKK", "Kişisel Verilerin Korunması Kanunu")),
            criticalDetails = listOf("Kritik 1"),
            analysisNotice = "Uzun belge"
        )
        val item = entity.toDomainModel()
        assertEquals("PDF Belgesi • 12 sayfa", item.formattedTypeSummary)
        assertTrue(item.isAiAnalysis)
        val analysis = item.toDocumentAnalysisResult()
        assertNotNull(analysis)
        assertEquals("Faaliyet Raporu", analysis!!.documentType)
        assertEquals(1, analysis.keyPoints.size)
        assertEquals(1, analysis.difficultTerms.size)
        assertEquals(1, analysis.criticalDetails.size)
    }

    @Test
    fun t03_typeConverters_roundTripAllTypes() {
        val conv = HistoryTypeConverters()
        val points = listOf("Birinci madde", "İkinci \"tırnaklı\" madde\nYeni satır")
        assertEquals(points, conv.toStringList(conv.fromStringList(points)))

        val terms = listOf(DifficultTerm("Fesih", "Sözleşmeyi sonlandırma"), DifficultTerm("Tazminat", "Zarar karşılığı"))
        assertEquals(terms, conv.toDifficultTermList(conv.fromDifficultTermList(terms)))

        DocumentType.entries.forEach { assertEquals(it, conv.toDocumentType(conv.fromDocumentType(it))) }
        ExtractionMethod.entries.forEach { assertEquals(it, conv.toExtractionMethod(conv.fromExtractionMethod(it))) }
        AnalysisSource.entries.forEach { assertEquals(it, conv.toAnalysisSource(conv.fromAnalysisSource(it))) }
        HistoryAnalysisStatus.entries.forEach { assertEquals(it, conv.toAnalysisStatus(conv.fromAnalysisStatus(it))) }
    }

    @Test
    fun t04_turkishCharacters_preservedInJsonAndSearchNormalization() {
        val turkish = listOf("İstanbul Büyükşehir", "Iğdır Öğrenci Şubesi", "Çözüm Üretimi ğüşıİöç")
        val encoded = HistoryJsonCodec.encodeStringList(turkish)
        assertEquals(turkish, HistoryJsonCodec.decodeStringList(encoded))

        assertEquals("istanbul şube ığdır", TurkishSearchNormalizer.normalizeForSearch("  İSTANBUL_ŞUBE-IĞDIR  "))
        assertEquals("%100\\% test\\\\ok%", TurkishSearchNormalizer.toSqlLikePattern("100%_test\\ok"))
    }

    @Test
    fun t05_emptyLists_roundTripCleanly() {
        val conv = HistoryTypeConverters()
        assertEquals("[]", conv.fromStringList(emptyList()))
        assertEquals(emptyList<String>(), conv.toStringList("[]"))
        assertEquals(emptyList<String>(), conv.toStringList(null))
        assertEquals(emptyList<DifficultTerm>(), conv.toDifficultTermList("[]"))
    }

    @Test
    fun t06_longSummary_savedAndLoadedWithoutTruncation() = runBlocking {
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined)
        val longSummary = "Uzun özet cümlesi ğüşıİöç. ".repeat(1_200) // ~31.000 karakter
        val saved = repo.saveAnalysis(sampleInput(summary = longSummary)) as HistorySaveResult.Saved
        val loaded = repo.getItem(HistoryOwnerScope.GUEST, saved.id)
        assertNotNull(loaded)
        assertEquals(longSummary.trim(), loaded!!.summary)
    }

    @Test
    fun t07_saveNewDocument_createsRecord() = runBlocking {
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined, clock = { 5_000L })
        val result = repo.saveAnalysis(sampleInput())
        assertTrue(result is HistorySaveResult.Saved && !result.wasUpdated)
        val list = repo.observeHistory(HistoryOwnerScope.GUEST).first()
        assertEquals(1, list.size)
        assertEquals(5_000L, list.first().createdAt)
    }

    @Test
    fun t08_resavingSameDocumentHash_updatesExistingWithoutDuplicate() = runBlocking {
        var now = 1_000L
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined, clock = { now })
        val first = repo.saveAnalysis(sampleInput(hash = "hash-same", summary = "İlk özet")) as HistorySaveResult.Saved
        now = 2_000L
        val second = repo.saveAnalysis(sampleInput(hash = "hash-same", summary = "Güncel özet")) as HistorySaveResult.Saved

        assertTrue(second.wasUpdated)
        assertEquals(first.id, second.id)
        val items = repo.observeHistory(HistoryOwnerScope.GUEST).first()
        assertEquals(1, items.size)
        assertEquals(1_000L, items.first().createdAt)
        assertEquals(2_000L, items.first().updatedAt)
        assertEquals("Güncel özet", items.first().summary)
    }

    @Test
    fun t09_quickSummaryUpdate_preservesRicherAiAnalysis() = runBlocking {
        var now = 1_000L
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined, clock = { now })
        repo.saveAnalysis(sampleInput(hash = "hash-ai", summary = "Derin Gemini AI özeti", status = HistoryAnalysisStatus.COMPLETED_AI))
        now = 2_000L
        repo.saveAnalysis(
            sampleInput(
                hash = "hash-ai",
                summary = "Basit hızlı özet",
                status = HistoryAnalysisStatus.COMPLETED_QUICK_SUMMARY
            ).copy(quickSummary = "Yeni hızlı özet", keyPoints = emptyList())
        )

        val item = repo.observeHistory(HistoryOwnerScope.GUEST).first().single()
        assertEquals(HistoryAnalysisStatus.COMPLETED_AI, item.analysisStatus)
        assertEquals("Derin Gemini AI özeti", item.summary)
        assertEquals("Yeni hızlı özet", item.quickSummary)
        assertEquals(2, item.keyPoints.size)
    }

    @Test
    fun t10_ownerScopeIsolation_separatesGuestAndUsers() = runBlocking {
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined)
        val guestScope = HistoryOwnerScope.GUEST
        val userA = HistoryOwnerScope.fromUid("uid-alpha")
        val userB = HistoryOwnerScope.fromUid("uid-beta")

        repo.saveAnalysis(sampleInput(ownerScope = guestScope, hash = "same-doc", name = "Misafir.pdf"))
        repo.saveAnalysis(sampleInput(ownerScope = userA, hash = "same-doc", name = "KullaniciA.pdf"))
        repo.saveAnalysis(sampleInput(ownerScope = userB, hash = "same-doc", name = "KullaniciB.pdf"))

        assertEquals(listOf("Misafir.pdf"), repo.observeHistory(guestScope).first().map { it.displayName })
        assertEquals(listOf("KullaniciA.pdf"), repo.observeHistory(userA).first().map { it.displayName })
        assertEquals(listOf("KullaniciB.pdf"), repo.observeHistory(userB).first().map { it.displayName })
    }

    @Test
    fun t11_searchByDocumentName_handlesTurkishCaseAndSqlWildcards() = runBlocking {
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined)
        repo.saveAnalysis(sampleInput(hash = "h1", name = "İSTANBUL_Şube_Raporu.pdf"))
        repo.saveAnalysis(sampleInput(hash = "h2", name = "Iğdır_Fatura_%50.png", type = DocumentType.IMAGE_PNG))
        repo.saveAnalysis(sampleInput(hash = "h3", name = "Genel_Notlar.txt", type = DocumentType.TXT))

        val istanbul = repo.observeHistory(HistoryOwnerScope.GUEST, query = "istanbul şube").first()
        assertEquals(listOf("İSTANBUL_Şube_Raporu.pdf"), istanbul.map { it.displayName })

        val igdir = repo.observeHistory(HistoryOwnerScope.GUEST, query = "IĞDIR").first()
        assertEquals(listOf("Iğdır_Fatura_%50.png"), igdir.map { it.displayName })

        val literalPercent = repo.observeHistory(HistoryOwnerScope.GUEST, query = "%50").first()
        assertEquals(listOf("Iğdır_Fatura_%50.png"), literalPercent.map { it.displayName })
    }

    @Test
    fun t12_documentTypeFiltering_returnsOnlyMatchingTypes() = runBlocking {
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined)
        repo.saveAnalysis(sampleInput(hash = "1", name = "a.pdf", type = DocumentType.PDF))
        repo.saveAnalysis(sampleInput(hash = "2", name = "b.docx", type = DocumentType.DOCX))
        repo.saveAnalysis(sampleInput(hash = "3", name = "c.txt", type = DocumentType.TXT))
        repo.saveAnalysis(sampleInput(hash = "4", name = "d.jpg", type = DocumentType.IMAGE_JPEG))
        repo.saveAnalysis(sampleInput(hash = "5", name = "e.png", type = DocumentType.IMAGE_PNG))

        assertEquals(5, repo.observeHistory(HistoryOwnerScope.GUEST, filter = HistoryDocumentFilter.ALL).first().size)
        assertEquals(1, repo.observeHistory(HistoryOwnerScope.GUEST, filter = HistoryDocumentFilter.PDF).first().size)
        assertEquals(1, repo.observeHistory(HistoryOwnerScope.GUEST, filter = HistoryDocumentFilter.WORD).first().size)
        assertEquals(1, repo.observeHistory(HistoryOwnerScope.GUEST, filter = HistoryDocumentFilter.TXT).first().size)
        assertEquals(2, repo.observeHistory(HistoryOwnerScope.GUEST, filter = HistoryDocumentFilter.IMAGE).first().size)
    }

    @Test
    fun t13_deleteSingleItem_enforcesOwnerScope() = runBlocking {
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined)
        val userA = HistoryOwnerScope.fromUid("uid-A")
        val userB = HistoryOwnerScope.fromUid("uid-B")
        val savedA = repo.saveAnalysis(sampleInput(ownerScope = userA, hash = "ha")) as HistorySaveResult.Saved

        // Başka kullanıcı A'nın kaydını silememeli
        val wrongDelete = repo.deleteItem(userB, savedA.id) as HistoryDeleteResult.Success
        assertEquals(0, wrongDelete.deletedCount)
        assertNotNull(repo.getItem(userA, savedA.id))

        // Kendi sahibi silebilmeli
        val validDelete = repo.deleteItem(userA, savedA.id) as HistoryDeleteResult.Success
        assertEquals(1, validDelete.deletedCount)
        assertNull(repo.getItem(userA, savedA.id))
    }

    @Test
    fun t14_clearAllForOwner_preservesOtherOwners() = runBlocking {
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined)
        val userA = HistoryOwnerScope.fromUid("uid-A")
        repo.saveAnalysis(sampleInput(ownerScope = HistoryOwnerScope.GUEST, hash = "g1"))
        repo.saveAnalysis(sampleInput(ownerScope = HistoryOwnerScope.GUEST, hash = "g2"))
        repo.saveAnalysis(sampleInput(ownerScope = userA, hash = "u1"))

        val cleared = repo.clearAllForOwner(HistoryOwnerScope.GUEST) as HistoryDeleteResult.Success
        assertEquals(2, cleared.deletedCount)
        assertEquals(0, repo.observeTotalCount(HistoryOwnerScope.GUEST).first())
        assertEquals(1, repo.observeTotalCount(userA).first())
    }

    @Test
    fun t15_userSwitch_neverLeaksPreviousUsersRecords() = runBlocking {
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined)
        val user1 = HistoryOwnerScope.fromUid("user-1")
        val user2 = HistoryOwnerScope.fromUid("user-2")
        val saved1 = repo.saveAnalysis(sampleInput(ownerScope = user1, hash = "h1", name = "Gizli1.pdf")) as HistorySaveResult.Saved

        assertNull(repo.getItem(user2, saved1.id))
        assertTrue(repo.observeHistory(user2).first().isEmpty())
    }

    @Test
    fun t16_guestToAccountTransition_doesNotAutoTransferRecords() = runBlocking {
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined)
        repo.saveAnalysis(sampleInput(ownerScope = HistoryOwnerScope.GUEST, hash = "g-doc", name = "MisafirBelge.txt"))
        val signedInScope = HistoryOwnerScope.fromUid("new-firebase-uid")

        assertTrue(repo.observeHistory(signedInScope).first().isEmpty())
        assertEquals(1, repo.observeHistory(HistoryOwnerScope.GUEST).first().size)
    }

    @Test
    fun t17_failedOrEmptyAnalysis_isSkippedAndNotSaved() = runBlocking {
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined)
        val blankSummary = repo.saveAnalysis(sampleInput(summary = "   ").copy(quickSummary = ""))
        val blankHash = repo.saveAnalysis(sampleInput(hash = "  "))

        assertTrue(blankSummary is HistorySaveResult.Skipped)
        assertTrue(blankHash is HistorySaveResult.Skipped)
        assertEquals(0, repo.observeTotalCount(HistoryOwnerScope.GUEST).first())
    }

    @Test
    fun t18_saveAndDeleteErrors_returnErrorResultWithoutCrashing() = runBlocking {
        val dao = FakeDocumentHistoryDao(failNextWrite = true, failNextDelete = true)
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined)

        val saveErr = repo.saveAnalysis(sampleInput())
        assertTrue(saveErr is HistorySaveResult.Error)

        val delErr = repo.deleteItem(HistoryOwnerScope.GUEST, 99L)
        assertTrue(delErr is HistoryDeleteResult.Error)
    }

    @Test
    fun t19_quotaAndHistory_areStrictlyDecoupled() = runBlocking {
        val quotaManager = DocumentQuotaManager(InMemoryQuotaRepo())
        val dao = FakeDocumentHistoryDao()
        val historyRepo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined)
        val hash = "f".repeat(64)

        quotaManager.commitSuccessfulProcessing(hash)
        val saved = historyRepo.saveAnalysis(sampleInput(hash = hash)) as HistorySaveResult.Saved
        assertEquals(1, quotaManager.getCurrentState().usedDocuments)

        // Geçmişten silme ve tümünü temizleme kotayı geri kazandırmamalı
        historyRepo.deleteItem(HistoryOwnerScope.GUEST, saved.id)
        historyRepo.clearAllForOwner(HistoryOwnerScope.GUEST)
        assertEquals(1, quotaManager.getCurrentState().usedDocuments)
        assertEquals(4, quotaManager.getCurrentState().remainingDocuments)
    }

    @Test
    fun t20_flowUpdates_emitReactivelyOnMutations() = runBlocking {
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined)
        assertEquals(0, repo.observeTotalCount(HistoryOwnerScope.GUEST).first())
        val s1 = repo.saveAnalysis(sampleInput(hash = "1")) as HistorySaveResult.Saved
        assertEquals(1, repo.observeTotalCount(HistoryOwnerScope.GUEST).first())
        repo.deleteItem(HistoryOwnerScope.GUEST, s1.id)
        assertEquals(0, repo.observeTotalCount(HistoryOwnerScope.GUEST).first())
    }

    @Test
    fun t21_dateOrdering_returnsNewestUpdatedFirst() = runBlocking {
        var now = 100L
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined, clock = { now })
        repo.saveAnalysis(sampleInput(hash = "h1", name = "Eski.pdf"))
        now = 200L
        repo.saveAnalysis(sampleInput(hash = "h2", name = "Orta.pdf"))
        now = 300L
        repo.saveAnalysis(sampleInput(hash = "h3", name = "Yeni.pdf"))

        val names = repo.observeHistory(HistoryOwnerScope.GUEST).first().map { it.displayName }
        assertEquals(listOf("Yeni.pdf", "Orta.pdf", "Eski.pdf"), names)
    }

    @Test
    fun t22_combinedSearchAndFilter_intersectsCriteria() = runBlocking {
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined)
        repo.saveAnalysis(sampleInput(hash = "1", name = "Kira_Sözleşmesi.pdf", type = DocumentType.PDF))
        repo.saveAnalysis(sampleInput(hash = "2", name = "Kira_Sözleşmesi.docx", type = DocumentType.DOCX))
        repo.saveAnalysis(sampleInput(hash = "3", name = "Ders_Notu.pdf", type = DocumentType.PDF))

        val filtered = repo.observeHistory(
            ownerScope = HistoryOwnerScope.GUEST,
            query = "kira",
            filter = HistoryDocumentFilter.PDF
        ).first()
        assertEquals(listOf("Kira_Sözleşmesi.pdf"), filtered.map { it.displayName })
    }

    @Test
    fun t23_emptyDatabase_returnsEmptyResultsSafely() = runBlocking {
        val dao = FakeDocumentHistoryDao()
        val repo = RoomDocumentHistoryRepository(dao, Dispatchers.Unconfined)
        assertTrue(repo.observeHistory(HistoryOwnerScope.GUEST).first().isEmpty())
        assertEquals(0, repo.observeTotalCount(HistoryOwnerScope.GUEST).first())
        assertNull(repo.getItem(HistoryOwnerScope.GUEST, 1L))
    }

    @Test
    fun t24_corruptedSerializationAndFutureSchema_doNotCrash() {
        val conv = HistoryTypeConverters()
        assertEquals(emptyList<String>(), conv.toStringList("{broken json"))
        assertEquals(emptyList<DifficultTerm>(), conv.toDifficultTermList("[{\"term\":null}]"))
        assertEquals(DocumentType.UNSUPPORTED, conv.toDocumentType("FUTURE_TYPE_V99"))
        assertNull(conv.toExtractionMethod("FUTURE_METHOD_V99"))
        assertEquals(AnalysisSource.OFFLINE_RULE_BASED, conv.toAnalysisSource("FUTURE_SOURCE"))
        assertEquals(HistoryAnalysisStatus.COMPLETED_QUICK_SUMMARY, conv.toAnalysisStatus("FUTURE_STATUS"))

        // İleri sürüm ek alanlar içeren JSON güvenle ayrıştırılmalı
        val futureJson = """[{"term":"İpotek","explanation":"Taşınmaz güvencesi","futureScore":0.98,"extra":null}]"""
        val decoded = HistoryJsonCodec.decodeDifficultTerms(futureJson)
        assertEquals(1, decoded.size)
        assertEquals("İpotek", decoded.first().term)
    }

    @Test
    fun t25_privacyInvariant_entityHasNoForbiddenSensitiveFields() {
        val fieldNames = DocumentHistoryEntity::class.java.declaredFields.map { it.name.lowercase() }
        val forbidden = listOf(
            "rawtext", "recognizedtext", "ocrtext", "fulltext", "content",
            "uri", "fileuri", "filepath", "photo", "bitmap", "imagebytes",
            "apikey", "token", "debugtoken", "password", "email"
        )
        forbidden.forEach { bad ->
            assertFalse(
                "DocumentHistoryEntity hassas alan içermemeli: $bad (mevcut alanlar: $fieldNames)",
                fieldNames.any { it == bad }
            )
        }
    }
}
