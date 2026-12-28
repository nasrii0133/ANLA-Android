package com.nasrii0133.anla.document

import com.nasrii0133.anla.createTestPreferencesDataStore
import com.nasrii0133.anla.navigation.AnlaRoutes
import com.nasrii0133.anla.settings.AppThemeMode
import com.nasrii0133.anla.settings.ThemePreferenceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NavigationAndDocumentArchitectureTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun documentTypeDetection_supportsImagesPdfDocxTxtAndRejectsLegacyDoc() {
        assertEquals(DocumentType.IMAGE_JPEG, DocumentType.fromMimeTypeAndName("image/jpeg", "fatura.jpg"))
        assertEquals(DocumentType.IMAGE_PNG, DocumentType.fromMimeTypeAndName("image/png", "sozlesme.png"))
        assertEquals(DocumentType.PDF, DocumentType.fromMimeTypeAndName(DocumentType.MIME_PDF, "rapor.pdf"))
        assertEquals(DocumentType.DOCX, DocumentType.fromMimeTypeAndName(DocumentType.MIME_DOCX, "belge.docx"))
        assertEquals(DocumentType.TXT, DocumentType.fromMimeTypeAndName(DocumentType.MIME_TXT, "notlar.txt"))

        assertTrue(DocumentType.IMAGE_JPEG.isCurrentlySupported)
        assertTrue(DocumentType.IMAGE_PNG.isCurrentlySupported)
        assertTrue(DocumentType.PDF.isCurrentlySupported)
        assertTrue(DocumentType.DOCX.isCurrentlySupported)
        assertTrue(DocumentType.TXT.isCurrentlySupported)

        val legacyDoc = DocumentType.fromMimeTypeAndName(DocumentType.MIME_LEGACY_DOC, "eski.doc")
        assertEquals(DocumentType.UNSUPPORTED, legacyDoc)
        assertFalse(legacyDoc.isCurrentlySupported)
    }

    @Test
    fun documentProcessorRegistry_resolvesAllSupportedProcessorsAndRejectsUnsupported() {
        val registry = DocumentProcessorRegistry()

        assertNotNull(registry.findProcessor(DocumentType.IMAGE_JPEG))
        assertNotNull(registry.findProcessor(DocumentType.IMAGE_PNG))
        assertNotNull(registry.findProcessor(DocumentType.PDF))
        assertNotNull(registry.findProcessor(DocumentType.DOCX))
        assertNotNull(registry.findProcessor(DocumentType.TXT))
        assertNull(registry.findProcessor(DocumentType.UNSUPPORTED))

        assertTrue(registry.unsupportedMessageFor(DocumentType.UNSUPPORTED).contains("PDF"))
    }

    @Test
    fun bottomBarVisibility_showsOnlyOnFourPrimaryTabs() {
        assertTrue(AnlaRoutes.shouldShowBottomBar(AnlaRoutes.HOME))
        assertTrue(AnlaRoutes.shouldShowBottomBar(AnlaRoutes.SCAN))
        assertTrue(AnlaRoutes.shouldShowBottomBar(AnlaRoutes.DOCUMENTS))
        assertTrue(AnlaRoutes.shouldShowBottomBar(AnlaRoutes.PROFILE))

        assertFalse(AnlaRoutes.shouldShowBottomBar(AnlaRoutes.ANALYSIS))
        assertFalse(AnlaRoutes.shouldShowBottomBar(AnlaRoutes.DOCUMENT_CHAT))
        assertFalse(AnlaRoutes.shouldShowBottomBar(AnlaRoutes.COMPARISON))
        assertFalse(AnlaRoutes.shouldShowBottomBar(AnlaRoutes.SETTINGS))
        assertFalse(AnlaRoutes.shouldShowBottomBar(AnlaRoutes.PREMIUM))
        assertFalse(AnlaRoutes.shouldShowBottomBar(AnlaRoutes.LOGIN))
        assertFalse(AnlaRoutes.shouldShowBottomBar(AnlaRoutes.REGISTER))
        assertFalse(AnlaRoutes.shouldShowBottomBar(null))
    }

    @Test
    fun themePreferenceRepository_persistsSelectionAcrossInstances() = runBlocking {
        val file = File(tempFolder.root, "theme_pref_test.preferences_pb")

        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds1 = createTestPreferencesDataStore(file = file, scope = scope1)
            val repo1 = ThemePreferenceRepository(ds1)
            assertEquals(AppThemeMode.SYSTEM, repo1.themeModeFlow.first())

            repo1.setThemeMode(AppThemeMode.DARK)
            assertEquals(AppThemeMode.DARK, repo1.themeModeFlow.first())
        } finally {
            scope1.coroutineContext[Job]?.cancelAndJoin()
        }

        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds2 = createTestPreferencesDataStore(file = file, scope = scope2)
            val repo2 = ThemePreferenceRepository(ds2)
            assertEquals(AppThemeMode.DARK, repo2.themeModeFlow.first())
        } finally {
            scope2.cancel()
        }
    }
}
