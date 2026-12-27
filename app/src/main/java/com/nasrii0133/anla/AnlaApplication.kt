package com.nasrii0133.anla

import android.app.Application
import com.nasrii0133.anla.security.AppCheckProviderInstaller

class AnlaApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // Firebase başlatılamasa bile uygulamanın misafir ve çevrimdışı özellikleri çalışmaya devam etmelidir.
        // Kurulum durumu AppCheckProviderInstaller.installStatus üzerinden izlenir.
        AppCheckProviderInstaller.install(this)
    }
}
