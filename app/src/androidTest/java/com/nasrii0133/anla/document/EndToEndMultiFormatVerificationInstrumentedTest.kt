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
import com.nasrii0133.anla.analysis.AnalysisErrorType
import com.nasrii0133.anla.analysis.AnalysisOutcome
import com.nasrii0133.anla.analysis.GeminiDocumentAnalyzer
import com.nasrii0133.anla.gateway.AnlaGatewayProvider
import com.nasrii0133.anla.gateway.GatewayError
import com.nasrii0133.anla.gateway.GatewayErrorCategory
import com.nasrii0133.anla.gateway.RemoteQuotaSnapshot
import com.nasrii0133.anla.gateway.SecureAnalysisGateway
import com.nasrii0133.anla.gateway.SecureAnalysisRequest
import com.nasrii0133.anla.gateway.SecureAnalysisResult
import com.nasrii0133.anla.gateway.UnconfiguredServerAnalysisGateway
import com.nasrii0133.anla.compare.DocumentComparisonOutcome
import com.nasrii0133.anla.compare.DocumentComparisonService
import com.nasrii0133.anla.rag.DocumentQaService
import com.nasrii0133.anla.rag.RagAnswerOutcome
import com.nasrii0133.anla.security.AppCheckProviderInstaller
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import kotlinx.coroutines.runBlocking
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
     * Faz 3.1: Debug derlemesinde App Check Debug Provider kurulum doğrulaması.
     */
    @Test
    fun appCheckDebugProvider_isInstalledInDebugBuild() {
        assertTrue(AppCheckProviderInstaller.IS_DEBUG_PROVIDER)
        assertEquals("DEBUG", AppCheckProviderInstaller.PROVIDER_NAME)
        assertTrue("AnlaApplication App Check sağlayıcısını başlatmış olmalıydı", AppCheckProviderInstaller.isInstalled)
        Log.i("ANLA_VERIFY", "APP_CHECK_DEBUG_INSTALLED provider=${AppCheckProviderInstaller.PROVIDER_NAME}")
    }

    /**
     * Karma 5 sayfalık PDF doğrulaması (seçilebilir + gömülü görsel OCR + boş sayfa).
     */
    @Test
    fun mixedFivePagePdf_extractsSelectableAndEmbeddedImageTextInOrder(): Unit = runBlocking {
        val pdfFile = File(workDir, "mixed_5pages.pdf")
        val bmpPage2 = renderTextBitmap(listOf("GORSEL GOVDE SAYFA IKI", "NORMALIZASYON VERI TEKRARINI AZALTIR"))
        val bmpPage3 = renderTextBitmap(listOf("TARANMIS SAYFA UC", "BELLEK YONETIMI ISLETIM SISTEMI GOREVIDIR"))
        val bmpPage5 = renderTextBitmap(listOf("TARANMIS GOVDE SAYFA BES", "TCP GUVENILIR VERI ILETIMI SAGLAR"))
        try {
            PDDocument().use { doc ->
                val p1 = PDPage()
                doc.addPage(p1)
                PDPageContentStream(doc, p1).use { s ->
                    s.beginText()
                    s.setFont(PDType1Font.HELVETICA, 14f)
                    s.newLineAtOffset(50f, 700f)
                    s.showText("Sayfa Bir Secilebilir Metin: Yapay zeka temelleri ve algoritmalar.")
                    s.endText()
                }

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

                val p3 = PDPage()
                doc.addPage(p3)
                val img3 = JPEGFactory.createFromImage(doc, bmpPage3)
                PDPageContentStream(doc, p3).use { s ->
                    s.drawImage(img3, 40f, 350f, 500f, 260f)
                }

                doc.addPage(PDPage())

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
     * Gerçek emülatör PDF performans ölçümü (Dijital 1/10/50 sayfa, Taranmış 1/5/10 sayfa).
     */
    @Test
    fun pdfPerformanceBenchmark_measuresDigitalAndScannedPdfsOnEmulator() = runBlocking {
        val processor = PdfDocumentProcessor()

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
     * GATE 11: Sunucu-yetkili gateway hata yönetimi ve yapılandırılmış JSON ayrıştırma doğrulaması (MOCK).
     */
    @Test
    fun serverGatewayErrorAndStructuredParsing_workEndToEndWithMockGateway(): Unit = runBlocking {
        fun mockGateway(responder: (SecureAnalysisRequest) -> SecureAnalysisResult): SecureAnalysisGateway =
            object : SecureAnalysisGateway {
                override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult =
                    responder(request)

                override suspend fun getQuotaStatus(): RemoteQuotaSnapshot =
                    RemoteQuotaSnapshot(userId = "inst_test_uid")
            }

        fun okResp(req: SecureAnalysisRequest, json: String): SecureAnalysisResult =
            SecureAnalysisResult.Success(
                operationId = req.operationId,
                structuredJson = json,
                documentFingerprint = "a".repeat(64),
                provider = "TEST_SERVER_GATEWAY",
                model = "gemini-3.5-flash-lite",
                quotaSnapshot = RemoteQuotaSnapshot(userId = "inst_test_uid")
            )

        fun analyzerWith(responder: (SecureAnalysisRequest) -> SecureAnalysisResult): GeminiDocumentAnalyzer =
            GeminiDocumentAnalyzer(gateway = mockGateway(responder))

        val emptyRes = analyzerWith { req -> okResp(req, "{}") }.analyze("   ")
        assertTrue(emptyRes is AnalysisOutcome.Failure && emptyRes.type == AnalysisErrorType.EMPTY_TEXT)

        val appCheckFail = analyzerWith { req ->
            SecureAnalysisResult.Failure(
                req.operationId,
                GatewayError(GatewayErrorCategory.APP_CHECK_FAILED, "İstek doğrulanamadı.")
            )
        }.analyze("Örnek metin")
        assertTrue(appCheckFail is AnalysisOutcome.Failure && appCheckFail.type == AnalysisErrorType.APP_CHECK_FAILED)

        val rateLimitFail = analyzerWith { req ->
            SecureAnalysisResult.Failure(
                req.operationId,
                GatewayError(GatewayErrorCategory.RATE_LIMITED, "Kullanım sınırına ulaşıldı.")
            )
        }.analyze("Örnek metin")
        assertTrue(rateLimitFail is AnalysisOutcome.Failure && rateLimitFail.type == AnalysisErrorType.RATE_LIMITED)

        val safetyFail = analyzerWith { req ->
            SecureAnalysisResult.Failure(
                req.operationId,
                GatewayError(GatewayErrorCategory.SAFETY_BLOCKED, "Güvenlik engeli.")
            )
        }.analyze("Örnek metin")
        assertTrue(safetyFail is AnalysisOutcome.Failure && safetyFail.type == AnalysisErrorType.SAFETY_BLOCKED)

        val fencedJson = analyzerWith { req ->
            okResp(
                req,
                """
                    ```json
                    {
                      "documentType": "Ders Notu",
                      "detectedLanguage": "Türkçe",
                      "summary": "Bu belge yapay zekâ temellerini açıklar.",
                      "keyPoints": ["Yapay zekâ", "Makine öğrenmesi"],
                      "difficultTerms": [{"term": "Algoritma", "explanation": "Adım adım çözüm yolu."}]
                    }
                    ```
                """.trimIndent()
            )
        }.analyze("Yapay zekâ ve makine öğrenmesi temelleri.")
        assertTrue(fencedJson is AnalysisOutcome.Success)
        val ok = (fencedJson as AnalysisOutcome.Success).result
        assertEquals("Ders Notu", ok.documentType)
        assertEquals(2, ok.keyPoints.size)
        assertEquals(1, ok.difficultTerms.size)

        // Mock RAG & Karşılaştırma yapılandırılmış JSON testi (yalnızca SecureAnalysisGateway)
        val ragMock = DocumentQaService(gateway = mockGateway { req ->
            okResp(
                req,
                """{"foundInDocument":true,"answer":"SQL sorgulama dilidir.","citedSections":["Bölüm 1"],"generalInfoNote":""}"""
            )
        })
        val ragOut = ragMock.askQuestion("Bölüm 1: SQL ilişkisel veri tabanlarını sorgular.", "SQL nedir?")
        assertTrue(ragOut is RagAnswerOutcome.Success)
        assertTrue((ragOut as RagAnswerOutcome.Success).answer.foundInDocument)

        val cmpMock = DocumentComparisonService(gateway = mockGateway { req ->
            okResp(
                req,
                """{"generalSummary":"TXT desteği eklendi.","commonPoints":["PDF"],"differences":["Belge 2'de TXT var"],"changedDates":[],"changedAmounts":[],"differentObligations":[],"attentionPoints":[]}"""
            )
        })
        val docxBytes = buildSyntheticDocxBytes(
            """<?xml version="1.0" encoding="UTF-8"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>PDF ve TXT desteklenir.</w:t></w:r></w:p></w:body></w:document>"""
        )
        val docxText = (WordDocumentProcessor().extractFromBytes(docxBytes) as DocumentProcessingResult.Extracted).text
        val cmpOut = cmpMock.compare("PDF desteklenir.", docxText, "a.txt", "b.docx")
        assertTrue(cmpOut is DocumentComparisonOutcome.Success)
        assertFalse((cmpOut as DocumentComparisonOutcome.Success).result.differences.isEmpty())

        Log.i("ANLA_VERIFY", "SERVER_GATEWAY_MOCK_E2E_PASS")
        Unit
    }

    /**
     * GATE 11: Varsayılan derlemede legacy istemci AI yolu kapalı ve sunucu gateway fail-closed davranır.
     */
    @Test
    fun serverOnlyGatewayFailClosed_blocksDirectClientAiWithoutCrashing(): Unit = runBlocking {
        val defaultGateway = AnlaGatewayProvider.createDefaultGateway(
            isDebugBuild = true,
            internalServerGatewayEnabled = false
        )
        assertTrue(defaultGateway is UnconfiguredServerAnalysisGateway)
        val outcome = GeminiDocumentAnalyzer(gateway = defaultGateway).analyze(
            "ANLA Test Belgesi: Sunucu-yetkili fail-closed doğrulaması."
        )
        assertTrue(outcome is AnalysisOutcome.Failure)
        val fail = outcome as AnalysisOutcome.Failure
        assertEquals(AnalysisErrorType.CONFIGURATION_ERROR, fail.type)
        assertTrue(fail.message.isNotBlank())
        Log.i("ANLA_VERIFY", "SERVER_ONLY_FAIL_CLOSED_PASS type=${fail.type}")
        Unit
    }
}
