package com.nasrii0133.anla.security

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

/**
 * Yalnızca debug derlemelerinde derlenir; release APK içine dahil edilmez.
 * Debug token değeri asla kod içine gömülmez ve loglanmaz.
 */
object AppCheckProviderInstaller {
    const val PROVIDER_NAME: String = "DEBUG"
    const val IS_DEBUG_PROVIDER: Boolean = true

    @Volatile
    var isInstalled: Boolean = false
        private set

    @Volatile
    var installStatus: AppCheckInstallStatus = AppCheckInstallStatus.NOT_ATTEMPTED
        private set

    @Volatile
    var lastFailureCode: String? = null
        private set

    fun install() {
        install(context = null)
    }

    @Synchronized
    fun install(context: Context?): Boolean {
        if (isInstalled) return true
        return try {
            if (context != null && FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance(),
                true
            )
            isInstalled = true
            installStatus = AppCheckInstallStatus.INSTALLED
            lastFailureCode = null
            true
        } catch (e: Exception) {
            isInstalled = false
            installStatus = AppCheckInstallStatus.FAILED
            lastFailureCode = e.javaClass.simpleName
            false
        }
    }

    fun ensureInstalled(): Boolean = if (isInstalled) true else install(context = null)

    fun statusSummary(): String = when (installStatus) {
        AppCheckInstallStatus.INSTALLED -> "$PROVIDER_NAME (Kurulu)"
        AppCheckInstallStatus.FAILED -> "$PROVIDER_NAME (Kurulum Hatası: ${lastFailureCode ?: "Unknown"})"
        AppCheckInstallStatus.NOT_ATTEMPTED -> "$PROVIDER_NAME (Başlatılmadı)"
    }
}
