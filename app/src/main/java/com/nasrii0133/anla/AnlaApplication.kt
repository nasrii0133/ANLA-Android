package com.nasrii0133.anla

import android.app.Application
import com.google.firebase.FirebaseApp
import com.nasrii0133.anla.security.AppCheckProviderInstaller

class AnlaApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                FirebaseApp.initializeApp(this)
            }
            AppCheckProviderInstaller.install()
        } catch (_: Exception) {
            // Firebase başlatılamasa bile uygulamanın misafir ve çevrimdışı özellikleri çalışmaya devam etmelidir.
        }
    }
}
