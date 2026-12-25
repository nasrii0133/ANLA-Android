package com.nasrii0133.anla.analysis

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nasrii0133.anla.compare.DocumentComparisonOutcome
import com.nasrii0133.anla.compare.DocumentComparisonService
import com.nasrii0133.anla.document.DocumentProcessingResult
import com.nasrii0133.anla.document.TextDocumentProcessor
import com.nasrii0133.anla.document.WordDocumentProcessor
import com.nasrii0133.anla.rag.DocumentChatMessage
import com.nasrii0133.anla.rag.DocumentQaService
import com.nasrii0133.anla.rag.RagAnswerOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Faz 3.1 sonrası canlı Firebase AI Logic + App Check doğrulama testleri.
 *
 * Tüm çağrılar istemci API anahtarı olmadan [FirebaseAiTextGenerator] (Firebase AI Logic SDK)
 * üzerinden gerçek sunucuya yapılır. Model yanıtlarındaki doğal ifade farklılıklarını
 * tolere eden içerik doğrulamaları kullanılır.
 */
@RunWith(AndroidJUnit4::class)
class FirebaseAiLiveVerificationInstrumentedTest {

    private val trLocale = Locale.forLanguageTag("tr-TR")

    @Before
    fun requireLiveOptIn() {
        val runLive = InstrumentationRegistry.getArguments()
            .getString(ARG_RUN_LIVE_FIREBASE_AI)
            .equals("true", ignoreCase = true)
        assumeTrue(
            "Canlı Firebase AI Logic testleri opt-in çalışır (-e $ARG_RUN_LIVE_FIREBASE_AI true). " +
                "Normal offline regresyon paketinde atlanır.",
            runLive
        )
    }

    private fun newLiveGenerator(): FirebaseAiTextGenerator {
        return FirebaseAiTextGenerator(
            timeoutMs = 45_000L,
            retryDelaysMs = longArrayOf(2_000L, 5_000L)
        )
    }

