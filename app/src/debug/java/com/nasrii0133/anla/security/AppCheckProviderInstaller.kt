package com.nasrii0133.anla.security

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

    fun install() {
        if (isInstalled) return
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
            DebugAppCheckProviderFactory.getInstance()
        )
        isInstalled = true
    }
}
