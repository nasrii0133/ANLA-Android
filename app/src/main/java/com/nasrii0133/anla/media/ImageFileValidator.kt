package com.nasrii0133.anla.media

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface ImageValidationResult {
    data class Valid(val mimeType: String?) : ImageValidationResult
    data class Invalid(val message: String) : ImageValidationResult
}

object ImageFileValidator {

    fun tryTakePersistableReadPermission(context: Context, uri: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // Bazı sağlayıcılar kalıcı izin yerine geçici okuma izni verir; mevcut oturumda okumaya devam edilir.
        } catch (_: Exception) {
            // Beklenmeyen izin hatalarında akışı kesme.
        }
    }

    suspend fun validateImageUri(
        context: Context,
        uri: Uri
    ): ImageValidationResult = withContext(Dispatchers.IO) {
        val mimeType = try {
            context.contentResolver.getType(uri)?.trim()?.lowercase()
        } catch (_: Exception) {
            null
        }

        if (mimeType == "application/pdf") {
            return@withContext ImageValidationResult.Invalid(
                "PDF dosyaları şu anda OCR için desteklenmemektedir. Lütfen PNG veya JPEG gibi bir görsel dosyası seçin."
            )
        }

        if (mimeType != null &&
            !mimeType.startsWith("image/") &&
            mimeType != "application/octet-stream"
        ) {
            return@withContext ImageValidationResult.Invalid(
                "Seçilen dosya desteklenen bir görsel formatı değil. Lütfen PNG, JPEG veya benzeri bir görsel seçin."
            )
        }

        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }

        val decoded = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
                true
            } ?: false
        } catch (_: SecurityException) {
            return@withContext ImageValidationResult.Invalid(
                "Seçilen dosyaya okuma erişimi sağlanamadı. Lütfen dosyayı tekrar seçin."
            )
        } catch (_: Exception) {
            false
        }

        if (!decoded || options.outWidth <= 0 || options.outHeight <= 0) {
            return@withContext ImageValidationResult.Invalid(
                "Seçilen dosya bozuk veya okunabilir bir görsel değil. Lütfen geçerli bir PNG/JPEG görseli seçin."
            )
        }

        ImageValidationResult.Valid(mimeType = mimeType ?: options.outMimeType)
    }
}
