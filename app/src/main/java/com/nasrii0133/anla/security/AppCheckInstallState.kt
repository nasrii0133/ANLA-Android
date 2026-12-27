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
 * Yalnızca dahili doğrulama ekranında (`BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY == true`)
 * cihazda yüklü APK'nın genel (public) imzalama sertifikası SHA-256 parmak izini okur.
 *
 * Gizli anahtar, parola veya kullanıcı verisi içermez; Play Console App Signing SHA-256 ile
 * birebir eşleşmeyi doğrulamak için kullanılır.
 */
object AppSigningCertFingerprintReader {

    fun readPrimarySha256(context: Context): String? {
        return try {
            val pm = context.packageManager
            val packageName = context.packageName
            val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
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
            } ?: return null

            formatSha256(certBytes)
        } catch (_: Exception) {
            null
        }
    }

    internal fun formatSha256(certificateBytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(certificateBytes)
        return digest.joinToString(separator = ":") { byte ->
            "%02X".format(byte.toInt() and 0xFF)
        }
    }
}
