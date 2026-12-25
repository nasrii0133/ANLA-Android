package com.nasrii0133.anla.document

import com.nasrii0133.anla.navigation.AnlaRoutes
import com.nasrii0133.anla.settings.AppThemeMode
import com.nasrii0133.anla.settings.ThemePreferenceRepository
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
    fun documentTypeDetection_supportsImagesAndMarksFutureFormatsUnsupported() {
        assertEquals(DocumentType.IMAGE_JPEG, DocumentType.fromMimeTypeAndName("image/jpeg", "fatura.jpg"))
        assertEquals(DocumentType.IMAGE_PNG, DocumentType.fromMimeTypeAndName("image/png", "sozlesme.png"))
        assertTrue(DocumentType.IMAGE_JPEG.isCurrentlySupported)
        assertTrue(DocumentType.IMAGE_PNG.isCurrentlySupported)

        val pdf = DocumentType.fromMimeTypeAndName(DocumentType.MIME_PDF, "rapor.pdf")
        val docx = DocumentType.fromMimeTypeAndName(DocumentType.MIME_DOCX, "belge.docx")
        val txt = DocumentType.fromMimeTypeAndName(DocumentType.MIME_TXT, "notlar.txt")

        assertEquals(DocumentType.PDF, pdf)
        assertEquals(DocumentType.DOCX, docx)
        assertEquals(DocumentType.TXT, txt)
        assertFalse(pdf.isCurrentlySupported)
        assertFalse(docx.isCurrentlySupported)
        assertFalse(txt.isCurrentlySupported)
    }

    @Test
    fun documentProcessorRegistry_handlesImagesAndExplainsUnsupportedFormats() {
        val registry = DocumentProcessorRegistry()

        assertNotNull(registry.findProcessor(DocumentType.IMAGE_JPEG))
        assertNotNull(registry.findProcessor(DocumentType.IMAGE_PNG))
        assertNull(registry.findProcessor(DocumentType.PDF))
        assertNull(registry.findProcessor(DocumentType.DOCX))
        assertNull(registry.findProcessor(DocumentType.TXT))

        assertTrue(registry.unsupportedMessageFor(DocumentType.PDF).contains("PDF"))
        assertTrue(registry.unsupportedMessageFor(DocumentType.DOCX).contains("DOCX"))
        assertTrue(registry.unsupportedMessageFor(DocumentType.TXT).contains("TXT"))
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
            val ds1 = PreferenceDataStoreFactory.create(scope = scope1, produceFile = { file })
            val repo1 = ThemePreferenceRepository(ds1)
            assertEquals(AppThemeMode.SYSTEM, repo1.themeModeFlow.first())

            repo1.setThemeMode(AppThemeMode.DARK)
            assertEquals(AppThemeMode.DARK, repo1.themeModeFlow.first())
        } finally {
            scope1.cancel()
        }

        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds2 = PreferenceDataStoreFactory.create(scope = scope2, produceFile = { file })
            val repo2 = ThemePreferenceRepository(ds2)
            assertEquals(AppThemeMode.DARK, repo2.themeModeFlow.first())
        } finally {
            scope2.cancel()
        }
    }
}
