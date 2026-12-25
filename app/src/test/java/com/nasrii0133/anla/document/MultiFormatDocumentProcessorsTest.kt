package com.nasrii0133.anla.document

import com.nasrii0133.anla.createTestPreferencesDataStore
import com.nasrii0133.anla.analysis.AnalysisSource
import com.nasrii0133.anla.analysis.DifficultTerm
import com.nasrii0133.anla.analysis.DocumentAnalysisResult
import com.nasrii0133.anla.analysis.LongDocumentTextSplitter
import com.nasrii0133.anla.quota.DataStoreDocumentQuotaRepository
import com.nasrii0133.anla.quota.DocumentFingerprint
import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.quota.QuotaCommitResult
import com.nasrii0133.anla.rag.DocumentChunker
import com.nasrii0133.anla.rag.LocalRagRetriever
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MultiFormatDocumentProcessorsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // --- Sentetik DOCX oluşturucu ---
    private fun buildSyntheticDocx(
        documentXml: String,
        coreXml: String? = null,
        extraEntries: Map<String, ByteArray> = emptyMap()
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("[Content_Types].xml"))
            zos.write("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>".toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write(documentXml.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            if (coreXml != null) {
                zos.putNextEntry(ZipEntry("docProps/core.xml"))
                zos.write(coreXml.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }

            for ((entryName, bytes) in extraEntries) {
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    // ==================== DOCUMENT VALIDATOR ====================

    @Test
    fun validator_identifiesValidSignaturesAndRejectsMisleadingExtensions() {
        val pdfRes = DocumentValidator.validateMetadataAndSignature(
            displayName = "notlar.pdf",
            reportedMimeType = DocumentType.MIME_PDF,
            fileSizeBytes = 1024,
            headerBytes = "%PDF-1.7\n...".toByteArray()
        )
        assertTrue(pdfRes is DocumentValidationResult.Valid)
        assertEquals(DocumentType.PDF, (pdfRes as DocumentValidationResult.Valid).resolvedType)

        // Sahte PDF (içeriği düz metin)
        val fakePdf = DocumentValidator.validateMetadataAndSignature(
            displayName = "sahte.pdf",
            reportedMimeType = DocumentType.MIME_PDF,
            fileSizeBytes = 128,
            headerBytes = "Merhaba bu pdf degil".toByteArray()
        )
        assertTrue(fakePdf is DocumentValidationResult.Invalid)
        assertEquals(DocumentErrorReason.INVALID_OR_CORRUPTED, (fakePdf as DocumentValidationResult.Invalid).reason)

        // Eski .doc reddedilmeli
        val legacyDoc = DocumentValidator.validateMetadataAndSignature(
            displayName = "eski.doc",
            reportedMimeType = DocumentType.MIME_LEGACY_DOC,
            fileSizeBytes = 2048,
            headerBytes = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
        )
        assertTrue(legacyDoc is DocumentValidationResult.Invalid)
        assertEquals(DocumentErrorReason.UNSUPPORTED_FORMAT, (legacyDoc as DocumentValidationResult.Invalid).reason)

        // Şifreli OLE2 .docx
        val encryptedDocx = DocumentValidator.validateMetadataAndSignature(
            displayName = "gizli.docx",
            reportedMimeType = DocumentType.MIME_DOCX,
            fileSizeBytes = 4096,
            headerBytes = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
        )
        assertTrue(encryptedDocx is DocumentValidationResult.Invalid)
        assertEquals(DocumentErrorReason.PASSWORD_PROTECTED, (encryptedDocx as DocumentValidationResult.Invalid).reason)

        // Boyut sınırı aşımı (> 5 MB TXT)
        val hugeTxt = DocumentValidator.validateMetadataAndSignature(
            displayName = "buyuk.txt",
            reportedMimeType = DocumentType.MIME_TXT,
            fileSizeBytes = DocumentLimits.MAX_TXT_BYTES + 10,
            headerBytes = "Merhaba".toByteArray()
        )
        assertTrue(hugeTxt is DocumentValidationResult.Invalid)
        assertEquals(DocumentErrorReason.FILE_TOO_LARGE, (hugeTxt as DocumentValidationResult.Invalid).reason)
    }

    // ==================== TXT PROCESSOR ====================

    @Test
    fun txtProcessor_handlesUtf8TurkishBomUtf16AndWindows1254Fallback() = runBlocking {
        val processor = TextDocumentProcessor()

        // 1. UTF-8 Türkçe karakterler ve paragraflar
        val turkishText = "MADDE 1 - SÖZLEŞME KONUSU\n\nİstanbul'da öğrenci değişim ücreti 1.500 TL'dir. Çğİöşü!"
        val utf8Res = processor.extractFromBytes(turkishText.toByteArray(StandardCharsets.UTF_8))
        assertTrue(utf8Res is DocumentProcessingResult.Extracted)
        val extracted = utf8Res as DocumentProcessingResult.Extracted
        assertEquals(ExtractionMethod.PLAIN_TEXT, extracted.extractionMethod)
        assertTrue(extracted.text.contains("Çğİöşü!"))
        assertTrue(extracted.warnings.isEmpty())

        // 2. UTF-8 BOM
        val bomBytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "Başlık: Türkçe BOM testi".toByteArray(StandardCharsets.UTF_8)
        val bomRes = processor.extractFromBytes(bomBytes)
        assertTrue(bomRes is DocumentProcessingResult.Extracted)
        assertEquals("Başlık: Türkçe BOM testi", (bomRes as DocumentProcessingResult.Extracted).text)

        // 3. UTF-16LE BOM
        val utf16Bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            "Ödeme tarihi: 15 Ocak".toByteArray(StandardCharsets.UTF_16LE)
        val utf16Res = processor.extractFromBytes(utf16Bytes)
        assertTrue(utf16Res is DocumentProcessingResult.Extracted)
        assertEquals("Ödeme tarihi: 15 Ocak", (utf16Res as DocumentProcessingResult.Extracted).text)

        // 4. Windows-1254 geri dönüşü + açık uyarı
        val cp1254Bytes = "Şehir dışındaki öğrenciler için bilgilendirme".toByteArray(Charset.forName("windows-1254"))
        val cp1254Res = processor.extractFromBytes(cp1254Bytes)
        assertTrue(cp1254Res is DocumentProcessingResult.Extracted)
        val cpExtracted = cp1254Res as DocumentProcessingResult.Extracted
        assertTrue(cpExtracted.text.contains("öğrenciler"))
        assertTrue(cpExtracted.warnings.isNotEmpty())
    }

    @Test
    fun txtProcessor_rejectsEmptyBinaryAndOversizedFiles() = runBlocking {
        val processor = TextDocumentProcessor(maxFileBytes = 64)

        val empty = processor.extractFromBytes(ByteArray(0))
        assertTrue(empty is DocumentProcessingResult.Failure)
        assertEquals(DocumentErrorReason.EMPTY_DOCUMENT, (empty as DocumentProcessingResult.Failure).reason)

        val binary = processor.extractFromBytes(byteArrayOf(0x00, 0x01, 0x02, 0x50, 0x4B, 0x00, 0x7F))
        assertTrue(binary is DocumentProcessingResult.Failure)
        assertEquals(DocumentErrorReason.INVALID_OR_CORRUPTED, (binary as DocumentProcessingResult.Failure).reason)

        val oversized = processor.extractFromStream(ByteArrayInputStream("A".repeat(120).toByteArray()))
        assertTrue(oversized is DocumentProcessingResult.Failure)
        assertEquals(DocumentErrorReason.FILE_TOO_LARGE, (oversized as DocumentProcessingResult.Failure).reason)
    }

    // ==================== DOCX PROCESSOR ====================

    @Test
    fun wordProcessor_extractsParagraphsHeadingsTablesTurkishCharsAndTitle() = runBlocking {
        val xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p>
                  <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                  <w:r><w:t>Veri Tabanı Ders Notları</w:t></w:r>
                </w:p>
                <w:p>
                  <w:r><w:t>İlişkisel modellerde normalizasyon veri bütünlüğünü korur.</w:t></w:r>
                </w:p>
                <w:tbl>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>Normal Form</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>Açıklama</w:t></w:r></w:p></w:tc>
                  </w:tr>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>3NF</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>Geçişli bağımlılık yoktur</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent()

        val core = """
            <?xml version="1.0" encoding="UTF-8"?>
            <cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
                               xmlns:dc="http://purl.org/dc/elements/1.1/">
              <dc:title>Veri Tabanı Özeti</dc:title>
            </cp:coreProperties>
        """.trimIndent()

        val docxBytes = buildSyntheticDocx(documentXml = xml, coreXml = core)
        val processor = WordDocumentProcessor()
        val result = processor.extractFromBytes(docxBytes)

        assertTrue(result is DocumentProcessingResult.Extracted)
        val extracted = result as DocumentProcessingResult.Extracted
        assertEquals(ExtractionMethod.DOCX_TEXT, extracted.extractionMethod)
        assertEquals("Veri Tabanı Özeti", extracted.detectedTitle)
        assertTrue(extracted.text.contains("Veri Tabanı Ders Notları"))
        assertTrue(extracted.text.contains("normalizasyon veri bütünlüğünü korur"))
        assertTrue(extracted.text.contains("Normal Form | Açıklama"))
        assertTrue(extracted.text.contains("3NF | Geçişli bağımlılık yoktur"))
    }

    @Test
    fun wordProcessor_handlesEmptyImageOnlyCorruptedEncryptedAndZipLimits() = runBlocking {
        val processor = WordDocumentProcessor(
            maxTotalUncompressedBytes = 2048,
            maxEntryCount = 5
        )

        // 1. Boş Word
        val emptyDocx = buildSyntheticDocx(
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p/></w:body></w:document>"
        )
        val emptyRes = processor.extractFromBytes(emptyDocx)
        assertTrue(emptyRes is DocumentProcessingResult.Failure)
        assertEquals(DocumentErrorReason.EMPTY_DOCUMENT, (emptyRes as DocumentProcessingResult.Failure).reason)

        // 2. Yalnızca gömülü görsel içeren Word
        val imageOnlyDocx = buildSyntheticDocx(
            documentXml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:drawing/></w:r></w:p></w:body></w:document>",
            extraEntries = mapOf("word/media/image1.png" to byteArrayOf(1, 2, 3, 4))
        )
        val imageOnlyRes = processor.extractFromBytes(imageOnlyDocx)
        assertTrue(imageOnlyRes is DocumentProcessingResult.Failure)
        assertTrue((imageOnlyRes as DocumentProcessingResult.Failure).message.contains("gömülü görsel"))

        // 3. Bozuk / ZIP olmayan dosya
        val corruptRes = processor.extractFromBytes("not-a-zip-docx".toByteArray())
        assertTrue(corruptRes is DocumentProcessingResult.Failure)
        assertEquals(DocumentErrorReason.INVALID_OR_CORRUPTED, (corruptRes as DocumentProcessingResult.Failure).reason)

        // 4. Şifreli OLE2 Word
        val encryptedRes = processor.extractFromBytes(
            byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
        )
        assertTrue(encryptedRes is DocumentProcessingResult.Failure)
        assertEquals(DocumentErrorReason.PASSWORD_PROTECTED, (encryptedRes as DocumentProcessingResult.Failure).reason)

        // 5. ZIP açılmış boyut sınırı (ZIP bombası koruması)
        val oversizedInner = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>${"X".repeat(4000)}</w:t></w:r></w:p></w:body></w:document>"
        val bombDocx = buildSyntheticDocx(oversizedInner)
        val bombRes = processor.extractFromBytes(bombDocx)
        assertTrue(bombRes is DocumentProcessingResult.Failure)
        assertEquals(DocumentErrorReason.FILE_TOO_LARGE, (bombRes as DocumentProcessingResult.Failure).reason)

        // 6. XXE DOCTYPE saldırı testi
        val xxeXml = """
            <?xml version="1.0"?>
            <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body><w:p><w:r><w:t>&xxe;</w:t></w:r></w:p></w:body>
            </w:document>
        """.trimIndent()
        val xxeDocx = buildSyntheticDocx(xxeXml)
        val xxeRes = WordDocumentProcessor().extractFromBytes(xxeDocx)
        assertTrue(xxeRes is DocumentProcessingResult.Failure)
    }

    // ==================== LONG DOCUMENT SPLITTING & EXPORT ====================

    @Test
    fun longDocumentSplitter_preservesParagraphOrderAndTurkishWordBoundaries() {
        val p1 = "SAYFA 1\n" + "Türkçe paragraf metni düzenli biçimde bölünmelidir. ".repeat(35)
        val p2 = "SAYFA 2\n" + "İkinci bölümdeki ödeme şartları ve tarih bilgileri korunur. ".repeat(35)
        val full = "$p1\n\n$p2"

        val chunks = LongDocumentTextSplitter.splitForAnalysis(full, maxChunkChars = 1_200)
        assertTrue(chunks.size >= 2)
        assertTrue(chunks.first().startsWith("SAYFA 1"))
        assertTrue(chunks.last().contains("korunur."))
        chunks.forEach { chunk ->
            assertTrue(chunk.length <= 1_200)
        }
    }

    @Test
    fun analysisExportFormatting_includesDocumentTypeAndDateForMultiFormatDocs() {
        val result = DocumentAnalysisResult(
            summary = "Bu Word belgesi ders sınav kapsamını özetler.",
            source = AnalysisSource.GEMINI_AI,
            documentType = "Ders Notları",
            detectedLanguage = "Türkçe",
            keyPoints = listOf("Vize tarihi 12 Kasım"),
            difficultTerms = listOf(DifficultTerm("Normalizasyon", "Veri tekrarını azaltma yöntemi"))
        )

        val formatted = result.toExportableText(
            documentLabel = "Veri_Tabani.docx",
            documentFormatLabel = "Microsoft Word Belgesi",
            analysisDateLabel = "25.12.2026 13:30"
        )
        assertTrue(formatted.contains("Belge: Veri_Tabani.docx"))
        assertTrue(formatted.contains("Belge Türü: Microsoft Word Belgesi"))
        assertTrue(formatted.contains("Analiz Tarihi: 25.12.2026 13:30"))
        assertTrue(formatted.contains("Normalizasyon"))
    }

    // ==================== MULTI-FORMAT QUOTA INTEGRATION ====================

    @Test
    fun quotaManager_tracksDistinctTxtDocxPdfDocumentsWithoutDoubleCounting() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = File(tempFolder.root, "multiformat_quota.preferences_pb")
            val ds = createTestPreferencesDataStore(file = file, scope = scope)
            val manager = DocumentQuotaManager(DataStoreDocumentQuotaRepository(ds))

            val txtHash = requireNotNull(DocumentFingerprint.sha256FromBytes("Türkçe metin".toByteArray()))
            val docxHash = requireNotNull(DocumentFingerprint.sha256FromBytes(buildSyntheticDocx(
                "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>Word</w:t></w:r></w:p></w:body></w:document>"
            )))
            val pdfHash = requireNotNull(DocumentFingerprint.sha256FromBytes("%PDF-1.4 sample".toByteArray()))

            // 1. TXT -> 5'ten 4'e
            assertTrue(manager.processDocumentWithQuota(txtHash) { true } is QuotaCommitResult.Consumed)
            assertEquals(4, manager.getCurrentState().remainingDocuments)

            // 2. DOCX -> 4'ten 3'e
            assertTrue(manager.processDocumentWithQuota(docxHash) { true } is QuotaCommitResult.Consumed)
            assertEquals(3, manager.getCurrentState().remainingDocuments)

            // 3. PDF -> 3'ten 2'ye
            assertTrue(manager.processDocumentWithQuota(pdfHash) { true } is QuotaCommitResult.Consumed)
            assertEquals(2, manager.getCurrentState().remainingDocuments)

            // 4. Aynı DOCX tekrar -> kota düşmez
            assertTrue(manager.processDocumentWithQuota(docxHash) { true } is QuotaCommitResult.AlreadyCounted)
            assertEquals(2, manager.getCurrentState().remainingDocuments)

            // 5. Başarısız belge -> kota düşmez
            val failedHash = requireNotNull(DocumentFingerprint.sha256FromBytes("corrupt-doc".toByteArray()))
            assertTrue(manager.processDocumentWithQuota(failedHash) { false } is QuotaCommitResult.NotConsumed)
            assertEquals(2, manager.getCurrentState().remainingDocuments)

            // 6. İptal edilen belge -> kota düşmez
            val cancelledHash = requireNotNull(DocumentFingerprint.sha256FromBytes("cancelled-doc".toByteArray()))
            var caughtCancel = false
            try {
                manager.processDocumentWithQuota(cancelledHash) { throw CancellationException("İptal") }
            } catch (_: CancellationException) {
                caughtCancel = true
            }
            assertTrue(caughtCancel)
            assertEquals(2, manager.getCurrentState().remainingDocuments)
        } finally {
            scope.cancel()
        }
    }

    // ==================== EK GÜVENLİK, DOĞRULAMA, KARMA PDF VE RAG TESTLERİ ====================

    @Test
    fun wordProcessor_rejectsPathTraversalMissingAndDuplicateDocumentXmlAndExcessiveEntries() = runBlocking {
        // 1. Path traversal girişi
        val traversalBaos = ByteArrayOutputStream()
        ZipOutputStream(traversalBaos).use { zos ->
            zos.putNextEntry(ZipEntry("../evil.xml"))
            zos.write("x".toByteArray())
            zos.closeEntry()
        }
        val traversalRes = WordDocumentProcessor().extractFromBytes(traversalBaos.toByteArray())
        assertTrue(traversalRes is DocumentProcessingResult.Failure)
        assertEquals(DocumentErrorReason.INVALID_OR_CORRUPTED, (traversalRes as DocumentProcessingResult.Failure).reason)

        // 2. word/document.xml eksik ZIP
        val missingDocBaos = ByteArrayOutputStream()
        ZipOutputStream(missingDocBaos).use { zos ->
            zos.putNextEntry(ZipEntry("[Content_Types].xml"))
            zos.write("<Types/>".toByteArray())
            zos.closeEntry()
        }
        val missingRes = WordDocumentProcessor().extractFromBytes(missingDocBaos.toByteArray())
        assertTrue(missingRes is DocumentProcessingResult.Failure)

        // 3. Mükerrer word/document.xml (büyük/küçük harf varyasyonu ile)
        val dupBaos = ByteArrayOutputStream()
        ZipOutputStream(dupBaos).use { zos ->
            val xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>Test</w:t></w:r></w:p></w:body></w:document>"
            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write(xml.toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("word/Document.xml"))
            zos.write(xml.toByteArray())
            zos.closeEntry()
        }
        val dupRes = WordDocumentProcessor().extractFromBytes(dupBaos.toByteArray())
        assertTrue(dupRes is DocumentProcessingResult.Failure)
        assertEquals(DocumentErrorReason.INVALID_OR_CORRUPTED, (dupRes as DocumentProcessingResult.Failure).reason)

        // 4. Giriş sayısı limiti aşımı
        val manyEntriesBaos = ByteArrayOutputStream()
        ZipOutputStream(manyEntriesBaos).use { zos ->
            for (i in 1..7) {
                zos.putNextEntry(ZipEntry("entry_$i.txt"))
                zos.write("a".toByteArray())
                zos.closeEntry()
            }
        }
        val limitRes = WordDocumentProcessor(maxEntryCount = 5).extractFromBytes(manyEntriesBaos.toByteArray())
        assertTrue(limitRes is DocumentProcessingResult.Failure)
        assertEquals(DocumentErrorReason.FILE_TOO_LARGE, (limitRes as DocumentProcessingResult.Failure).reason)
    }

    @Test
    fun validator_handlesMismatchedExtensionsUnknownMimeAndUnknownSize() {
        // PNG dosyası .pdf adıyla gelse bile gerçek PNG imzasıyla tespit edilir
        val pngAsPdf = DocumentValidator.validateMetadataAndSignature(
            displayName = "sahte.pdf",
            reportedMimeType = DocumentType.MIME_PDF,
            fileSizeBytes = null, // Bilinmeyen boyut
            headerBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        )
        assertTrue(pngAsPdf is DocumentValidationResult.Valid)
        assertEquals(DocumentType.IMAGE_PNG, (pngAsPdf as DocumentValidationResult.Valid).resolvedType)

        // Bilinmeyen MIME ancak geçerli PDF imzası
        val unknownMimePdf = DocumentValidator.validateMetadataAndSignature(
            displayName = "belge_isimsiz",
            reportedMimeType = "application/octet-stream",
            fileSizeBytes = null,
            headerBytes = "%PDF-1.5\n".toByteArray()
        )
        assertTrue(unknownMimePdf is DocumentValidationResult.Valid)
        assertEquals(DocumentType.PDF, (unknownMimePdf as DocumentValidationResult.Valid).resolvedType)

        // TXT dosyası .docx olarak yeniden adlandırılmış -> reddedilir
        val txtAsDocx = DocumentValidator.validateMetadataAndSignature(
            displayName = "sahte.docx",
            reportedMimeType = DocumentType.MIME_DOCX,
            fileSizeBytes = 100,
            headerBytes = "Merhaba bu duz metin".toByteArray()
        )
        assertTrue(txtAsDocx is DocumentValidationResult.Invalid)
    }

    @Test
    fun txtProcessor_preservesExactTurkishTargetVocabulary() = runBlocking {
        val sample = "çalışma öğrenci İSTANBUL ışık şifre güvenlik Türkiye"
        val res = TextDocumentProcessor().extractFromBytes(sample.toByteArray(StandardCharsets.UTF_8))
        assertTrue(res is DocumentProcessingResult.Extracted)
        assertEquals(sample, (res as DocumentProcessingResult.Extracted).text)
    }

    @Test
    fun pdfNativeAndOcrMerger_avoidsDuplicatingHeadingWhilePreservingOcrBody() {
        val native = "Bölüm 2: Bilgisayar Ağları Başlığı"
        val ocr = "Bölüm 2: Bilgisayar Ağları Başlığı\nTCP güvenilir veri iletimi sağlar.\nUDP bağlantısız çalışır."
        val merged = PdfDocumentProcessor.mergeNativeAndOcrText(native, ocr)
        assertEquals(1, Regex("Bilgisayar Ağları Başlığı").findAll(merged).count())
        assertTrue(merged.contains("TCP güvenilir veri iletimi sağlar."))
        assertTrue(merged.contains("UDP bağlantısız çalışır."))
    }

    @Test
    fun localRagRetriever_isolatesDocumentsAndRetrievesLastPdfPage() {
        val docA = "ANLA kırmızı bir test projesidir. Bu belgede yalnızca kırmızı kavramı bulunur."
        val docB = "ANLA mavi bir test projesidir. Bu belgede yalnızca mavi kavramı bulunur."

        val resA = LocalRagRetriever.retrieveRelevantChunks(DocumentChunker.chunkDocument(docA), "Hangi renk geçiyor?")
        assertTrue(resA.any { it.chunk.text.contains("kırmızı") })
        assertFalse(resA.any { it.chunk.text.contains("mavi") })

        val resB = LocalRagRetriever.retrieveRelevantChunks(DocumentChunker.chunkDocument(docB), "Hangi renk geçiyor?")
        assertTrue(resB.any { it.chunk.text.contains("mavi") })
        assertFalse(resB.any { it.chunk.text.contains("kırmızı") })

        val multiPage = buildString {
            for (i in 1..4) {
                appendLine("SAYFA $i")
                appendLine("Genel ders açıklamaları ve standart tanıtım metinleri bölüm $i.")
                appendLine()
            }
            appendLine("SAYFA 5")
            appendLine("Final sınavı 28 Mayıs 2027 tarihinde B-204 dersliğinde yapılacaktır.")
        }
        val lastPageRes = LocalRagRetriever.retrieveRelevantChunks(
            DocumentChunker.chunkDocument(multiPage),
            "Final sınavı hangi tarihte ve hangi derslikte?"
        )
        assertTrue(lastPageRes.any { it.chunk.text.contains("28 Mayıs 2027") && it.chunk.text.contains("B-204") })
    }
}
