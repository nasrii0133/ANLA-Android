package com.nasrii0133.anla

import com.nasrii0133.anla.analysis.OfflineRuleBasedAnalyzer
import com.nasrii0133.anla.compare.DocumentComparisonResult
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.ExtractionMethod
import com.nasrii0133.anla.document.OcrImageExifHelper
import com.nasrii0133.anla.document.OcrScriptRouter
import com.nasrii0133.anla.document.OcrSelectedScript
import com.nasrii0133.anla.document.PdfDocumentProcessor
import com.nasrii0133.anla.document.TextDocumentProcessor
import com.nasrii0133.anla.gateway.FakeSecureAnalysisGateway
import com.nasrii0133.anla.gateway.FutureServerEntitlementRepository
import com.nasrii0133.anla.gateway.GatewayError
import com.nasrii0133.anla.gateway.GatewayErrorCategory
import com.nasrii0133.anla.gateway.QuotaSyncingSecureAnalysisGateway
import com.nasrii0133.anla.quota.DataStoreDocumentQuotaRepository
import com.nasrii0133.anla.quota.DocumentFeatureType
import com.nasrii0133.anla.quota.DocumentFingerprint
import com.nasrii0133.anla.quota.DocumentIdentityResolver
import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.quota.DocumentRightsRepository
import com.nasrii0133.anla.quota.FeatureConsumeOutcome
import com.nasrii0133.anla.quota.FeatureRightDisplayStatus
import com.nasrii0133.anla.quota.QuotaCommitResult
import com.nasrii0133.anla.quota.SavedDocumentQaRecord
import com.nasrii0133.anla.rag.DocumentChunker
import com.nasrii0133.anla.rag.LocalRagRetriever
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.ProcessingCompletionOutcome
import com.nasrii0133.anla.subscription.QuotaDecision
import com.nasrii0133.anla.subscription.QuotaEntitlementCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * GATE 12 V9 — Belge-merkezli ana tarama kotası (15.1), belge başına bağımsız özellik
 * hakları (15.2), Japonca kamera OCR yönlendirme / Unicode / hızlı özet / RAG (15.3) ve
 * katmanlı benzersiz belge kimliği test paketi.
 */
