package com.nasrii0133.anla.quota

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

object DocumentFingerprint {

    private const val HASH_ALGORITHM = "SHA-256"
    private const val STREAM_BUFFER_SIZE = 8 * 1024

    suspend fun sha256FromUri(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                sha256FromStream(stream)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun sha256FromStream(inputStream: InputStream): String? {
        val digest = MessageDigest.getInstance(HASH_ALGORITHM)
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        var totalBytes = 0L

        while (true) {
            val read = inputStream.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
            totalBytes += read
        }

        if (totalBytes <= 0L) return null
        return digest.digest().toHexString()
    }

    fun sha256FromBytes(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        val digest = MessageDigest.getInstance(HASH_ALGORITHM)
        return digest.digest(bytes).toHexString()
    }

    fun sha256FromText(text: String): String? {
        val normalized = text
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(Regex("[ \\t]+"), " ")
            .trim()
        if (normalized.isEmpty()) return null
        return sha256FromBytes(normalized.toByteArray(StandardCharsets.UTF_8))
    }

    private fun ByteArray.toHexString(): String {
        val sb = StringBuilder(size * 2)
        for (byte in this) {
            val unsigned = byte.toInt() and 0xFF
            val hex = Integer.toHexString(unsigned)
            if (hex.length == 1) sb.append('0')
            sb.append(hex)
        }
        return sb.toString()
    }
}
