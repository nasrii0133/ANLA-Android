# ANLA Production R8 / ProGuard Keep Rules
# Hazırlık kural seti: Bir sonraki Play Store sürümünde `isMinifyEnabled = true`
# ve fiziksel cihaz R8 QA doğrulaması sonrasında aktive edilmek üzere hazırlanmıştır.

# Crash/tanı yığın izlerini okunabilir tut (satır numaraları mapping dosyasıyla eşleşir)
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Kotlin Metadata & Coroutines
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,Signature,InnerClasses,EnclosingMethod

# Room Entities, DAOs ve Database sınıfları
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }

# Credential Manager & Google Identity Services (Google Sign-In)
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }

# Firebase Auth / Functions / App Check (Play Integrity)
-keep class com.google.firebase.functions.** { *; }
-keep class com.google.firebase.appcheck.** { *; }
-keep class com.google.android.play.core.integrity.** { *; }

# Google Play Billing Library
-keep class com.android.billingclient.api.** { *; }

# ML Kit On-Device Text Recognition (Latin + Japanese)
-keep class com.google.mlkit.vision.text.** { *; }

# PDFBox-Android (font/encoding reflection koruması)
-keep class com.tom_roush.pdfbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-dontwarn org.bouncycastle.**

# ANLA Gateway / Model sınıfları (callable Map/JSON yansımaları için)
-keep class com.nasrii0133.anla.gateway.** { *; }
-keep class com.nasrii0133.anla.analysis.DocumentAnalysisResult { *; }
-keep class com.nasrii0133.anla.compare.DocumentComparisonResult { *; }
