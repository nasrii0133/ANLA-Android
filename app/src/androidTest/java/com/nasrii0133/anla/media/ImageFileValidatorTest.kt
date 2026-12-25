package com.nasrii0133.anla.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nasrii0133.anla.quota.DocumentFingerprint
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class ImageFileValidatorTest {

    private fun testDir(): File {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return File(context.cacheDir, "camera").apply { mkdirs() }
    }

    private fun createBitmapFile(file: File, format: Bitmap.CompressFormat) {
        val bmp = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        FileOutputStream(file).use { out ->
            bmp.compress(format, 90, out)
        }
        bmp.recycle()
    }

    @Test
    fun validateImageUri_acceptsValidPngAndJpegFiles() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pngFile = File(testDir(), "valid_test_${System.currentTimeMillis()}.png")
        val jpgFile = File(testDir(), "valid_test_${System.currentTimeMillis()}.jpg")

        try {
            createBitmapFile(pngFile, Bitmap.CompressFormat.PNG)
            createBitmapFile(jpgFile, Bitmap.CompressFormat.JPEG)

            val pngUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", pngFile)
            val jpgUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", jpgFile)

            assertTrue(ImageFileValidator.validateImageUri(context, pngUri) is ImageValidationResult.Valid)
            assertTrue(ImageFileValidator.validateImageUri(context, jpgUri) is ImageValidationResult.Valid)
        } finally {
            pngFile.delete()
            jpgFile.delete()
        }
    }

    @Test
    fun validateImageUri_rejectsCorruptedImageAndPdfFiles() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val corruptPng = File(testDir(), "corrupt_${System.currentTimeMillis()}.png")
        val fakePdf = File(testDir(), "sample_${System.currentTimeMillis()}.pdf")

        try {
            corruptPng.writeBytes("not-a-valid-png-image-bytes".toByteArray())
            fakePdf.writeBytes("%PDF-1.4\n%fake pdf content".toByteArray())

            val corruptUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", corruptPng)
            val pdfUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", fakePdf)

            val corruptRes = ImageFileValidator.validateImageUri(context, corruptUri)
            assertTrue(corruptRes is ImageValidationResult.Invalid)

            val pdfRes = ImageFileValidator.validateImageUri(context, pdfUri)
            assertTrue(pdfRes is ImageValidationResult.Invalid)
            assertTrue((pdfRes as ImageValidationResult.Invalid).message.contains("PDF"))
        } finally {
            corruptPng.delete()
            fakePdf.delete()
        }
    }

    @Test
    fun identicalImageOpenedFromTwoDifferentUris_producesIdenticalQuotaSha256() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val galleryCopy = File(testDir(), "gallery_copy_${System.currentTimeMillis()}.png")
        val downloadsCopy = File(testDir(), "downloads_copy_${System.currentTimeMillis()}.png")

        try {
            createBitmapFile(galleryCopy, Bitmap.CompressFormat.PNG)
            galleryCopy.copyTo(downloadsCopy, overwrite = true)

            val uri1 = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", galleryCopy)
            val uri2 = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", downloadsCopy)

            val hash1 = requireNotNull(DocumentFingerprint.sha256FromUri(context, uri1))
            val hash2 = requireNotNull(DocumentFingerprint.sha256FromUri(context, uri2))

            assertEquals("Aynı görsel farklı sağlayıcılardan açılsa da aynı SHA-256 üretmeli", hash1, hash2)
        } finally {
            galleryCopy.delete()
            downloadsCopy.delete()
        }
    }
}
