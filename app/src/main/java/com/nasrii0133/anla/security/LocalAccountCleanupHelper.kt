package com.nasrii0133.anla.security

import java.io.File

/**
 * ANLA V12 — Hesap silme sonrası cihaz içi geçici belge/kamera/PDF önbellek temizleyici.
 *
 * Kişisel veri minimizasyonu:
 * - Yalnızca uygulamanın kendi `cacheDir` altındaki geçici belge klasörlerini (`pdf_input`,
 *   `camera`, `exports`) ve `anla_pdf_` / `anla_cam_` önekli geçici dosyaları temizler.
 * - Uygulama ikili dosyalarına, sistem önbelleklerine veya diğer klasörlere dokunmaz.
 */
object LocalAccountCleanupHelper {

    private val tempSubDirectories = listOf("pdf_input", "camera", "exports")
    private val tempFilePrefixes = listOf("anla_pdf_", "anla_cam_", "anla_export_")

    fun purgeTemporaryDocumentCaches(cacheDir: File?): Int {
        if (cacheDir == null || !cacheDir.exists() || !cacheDir.isDirectory) return 0
        var deletedCount = 0

        tempSubDirectories.forEach { subDirName ->
            val subDir = File(cacheDir, subDirName)
            if (subDir.exists() && subDir.isDirectory) {
                deletedCount += deleteContentsRecursively(subDir)
            }
        }

        cacheDir.listFiles()?.forEach { child ->
            if (child.isFile && tempFilePrefixes.any { child.name.startsWith(it) }) {
                if (runCatching { child.delete() }.getOrDefault(false)) {
                    deletedCount += 1
                }
            }
        }

        return deletedCount
    }

    private fun deleteContentsRecursively(dir: File): Int {
        var count = 0
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return 0
        for (child in children) {
            if (child.isDirectory) {
                count += deleteContentsRecursively(child)
                runCatching { child.delete() }
            } else if (runCatching { child.delete() }.getOrDefault(false)) {
                count += 1
            }
        }
        return count
    }
}