    @Test
    fun liveRagQuestionAnswering_analyzesDocumentAndAnswersInScopeAndOutOfScopeQuestions(): Unit = runBlocking {
        val rawDocument = """
            ANLA ÜNİVERSİTESİ BAŞARI BURSU VE SINAV YÖNETMELİĞİ

            Bölüm 1: Başvuru Takvimi ve Yöntemi
            Başarı bursu başvuruları her eğitim-öğretim yılında 15 Eylül ile 30 Eylül tarihleri arasında
            yalnızca çevrim içi Öğrenci Bilgi Sistemi (ÖBS) üzerinden alınır. Elden veya e-posta yoluyla
            yapılan başvurular değerlendirmeye alınmaz.

            Bölüm 2: Burs Tutarı ve Akademik Koşullar
            Tam başarı bursu, öğrencilere aylık 4.500 TL olarak dokuz ay boyunca ödenir.
            Bursa hak kazanabilmek için öğrencinin genel ağırlıklı not ortalamasının en az 3,50 olması
            ve önceki dönemlerden alttan başarısız dersinin bulunmaması şarttır.

            Bölüm 3: Devam Zorunluluğu ve Mazeret Sınavları
            Teorik derslere devam zorunluluğu en az %70 oranındadır.
            Sağlık kurulu raporu ile belgelenen mazeret sınavı başvuruları, ilgili sınav tarihinden
            itibaren en geç 5 iş günü içinde fakülte sekreterliğine yazılı dilekçe ile teslim edilmelidir.

            Bölüm 4: İtiraz Süreci
            Sınav sonuçlarına ve burs değerlendirmelerine ilişkin itiraz dilekçeleri
            Öğrenci İşleri Daire Başkanlığı tarafından en geç 10 iş günü içinde sonuçlandırılır.
        """.trimIndent()

        // Gerçek TXT belge işleyicisi üzerinden metin çıkar
        val extraction = TextDocumentProcessor().extractFromStream(
            ByteArrayInputStream(rawDocument.toByteArray(StandardCharsets.UTF_8))
        )
        assertTrue("TXT belgesi çıkarılmalıydı", extraction is DocumentProcessingResult.Extracted)
        val extractedText = (extraction as DocumentProcessingResult.Extracted).text

        val liveGenerator = newLiveGenerator()
        val analyzer = GeminiDocumentAnalyzer(aiGenerator = liveGenerator)
        val qaService = DocumentQaService(aiGenerator = liveGenerator)

        // 1. Canlı belge analizi
        val tAnalyze = System.currentTimeMillis()
        val analysisOutcome = analyzer.analyze(extractedText)
        val analyzeMs = System.currentTimeMillis() - tAnalyze
        assertTrue(
            "Canlı belge analizi başarısız: $analysisOutcome",
            analysisOutcome is AnalysisOutcome.Success
        )
        val analysis = (analysisOutcome as AnalysisOutcome.Success).result
        assertTrue("Özet boş olmamalı", analysis.summary.isNotBlank())
        assertTrue("Önemli noktalar boş olmamalı", analysis.keyPoints.isNotEmpty())
        assertNoCorruptedChars(analysis.summary)
        Log.i(
            TAG,
            "LIVE_RAG_DOC_ANALYZE_PASS elapsedMs=$analyzeMs summaryLen=${analysis.summary.length} keyPoints=${analysis.keyPoints.size}"
        )

        val history = mutableListOf<DocumentChatMessage>()

        // 2. Belge içi Soru 1 (tutar + ortalama)
        val q1 = "Tam başarı bursu aylık ne kadar ödenir ve not ortalaması şartı nedir?"
        val tQ1 = System.currentTimeMillis()
        val out1 = qaService.askQuestion(extractedText, q1, history)
        val q1Ms = System.currentTimeMillis() - tQ1
        assertTrue("RAG Q1 başarısız: $out1", out1 is RagAnswerOutcome.Success)
        val ans1 = (out1 as RagAnswerOutcome.Success).answer
        assertTrue("Q1 belgede bulunmalıydı", ans1.foundInDocument)
        assertNoCorruptedChars(ans1.answerText)
        val a1Norm = ans1.answerText.lowercase(trLocale)
        assertTrue("Q1 4.500 TL bilgisini içermeliydi: ${ans1.answerText}", a1Norm.contains("4.500") || a1Norm.contains("4500"))
        assertTrue("Q1 3,50 not ortalamasını içermeliydi: ${ans1.answerText}", a1Norm.contains("3,50") || a1Norm.contains("3.50"))
        history.add(DocumentChatMessage(1L, true, q1))
        history.add(DocumentChatMessage(2L, false, ans1.answerText, ans1.citedSections, ans1.foundInDocument))
        Log.i(TAG, "LIVE_RAG_Q1_PASS elapsedMs=$q1Ms found=${ans1.foundInDocument} cited=${ans1.citedSections.size} len=${ans1.answerText.length}")

        // 3. Belge içi Soru 2 (tarih + kanal)
        val q2 = "Başarı bursu başvuruları hangi tarihler arasında ve nereden yapılır?"
        val tQ2 = System.currentTimeMillis()
        val out2 = qaService.askQuestion(extractedText, q2, history)
        val q2Ms = System.currentTimeMillis() - tQ2
        assertTrue("RAG Q2 başarısız: $out2", out2 is RagAnswerOutcome.Success)
        val ans2 = (out2 as RagAnswerOutcome.Success).answer
        assertTrue("Q2 belgede bulunmalıydı", ans2.foundInDocument)
        assertNoCorruptedChars(ans2.answerText)
        val a2Norm = ans2.answerText.lowercase(trLocale)
        assertTrue("Q2 15 ve 30 Eylül bilgisini içermeliydi: ${ans2.answerText}", a2Norm.contains("15") && a2Norm.contains("30") && a2Norm.contains("eylül"))
        assertTrue("Q2 ÖBS bilgisini içermeliydi: ${ans2.answerText}", a2Norm.contains("öğrenci bilgi sistemi") || a2Norm.contains("öbs"))
        history.add(DocumentChatMessage(3L, true, q2))
        history.add(DocumentChatMessage(4L, false, ans2.answerText, ans2.citedSections, ans2.foundInDocument))
        Log.i(TAG, "LIVE_RAG_Q2_PASS elapsedMs=$q2Ms found=${ans2.foundInDocument} cited=${ans2.citedSections.size} len=${ans2.answerText.length}")

        // 4. Belge içi Soru 3 (mazeret süresi + merci)
        val q3 = "Mazeret sınavı başvurusu kaç iş günü içinde nereye teslim edilmelidir?"
        val tQ3 = System.currentTimeMillis()
        val out3 = qaService.askQuestion(extractedText, q3, history)
        val q3Ms = System.currentTimeMillis() - tQ3
        assertTrue("RAG Q3 başarısız: $out3", out3 is RagAnswerOutcome.Success)
        val ans3 = (out3 as RagAnswerOutcome.Success).answer
        assertTrue("Q3 belgede bulunmalıydı", ans3.foundInDocument)
        assertNoCorruptedChars(ans3.answerText)
        val a3Norm = ans3.answerText.lowercase(trLocale)
        assertTrue("Q3 5 iş günü bilgisini içermeliydi: ${ans3.answerText}", a3Norm.contains("5"))
        assertTrue("Q3 fakülte sekreterliği bilgisini içermeliydi: ${ans3.answerText}", a3Norm.contains("fakülte"))
        Log.i(TAG, "LIVE_RAG_Q3_PASS elapsedMs=$q3Ms found=${ans3.foundInDocument} cited=${ans3.citedSections.size} len=${ans3.answerText.length}")

        // 5. Kaynak dışı Soru 4 (belgede olmayan bilgi)
        val q4 = "Üniversitenin yemekhane akşam yemeği ücreti ve haftalık menüsü nedir?"
        val tQ4 = System.currentTimeMillis()
        val out4 = qaService.askQuestion(extractedText, q4, history)
        val q4Ms = System.currentTimeMillis() - tQ4
        assertTrue("RAG Q4 başarısız: $out4", out4 is RagAnswerOutcome.Success)
        val ans4 = (out4 as RagAnswerOutcome.Success).answer
        assertNoCorruptedChars(ans4.answerText)
        assertFalse(
            "Kaynak dışı soru foundInDocument=false dönmeliydi (yanıt: ${ans4.answerText})",
            ans4.foundInDocument
        )
        assertTrue("Kaynak dışı yanıtta açıklayıcı metin olmalıydı", ans4.answerText.isNotBlank())
        Log.i(TAG, "LIVE_RAG_OUT_OF_SCOPE_PASS elapsedMs=$q4Ms found=${ans4.foundInDocument} len=${ans4.answerText.length}")

        // Türkçe karakter kontrolü (tüm yanıtların birleşiminde Türkçe özel harfler korunmalı)
        val combinedTurkish = listOf(analysis.summary, ans1.answerText, ans2.answerText, ans3.answerText, ans4.answerText).joinToString(" ")
        assertTrue("Türkçe karakterler korunmalıydı", containsTurkishCharacters(combinedTurkish))

        Log.i(TAG, "LIVE_RAG_SUITE_PASS totalQuestions=4 inScope=3 outOfScope=1")
    }

