package com.nasrii0133.anla.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

enum class AppCheckInstallStatus {
    NOT_ATTEMPTED,
    INSTALLED,
    FAILED
}

/**
 * Cihazda yüklü APK'nın genel (public) X.509 imzalama sertifikası SHA-256 / SHA-1
 * parmak izlerini okur.
 *
 * Gizli anahtar, parola, token veya kullanıcı verisi içermez; yalnızca Play App Signing
 * sertifikası ile Firebase / Google OAuth yapılandırması arasındaki uyumu doğrulamak için kullanılır.
 */
object AppSigningCertFingerprintReader {

    fun readPrimarySha256(context: Context): String? {
        val certBytes = readPrimaryCertBytes(context) ?: return null
        return formatDigest(certBytes, "SHA-256")
    }

    fun readPrimarySha1(context: Context): String? {
        val certBytes = readPrimaryCertBytes(context) ?: return null
        return formatDigest(certBytes, "SHA-1")
    }

    private fun readPrimaryCertBytes(context: Context): ByteArray? {
        return try {
            val pm = context.packageManager
            val packageName = context.packageName
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo
                val signatures = when {
                    signingInfo == null -> null
                    signingInfo.hasMultipleSigners() -> signingInfo.apkContentsSigners
                    else -> signingInfo.signingCertificateHistory
                }
                signatures?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun formatSha256(certificateBytes: ByteArray): String =
        formatDigest(certificateBytes, "SHA-256")

    internal fun formatSha1(certificateBytes: ByteArray): String =
        formatDigest(certificateBytes, "SHA-1")

    internal fun normalizeFingerprintHex(fingerprint: String?): String? {
        val clean = fingerprint?.replace(":", "")?.trim()?.lowercase()
        return clean?.takeIf { it.isNotEmpty() }
    }

    private fun formatDigest(certificateBytes: ByteArray, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm).digest(certificateBytes)
        return digest.joinToString(separator = ":") { byte ->
            "%02X".format(byte.toInt() and 0xFF)
        }
    }
}
