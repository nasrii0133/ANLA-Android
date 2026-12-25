package com.nasrii0133.anla.quota

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DocumentQuotaDataStoreInstrumentedTest {

    @Test
    fun androidDataStore_enforcesFiveDocumentLimitAndPersists() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val testFile = File(context.cacheDir, "anla_quota_instr_${System.currentTimeMillis()}.preferences_pb")
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        val hashes = (1..6).map { idx ->
            requireNotNull(DocumentFingerprint.sha256FromBytes("android-doc-$idx".toByteArray()))
        }

        try {
            val ds1 = PreferenceDataStoreFactory.create(scope = scope1, produceFile = { testFile })
            val manager1 = DocumentQuotaManager(DataStoreDocumentQuotaRepository(ds1))

            for (i in 0 until 5) {
                val res = manager1.processDocumentWithQuota(hashes[i]) { true }
                assertTrue(res is QuotaCommitResult.Consumed)
            }
            assertEquals(0, manager1.getCurrentState().remainingDocuments)

            val sixthCheck = manager1.checkBeforeProcessing(hashes[5])
            assertTrue(sixthCheck is QuotaCheckResult.LimitReached)
        } finally {
            scope1.coroutineContext[Job]?.cancelAndJoin()
        }

        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds2 = PreferenceDataStoreFactory.create(scope = scope2, produceFile = { testFile })
            val manager2 = DocumentQuotaManager(DataStoreDocumentQuotaRepository(ds2))

            val restored = manager2.getCurrentState()
            assertEquals(5, restored.usedDocuments)
            assertEquals(0, restored.remainingDocuments)
            assertTrue(restored.isKnownDocument(hashes[0]))
            assertTrue(manager2.checkBeforeProcessing(hashes[0]) is QuotaCheckResult.Allowed)
            assertTrue(manager2.checkBeforeProcessing(hashes[5]) is QuotaCheckResult.LimitReached)
        } finally {
            scope2.coroutineContext[Job]?.cancelAndJoin()
            testFile.delete()
        }
    }
}
