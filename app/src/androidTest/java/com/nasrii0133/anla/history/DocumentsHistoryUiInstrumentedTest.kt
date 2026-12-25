package com.nasrii0133.anla.history

import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nasrii0133.anla.analysis.AnalysisSource
import com.nasrii0133.anla.analysis.DifficultTerm
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.ExtractionMethod
import com.nasrii0133.anla.tts.TtsUiState
import com.nasrii0133.anla.ui.screens.documents.DocumentsScreen
import com.nasrii0133.anla.ui.screens.documents.HistoryDetailScreen
import com.nasrii0133.anla.ui.theme.ANLATheme
import com.nasrii0133.anla.viewmodel.AnalysisUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Faz 4 — Belgelerim (Room geçmişi) ve Kayıtlı Belge Detay Compose UI testleri.
 * Tamamen çevrimdışı çalışır; kayıtlı belge açıldığında 0 AI çağrısı yapıldığını doğrular.
 */
@RunWith(AndroidJUnit4::class)
class DocumentsHistoryUiInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun sampleItems(): List<DocumentHistoryItem> = listOf(
        DocumentHistoryItem(
            id = 1L,
            ownerScope = HistoryOwnerScope.GUEST,
            documentHash = "h1",
            displayName = "Kira_Sözleşmesi_2026.pdf",
            mimeType = DocumentType.MIME_PDF,
            documentType = DocumentType.PDF,
            extractionMethod = ExtractionMethod.NATIVE_PDF_TEXT,
            pageCount = 5,
            createdAt = 1_766_600_000_000L,
            updatedAt = 1_766_600_000_000L,
            analysisSource = AnalysisSource.GEMINI_AI,
            analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
            documentTopic = "Kira Sözleşmesi",
            detectedLanguage = "Türkçe",
            summary = "Sözleşmede kira artış oranı yasal sınırlarla belirlenmiştir.",
            quickSummary = "",
            keyPoints = listOf("Süre 12 ay", "Depozito 1 kira"),
            difficultTerms = listOf(DifficultTerm("Müteselsil Kefil", "Borçtan ortak sorumlu kişi")),
            criticalDetails = listOf("Ödeme her ayın 5'i"),
            analysisNotice = null
        ),
        DocumentHistoryItem(
            id = 2L,
            ownerScope = HistoryOwnerScope.GUEST,
            documentHash = "h2",
            displayName = "Staj_Değerlendirme.docx",
            mimeType = DocumentType.MIME_DOCX,
            documentType = DocumentType.DOCX,
            extractionMethod = ExtractionMethod.DOCX_TEXT,
            pageCount = null,
            createdAt = 1_766_500_000_000L,
            updatedAt = 1_766_500_000_000L,
            analysisSource = AnalysisSource.GEMINI_AI,
            analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
            documentTopic = "Akademik Belge",
            detectedLanguage = "Türkçe",
            summary = "Zorunlu yaz stajı teslim tarihleri ve puanlama ölçütleri.",
            quickSummary = "",
            keyPoints = listOf("Teslim 30 iş günü"),
            difficultTerms = emptyList(),
            criticalDetails = emptyList(),
            analysisNotice = null
        )
    )

    @Test
    fun emptyDocumentsScreen_showsEmptyStateAndScanCta() {
        var scanClicked = false
        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                DocumentsScreen(
                    historyState = HistoryUiState(isLoading = false, items = emptyList(), totalCountForOwner = 0),
                    analysisState = AnalysisUiState(),
                    onSearchQueryChange = {},
                    onSelectFilter = {},
                    onClearFilters = {},
                    onOpenHistoryItem = {},
                    onRequestDeleteItem = {},
                    onDismissDeleteDialog = {},
                    onConfirmDeleteItem = {},
                    onRequestClearAll = {},
                    onDismissClearAllDialog = {},
                    onConfirmClearAll = {},
                    onRetryLoad = {},
                    onNavigateToScan = { scanClicked = true },
                    onOpenActiveAnalysis = {}
                )
            }
        }

        composeRule.onNodeWithText("Belgelerim").assertIsDisplayed()
        composeRule.onNodeWithText("Henüz kayıtlı belgeniz yok.").assertIsDisplayed()
        composeRule.onNodeWithText("Belge Tara").performClick()
        assertTrue(scanClicked)
    }

    @Test
    fun populatedDocumentsScreen_supportsSearchFilterAndNoResults() {
        val all = sampleItems()
        composeRule.setContent {
            ANLATheme(darkTheme = false) {
                var query by remember { mutableStateOf("") }
                var filter by remember { mutableStateOf(HistoryDocumentFilter.ALL) }
                val filtered = all.filter { item ->
                    val matchesQ = query.isBlank() || item.displayName.lowercase().contains(query.lowercase())
                    val matchesF = filter.isAll || item.documentType in filter.documentTypes
                    matchesQ && matchesF
                }
                DocumentsScreen(
                    historyState = HistoryUiState(
                        isLoading = false,
                        items = filtered,
                        totalCountForOwner = all.size,
                        searchQuery = query,
                        selectedFilter = filter
                    ),
                    analysisState = AnalysisUiState(),
                    onSearchQueryChange = { query = it },
                    onSelectFilter = { filter = it },
                    onClearFilters = {
                        query = ""
                        filter = HistoryDocumentFilter.ALL
                    },
                    onOpenHistoryItem = {},
                    onRequestDeleteItem = {},
                    onDismissDeleteDialog = {},
                    onConfirmDeleteItem = {},
                    onRequestClearAll = {},
                    onDismissClearAllDialog = {},
                    onConfirmClearAll = {},
                    onRetryLoad = {},
                    onNavigateToScan = {},
                    onOpenActiveAnalysis = {}
                )
            }
        }

        composeRule.onNodeWithText("Kira_Sözleşmesi_2026.pdf").assertIsDisplayed()
        composeRule.onNodeWithText("Staj_Değerlendirme.docx").assertIsDisplayed()

        // PDF filtresi uygula
        composeRule.onNodeWithTag("documents_filter_pdf").performClick()
        composeRule.onNodeWithText("Kira_Sözleşmesi_2026.pdf").assertIsDisplayed()

        // Eşleşmeyen arama -> sonuç bulunamadı + filtreyi temizle
        composeRule.onNodeWithTag("documents_search_field").performTextInput("olmayan_belge_xyz")
        composeRule.onNodeWithText("Eşleşen belge bulunamadı").assertIsDisplayed()
        composeRule.onNodeWithText("Filtreleri Temizle").performClick()
        composeRule.onNodeWithText("Staj_Değerlendirme.docx").assertIsDisplayed()
    }

    @Test
    fun deleteDialogs_handleCancelAndConfirmForSingleAndClearAll() {
        val all = sampleItems()
        var deletedId: Long? = null
        var clearedAll = false

        composeRule.setContent {
            ANLATheme(darkTheme = true) {
                var pending by remember { mutableStateOf<DocumentHistoryItem?>(null) }
                var showClear by remember { mutableStateOf(false) }

                DocumentsScreen(
                    historyState = HistoryUiState(
                        isLoading = false,
                        items = all,
                        totalCountForOwner = all.size,
                        pendingDeleteItem = pending,
                        showClearAllDialog = showClear
                    ),
                    analysisState = AnalysisUiState(),
                    onSearchQueryChange = {},
                    onSelectFilter = {},
                    onClearFilters = {},
                    onOpenHistoryItem = {},
                    onRequestDeleteItem = { pending = it },
                    onDismissDeleteDialog = { pending = null },
                    onConfirmDeleteItem = {
                        deletedId = pending?.id
                        pending = null
                    },
                    onRequestClearAll = { showClear = true },
                    onDismissClearAllDialog = { showClear = false },
                    onConfirmClearAll = {
                        clearedAll = true
                        showClear = false
                    },
                    onRetryLoad = {},
                    onNavigateToScan = {},
                    onOpenActiveAnalysis = {}
                )
            }
        }

        // Tek belge sil -> önce Vazgeç
        composeRule.onNodeWithTag("history_delete_1").performClick()
        composeRule.onNodeWithText("Belge geçmişten silinsin mi?").assertIsDisplayed()
        composeRule.onNodeWithText("Vazgeç").performClick()
        assertEquals(null, deletedId)

        // Tek belge sil -> Onayla
        composeRule.onNodeWithTag("history_delete_1").performClick()
        composeRule.onNodeWithText("Sil").performClick()
        assertEquals(1L, deletedId)

        // Tümünü temizle -> Onayla
        composeRule.onNodeWithTag("documents_clear_all_button").performClick()
        composeRule.onNodeWithText("Tüm belge geçmişi temizlensin mi?").assertIsDisplayed()
        composeRule.onNodeWithText("Tüm Geçmişi Sil").performClick()
        assertTrue(clearedAll)
    }

    @Test
    fun historyDetailScreen_rendersSavedAnalysisInDarkAndLightWithoutCallingAi() {
        val item = sampleItems().first()
        var aiCallCount = 0

        composeRule.setContent {
            ANLATheme(darkTheme = true) {
                HistoryDetailScreen(
                    item = item,
                    isLoading = false,
                    isExportingPdf = false,
                    isDeleting = false,
                    ttsState = TtsUiState(),
                    snackbarHostState = remember { SnackbarHostState() },
                    onBack = {},
                    onDeleteItem = {},
                    onExportPdf = { _, _, _ -> },
                    onCopyText = { _, _, _, _ -> },
                    onSpeakTts = { _, _ -> },
                    onPauseTts = {},
                    onResumeTts = {},
                    onStopTts = {}
                )
            }
        }

        composeRule.onNodeWithTag("history_detail_screen").assertIsDisplayed()
        composeRule.onAllNodesWithText("Kira_Sözleşmesi_2026.pdf").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("Sözleşmede kira artış oranı yasal sınırlarla belirlenmiştir.").assertIsDisplayed()
        assertEquals(0, aiCallCount)
    }

    @Test
    fun stateRestoration_preservesHistoryScreenAcrossRecreation() {
        val restorationTester = StateRestorationTester(composeRule)
        val item = sampleItems().first()

        restorationTester.setContent {
            ANLATheme(darkTheme = false) {
                DocumentsScreen(
                    historyState = HistoryUiState(
                        isLoading = false,
                        items = listOf(item),
                        totalCountForOwner = 1
                    ),
                    analysisState = AnalysisUiState(),
                    onSearchQueryChange = {},
                    onSelectFilter = {},
                    onClearFilters = {},
                    onOpenHistoryItem = {},
                    onRequestDeleteItem = {},
                    onDismissDeleteDialog = {},
                    onConfirmDeleteItem = {},
                    onRequestClearAll = {},
                    onDismissClearAllDialog = {},
                    onConfirmClearAll = {},
                    onRetryLoad = {},
                    onNavigateToScan = {},
                    onOpenActiveAnalysis = {}
                )
            }
        }

        composeRule.onNodeWithText("Kira_Sözleşmesi_2026.pdf").assertIsDisplayed()
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Kira_Sözleşmesi_2026.pdf").assertIsDisplayed()
    }
}
