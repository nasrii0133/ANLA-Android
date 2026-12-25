package com.nasrii0133.anla.document

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.util.Log
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nasrii0133.anla.BuildConfig
import com.nasrii0133.anla.analysis.AnalysisErrorType
import com.nasrii0133.anla.analysis.AnalysisOutcome
import com.nasrii0133.anla.analysis.GeminiDocumentAnalyzer
import com.nasrii0133.anla.compare.DocumentComparisonOutcome
import com.nasrii0133.anla.compare.DocumentComparisonService
import com.nasrii0133.anla.rag.DocumentQaService
import com.nasrii0133.anla.rag.RagAnswerOutcome
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class EndToEndMultiFormatVerificationInstrumentedTest {

    private lateinit var workDir: File

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        PdfDocumentProcessor.ensurePdfBoxInitialized(ctx.applicationContext)
        workDir = File(ctx.cacheDir, "e2e_verify").apply {
            if (!exists()) mkdirs()
        }
    }

    private fun renderTextBitmap(lines: List<String>, width: Int = 900, height: Int = 460): Bitmap {
        val bmp = createBitmap(width, height)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 36f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        var y = 85f
        for (line in lines) {
            canvas.drawText(line, 36f, y, paint)
            y += 74f
        }
        return bmp
    }

    private fun buildSyntheticDocxBytes(documentXml: String): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("[Content_Types].xml"))
            zos.write("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>".toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write(documentXml.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    /**
     * Faz 8: 5 sayfalık karma PDF doğrulaması
     * Sayfa 1: Normal seçilebilir metin
     * Sayfa 2: >20 karakter seçilebilir başlık + büyük gömülü görsel içinde Türkçe metin
     * Sayfa 3: Yalnızca taranmış görsel metni
     * Sayfa 4: Boş sayfa
     * Sayfa 5: Seçilebilir altbilgi (>20 karakter) + taranmış gövde görseli
     */
    @Test
    fun mixedFivePagePdf_extractsSelectableAndEmbeddedImageTextInOrder(): Unit = runBlocking {
        val pdfFile = File(workDir, "mixed_5pages.pdf")
        val bmpPage2 = renderTextBitmap(listOf("GORSEL GOVDE SAYFA IKI", "NORMALIZASYON VERI TEKRARINI AZALTIR"))
        val bmpPage3 = renderTextBitmap(listOf("TARANMIS SAYFA UC", "BELLEK YONETIMI ISLETIM SISTEMI GOREVIDIR"))
        val bmpPage5 = renderTextBitmap(listOf("TARANMIS GOVDE SAYFA BES", "TCP GUVENILIR VERI ILETIMI SAGLAR"))
        try {
            PDDocument().use { doc ->
                // Sayfa 1: Seçilebilir metin
                val p1 = PDPage()
                doc.addPage(p1)
                PDPageContentStream(doc, p1).use { s ->
                    s.beginText()
                    s.setFont(PDType1Font.HELVETICA, 14f)
                    s.newLineAtOffset(50f, 700f)
                    s.showText("Sayfa Bir Secilebilir Metin: Yapay zeka temelleri ve algoritmalar.")
                    s.endText()
                }

                // Sayfa 2: >20 karakter seçilebilir başlık + büyük görsel
                val p2 = PDPage()
                doc.addPage(p2)
                val img2 = JPEGFactory.createFromImage(doc, bmpPage2)
                PDPageContentStream(doc, p2).use { s ->
                    s.beginText()
                    s.setFont(PDType1Font.HELVETICA_BOLD, 14f)
                    s.newLineAtOffset(50f, 730f)
                    s.showText("Bolum Iki: Veri Tabani Secilebilir Baslik Metni")
                    s.endText()
                    s.drawImage(img2, 40f, 350f, 500f, 260f)
                }

                // Sayfa 3: Yalnızca taranmış görsel
                val p3 = PDPage()
                doc.addPage(p3)
                val img3 = JPEGFactory.createFromImage(doc, bmpPage3)
                PDPageContentStream(doc, p3).use { s ->
                    s.drawImage(img3, 40f, 350f, 500f, 260f)
                }

                // Sayfa 4: Boş sayfa
                doc.addPage(PDPage())

                // Sayfa 5: Seçilebilir altbilgi (>20 karakter) + taranmış gövde
                val p5 = PDPage()
                doc.addPage(p5)
                val img5 = JPEGFactory.createFromImage(doc, bmpPage5)
                PDPageContentStream(doc, p5).use { s ->
                    s.drawImage(img5, 40f, 360f, 500f, 260f)
                    s.beginText()
                    s.setFont(PDType1Font.HELVETICA, 11f)
                    s.newLineAtOffset(50f, 60f)
                    s.showText("ANLA Ders Notlari Altbilgi Sayfa Bes 2026")
                    s.endText()
                }

                doc.save(pdfFile)
            }

            val startMs = System.currentTimeMillis()
            val result = PdfDocumentProcessor().extractFromLocalFile(pdfFile, ocrFallbackEnabled = true)
            val elapsedMs = System.currentTimeMillis() - startMs

            assertTrue("Expected Extracted, got $result", result is DocumentProcessingResult.Extracted)
            val extracted = result as DocumentProcessingResult.Extracted
            assertEquals(ExtractionMethod.MIXED_PDF, extracted.extractionMethod)
            assertEquals(5, extracted.pageCount)
            assertTrue(extracted.text.contains("Yapay zeka temelleri"))
            assertTrue(extracted.text.uppercase().contains("NORMALIZASYON"))
            assertTrue(extracted.text.uppercase().contains("BELLEK YONETIMI"))
            assertTrue(extracted.text.uppercase().contains("TCP GUVENILIR"))
            assertTrue(extracted.warnings.any { it.contains("1 tanesinde") })
            Log.i("ANLA_VERIFY", "MIXED_5_PAGE_PDF_PASS elapsedMs=$elapsedMs chars=${extracted.text.length}")
            Unit
        } finally {
            bmpPage2.recycle()
            bmpPage3.recycle()
            bmpPage5.recycle()
            pdfFile.delete()
        }
    }

    /**
     * Faz 7 & 9: Gerçek emülatör performans ölçümü
     * Dijital PDF (1, 10, 50 sayfa) ve Taranmış PDF (1, 5, 10 sayfa)
     */
    @Test
    fun pdfPerformanceBenchmark_measuresDigitalAndScannedPdfsOnEmulator() = runBlocking {
        val processor = PdfDocumentProcessor()

        // Dijital PDF: 1, 10, 50 sayfa
        for (pageCount in listOf(1, 10, 50)) {
            val f = File(workDir, "bench_digital_$pageCount.pdf")
            try {
                PDDocument().use { doc ->
                    for (p in 1..pageCount) {
                        val page = PDPage()
                        doc.addPage(page)
                        PDPageContentStream(doc, page).use { s ->
                            s.beginText()
                            s.setFont(PDType1Font.HELVETICA, 12f)
                            s.newLineAtOffset(50f, 700f)
                            s.showText("Digital Benchmark Page $p: Structured contract paragraph content for ANLA verification.")
                            s.endText()
                        }
                    }
                    doc.save(f)
                }
                val t0 = System.currentTimeMillis()
                val res = processor.extractFromLocalFile(f, ocrFallbackEnabled = false)
                val dt = System.currentTimeMillis() - t0
                assertTrue(res is DocumentProcessingResult.Extracted)
                assertEquals(pageCount, (res as DocumentProcessingResult.Extracted).pageCount)
                Log.i("ANLA_VERIFY", "BENCH_DIGITAL_PDF pages=$pageCount totalMs=$dt avgMs=${dt / pageCount}")
            } finally {
                f.delete()
            }
        }

        // Taranmış PDF: 1, 5, 10 sayfa
        val sampleBmp = renderTextBitmap(listOf("ANLA TARANMIS PERFORMANS TESTI", "SAYFA ICERIGI OCR METIN OKUMA"))
        try {
            for (pageCount in listOf(1, 5, 10)) {
                val f = File(workDir, "bench_scanned_$pageCount.pdf")
                try {
                    val pdf = PdfDocument()
                    try {
                        for (p in 1..pageCount) {
                            val pi = PdfDocument.PageInfo.Builder(595, 842, p).create()
                            val pg = pdf.startPage(pi)
                            pg.canvas.drawColor(Color.WHITE)
                            pg.canvas.drawBitmap(sampleBmp, null, android.graphics.Rect(30, 60, 565, 310), null)
                            pdf.finishPage(pg)
                        }
                        FileOutputStream(f).use { pdf.writeTo(it) }
                    } finally {
                        pdf.close()
                    }
                    val t0 = System.currentTimeMillis()
                    val res = processor.extractFromLocalFile(f, ocrFallbackEnabled = true)
                    val dt = System.currentTimeMillis() - t0
                    assertTrue(res is DocumentProcessingResult.Extracted)
                    assertEquals(ExtractionMethod.OCR_PDF, (res as DocumentProcessingResult.Extracted).extractionMethod)
                    Log.i("ANLA_VERIFY", "BENCH_SCANNED_PDF pages=$pageCount totalMs=$dt avgMs=${dt / pageCount}")
                } finally {
                    f.delete()
                }
            }
        } finally {
            sampleBmp.recycle()
        }
    }

    /**
     * Faz 15: Mocked HTTP hata yönetimi doğrulaması (400, 401, 403, 500, boş metin, eksik anahtar)
     */
    @Test
    fun geminiErrorHandling_mapsMockedHttpAndInputErrorsToTurkishMessages(): Unit = runBlocking {
        val noKeyAnalyzer = GeminiDocumentAnalyzer(apiKeyProvider = { "" })
        val missingKey = noKeyAnalyzer.analyze("Örnek metin")
        assertTrue(missingKey is AnalysisOutcome.Failure)
        assertEquals(AnalysisErrorType.MISSING_API_KEY, (missingKey as AnalysisOutcome.Failure).type)

        val emptyRes = GeminiDocumentAnalyzer(apiKeyProvider = { "dummy-key" }).analyze("   ")
        assertTrue(emptyRes is AnalysisOutcome.Failure)
        assertEquals(AnalysisErrorType.EMPTY_TEXT, (emptyRes as AnalysisOutcome.Failure).type)

        fun analyzerForStatus(code: Int, body: String): GeminiDocumentAnalyzer {
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message("Mocked")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()
            return GeminiDocumentAnalyzer(apiKeyProvider = { "dummy-test-key" }, httpClient = client)
        }

        val r400 = analyzerForStatus(400, """{"error":{"code":400,"status":"INVALID_ARGUMENT"}}""").analyze("Test metni")
        assertTrue(r400 is AnalysisOutcome.Failure && r400.message.contains("400"))

        val r401 = analyzerForStatus(401, """{"error":{"code":401,"status":"UNAUTHENTICATED"}}""").analyze("Test metni")
        assertTrue(r401 is AnalysisOutcome.Failure && r401.type == AnalysisErrorType.MISSING_API_KEY)

        val r403 = analyzerForStatus(403, """{"error":{"code":403,"status":"PERMISSION_DENIED"}}""").analyze("Test metni")
        assertTrue(r403 is AnalysisOutcome.Failure && r403.type == AnalysisErrorType.MISSING_API_KEY)

        val r500 = analyzerForStatus(500, """{"error":{"code":500,"status":"INTERNAL"}}""").analyze("Test metni")
        assertTrue(r500 is AnalysisOutcome.Failure && r500.type == AnalysisErrorType.SERVER_ERROR)

        val malformed = analyzerForStatus(200, "not-json-response").analyze("Test metni")
        assertTrue(malformed is AnalysisOutcome.Failure && malformed.type == AnalysisErrorType.INVALID_RESPONSE)

        Log.i("ANLA_VERIFY", "GEMINI_MOCK_ERROR_HANDLING_PASS")
        Unit
    }

    /**
     * Faz 14, 16, 17: CANLI Gemini AI (TXT, DOCX, Dijital PDF, Taranmış PDF, Uzun Belge >24K),
     * CANLI Local RAG + Oturum İzolasyonu (Kırmızı vs Mavi) ve CANLI Çapraz Format Karşılaştırma (TXT vs DOCX)
     */
    @Test
    fun liveEndToEnd_txtDocxPdfScannedLongRagAndCrossFormatComparison(): Unit = runBlocking {
        if (BuildConfig.GEMINI_API_KEY.isBlank()) {
            Log.w("ANLA_VERIFY", "LIVE_GEMINI_BLOCKED reason=MISSING_API_KEY")
            return@runBlocking
        }

        val analyzer = GeminiDocumentAnalyzer()
        val qaService = DocumentQaService()
        val compareService = DocumentComparisonService()

        // --- TEST A: TXT ---
        val txtInput = """
            ANLA Test Belgesi

            Yapay zekâ, makinelerin insan benzeri bilişsel görevleri gerçekleştirmesini sağlayan yöntemlerin genel adıdır.

            Makine öğrenmesi, yapay zekânın bir alt alanıdır.

            Derin öğrenme ise yapay sinir ağlarını kullanan makine öğrenmesi yaklaşımıdır.

            Bu belgenin temel amacı yapay zekâ, makine öğrenmesi ve derin öğrenme arasındaki ilişkiyi açıklamaktır.
        """.trimIndent()
        val txtExtracted = TextDocumentProcessor().extractFromBytes(txtInput.toByteArray(StandardCharsets.UTF_8))
        assertTrue(txtExtracted is DocumentProcessingResult.Extracted)
        val txtText = (txtExtracted as DocumentProcessingResult.Extracted).text

        val tA0 = System.currentTimeMillis()
        val txtAi = analyzer.analyze(txtText)
        val tADt = System.currentTimeMillis() - tA0
        assertTrue("TXT Gemini failed: $txtAi", txtAi is AnalysisOutcome.Success)
        val txtSummary = (txtAi as AnalysisOutcome.Success).result.summary
        assertTrue(txtSummary.lowercase().contains("yapay zek"))

        val txtRag = qaService.askQuestion(txtText, "Bu belgenin temel konusu nedir?")
        assertTrue("TXT RAG failed: $txtRag", txtRag is RagAnswerOutcome.Success)
        val txtRagAnswer = (txtRag as RagAnswerOutcome.Success).answer.answerText.lowercase()
        assertTrue(txtRagAnswer.contains("yapay zek") || txtRagAnswer.contains("makine"))
        Log.i("ANLA_VERIFY", "LIVE_TEST_A_TXT_PASS geminiMs=$tADt ragFound=${txtRag.answer.foundInDocument}")
        delay(4_500L)

        // --- TEST B: DOCX ---
        val docxXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>Veri Tabanı Ders Notları</w:t></w:r></w:p>
                <w:p><w:r><w:t>Veri tabanı, yapılandırılmış bilgilerin saklanmasını ve yönetilmesini sağlar.</w:t></w:r></w:p>
                <w:p><w:r><w:t>İlişkisel veri tabanları, bilgileri tablolar üzerinden düzenler.</w:t></w:r></w:p>
                <w:p><w:r><w:t>SQL, ilişkisel veri tabanlarını sorgulamak ve yönetmek için kullanılır.</w:t></w:r></w:p>
                <w:tbl>
                  <w:tr><w:tc><w:p><w:r><w:t>Konu</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Açıklama</w:t></w:r></w:p></w:tc></w:tr>
                  <w:tr><w:tc><w:p><w:r><w:t>SQL</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Sorgulama dili</w:t></w:r></w:p></w:tc></w:tr>
                  <w:tr><w:tc><w:p><w:r><w:t>Tablo</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Verilerin düzenlenmesi</w:t></w:r></w:p></w:tc></w:tr>
                  <w:tr><w:tc><w:p><w:r><w:t>Anahtar</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Kayıtların tanımlanması</w:t></w:r></w:p></w:tc></w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent()
        val docxExtracted = WordDocumentProcessor().extractFromBytes(buildSyntheticDocxBytes(docxXml))
        assertTrue(docxExtracted is DocumentProcessingResult.Extracted)
        val docxText = (docxExtracted as DocumentProcessingResult.Extracted).text

        val tB0 = System.currentTimeMillis()
        val docxAi = analyzer.analyze(docxText)
        val tBDt = System.currentTimeMillis() - tB0
        assertTrue("DOCX Gemini failed: $docxAi", docxAi is AnalysisOutcome.Success)

        val docxRag = qaService.askQuestion(docxText, "SQL ne işe yarar?")
        assertTrue("DOCX RAG failed: $docxRag", docxRag is RagAnswerOutcome.Success)
        assertTrue((docxRag as RagAnswerOutcome.Success).answer.answerText.lowercase().contains("sorgula"))
        Log.i("ANLA_VERIFY", "LIVE_TEST_B_DOCX_PASS geminiMs=$tBDt ragFound=${docxRag.answer.foundInDocument}")
        delay(4_500L)

        // --- TEST C: DİJİTAL PDF ---
        val digitalPdf = File(workDir, "live_digital.pdf")
        try {
            PDDocument().use { doc ->
                val pg = PDPage()
                doc.addPage(pg)
                PDPageContentStream(doc, pg).use { s ->
                    s.beginText()
                    s.setFont(PDType1Font.HELVETICA, 13f)
                    s.setLeading(20f)
                    s.newLineAtOffset(50f, 700f)
                    s.showText("Bilgisayar Aglari Ders Notlari")
                    s.newLine()
                    s.showText("IP adresi, ag uzerindeki cihazlarin adreslenmesini saglar.")
                    s.newLine()
                    s.showText("TCP, guvenilir veri iletimi saglar.")
                    s.newLine()
                    s.showText("UDP, baglantisiz veri iletimi saglar.")
                    s.endText()
                }
                doc.save(digitalPdf)
            }
            val pdfRes = PdfDocumentProcessor().extractFromLocalFile(digitalPdf, ocrFallbackEnabled = false)
            assertTrue(pdfRes is DocumentProcessingResult.Extracted)
            val pdfText = (pdfRes as DocumentProcessingResult.Extracted).text

            val tC0 = System.currentTimeMillis()
            val pdfAi = analyzer.analyze(pdfText)
            val tCDt = System.currentTimeMillis() - tC0
            assertTrue("Digital PDF Gemini failed: $pdfAi", pdfAi is AnalysisOutcome.Success)

            val pdfRag = qaService.askQuestion(pdfText, "TCP ile UDP arasındaki temel fark nedir?")
            assertTrue("Digital PDF RAG failed: $pdfRag", pdfRag is RagAnswerOutcome.Success)
            val ans = (pdfRag as RagAnswerOutcome.Success).answer.answerText.lowercase()
            assertTrue(ans.contains("tcp") && ans.contains("udp"))
            Log.i("ANLA_VERIFY", "LIVE_TEST_C_DIGITAL_PDF_PASS geminiMs=$tCDt")
            delay(4_500L)
        } finally {
            digitalPdf.delete()
        }

        // --- TEST D: TARANMIŞ PDF ---
        val scannedPdf = File(workDir, "live_scanned.pdf")
        val scanBmp = renderTextBitmap(
            listOf(
                "ISLETIM SISTEMLERI",
                "Isletim sistemi donanim ile uygulamalar arasinda iletisim saglar.",
                "Islem yonetimi bellek yonetimi ve dosya yonetimi temel gorevlerdir."
            ),
            width = 1100,
            height = 460
        )
        try {
            val pdf = PdfDocument()
            try {
                val pi = PdfDocument.PageInfo.Builder(595, 842, 1).create()
                val pg = pdf.startPage(pi)
                pg.canvas.drawColor(Color.WHITE)
                pg.canvas.drawBitmap(scanBmp, null, android.graphics.Rect(20, 60, 575, 300), null)
                pdf.finishPage(pg)
                FileOutputStream(scannedPdf).use { pdf.writeTo(it) }
            } finally {
                pdf.close()
            }
            val scanRes = PdfDocumentProcessor().extractFromLocalFile(scannedPdf, ocrFallbackEnabled = true)
            assertTrue(scanRes is DocumentProcessingResult.Extracted)
            val scanText = (scanRes as DocumentProcessingResult.Extracted).text

            val tD0 = System.currentTimeMillis()
            val scanAi = analyzer.analyze(scanText)
            val tDDt = System.currentTimeMillis() - tD0
            assertTrue("Scanned PDF Gemini failed: $scanAi", scanAi is AnalysisOutcome.Success)

            val scanRag = qaService.askQuestion(scanText, "İşletim sisteminin temel görevleri nelerdir?")
            assertTrue("Scanned PDF RAG failed: $scanRag", scanRag is RagAnswerOutcome.Success)
            val sAns = (scanRag as RagAnswerOutcome.Success).answer.answerText.lowercase()
            assertTrue(sAns.contains("bellek") || sAns.contains("dosya") || sAns.contains("işlem") || sAns.contains("islem"))
            Log.i("ANLA_VERIFY", "LIVE_TEST_D_SCANNED_PDF_PASS geminiMs=$tDDt")
            delay(4_500L)
        } finally {
            scanBmp.recycle()
            scannedPdf.delete()
        }

        // --- TEST F: UZUN BELGE (>24.000 karakter, 2 bölüm + birleştirme) ---
        val fillerParagraph = "Yazılım mühendisliği süreçlerinde gereksinim analizi, mimari tasarım, kodlama, doğrulama ve bakım aşamaları sistematik olarak yürütülür. "
        val longDoc = buildString {
            appendLine("BÖLÜM 1: ANLA_BASLANGIC_TESTI kapsamında proje kapsamı ve ilk gereksinimler tanımlanmıştır.")
            appendLine()
            repeat(100) { appendLine(fillerParagraph) }
            appendLine()
            appendLine("BÖLÜM 2: ANLA_ORTA_TESTI kapsamında güvenlik testleri ve veri doğrulama ilkeleri ele alınmıştır.")
            appendLine()
            repeat(100) { appendLine(fillerParagraph) }
            appendLine()
            appendLine("BÖLÜM 3: ANLA_SON_TESTI kapsamında teslim tarihinin 30 Haziran 2027 olduğu kesinleştirilmiştir.")
        }
        assertTrue(longDoc.length > 24_000)
        val tF0 = System.currentTimeMillis()
        val longAi = analyzer.analyze(longDoc)
        val tFDt = System.currentTimeMillis() - tF0
        assertTrue("Long Doc Gemini failed: $longAi", longAi is AnalysisOutcome.Success)
        val longResult = (longAi as AnalysisOutcome.Success).result
        assertTrue(longResult.notice.orEmpty().contains("bölüm"))
        val combinedLongText = (longResult.summary + " " + longResult.keyPoints.joinToString(" ")).uppercase()
        val hasStart = combinedLongText.contains("ANLA_BASLANGIC_TESTI") || combinedLongText.contains("GEREKSİNİM") || combinedLongText.contains("KAPSAM")
        val hasEnd = combinedLongText.contains("ANLA_SON_TESTI") || combinedLongText.contains("30 HAZİRAN 2027") || combinedLongText.contains("2027")
        Log.i("ANLA_VERIFY", "LIVE_TEST_F_LONG_DOC_PASS chars=${longDoc.length} geminiMs=$tFDt hasStart=$hasStart hasEnd=$hasEnd notice=${longResult.notice}")
        delay(5_000L)

        // --- FAZ 16: CANLI RAG OTURUM İZOLASYONU (Kırmızı vs Mavi) ---
        val docRed = "ANLA kırmızı bir test projesidir. Bu belgede yalnızca kırmızı kavramı bulunur."
        val docBlue = "ANLA mavi bir test projesidir. Bu belgede yalnızca mavi kavramı bulunur."
        val ragRed = qaService.askQuestion(docRed, "Bu belgede hangi renk geçmektedir?")
        assertTrue(ragRed is RagAnswerOutcome.Success)
        assertTrue((ragRed as RagAnswerOutcome.Success).answer.answerText.lowercase().contains("kırmızı"))
        delay(4_500L)

        val ragBlue = qaService.askQuestion(docBlue, "Bu belgede hangi renk geçmektedir?")
        assertTrue(ragBlue is RagAnswerOutcome.Success)
        val blueAns = (ragBlue as RagAnswerOutcome.Success).answer.answerText.lowercase()
        assertTrue(blueAns.contains("mavi"))
        assertFalse(blueAns.contains("kırmızı"))
        Log.i("ANLA_VERIFY", "LIVE_RAG_ISOLATION_PASS")
        delay(5_000L)

        // --- FAZ 17: ÇAPRAZ FORMAT KARŞILAŞTIRMA (TXT vs DOCX) ---
        val compDocA = "ANLA ücretsiz sürümünde beş belge analiz hakkı sunar. Belge formatları PDF ve Word'dür."
        val compDocBXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>ANLA ücretsiz sürümünde beş belge analiz hakkı sunar. Belge formatları PDF, Word ve TXT'dir.</w:t></w:r></w:p>
              </w:body>
            </w:document>
        """.trimIndent()
        val compDocBExtracted = (WordDocumentProcessor().extractFromBytes(buildSyntheticDocxBytes(compDocBXml)) as DocumentProcessingResult.Extracted).text
        val tComp0 = System.currentTimeMillis()
        val compRes = compareService.compare(
            document1Text = compDocA,
            document2Text = compDocBExtracted,
            document1Name = "plan_a.txt",
            document2Name = "plan_b.docx"
        )
        val tCompDt = System.currentTimeMillis() - tComp0
        assertTrue("Cross-format compare failed: $compRes", compRes is DocumentComparisonOutcome.Success)
        val compAll = (compRes as DocumentComparisonOutcome.Success).result.toExportableText("plan_a.txt", "plan_b.docx").uppercase()
        assertTrue(compAll.contains("TXT"))
        Log.i("ANLA_VERIFY", "LIVE_CROSS_FORMAT_COMPARE_PASS elapsedMs=$tCompDt")
        Unit
    }
}
