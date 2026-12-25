package com.nasrii0133.anla.history

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nasrii0133.anla.analysis.AnalysisSource
import com.nasrii0133.anla.analysis.DifficultTerm
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.ExtractionMethod
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Faz 4 — Android 36 emülatöründe gerçek SQLite / Room veritabanı enstrümantasyon testleri.
 * Tamamen çevrimdışı çalışır ve gerçek kullanıcı verisi kullanmaz.
 */
@RunWith(AndroidJUnit4::class)
class AnlaRoomDatabaseInstrumentedTest {

    private lateinit var context: Context
    private lateinit var db: AnlaDatabase
    private lateinit var repo: RoomDocumentHistoryRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = AnlaDatabase.createInMemoryForTesting(context)
        repo = RoomDocumentHistoryRepository(dao = db.documentHistoryDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun roomCrudFlowSearchFilterAndUserIsolation_workReliably() = runBlocking {
        val guest = HistoryOwnerScope.GUEST
        val userA = HistoryOwnerScope.fromUid("test-uid-A")
        val userB = HistoryOwnerScope.fromUid("test-uid-B")

        val sPdf = repo.saveAnalysis(
            HistorySaveInput(
                ownerScope = guest,
                documentHash = "pdf-hash-1",
                displayName = "İstanbul_Kira_Sözleşmesi.pdf",
                mimeType = DocumentType.MIME_PDF,
                documentType = DocumentType.PDF,
                extractionMethod = ExtractionMethod.NATIVE_PDF_TEXT,
                pageCount = 6,
                analysisSource = AnalysisSource.GEMINI_AI,
                analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
                documentTopic = "Kira Sözleşmesi",
                detectedLanguage = "Türkçe",
                summary = "Konut kira sözleşmesi şartları sadeleştirildi.",
                keyPoints = listOf("Kira artış oranı TÜFE ile sınırlıdır", "Depozito 2 kira bedelidir"),
                difficultTerms = listOf(DifficultTerm("Tahliye Taahhüdü", "Kiracının belirli tarihte çıkma sözü"))
            )
        ) as HistorySaveResult.Saved

        val sDocx = repo.saveAnalysis(
            HistorySaveInput(
                ownerScope = guest,
                documentHash = "docx-hash-2",
                displayName = "Iğdır_Staj_Raporu.docx",
                mimeType = DocumentType.MIME_DOCX,
                documentType = DocumentType.DOCX,
                extractionMethod = ExtractionMethod.DOCX_TEXT,
                pageCount = null,
                analysisSource = AnalysisSource.GEMINI_AI,
                analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
                summary = "Yazılım mühendisliği staj değerlendirme özeti."
            )
        ) as HistorySaveResult.Saved

        val sTxt = repo.saveAnalysis(
            HistorySaveInput(
                ownerScope = guest,
                documentHash = "txt-hash-3",
                displayName = "Ders_Notları_%100.txt",
                mimeType = DocumentType.MIME_TXT,
                documentType = DocumentType.TXT,
                extractionMethod = ExtractionMethod.PLAIN_TEXT,
                pageCount = null,
                analysisSource = AnalysisSource.OFFLINE_RULE_BASED,
                analysisStatus = HistoryAnalysisStatus.COMPLETED_QUICK_SUMMARY,
                summary = "Veritabanı normalizasyon kuralları."
            )
        ) as HistorySaveResult.Saved

        val sImg = repo.saveAnalysis(
            HistorySaveInput(
                ownerScope = guest,
                documentHash = "img-hash-4",
                displayName = "Fatura_Görseli.png",
                mimeType = DocumentType.MIME_PNG,
                documentType = DocumentType.IMAGE_PNG,
                extractionMethod = ExtractionMethod.OCR_IMAGE,
                pageCount = null,
                analysisSource = AnalysisSource.GEMINI_AI,
                analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
                summary = "Elektrik faturası son ödeme tarihi 28 Aralık."
            )
        ) as HistorySaveResult.Saved

        // Ayrı kullanıcı kayıtları
        val sUserA = repo.saveAnalysis(
            HistorySaveInput(
                ownerScope = userA,
                documentHash = "pdf-hash-1",
                displayName = "KullanıcıA_Gizli.pdf",
                mimeType = DocumentType.MIME_PDF,
                documentType = DocumentType.PDF,
                extractionMethod = ExtractionMethod.NATIVE_PDF_TEXT,
                pageCount = 2,
                analysisSource = AnalysisSource.GEMINI_AI,
                analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
                summary = "Yalnızca A kullanıcısına ait analiz."
            )
        ) as HistorySaveResult.Saved

        assertEquals(4, repo.observeTotalCount(guest).first())
        assertEquals(1, repo.observeTotalCount(userA).first())
        assertEquals(0, repo.observeTotalCount(userB).first())

        // Türkçe büyük/küçük harf duyarsız arama ve LIKE kaçışı
        assertEquals(
            listOf("İstanbul_Kira_Sözleşmesi.pdf"),
            repo.observeHistory(guest, query = "istanbul kira").first().map { it.displayName }
        )
        assertEquals(
            listOf("Iğdır_Staj_Raporu.docx"),
            repo.observeHistory(guest, query = "IĞDIR").first().map { it.displayName }
        )
        assertEquals(
            listOf("Ders_Notları_%100.txt"),
            repo.observeHistory(guest, query = "%100").first().map { it.displayName }
        )

        // Tür filtreleri
        assertEquals(1, repo.observeHistory(guest, filter = HistoryDocumentFilter.PDF).first().size)
        assertEquals(1, repo.observeHistory(guest, filter = HistoryDocumentFilter.WORD).first().size)
        assertEquals(1, repo.observeHistory(guest, filter = HistoryDocumentFilter.TXT).first().size)
        assertEquals(1, repo.observeHistory(guest, filter = HistoryDocumentFilter.IMAGE).first().size)

        // Kullanıcı izolasyonu: misafir veya userB, userA'nın kaydını okuyamaz ve silemez
        assertNull(repo.getItem(guest, sUserA.id))
        assertNull(repo.getItem(userB, sUserA.id))
        assertEquals(0, (repo.deleteItem(guest, sUserA.id) as HistoryDeleteResult.Success).deletedCount)

        // Tek kayıt silme ve tümünü temizleme
        assertEquals(1, (repo.deleteItem(guest, sTxt.id) as HistoryDeleteResult.Success).deletedCount)
        assertEquals(3, repo.observeTotalCount(guest).first())
        assertEquals(3, (repo.clearAllForOwner(guest) as HistoryDeleteResult.Success).deletedCount)
        assertEquals(0, repo.observeTotalCount(guest).first())
        assertNotNull(repo.getItem(userA, sUserA.id))

        // ID doğrulaması (kullanılmayan değişken uyarısı olmasın)
        assertTrue(sPdf.id > 0 && sDocx.id > 0 && sImg.id > 0)
    }

    @Test
    fun diskBackedRoomDatabase_persistsAcrossCloseAndReopenAndRetainsDeletes() = runBlocking {
        val testDbName = "anla_restart_verify_test.db"
        context.deleteDatabase(testDbName)

        try {
            val db1 = Room.databaseBuilder(context, AnlaDatabase::class.java, testDbName).build()
            val repo1 = RoomDocumentHistoryRepository(db1.documentHistoryDao())

            val savedTxt = repo1.saveAnalysis(
                HistorySaveInput(
                    ownerScope = HistoryOwnerScope.GUEST,
                    documentHash = "restart-txt",
                    displayName = "YenidenBaşlatma.txt",
                    mimeType = DocumentType.MIME_TXT,
                    documentType = DocumentType.TXT,
                    extractionMethod = ExtractionMethod.PLAIN_TEXT,
                    pageCount = null,
                    analysisSource = AnalysisSource.GEMINI_AI,
                    analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
                    summary = "Uygulama kapansa bile korunan Türkçe analiz özeti.",
                    keyPoints = listOf("Kalıcı kayıt doğrulandı")
                )
            ) as HistorySaveResult.Saved

            val savedToDelete = repo1.saveAnalysis(
                HistorySaveInput(
                    ownerScope = HistoryOwnerScope.GUEST,
                    documentHash = "restart-del",
                    displayName = "Silinecek.pdf",
                    mimeType = DocumentType.MIME_PDF,
                    documentType = DocumentType.PDF,
                    extractionMethod = ExtractionMethod.NATIVE_PDF_TEXT,
                    pageCount = 1,
                    analysisSource = AnalysisSource.GEMINI_AI,
                    analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
                    summary = "Silinecek kayıt."
                )
            ) as HistorySaveResult.Saved

            repo1.deleteItem(HistoryOwnerScope.GUEST, savedToDelete.id)
            db1.close()

            // Uygulama yeniden açılışını simüle et: yeni Room örneği aç
            val db2 = Room.databaseBuilder(context, AnlaDatabase::class.java, testDbName).build()
            val repo2 = RoomDocumentHistoryRepository(db2.documentHistoryDao())

            val itemsAfterRestart = repo2.observeHistory(HistoryOwnerScope.GUEST).first()
            assertEquals(1, itemsAfterRestart.size)
            val restored = itemsAfterRestart.single()
            assertEquals(savedTxt.id, restored.id)
            assertEquals("YenidenBaşlatma.txt", restored.displayName)
            assertEquals("Uygulama kapansa bile korunan Türkçe analiz özeti.", restored.summary)
            assertEquals(listOf("Kalıcı kayıt doğrulandı"), restored.keyPoints)
            assertNull(repo2.getItem(HistoryOwnerScope.GUEST, savedToDelete.id))

            db2.close()
        } finally {
            context.deleteDatabase(testDbName)
        }
    }

    @Test
    fun roomPerformanceBenchmark_100And1000SyntheticRecords(): Unit = runBlocking {
        val dao = db.documentHistoryDao()
        val scope = HistoryOwnerScope.GUEST
        val types = listOf(DocumentType.PDF, DocumentType.DOCX, DocumentType.TXT, DocumentType.IMAGE_PNG)

        val tInsert100 = System.currentTimeMillis()
        for (i in 1..100) {
            val name = "Örnek_Belge_$i.${if (i % 4 == 0) "png" else "pdf"}"
            dao.insert(
                DocumentHistoryEntity(
                    ownerScope = scope,
                    documentHash = "bench-hash-$i",
                    displayName = name,
                    displayNameNormalized = TurkishSearchNormalizer.normalizeForSearch(name),
                    documentType = types[i % types.size],
                    createdAt = i.toLong() * 1000L,
                    updatedAt = i.toLong() * 1000L,
                    analysisSource = AnalysisSource.GEMINI_AI,
                    analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
                    summary = "Sentetik performans testi özeti #$i ğüşıİöç."
                )
            )
        }
        val insert100Ms = System.currentTimeMillis() - tInsert100

        val tQuery100 = System.currentTimeMillis()
        val list100 = repo.observeHistory(scope).first()
        val query100Ms = System.currentTimeMillis() - tQuery100
        assertEquals(100, list100.size)

        // 1000 kayda tamamla
        val tInsert900 = System.currentTimeMillis()
        for (i in 101..1000) {
            val name = if (i == 777) "İstanbul_Özel_Sözleşme_777.pdf" else "Sentetik_Kayıt_$i.docx"
            dao.insert(
                DocumentHistoryEntity(
                    ownerScope = scope,
                    documentHash = "bench-hash-$i",
                    displayName = name,
                    displayNameNormalized = TurkishSearchNormalizer.normalizeForSearch(name),
                    documentType = if (i == 777) DocumentType.PDF else types[i % types.size],
                    createdAt = i.toLong() * 1000L,
                    updatedAt = i.toLong() * 1000L,
                    analysisSource = AnalysisSource.GEMINI_AI,
                    analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
                    summary = "Sentetik performans testi özeti #$i."
                )
            )
        }
        val insert900Ms = System.currentTimeMillis() - tInsert900

        val tQuery1000 = System.currentTimeMillis()
        val list1000 = repo.observeHistory(scope).first()
        val query1000Ms = System.currentTimeMillis() - tQuery1000
        assertEquals(1000, list1000.size)

        val tSearch1000 = System.currentTimeMillis()
        val searchHits = repo.observeHistory(scope, query = "istanbul özel", filter = HistoryDocumentFilter.PDF).first()
        val search1000Ms = System.currentTimeMillis() - tSearch1000
        assertEquals(1, searchHits.size)
        assertEquals("İstanbul_Özel_Sözleşme_777.pdf", searchHits.single().displayName)

        assertTrue("1000 kayıtlı arama 1000ms altında olmalı (gerçek: ${search1000Ms}ms)", search1000Ms < 1_000L)

        Log.i(
            "ANLA_ROOM_BENCH",
            "ROOM_BENCH_PASS insert100Ms=$insert100Ms query100Ms=$query100Ms insert900Ms=$insert900Ms query1000Ms=$query1000Ms search1000Ms=$search1000Ms"
        )
        Unit
    }
}
