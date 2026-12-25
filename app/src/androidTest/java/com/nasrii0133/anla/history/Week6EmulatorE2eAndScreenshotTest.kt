package com.nasrii0133.anla.history

import android.graphics.Bitmap
import android.os.Environment
import android.util.Log
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nasrii0133.anla.MainActivity
import com.nasrii0133.anla.analysis.AnalysisSource
import com.nasrii0133.anla.analysis.DifficultTerm
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.ExtractionMethod
import com.nasrii0133.anla.settings.AppThemeMode
import com.nasrii0133.anla.settings.ThemePreferenceRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Hafta 6 (Faz 4) gerçek Android 36 emülatörü uçtan uca akış ve ekran görüntüsü doğrulaması.
 *
 * Varsayılan regresyon paketinde atlanır; yalnızca `-e runWeek6Screenshots true` verildiğinde çalışır.
 * Gerçek [MainActivity], gerçek [AnlaDatabase] (Room) ve sentetik örnek belgeler kullanılır.
 */
@RunWith(AndroidJUnit4::class)
class Week6EmulatorE2eAndScreenshotTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun requireOptIn() {
        val enabled = InstrumentationRegistry.getArguments()
            .getString(ARG_RUN_WEEK6_SCREENSHOTS)
            .equals("true", ignoreCase = true)
        assumeTrue(
            "Hafta 6 ekran görüntüsü ve tam E2E akışı opt-in çalışır (-e $ARG_RUN_WEEK6_SCREENSHOTS true).",
            enabled
        )
    }

    @Test
    fun captureAll15RealEmulatorScreenshotsAndVerifyEndToEndFlow() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "week6")
        if (outDir.exists()) outDir.deleteRecursively()
        outDir.mkdirs()

        val themeRepo = ThemePreferenceRepository.create(context)
        val historyRepo = RoomDocumentHistoryRepository.create(context)
        val guestScope = HistoryOwnerScope.GUEST

        // Başlangıçta temiz açık tema + boş geçmiş
        runBlocking {
            themeRepo.setThemeMode(AppThemeMode.LIGHT)
            historyRepo.clearAllForOwner(guestScope)
        }
        waitUi()

        // 1. Ana Ekran (Light)
        composeRule.onNodeWithText("ANLA").assertIsDisplayed()
        capture(outDir, "01_ana_ekran_light.png")

        // 2. Belge Seçimi (Tara Ekranı)
        composeRule.onNodeWithText("Tara").performClick()
        waitUi()
        composeRule.onNodeWithText("Belgenizi seçin").assertIsDisplayed()
        capture(outDir, "02_belge_secimi.png")

        // 4. Belgelerim Boş Ekran
        composeRule.onNodeWithText("Belgeler").performClick()
        waitUi()
        composeRule.onNodeWithText("Henüz kayıtlı belgeniz yok.").assertIsDisplayed()
        capture(outDir, "04_belgelerim_bos.png")

        // Gerçek Room veritabanına 4 farklı formatta sentetik örnek analiz kaydı ekle (PDF, Word, TXT, Görsel)
        val now = System.currentTimeMillis()
        val ids = runBlocking {
            val idImg = (historyRepo.saveAnalysis(
                HistorySaveInput(
                    ownerScope = guestScope,
                    documentHash = "week6-sample-img-01",
                    displayName = "Elektrik_Faturası_Aralık.png",
                    mimeType = DocumentType.MIME_PNG,
                    documentType = DocumentType.IMAGE_PNG,
                    extractionMethod = ExtractionMethod.OCR_IMAGE,
                    pageCount = null,
                    analysisSource = AnalysisSource.GEMINI_AI,
                    analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
                    documentTopic = "Fatura / Ödeme Bildirimi",
                    detectedLanguage = "Türkçe",
                    summary = "Aralık dönemi elektrik tüketim faturası toplam 642,80 TL olup son ödeme tarihi 28 Aralık 2026 olarak belirtilmiştir.",
                    quickSummary = "Toplam tutar 642,80 TL, son ödeme 28 Aralık 2026.",
                    keyPoints = listOf(
                        "Toplam ödenecek tutar: 642,80 TL",
                        "Son ödeme tarihi: 28 Aralık 2026",
                        "Tüketim miktarı: 218 kWh"
                    ),
                    difficultTerms = listOf(
                        DifficultTerm("Dağıtım Bedeli", "Elektriğin şebeke üzerinden aboneye ulaştırılması için alınan düzenlenmiş ücret.")
                    ),
                    criticalDetails = listOf("Gecikme halinde yasal gecikme zammı uygulanır.")
                )
            ) as HistorySaveResult.Saved).id

            Thread.sleep(15)
            val idTxt = (historyRepo.saveAnalysis(
                HistorySaveInput(
                    ownerScope = guestScope,
                    documentHash = "week6-sample-txt-02",
                    displayName = "Burs_Başvuru_Kılavuzu.txt",
                    mimeType = DocumentType.MIME_TXT,
                    documentType = DocumentType.TXT,
                    extractionMethod = ExtractionMethod.PLAIN_TEXT,
                    pageCount = null,
                    analysisSource = AnalysisSource.GEMINI_AI,
                    analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
                    documentTopic = "Üniversite Yönetmeliği",
                    detectedLanguage = "Türkçe",
                    summary = "Başarı bursu başvuruları 15–30 Eylül tarihleri arasında Öğrenci Bilgi Sistemi üzerinden alınır; aylık 4.500 TL ödeme için en az 3,50 ortalama gerekir.",
                    quickSummary = "Başvuru 15-30 Eylül, burs 4.500 TL/ay, not ortalaması en az 3,50.",
                    keyPoints = listOf(
                        "Başvuru tarihleri: 15 Eylül – 30 Eylül",
                        "Aylık burs tutarı: 4.500 TL (9 ay)",
                        "Asgari ağırlıklı not ortalaması: 3,50",
                        "Mazeret sınavı başvurusu en geç 5 iş günü içinde yapılır"
                    ),
                    difficultTerms = listOf(
                        DifficultTerm("GANO", "Öğrencinin tüm dönemlerdeki derslerinden elde ettiği genel ağırlıklı not ortalaması.")
                    )
                )
            ) as HistorySaveResult.Saved).id

            Thread.sleep(15)
            val idWord = (historyRepo.saveAnalysis(
                HistorySaveInput(
                    ownerScope = guestScope,
                    documentHash = "week6-sample-docx-03",
                    displayName = "Yazılım_Bakım_Sözleşmesi_2026.docx",
                    mimeType = DocumentType.MIME_DOCX,
                    documentType = DocumentType.DOCX,
                    extractionMethod = ExtractionMethod.DOCX_TEXT,
                    pageCount = null,
                    analysisSource = AnalysisSource.GEMINI_AI,
                    analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
                    documentTopic = "Hizmet Sözleşmesi",
                    detectedLanguage = "Türkçe",
                    summary = "ANLA Yazılım ile müşteri arasındaki 24 aylık bakım sözleşmesi aylık 15.500 TL bedelle 7/24 teknik destek ve günlük bulut yedekleme kapsamını düzenler.",
                    quickSummary = "24 ay süre, aylık 15.500 TL, 7/24 destek ve bulut yedekleme.",
                    keyPoints = listOf(
                        "Sözleşme süresi: 24 ay (01 Şubat 2026 başlangıç)",
                        "Aylık bakım bedeli: 15.500 TL + KDV",
                        "7/24 teknik destek ve otomatik günlük yedekleme dâhil",
                        "Fesih için 60 gün önceden yazılı bildirim gerekir"
                    ),
                    difficultTerms = listOf(
                        DifficultTerm("Fesih İhbar Süresi", "Sözleşmeyi sona erdirmeden önce karşı tarafa yazılı bildirim yapılması gereken asgari gün sayısı.")
                    )
                )
            ) as HistorySaveResult.Saved).id

            Thread.sleep(15)
            val idPdf = (historyRepo.saveAnalysis(
                HistorySaveInput(
                    ownerScope = guestScope,
                    documentHash = "week6-sample-pdf-04",
                    displayName = "Konut_Kira_Sözleşmesi_2026.pdf",
                    mimeType = DocumentType.MIME_PDF,
                    documentType = DocumentType.PDF,
                    extractionMethod = ExtractionMethod.NATIVE_PDF_TEXT,
                    pageCount = 4,
                    analysisSource = AnalysisSource.GEMINI_AI,
                    analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
                    documentTopic = "Kira Sözleşmesi",
                    detectedLanguage = "Türkçe",
                    summary = "Bu 4 sayfalık konut kira sözleşmesi 12 ay süreli olup aylık kira ödemesinin her ayın 5'ine kadar yapılmasını, depozitonun 1 kira bedeli olmasını ve yıllık artışın yasal TÜFE sınırında kalmasını düzenler.",
                    quickSummary = "12 ay süreli kira sözleşmesi, ödeme ayın 5'i, 1 kira depozito.",
                    keyPoints = listOf(
                        "Kira süresi: 12 ay (otomatik yenileme koşullu)",
                        "Ödeme günü: Her ayın en geç 5. iş günü",
                        "Depozito: 1 aylık kira bedeli tutarında güvence",
                        "Yıllık artış: TÜFE on iki aylık ortalamasını aşamaz"
                    ),
                    difficultTerms = listOf(
                        DifficultTerm("Müteselsil Kefil", "Kiracının borcundan kiracıyla birlikte doğrudan ve eşit derecede sorumlu olan kefil."),
                        DifficultTerm("Tahliye Taahhüdü", "Kiracının kiralanan taşınmazı belirli bir tarihte boşaltmayı yazılı olarak üstlenmesi.")
                    ),
                    criticalDetails = listOf("Sözleşme başlangıç tarihi: 01 Ocak 2026 • Yıllık artış tavanı yasal TÜFE oranıdır.")
                )
            ) as HistorySaveResult.Saved).id

            listOf(idPdf, idWord, idTxt, idImg)
        }
        assertEquals(4, ids.size)
        waitUi(600L)

        // 5. Belgelerim Dolu Ekran (ve 15. Light Mode)
        composeRule.onNodeWithText("Konut_Kira_Sözleşmesi_2026.pdf").assertIsDisplayed()
        capture(outDir, "05_belgelerim_dolu.png")
        capture(outDir, "15_light_mode.png")

        // 6. PDF Geçmiş Kaydı
        composeRule.onNodeWithTag("documents_filter_pdf").performClick()
        waitUi()
        composeRule.onNodeWithText("Konut_Kira_Sözleşmesi_2026.pdf").assertIsDisplayed()
        capture(outDir, "06_pdf_gecmis_kaydi.png")

        // 7. Word Geçmiş Kaydı
        composeRule.onNodeWithTag("documents_filter_word").performClick()
        waitUi()
        composeRule.onNodeWithText("Yazılım_Bakım_Sözleşmesi_2026.docx").assertIsDisplayed()
        capture(outDir, "07_word_gecmis_kaydi.png")

        // 8. TXT Geçmiş Kaydı
        composeRule.onNodeWithTag("documents_filter_txt").performClick()
        waitUi()
        composeRule.onNodeWithText("Burs_Başvuru_Kılavuzu.txt").assertIsDisplayed()
        capture(outDir, "08_txt_gecmis_kaydi.png")

        // 9. Görsel Geçmiş Kaydı
        composeRule.onNodeWithTag("documents_filter_image").performClick()
        waitUi()
        composeRule.onNodeWithText("Elektrik_Faturası_Aralık.png").assertIsDisplayed()
        capture(outDir, "09_gorsel_gecmis_kaydi.png")

        // 11. Arama Ekranı (Türkçe karakterli arama: "sözleşme")
        composeRule.onNodeWithTag("documents_filter_all").performClick()
        waitUi()
        composeRule.onNodeWithTag("documents_search_field").performTextInput("sözleşme")
        waitUi(500L)
        composeRule.onNodeWithText("Konut_Kira_Sözleşmesi_2026.pdf").assertIsDisplayed()
        composeRule.onNodeWithText("Yazılım_Bakım_Sözleşmesi_2026.docx").assertIsDisplayed()
        capture(outDir, "11_arama_ekrani.png")

        // 12. Filtreleme Ekranı (Arama + Word filtresi birleşik)
        composeRule.onNodeWithTag("documents_filter_word").performClick()
        waitUi(400L)
        composeRule.onNodeWithText("Yazılım_Bakım_Sözleşmesi_2026.docx").assertIsDisplayed()
        capture(outDir, "12_filtreleme_ekrani.png")

        // Aramayı ve filtreyi temizle
        composeRule.onNodeWithTag("documents_search_clear_button").performClick()
        composeRule.onNodeWithTag("documents_filter_all").performClick()
        waitUi(400L)

        // 10. Belge Detay Ekranı (üst bilgi + çevrimdışı rozet)
        composeRule.onNodeWithTag("history_card_${ids[0]}").performClick()
        waitUi(500L)
        composeRule.onNodeWithTag("history_detail_screen").assertIsDisplayed()
        composeRule.onAllNodesWithText("Konut_Kira_Sözleşmesi_2026.pdf").onFirst().assertIsDisplayed()
        capture(outDir, "10_belge_detay_ekrani.png")

        // 3. Başarılı Belge Analizi (Yapay Zekâ Analizi kartı: özet, önemli noktalar, zor terimler, dışa aktarma)
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(
            "input swipe 540 1800 540 900 300"
        ).close()
        waitUi(500L)
        capture(outDir, "03_basarili_belge_analizi.png")

        // Geri dön -> 13. Silme Onay Dialogu (görünür durumdaki ilk kartın silme ikonu)
        composeRule.onNodeWithContentDescription("Geri").performClick()
        waitUi(500L)
        composeRule.onNodeWithTag("history_delete_${ids[1]}").performClick()
        waitUi(500L)
        composeRule.onNodeWithText("Belge geçmişten silinsin mi?").assertIsDisplayed()
        capture(outDir, "13_silme_onay_dialogu.png")

        // Silmeyi onayla ve Room'dan kalıcı silindiğini doğrula
        composeRule.onNodeWithText("Sil").performClick()
        waitUi(500L)
        val countAfterDelete = runBlocking { historyRepo.observeTotalCount(guestScope).first() }
        assertEquals(3, countAfterDelete)

        // 14. Dark Mode (Belgelerim ekranı)
        runBlocking { themeRepo.setThemeMode(AppThemeMode.DARK) }
        waitUi(600L)
        composeRule.onNodeWithText("Belgelerim").assertIsDisplayed()
        capture(outDir, "14_dark_mode.png")

        // Temayı sistem varsayılanına geri al (kayıtları yeniden açılış testi için koru)
        runBlocking { themeRepo.setThemeMode(AppThemeMode.SYSTEM) }
        waitUi(300L)

        val savedFiles = outDir.listFiles()?.filter { it.extension == "png" }?.sortedBy { it.name }.orEmpty()
        assertTrue("15 ekran görüntüsü oluşturulmalıydı (gerçek: ${savedFiles.size})", savedFiles.size == 15)
        Log.i("ANLA_WEEK6_E2E", "WEEK6_SCREENSHOTS_PASS count=${savedFiles.size} dir=${outDir.absolutePath} now=$now")
    }

    private fun waitUi(extraMs: Long = 350L) {
        composeRule.waitForIdle()
        Thread.sleep(extraMs)
        composeRule.waitForIdle()
    }

    private fun capture(dir: File, fileName: String) {
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        assertNotNull("Ekran görüntüsü alınamadı: $fileName", bitmap)
        val target = File(dir, fileName)
        FileOutputStream(target).use { out ->
            bitmap!!.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bitmap!!.recycle()
    }

    companion object {
        const val ARG_RUN_WEEK6_SCREENSHOTS = "runWeek6Screenshots"
    }
}