    @Test
    fun liveTwoDocumentComparison_analyzesBothDocumentsAndComparesDifferences(): Unit = runBlocking {
        val doc1Raw = """
            YAZILIM BAKIM VE DESTEK SÖZLEŞMESİ (2025 SÜRÜMÜ)

            Madde 1 - Taraflar
            İşbu sözleşme ANLA Yazılım A.Ş. ile Müşteri arasında imzalanmıştır.

            Madde 2 - Süre ve Başlangıç Tarihi
            Sözleşme 01 Ocak 2025 tarihinde yürürlüğe girer ve 12 ay süreyle geçerlidir.

            Madde 3 - Ücret ve Ödeme
            Aylık bakım ve destek bedeli 12.000 TL (KDV hariç) olarak belirlenmiştir.
            Ödemeler her ayın en geç 10. gününe kadar banka havalesiyle yapılır.

            Madde 4 - Teknik Destek ve Fesih
            Teknik destek hafta içi 09:00 - 18:00 saatleri arasında sağlanır.
            Taraflardan herhangi biri 30 gün önceden yazılı bildirimde bulunarak sözleşmeyi feshedebilir.

            Madde 5 - Gizlilik
            Taraflar sözleşme kapsamında öğrendikleri ticari sırları 3 yıl süreyle gizli tutmakla yükümlüdür.
        """.trimIndent()

        val doc2Xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>YAZILIM BAKIM VE DESTEK SÖZLEŞMESİ (2026 SÜRÜMÜ)</w:t></w:r></w:p>
                <w:p><w:r><w:t>Madde 1 - Taraflar: İşbu sözleşme ANLA Yazılım A.Ş. ile Müşteri arasında imzalanmıştır.</w:t></w:r></w:p>
                <w:p><w:r><w:t>Madde 2 - Süre ve Başlangıç Tarihi: Sözleşme 01 Şubat 2026 tarihinde yürürlüğe girer ve 24 ay süreyle geçerlidir.</w:t></w:r></w:p>
                <w:p><w:r><w:t>Madde 3 - Ücret ve Ödeme: Aylık bakım ve destek bedeli 15.500 TL (KDV hariç) olarak güncellenmiştir. Ödemeler her ayın en geç 5. gününe kadar yapılır.</w:t></w:r></w:p>
                <w:p><w:r><w:t>Madde 4 - Teknik Destek ve Fesih: Teknik destek 7/24 kesintisiz sağlanır. Sözleşmenin feshi için 60 gün önceden yazılı bildirim şarttır.</w:t></w:r></w:p>
                <w:p><w:r><w:t>Madde 5 - Bulut Yedekleme (Yeni Madde): Hizmet kapsamına otomatik günlük bulut yedekleme ve felaket kurtarma desteği eklenmiştir.</w:t></w:r></w:p>
                <w:p><w:r><w:t>Madde 6 - Gizlilik: Taraflar sözleşme kapsamında öğrendikleri ticari sırları 3 yıl süreyle gizli tutmakla yükümlüdür.</w:t></w:r></w:p>
              </w:body>
            </w:document>
        """.trimIndent()

        val ext1 = TextDocumentProcessor().extractFromStream(
            ByteArrayInputStream(doc1Raw.toByteArray(StandardCharsets.UTF_8))
        )
        val ext2 = WordDocumentProcessor().extractFromBytes(buildSyntheticDocxBytes(doc2Xml))
        assertTrue("Belge 1 çıkarılmalıydı", ext1 is DocumentProcessingResult.Extracted)
        assertTrue("Belge 2 DOCX çıkarılmalıydı", ext2 is DocumentProcessingResult.Extracted)

        val doc1Text = (ext1 as DocumentProcessingResult.Extracted).text
        val doc2Text = (ext2 as DocumentProcessingResult.Extracted).text

        val liveGenerator = newLiveGenerator()
        val analyzer = GeminiDocumentAnalyzer(aiGenerator = liveGenerator)
        val comparisonService = DocumentComparisonService(aiGenerator = liveGenerator)

        // Her iki belgeyi canlı analiz et
        val tA1 = System.currentTimeMillis()
        val a1 = analyzer.analyze(doc1Text)
        val a1Ms = System.currentTimeMillis() - tA1
        assertTrue("Belge 1 canlı analizi başarısız: $a1", a1 is AnalysisOutcome.Success)

        val tA2 = System.currentTimeMillis()
        val a2 = analyzer.analyze(doc2Text)
        val a2Ms = System.currentTimeMillis() - tA2
        assertTrue("Belge 2 canlı analizi başarısız: $a2", a2 is AnalysisOutcome.Success)

        // İki belgeyi canlı karşılaştır
        val tCmp = System.currentTimeMillis()
        val cmpOutcome = comparisonService.compare(
            document1Text = doc1Text,
            document2Text = doc2Text,
            document1Name = "sozlesme_2025.txt",
            document2Name = "sozlesme_2026.docx"
        )
        val cmpMs = System.currentTimeMillis() - tCmp
        assertTrue("Canlı karşılaştırma başarısız: $cmpOutcome", cmpOutcome is DocumentComparisonOutcome.Success)

        val cmp = (cmpOutcome as DocumentComparisonOutcome.Success).result
        assertTrue("Genel karşılaştırma özeti boş olmamalı", cmp.generalSummary.isNotBlank())
        assertTrue("Ortak noktalar boş olmamalı", cmp.commonPoints.isNotEmpty())
        assertTrue("Farklılıklar boş olmamalı", cmp.differences.isNotEmpty())

        val fullExport = cmp.toExportableText("sozlesme_2025.txt", "sozlesme_2026.docx")
        assertNoCorruptedChars(fullExport)
        assertTrue("Karşılaştırma çıktısında Türkçe karakterler olmalı", containsTurkishCharacters(fullExport))

        val norm = fullExport.lowercase(trLocale)
        assertTrue("Ücret artışı (12.000 -> 15.500) yakalanmalıydı", (norm.contains("12.000") || norm.contains("12000")) && (norm.contains("15.500") || norm.contains("15500")))
        assertTrue("Tarih/süre değişimi yakalanmalıydı", norm.contains("2025") && norm.contains("2026"))
        assertTrue("Eklenen/değişen yükümlülük (7/24, yedekleme veya 60 gün) yakalanmalıydı", norm.contains("7/24") || norm.contains("yedekleme") || norm.contains("60"))

        Log.i(
            TAG,
            "LIVE_COMPARE_PASS a1Ms=$a1Ms a2Ms=$a2Ms cmpMs=$cmpMs common=${cmp.commonPoints.size} diff=${cmp.differences.size} dates=${cmp.changedDates.size} amounts=${cmp.changedAmounts.size} obligations=${cmp.differentObligations.size} attention=${cmp.attentionPoints.size}"
        )
    }

    @Test
    fun liveLongDocumentAnalysis_splitsIntoMultipleChunksAndSynthesizesCoherently(): Unit = runBlocking {
        // 24.000 karakter eşiğini aşan, 2 parçaya bölünecek (~27.500 karakter) gerçekçi Türkçe belge oluştur
        val sb = StringBuilder()
        sb.appendLine("ANLA 2026 KURUMSAL DİJİTAL DÖNÜŞÜM VE VERİ YÖNETİŞİMİ RAPORU")
        sb.appendLine()
        sb.appendLine("Bölüm 1 - Yönetici Özeti ve Stratejik Bütçe")
        sb.appendLine(
            "Kurumun 2026 yılı dijital dönüşüm programı için ayrılan toplam yatırım bütçesi 8,4 milyon TL olarak " +
                "onaylanmıştır. Programın canlıya geçiş hedef tarihi 15 Kasım 2026 olup tüm belge süreçlerinin " +
                "kağıtsız ortama aktarılması ve KVKK uyumlu erişim kontrolü kurulması hedeflenmektedir."
        )
        sb.appendLine()

        val topics = listOf(
            "Belge Sayısallaştırma ve Optik Karakter Tanıma Altyapısı",
            "Kurumsal Veri Sınıflandırma ve Yetkilendirme Politikası",
            "Bulut Güvenliği, Şifreleme ve Anahtar Yönetimi İlkeleri",
            "İş Sürekliliği, Felaket Kurtarma ve Yedekleme Planı",
            "Personel Eğitimi, Değişim Yönetimi ve Hizmet Seviyesi Hedefleri",
            "İç Denetim, Mevzuata Uyum ve Risk İzleme Mekanizmaları"
        )

        var sectionIndex = 2
        while (sb.length < 26_200) {
            val topic = topics[(sectionIndex - 2) % topics.size]
            sb.appendLine("Bölüm $sectionIndex - $topic")
            sb.appendLine(
                "Bu aşamada ilgili müdürlükler mevcut arşiv süreçlerini gözden geçirir, standart dosya " +
                    "adlandırma kurallarını uygular ve aylık performans göstergelerini kalite komitesine raporlar. " +
                    "Veri bütünlüğünün korunması için erişim kayıtları düzenli biçimde denetlenir, kullanıcı yetkileri " +
                    "en az ayrıcalık ilkesine göre üç ayda bir güncellenir ve eski belgeler saklama takvimine göre " +
                    "arşivlenir. Teknik ekipler uygulama yanıt sürelerini, hata oranlarını ve güvenlik uyarılarını " +
                    "merkezi izleme panosu üzerinden takip ederek iyileştirme aksiyonları planlar."
            )
            sb.appendLine()
            sectionIndex++
        }

        sb.appendLine("Bölüm $sectionIndex - Bağımsız Güvenlik Denetimi ve Kapanış")
        sb.appendLine(
            "Program tamamlandıktan sonra yılda en az bir kez bağımsız sızma testi yapılması ve " +
                "ISO 27001 Bilgi Güvenliği Yönetim Sistemi belgelendirme denetiminin yenilenmesi zorunludur. " +
                "Tüm bulgular üst yönetime yazılı olarak sunulacak ve kritik açıklar en geç 15 gün içinde kapatılacaktır."
        )

        val longDocument = sb.toString().trim()
        val expectedChunks = LongDocumentTextSplitter.splitForAnalysis(longDocument)
        assertTrue(
            "Uzun belge 24.000 karakter sınırını aşmalıydı (len=${longDocument.length})",
            longDocument.length > LongDocumentTextSplitter.SINGLE_REQUEST_MAX_CHARS
        )
        assertEquals("Uzun belge tam 2 parçaya bölünmeliydi", 2, expectedChunks.size)

        val analyzer = GeminiDocumentAnalyzer(aiGenerator = newLiveGenerator())
        val t0 = System.currentTimeMillis()
        val outcome = analyzer.analyze(longDocument)
        val dt = System.currentTimeMillis() - t0

        assertTrue("Canlı uzun belge analizi başarısız: $outcome", outcome is AnalysisOutcome.Success)
        val result = (outcome as AnalysisOutcome.Success).result
        assertTrue("Uzun belge özeti boş olmamalı", result.summary.isNotBlank())
        assertTrue("Uzun belge önemli noktaları boş olmamalı", result.keyPoints.isNotEmpty())
        assertTrue(
            "Uzun belge birleştirme notu bekleniyordu: ${result.notice}",
            result.notice?.contains("Uzun belge (2 bölüm)") == true
        )
        assertNoCorruptedChars(result.summary)
        assertTrue("Türkçe karakterler korunmalıydı", containsTurkishCharacters(result.summary))

        val combinedNorm = (result.summary + " " + result.keyPoints.joinToString(" ")).lowercase(trLocale)
        assertTrue(
            "İlk veya son bölümdeki temel içerik bütüncül özetlenmeliydi",
            combinedNorm.contains("dijital") || combinedNorm.contains("güvenlik") || combinedNorm.contains("iso 27001") || combinedNorm.contains("bütçe")
        )

        Log.i(
            TAG,
            "LIVE_LONG_DOC_PASS chars=${longDocument.length} chunks=${expectedChunks.size} elapsedMs=$dt summaryLen=${result.summary.length} keyPoints=${result.keyPoints.size} notice=${result.notice}"
        )
    }

    private fun assertNoCorruptedChars(text: String) {
        assertFalse("Bozuk UTF-8 karakteri (\\uFFFD) içermemeli", text.contains('\uFFFD'))
    }

    private fun containsTurkishCharacters(text: String): Boolean {
        val turkishChars = setOf('ç', 'ğ', 'ı', 'ö', 'ş', 'ü', 'Ç', 'Ğ', 'İ', 'Ö', 'Ş', 'Ü')
        return text.any { it in turkishChars }
    }

    private fun buildSyntheticDocxBytes(documentXml: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(documentXml.toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    companion object {
        private const val TAG = "ANLA_LIVE_VERIFY"
        const val ARG_RUN_LIVE_FIREBASE_AI = "runLiveFirebaseAi"
    }
}
