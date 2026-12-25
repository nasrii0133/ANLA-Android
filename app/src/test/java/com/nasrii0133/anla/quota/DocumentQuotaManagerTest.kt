package com.nasrii0133.anla.quota

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DocumentQuotaManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createDataStore(file: File, scope: CoroutineScope): DataStore<Preferences> {
        return PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { file }
        )
    }

    private fun createManager(fileName: String = "quota_test.preferences_pb"): Pair<DocumentQuotaManager, CoroutineScope> {
        val file = File(tempFolder.root, fileName)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = createDataStore(file, scope)
        val repository = DataStoreDocumentQuotaRepository(dataStore = dataStore)
        return DocumentQuotaManager(repository) to scope
    }

    @Test
    fun firstSuccessfulDocument_decrementsQuotaFrom5To4() = runBlocking {
        val (manager, scope) = createManager("t1.preferences_pb")
        try {
            val docHash = requireNotNull(DocumentFingerprint.sha256FromText("Kira sözleşmesi belge 1"))

            val initial = manager.getCurrentState()
            assertEquals(5, initial.remainingDocuments)
            assertEquals(0, initial.usedDocuments)

            val commit = manager.processDocumentWithQuota(docHash) { true }
            assertTrue(commit is QuotaCommitResult.Consumed)
            val consumed = commit as QuotaCommitResult.Consumed
            assertEquals(1, consumed.usedDocuments)
            assertEquals(4, consumed.remainingDocuments)

            val after = manager.getCurrentState()
            assertEquals(1, after.usedDocuments)
            assertEquals(4, after.remainingDocuments)
            assertTrue(after.isKnownDocument(docHash))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun reprocessingSameDocument_doesNotDecrementQuotaAgain() = runBlocking {
        val (manager, scope) = createManager("t2.preferences_pb")
        try {
            val docHash = requireNotNull(DocumentFingerprint.sha256FromBytes("Belge-A-icerik".toByteArray()))

            val first = manager.processDocumentWithQuota(docHash) { true }
            assertTrue(first is QuotaCommitResult.Consumed)
            assertEquals(4, manager.getCurrentState().remainingDocuments)

            val second = manager.processDocumentWithQuota(docHash) { true }
            assertTrue(second is QuotaCommitResult.AlreadyCounted)
            val state = manager.getCurrentState()
            assertEquals(1, state.usedDocuments)
            assertEquals(4, state.remainingDocuments)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun fiveDistinctDocuments_exhaustsFreeQuotaToZero() = runBlocking {
        val (manager, scope) = createManager("t3.preferences_pb")
        try {
            for (index in 1..5) {
                val hash = requireNotNull(DocumentFingerprint.sha256FromText("Farklı belge #$index"))
                val result = manager.processDocumentWithQuota(hash) { true }
                assertTrue("Belge #$index başarılı sayılmalıydı", result is QuotaCommitResult.Consumed)
            }

            val finalState = manager.getCurrentState()
            assertEquals(5, finalState.usedDocuments)
            assertEquals(0, finalState.remainingDocuments)
            assertTrue(finalState.isQuotaExhausted)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun sixthNewDocument_isBlockedWhileExistingDocumentsRemainAllowed() = runBlocking {
        val (manager, scope) = createManager("t4.preferences_pb")
        try {
            val existingHashes = (1..5).map { idx ->
                requireNotNull(DocumentFingerprint.sha256FromText("Belge $idx içeriği"))
            }
            existingHashes.forEach { hash ->
                manager.processDocumentWithQuota(hash) { true }
            }

            val sixthHash = requireNotNull(DocumentFingerprint.sha256FromText("Altıncı yeni belge"))
            val preCheck = manager.checkBeforeProcessing(sixthHash)
            assertTrue(preCheck is QuotaCheckResult.LimitReached)

            var operationExecuted = false
            val commit = manager.processDocumentWithQuota(sixthHash) {
                operationExecuted = true
                true
            }
            assertFalse("Kota doluyken 6. yeni belge işlenmemeliydi", operationExecuted)
            assertTrue(commit is QuotaCommitResult.LimitReached)
            assertEquals(5, manager.getCurrentState().usedDocuments)
            assertEquals(0, manager.getCurrentState().remainingDocuments)

            // Daha önce işlenmiş bir belge tekrar açılabilmeli ve hak düşürmemeli
            val knownCheck = manager.checkBeforeProcessing(existingHashes.first())
            assertTrue(knownCheck is QuotaCheckResult.Allowed)
            assertTrue((knownCheck as QuotaCheckResult.Allowed).alreadyCounted)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun failedProcessing_doesNotDecrementQuota() = runBlocking {
        val (manager, scope) = createManager("t5.preferences_pb")
        try {
            val hashEmpty = requireNotNull(DocumentFingerprint.sha256FromText("Boş OCR görseli"))
            val resBlank = manager.processDocumentWithQuota(hashEmpty) { false }
            assertTrue(resBlank is QuotaCommitResult.NotConsumed)

            val hashThrow = requireNotNull(DocumentFingerprint.sha256FromText("Hatalı OCR görseli"))
            val resError = manager.processDocumentWithQuota(hashThrow) {
                throw IllegalStateException("OCR motoru hatası")
            }
            assertTrue(resError is QuotaCommitResult.NotConsumed)

            val state = manager.getCurrentState()
            assertEquals(0, state.usedDocuments)
            assertEquals(5, state.remainingDocuments)
            assertFalse(state.isKnownDocument(hashEmpty))
            assertFalse(state.isKnownDocument(hashThrow))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancelledProcessing_doesNotDecrementQuota() = runBlocking {
        val (manager, scope) = createManager("t6.preferences_pb")
        try {
            val docHash = requireNotNull(DocumentFingerprint.sha256FromText("İptal edilen belge"))
            var cancellationThrown = false
            try {
                manager.processDocumentWithQuota(docHash) {
                    throw CancellationException("Kullanıcı veya yeni seçim işlemi iptal etti")
                }
            } catch (_: CancellationException) {
                cancellationThrown = true
            }

            assertTrue(cancellationThrown)
            val state = manager.getCurrentState()
            assertEquals(0, state.usedDocuments)
            assertEquals(5, state.remainingDocuments)
            assertFalse(state.isKnownDocument(docHash))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun quotaAndDocumentHashes_persistAcrossAppRestart() = runBlocking {
        val sharedFile = File(tempFolder.root, "restart_persist.preferences_pb")
        val doc1 = requireNotNull(DocumentFingerprint.sha256FromText("Kalıcı Belge 1"))
        val doc2 = requireNotNull(DocumentFingerprint.sha256FromText("Kalıcı Belge 2"))

        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds1 = createDataStore(sharedFile, scope1)
            val manager1 = DocumentQuotaManager(DataStoreDocumentQuotaRepository(ds1))
            manager1.processDocumentWithQuota(doc1) { true }
            manager1.processDocumentWithQuota(doc2) { true }
            assertEquals(3, manager1.getCurrentState().remainingDocuments)
        } finally {
            scope1.coroutineContext[Job]?.cancelAndJoin()
        }

        // Yeni DataStore ve Repository örneği ile yeniden başlatma simülasyonu
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds2 = createDataStore(sharedFile, scope2)
            val manager2 = DocumentQuotaManager(DataStoreDocumentQuotaRepository(ds2))
            val restoredState = manager2.getCurrentState()

            assertEquals(2, restoredState.usedDocuments)
            assertEquals(3, restoredState.remainingDocuments)
            assertTrue(restoredState.isKnownDocument(doc1))
            assertTrue(restoredState.isKnownDocument(doc2))

            // Yeniden başlatma sonrası aynı belge tekrar işlendiğinde hak düşmemeli
            val repeatCommit = manager2.processDocumentWithQuota(doc1) { true }
            assertTrue(repeatCommit is QuotaCommitResult.AlreadyCounted)
            assertEquals(3, manager2.getCurrentState().remainingDocuments)
        } finally {
            scope2.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    @Test
    fun concurrentProcessingOfSameDocument_countsOnlyOnce() = runBlocking {
        val (manager, scope) = createManager("t8_same.preferences_pb")
        try {
            val sameHash = requireNotNull(DocumentFingerprint.sha256FromBytes("Ayni-Belge-EsZamanli".toByteArray()))

            val results = (1..10).map {
                async(Dispatchers.IO) {
                    manager.commitSuccessfulProcessing(sameHash)
                }
            }.awaitAll()

            val consumedCount = results.count { it is QuotaCommitResult.Consumed }
            val alreadyCounted = results.count { it is QuotaCommitResult.AlreadyCounted }

            assertEquals("Aynı belge eşzamanlı işlemlerde tam 1 kez düşülmeli", 1, consumedCount)
            assertEquals(9, alreadyCounted)

            val state = manager.getCurrentState()
            assertEquals(1, state.usedDocuments)
            assertEquals(4, state.remainingDocuments)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun concurrentProcessingOfDistinctDocuments_neverExceedsFreeLimit() = runBlocking {
        val (manager, scope) = createManager("t9_distinct.preferences_pb")
        try {
            val hashes = (1..10).map { idx ->
                requireNotNull(DocumentFingerprint.sha256FromBytes("Farkli-Belge-$idx".toByteArray()))
            }

            val results = hashes.map { hash ->
                async(Dispatchers.IO) {
                    manager.commitSuccessfulProcessing(hash)
                }
            }.awaitAll()

            val consumedCount = results.count { it is QuotaCommitResult.Consumed }
            val blockedCount = results.count { it is QuotaCommitResult.LimitReached }

            assertEquals(5, consumedCount)
            assertEquals(5, blockedCount)
            assertEquals(5, manager.getCurrentState().usedDocuments)
            assertEquals(0, manager.getCurrentState().remainingDocuments)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun documentFingerprint_producesStableSha256() {
        val hashA1 = requireNotNull(DocumentFingerprint.sha256FromBytes("ANLA-TEST".toByteArray()))
        val hashA2 = requireNotNull(DocumentFingerprint.sha256FromBytes("ANLA-TEST".toByteArray()))
        val hashB = requireNotNull(DocumentFingerprint.sha256FromBytes("ANLA-TEST-2".toByteArray()))

        assertEquals(64, hashA1.length)
        assertEquals(hashA1, hashA2)
        assertNotEquals(hashA1, hashB)
    }
}
