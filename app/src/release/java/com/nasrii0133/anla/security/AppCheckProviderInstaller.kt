package com.nasrii0133.anla.security

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory

/**
 * Yalnızca release derlemelerinde derlenir ve üretim Play Integrity sağlayıcısını kurar.
 */
object AppCheckProviderInstaller {
    const val PROVIDER_NAME: String = "PLAY_INTEGRITY"
    const val IS_DEBUG_PROVIDER: Boolean = false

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
                PlayIntegrityAppCheckProviderFactory.getInstance(),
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