class Gate12V9DocumentQuotaAndJapaneseOcrTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // =========================================================================
    // 15.1 — Belge-Merkezli Ana Tarama Kotası & Katmanlı Duplicate Detection
    // =========================================================================

    @Test
    fun documentCentricQuota_fullLifecycle_newDuplicateLimitReachedRestartAndAccountIsolation() = runBlocking {
        val quotaFile = File(tempFolder.root, "v9_quota.preferences_pb")
        val rightsFile = File(tempFolder.root, "v9_rights.preferences_pb")

        val fakeGatewayUserA = FakeSecureAnalysisGateway(userId = "uid_user_a", freeLimit = 5).apply {
            aiEnabled = false // AI bakımdayken belge tarama kotası çalışmalıdır!
        }
        val fakeGatewayUserB = FakeSecureAnalysisGateway(userId = "uid_user_b", freeLimit = 5).apply {
            aiEnabled = false
        }

        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val quotaManager = DocumentQuotaManager(
                DataStoreDocumentQuotaRepository(createTestPreferencesDataStore(quotaFile, scope1))
            )
            val rightsRepo = DocumentRightsRepository(createTestPreferencesDataStore(rightsFile, scope1))
            val authFlow = MutableStateFlow<String?>("uid_user_a")
            val serverRepo = FutureServerEntitlementRepository(
                gatewayProvider = { uid -> if (uid == "uid_user_b") fakeGatewayUserB else fakeGatewayUserA },
                localFreeUsedProvider = { quotaManager.getCurrentState().usedDocuments },
                onServerSnapshotSynced = { uid, snap ->
                    rightsRepo.syncFromServerSnapshot("user:$uid", snap.knownDocumentFingerprints, snap.documentFeatureRights)
                }
            )
            val syncingGw = QuotaSyncingSecureAnalysisGateway(
                delegate = fakeGatewayUserA,
                onQuotaSnapshot = { serverRepo.applyServerQuotaSnapshot(it) }
            )
            val coordinator = QuotaEntitlementCoordinator(
                quotaManager = quotaManager,
                entitlementRepository = serverRepo,
                authUserIdFlow = authFlow,
                scope = scope1,
                sharingStarted = SharingStarted.Eagerly,
                documentRightsRepository = rightsRepo,
                documentScanRegistrar = { req ->
                    val gw = if (authFlow.value == "uid_user_b") fakeGatewayUserB else syncingGw
                    gw.registerDocumentScan(req)
                }
            )

            val initUi = coordinator.uiState.first {
                !it.isLoading && it.entitlementSource == EntitlementSource.SERVER_VERIFIED
            }
            assertEquals(5, initUi.remainingDocuments)

            // 1. Yeni benzersiz Belge A -> 5/5 -> 4/5
            val docAText = "日本語の契約書：月額賃料は12万円です。"
            val docAId = requireNotNull(DocumentIdentityResolver.canonicalTextSha256(docAText))
            val fileHashA1 = requireNotNull(DocumentFingerprint.sha256FromBytes("raw-pdf-bytes-A".toByteArray()))
            val fileHashA2 = requireNotNull(DocumentFingerprint.sha256FromBytes("camera-jpg-bytes-A".toByteArray()))

            val r1 = coordinator.registerDocumentScan(
                canonicalDocumentId = docAId,
                fileHash = fileHashA1,
                extractionFeature = DocumentFeatureType.PDF_PROCESSING,
                outcome = ProcessingCompletionOutcome.SUCCEEDED
            )
            assertTrue(r1 is QuotaCommitResult.Consumed)
            assertEquals(4, (r1 as QuotaCommitResult.Consumed).remainingDocuments)

            // 2-6. Aynı belge tekrar / farklı dosya adı / farklı URI / dosya -> kamera -> 4/5'te kalır
            val rDupSameFile = coordinator.registerDocumentScan(
                canonicalDocumentId = docAId,
                fileHash = fileHashA1,
                extractionFeature = DocumentFeatureType.PDF_PROCESSING,
                outcome = ProcessingCompletionOutcome.SUCCEEDED
            )
            assertTrue(rDupSameFile is QuotaCommitResult.AlreadyCounted)
            assertEquals(4, (rDupSameFile as QuotaCommitResult.AlreadyCounted).remainingDocuments)

            val rDupCameraDifferentFileBytesSameText = coordinator.registerDocumentScan(
                canonicalDocumentId = docAId,
                fileHash = fileHashA2,
                extractionFeature = DocumentFeatureType.OCR_EXTRACTION,
                outcome = ProcessingCompletionOutcome.SUCCEEDED
            )
            assertTrue(rDupCameraDifferentFileBytesSameText is QuotaCommitResult.AlreadyCounted)
            assertEquals(4, (rDupCameraDifferentFileBytesSameText as QuotaCommitResult.AlreadyCounted).remainingDocuments)

            // 8-12. Başarısız tarama, iptal, OCR başarısız, boş belge -> hak değişmez (4/5 kalır)
            val rFail = coordinator.registerDocumentScan(
                canonicalDocumentId = "f".repeat(64),
                fileHash = null,
                extractionFeature = DocumentFeatureType.OCR_EXTRACTION,
                outcome = ProcessingCompletionOutcome.FAILED
            )
            assertTrue(rFail is QuotaCommitResult.NotConsumed)

            val rCancel = coordinator.registerDocumentScan(
                canonicalDocumentId = "e".repeat(64),
                fileHash = null,
                extractionFeature = DocumentFeatureType.OCR_EXTRACTION,
                outcome = ProcessingCompletionOutcome.CANCELLED
            )
            assertTrue(rCancel is QuotaCommitResult.NotConsumed)
            assertEquals(4, fakeGatewayUserA.getQuotaStatus().remainingUniqueDocuments)

            // 7 & 22. Belge B, C, D, E -> 3/5, 2/5, 1/5, 0/5; Belge F -> LimitReached!
            for (idx in 2..5) {
                val id = requireNotNull(DocumentIdentityResolver.canonicalTextSha256("Benzersiz belge #$idx içeriği"))
                val res = coordinator.registerDocumentScan(
                    canonicalDocumentId = id,
                    fileHash = id,
                    extractionFeature = DocumentFeatureType.OCR_EXTRACTION,
                    outcome = ProcessingCompletionOutcome.SUCCEEDED
                )
                assertTrue(res is QuotaCommitResult.Consumed)
                assertEquals(5 - idx, (res as QuotaCommitResult.Consumed).remainingDocuments)
            }

            // 0/5 iken yeni 6. belge ENGELLENİR
            val doc6Id = requireNotNull(DocumentIdentityResolver.canonicalTextSha256("6. yeni benzersiz belge"))
            val r6 = coordinator.registerDocumentScan(
                canonicalDocumentId = doc6Id,
                fileHash = doc6Id,
                extractionFeature = DocumentFeatureType.OCR_EXTRACTION,
                outcome = ProcessingCompletionOutcome.SUCCEEDED
            )
            assertTrue(r6 is QuotaCommitResult.LimitReached)
            assertFalse(coordinator.canStartCameraCapture())

            // 23-24. 0/5 iken mevcut Belge A tekrar açılabilir ve kullanılmamış özellikleri (Hızlı Özet, PDF) kullanılabilir!
            val evalExistingAtZero = coordinator.evaluateDocumentAccess(docAId, fileHash = fileHashA1)
            assertTrue("0/5'te mevcut belge AlreadyCounted olmalı", evalExistingAtZero is QuotaDecision.AlreadyCounted)

            val quickConsumeAtZero = rightsRepo.tryConsumeFeature("user:uid_user_a", docAId, DocumentFeatureType.QUICK_SUMMARY)
            assertTrue(quickConsumeAtZero is FeatureConsumeOutcome.Consumed)
            assertEquals(0, fakeGatewayUserA.getQuotaStatus().remainingUniqueDocuments)

            // 15. Başka kullanıcıya (User B) geçişte kota ve haklar tamamen izole olur (5/5)
            authFlow.value = "uid_user_b"
            val userBUi = coordinator.uiState.first { !it.isLoading && it.remainingDocuments == 5 }
            assertEquals(5, userBUi.remainingDocuments)
            assertFalse(rightsRepo.isKnownDocument("user:uid_user_b", docAId))
        } finally {
            scope1.coroutineContext[Job]?.cancelAndJoin()
        }

        // 13-14. Uygulama yeniden başlatıldığında (yeni DataStore/Scope) belge hakları korunur
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val rightsRepoRestarted = DocumentRightsRepository(createTestPreferencesDataStore(rightsFile, scope2))
            val docAId = requireNotNull(DocumentIdentityResolver.canonicalTextSha256("日本語の契約書：月額賃料は12万円です。"))
            assertTrue(rightsRepoRestarted.isKnownDocument("user:uid_user_a", docAId))
            val persistedRights = rightsRepoRestarted.getDocumentRights("user:uid_user_a", docAId)
            assertTrue(persistedRights.rightFor(DocumentFeatureType.QUICK_SUMMARY).isUsed)
            assertTrue(persistedRights.rightFor(DocumentFeatureType.PDF_EXPORT).isAvailable)
            assertTrue(persistedRights.rightFor(DocumentFeatureType.AI_ANALYSIS).isAvailable)
        } finally {
            scope2.cancel()
        }
    }

    @Test
    fun offlineScanQueue_reconcilesWithServerWhenConnectionReturns() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val quotaManager = DocumentQuotaManager(
                DataStoreDocumentQuotaRepository(
                    createTestPreferencesDataStore(File(tempFolder.root, "offline_q.preferences_pb"), scope)
                )
            )
            val rightsRepo = DocumentRightsRepository(
                createTestPreferencesDataStore(File(tempFolder.root, "offline_r.preferences_pb"), scope)
            )
            val gateway = FakeSecureAnalysisGateway(userId = "uid_offline_sync", freeLimit = 5)
            gateway.simulatedError = GatewayError(
                category = GatewayErrorCategory.NETWORK_OFFLINE,
                userMessage = "İnternet yok"
            )
            val serverRepo = FutureServerEntitlementRepository(
                gatewayProvider = { gateway },
                localFreeUsedProvider = { 0 }
            )
            val syncingGw = QuotaSyncingSecureAnalysisGateway(gateway) {
                serverRepo.applyServerQuotaSnapshot(it)
            }
            val coordinator = QuotaEntitlementCoordinator(
                quotaManager = quotaManager,
                entitlementRepository = serverRepo,
                authUserIdFlow = MutableStateFlow("uid_offline_sync"),
                scope = scope,
                sharingStarted = SharingStarted.Eagerly,
                documentRightsRepository = rightsRepo,
                documentScanRegistrar = { syncingGw.registerDocumentScan(it) }
            )

            // Çevrimdışı tarama -> kuyruğa alınır, yanlış SERVER_VERIFIED üretmez
            val docId = requireNotNull(DocumentIdentityResolver.canonicalTextSha256("Çevrimdışı taranan belge"))
            val offlineRes = coordinator.registerDocumentScan(
                canonicalDocumentId = docId,
                fileHash = docId,
                extractionFeature = DocumentFeatureType.OCR_EXTRACTION,
                outcome = ProcessingCompletionOutcome.SUCCEEDED
            )
            assertTrue(offlineRes is QuotaCommitResult.NotConsumed)
            assertEquals(1, rightsRepo.getPendingScans("user:uid_offline_sync").size)

            // İnternet geri geldiğinde otomatik reconciliation -> sunucuda 1/5 (kalan 4/5) eşitlenir, kuyruk boşalır
            gateway.simulatedError = null
            coordinator.reconcilePendingScansForUser("uid_offline_sync")
            assertEquals(0, rightsRepo.getPendingScans("user:uid_offline_sync").size)
            assertEquals(1, gateway.getQuotaStatus().consumedUniqueDocuments)
            assertEquals(4, gateway.getQuotaStatus().remainingUniqueDocuments)
        } finally {
            scope.cancel()
        }
    }

    // =========================================================================
    // 15.2 — Belge Başına Bağımsız Özellik Hakları, Concurrency, QA & Compare Pair Cache
    // =========================================================================

    @Test
    fun perDocumentFeatureRights_areIndependentConcurrentSafeAndSupportCanonicalABComparisonCache() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val rightsRepo = DocumentRightsRepository(
                createTestPreferencesDataStore(File(tempFolder.root, "feature_rights.preferences_pb"), scope)
            )
            val owner = "user:uid_features"
            val docA = requireNotNull(DocumentIdentityResolver.canonicalTextSha256("Belge A içeriği"))
            val docB = requireNotNull(DocumentIdentityResolver.canonicalTextSha256("Belge B içeriği"))

            // 1. Eşzamanlı 10 hızlı özet isteği -> yalnızca 1 kez Consumed, kalan 9 AlreadyUsed
            val parallelQuick = (1..10).map {
                async(Dispatchers.IO) {
                    rightsRepo.tryConsumeFeature(owner, docA, DocumentFeatureType.QUICK_SUMMARY)
                }
            }.awaitAll()
            assertEquals(1, parallelQuick.count { it is FeatureConsumeOutcome.Consumed })
            assertEquals(9, parallelQuick.count { it is FeatureConsumeOutcome.AlreadyUsed })

            // 2. Belge A'da kullanılan özellik Belge B'yi etkilemez
            val docBRights = rightsRepo.getDocumentRights(owner, docB)
            assertTrue(docBRights.rightFor(DocumentFeatureType.QUICK_SUMMARY).isAvailable)
            assertTrue(docBRights.rightFor(DocumentFeatureType.PDF_EXPORT).isAvailable)

            // 3. AI maintenance aktifken AI özellikleri MAINTENANCE görünür ve tüketilmez
            val aiRight = docBRights.rightFor(DocumentFeatureType.AI_ANALYSIS)
            assertEquals(FeatureRightDisplayStatus.MAINTENANCE, aiRight.displayStatus(aiMaintenanceActive = true))
            assertTrue(aiRight.isAvailable)

            // 4. Belge QA 1 yeni soru kaydı + kayıtlı cevabı yeniden açma (0 ek tüketim)
            rightsRepo.saveQaResult(
                owner,
                docA,
                SavedDocumentQaRecord(
                    question = "Vade tarihi nedir?",
                    answerText = "Belgede vade tarihi 15 Mayıs 2026 olarak belirtilmiştir.",
                    citedSections = listOf("Madde 3")
                )
            )
            val loadedQa = rightsRepo.getSavedQaResult(owner, docA)
            assertNotNull(loadedQa)
            assertEquals("Vade tarihi nedir?", loadedQa?.question)
            assertTrue(rightsRepo.getDocumentRights(owner, docA).rightFor(DocumentFeatureType.DOCUMENT_QA).isUsed)

            // 5. Karşılaştırma A-B ve B-A sıradan bağımsız kanonik çift kimliği + kayıtlı sonuç tekrar açma
            val pairAB = DocumentIdentityResolver.canonicalComparisonPairId(docA, docB)
            val pairBA = DocumentIdentityResolver.canonicalComparisonPairId(docB, docA)
            assertNotNull(pairAB)
            assertEquals(pairAB, pairBA)

            val savedCmp = DocumentComparisonResult(
                generalSummary = "Belge A ve B kira tutarı açısından farklıdır.",
                differences = listOf("Tutar: 15.000 TL -> 18.000 TL")
            )
            rightsRepo.saveComparisonResult(owner, docA, docB, savedCmp)

            val retrievedReverse = rightsRepo.getSavedComparisonResult(owner, docB, docA)
            assertNotNull("B-A ters sırayla kayıtlı sonuç bulunmalı", retrievedReverse)
            assertEquals(savedCmp.generalSummary, retrievedReverse?.generalSummary)
            assertTrue(rightsRepo.getDocumentRights(owner, docA).rightFor(DocumentFeatureType.DOCUMENT_COMPARE).isUsed)
            assertTrue(rightsRepo.getDocumentRights(owner, docB).rightFor(DocumentFeatureType.DOCUMENT_COMPARE).isUsed)

            // Farklı belge (docC) karşılaştırma hakkı etkilenmez
            val docC = requireNotNull(DocumentIdentityResolver.canonicalTextSha256("Belge C içeriği"))
            assertTrue(rightsRepo.getDocumentRights(owner, docC).rightFor(DocumentFeatureType.DOCUMENT_COMPARE).isAvailable)
        } finally {
            scope.cancel()
        }
    }

    // =========================================================================
    // 15.3 — Japonca OCR Script Yönlendirme, Unicode, EXIF, Hızlı Özet & Regresyon
    // =========================================================================

    @Test
    fun japaneseOcrRouter_handlesHiraganaKatakanaKanjiMixedEnglishBilingualTurkishAndRegressions() {
        // 1. Hiragana
        val hiragana = OcrScriptRouter.selectBestResult(
            latinRawText = "I - =",
            japaneseRawText = "にほんごのぶんしょうをよみます。"
        )
        assertEquals(OcrSelectedScript.JAPANESE, hiragana.selectedScript)
        assertEquals("にほんごのぶんしょうをよみます。", hiragana.text)

        // 2. Katakana
        val katakana = OcrScriptRouter.selectBestResult(
            latinRawText = "",
            japaneseRawText = "スマートフォンカメラテスト"
        )
        assertEquals(OcrSelectedScript.JAPANESE, katakana.selectedScript)
        assertEquals("スマートフォンカメラテスト", katakana.text)

        // 3. Kanji + Japonca rakam ve noktalama
        val kanji = OcrScriptRouter.selectBestResult(
            latinRawText = "2026 12",
            japaneseRawText = "契約書第１条：賃貸借期間（2026年12月28日）まで。"
        )
        assertEquals(OcrSelectedScript.JAPANESE, kanji.selectedScript)
        assertTrue(kanji.text.contains("契約書第１条"))
        assertTrue(kanji.text.contains("2026年12月28日"))

        // 4. Japonca + İngilizce karışık metin
        val jpEn = OcrScriptRouter.selectBestResult(
            latinRawText = "Chapter 3 Translation Practice",
            japaneseRawText = "Chapter 3 Translation Practice\n第3章：日本語の翻訳演習を行います。"
        )
        assertEquals(OcrSelectedScript.JAPANESE, jpEn.selectedScript)
        assertTrue(jpEn.text.contains("Chapter 3"))
        assertTrue(jpEn.text.contains("日本語の翻訳演習"))

        // 5. İki dilli Türkçe + Japonca çeviri çalışma sayfası (Türkçe diakritikler + Japonca korunur!)
        val bilingual = OcrScriptRouter.selectBestResult(
            latinRawText = "Japonca Çeviri Ödevi — Öğrenci Çalışması\nI l =",
            japaneseRawText = "Japonca Ceviri Odevi - Ogrenci Calismasi\n本日の課題：次の日本語をトルコ語に翻訳してください。"
        )
        assertEquals(OcrSelectedScript.BILINGUAL_TURKISH_JAPANESE, bilingual.selectedScript)
        assertTrue("Türkçe diakritikler korunmalı", bilingual.text.contains("Japonca Çeviri Ödevi — Öğrenci Çalışması"))
        assertTrue("Japonca metin korunmalı", bilingual.text.contains("次の日本語をトルコ語に翻訳してください。"))

        // 6. Saf Türkçe regresyon: Latin tanıyıcı seçilir, Türkçe karakterler %100 korunur
        val turkish = OcrScriptRouter.selectBestResult(
            latinRawText = "İşbu kira sözleşmesi İstanbul Büyükşehir sınırları içinde geçerlidir.",
            japaneseRawText = "Isbu kira sozlesmesi Istanbul Buyuksehir sinirlari icinde gecerlidir."
        )
        assertEquals(OcrSelectedScript.LATIN, turkish.selectedScript)
        assertTrue(turkish.text.contains("İstanbul Büyükşehir"))

        // 7. Saf İngilizce regresyon
        val english = OcrScriptRouter.selectBestResult(
            latinRawText = "This lease agreement is effective as of January 1, 2027.",
            japaneseRawText = "This lease agreement is effective as of January 1, 2027."
        )
        assertEquals(OcrSelectedScript.LATIN, english.selectedScript)

        // 8. Bulanık Türkçe metinde tek stray Kanji yanlış pozitif koruması
        val strayNoise = OcrScriptRouter.selectBestResult(
            latinRawText = "Şirketimizin yıllık değerlendirme toplantısı yarın yapılacaktır.",
            japaneseRawText = "Sirketimizin yillik degerlendirme toplantisi yarin yapilacaktir 一"
        )
        assertEquals(OcrSelectedScript.LATIN, strayNoise.selectedScript)
        assertTrue(strayNoise.text.contains("Şirketimizin"))

        // 9. Boş görsel -> boş sonuç (NONE)
        val empty = OcrScriptRouter.selectBestResult("   ", "\n\t")
        assertEquals(OcrSelectedScript.NONE, empty.selectedScript)
        assertEquals("", empty.text)
    }

    @Test
    fun japaneseQuickSummary_pdfMerge_txtProcessor_andRagChunking_preserveAllJapaneseCharacters() {
        val analyzer = OfflineRuleBasedAnalyzer()
        val jpText = "東京大学で日本語の翻訳を学んでいます。毎日の練習がとても大切です！来週は試験があります。"
        val summary = analyzer.createQuickSummary(jpText)
        assertNotEquals("Özet oluşturulamadı.", summary)
        assertTrue(summary.contains("東京大学で日本語の翻訳を学んでいます。"))
        assertTrue(summary.contains("毎日の練習がとても大切です！"))
        assertTrue(summary.contains("来週は試験があります。"))

        // Kısa tek cümle Japonca kamera taraması da "Özet oluşturulamadı." dememeli
        val shortJp = analyzer.createQuickSummary("明日の会議は十時からです。")
        assertEquals("明日の会議は十時からです。", shortJp)

        // Türkçe hızlı özet regresyonu korunur
        val trSummary = analyzer.createQuickSummary(
            "Bu sözleşme 1 Ocak 2027 tarihinde başlar. Kira bedeli her ayın beşinde ödenir."
        )
        assertTrue(trSummary.contains("Bu sözleşme"))

        // Karma PDF native + Japonca OCR birleştirmesi Japonca karakterleri silmemeli!
        val mergedPdf = PdfDocumentProcessor.mergeNativeAndOcrText(
            nativeText = "Page 1 Header",
            ocrText = "Page 1 Header\n日本語の契約内容がここに記載されています。"
        )
        assertTrue("Japonca OCR satırı merge sırasında silinmemeli", mergedPdf.contains("日本語の契約内容"))

        // Japonca TXT dosya seçme regresyonu
        val txtResult = TextDocumentProcessor().extractFromBytes(jpText.toByteArray(StandardCharsets.UTF_8))
        assertTrue(txtResult is com.nasrii0133.anla.document.DocumentProcessingResult.Extracted)

        // Japonca DocumentChunker ve LocalRagRetriever
        val longJp = "第1条：契約期間は1年間とします。".repeat(40) + "\n\n第2条：支払期限は毎月25日です。"
        val chunks = DocumentChunker.chunkDocument(longJp, maxChunkChars = 220, overlapChars = 30)
        assertTrue(chunks.size >= 2)
        val retrieved = LocalRagRetriever.retrieveRelevantChunks(chunks, "支払期限はいつですか？")
        assertTrue(retrieved.isNotEmpty())
        assertTrue(retrieved.any { it.chunk.text.contains("支払期限") })
    }

    @Test
    fun exifOrientationAndSafeDownsampling_handleCameraRotationsAndHighResPhotos() {
        assertEquals(0, OcrImageExifHelper.exifOrientationToRotationDegrees(OcrImageExifHelper.EXIF_ORIENTATION_NORMAL))
        assertEquals(90, OcrImageExifHelper.exifOrientationToRotationDegrees(OcrImageExifHelper.EXIF_ORIENTATION_ROTATE_90))
        assertEquals(180, OcrImageExifHelper.exifOrientationToRotationDegrees(OcrImageExifHelper.EXIF_ORIENTATION_ROTATE_180))
        assertEquals(270, OcrImageExifHelper.exifOrientationToRotationDegrees(OcrImageExifHelper.EXIF_ORIENTATION_ROTATE_270))

        // Normal 1080p/2400px fotoğraf downsampling yapmaz (Kanji çizgi netliği korunur)
        assertEquals(1, OcrImageExifHelper.computeInSampleSize(1920, 1080))
        assertEquals(1, OcrImageExifHelper.computeInSampleSize(2400, 1800))
        // 48MP / 8000x6000 ultra yüksek kamera fotoğrafı OOM engeli için 2x güvenli örneklenir
        assertEquals(2, OcrImageExifHelper.computeInSampleSize(8000, 6000))
    }

    @Test
    fun documentIdentityResolver_matchesCanonicalServerNormalizationAndSeparatesDifferentDocs() {
        val jpDoc1 = "  日本語のテスト\r\n第1条\u200B：内容   "
        val jpDoc1Clean = "日本語のテスト\n第1条：内容"
        val jpDoc2 = "日本語のテスト\n第2条：別の内容"

        val h1 = DocumentIdentityResolver.canonicalTextSha256(jpDoc1)
        val h1Clean = DocumentIdentityResolver.canonicalTextSha256(jpDoc1Clean)
        val h2 = DocumentIdentityResolver.canonicalTextSha256(jpDoc2)

        assertNotNull(h1)
        assertEquals(64, h1!!.length)
        assertEquals("Aynı metnin farklı boşluk/ZWSP varyasyonu aynı kimliği üretmeli", h1, h1Clean)
        assertNotEquals("Farklı belge asla aynı kimliği üretmemeli", h1, h2)
        assertEquals(
            DocumentFeatureType.OCR_EXTRACTION,
            DocumentIdentityResolver.extractionFeatureFor(DocumentType.IMAGE_JPEG, ExtractionMethod.OCR_IMAGE)
        )
        assertEquals(
            DocumentFeatureType.PDF_PROCESSING,
            DocumentIdentityResolver.extractionFeatureFor(DocumentType.PDF, ExtractionMethod.NATIVE_PDF_TEXT)
        )
    }
}
