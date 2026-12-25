package com.nasrii0133.anla.security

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

    fun install() {
        if (isInstalled) return
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
            PlayIntegrityAppCheckProviderFactory.getInstance()
        )
        isInstalled = true
    }
}
