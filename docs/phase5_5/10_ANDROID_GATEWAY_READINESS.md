# 10 — Android Gateway Production Hazırlığı ve Kapalı Test Uyumu (Faz 5.5)

## 1. Yeni Eklenen Feature Flag Katmanı (`AiGatewayMode.kt`)
- `AiGatewayMode`: `LEGACY_CLIENT` (varsayılan), `EMULATOR`, `PRODUCTION_SERVER`.
- `AiGatewayModeResolver.resolveSafeConfig(requestedMode, isDebugBuild, productionServerEnabled)`:
  - **Release koruması (`isDebugBuild = false`):** `EMULATOR` isteği kesinlikle reddedilip `LEGACY_CLIENT`'a düşürülür; `emulatorHost` ve `emulatorPort` `null` kalır.
  - **Production koruması:** `productionServerEnabled = false` iken `PRODUCTION_SERVER` açılmaz; mevcut çalışan Firebase AI Logic akışı korunur.
  - **Timeout hizalaması:** `GatewayEndpointConfig.DEFAULT_CALLABLE_TIMEOUT_MS = 65_000L` (`provider 50s < function 60s < Android 65s < TTL 90s`).

## 2. Firebase Functions Android SDK Notu
- `com.google.firebase:firebase-functions` bağımlılığı, mevcut offline Gradle önbelleğini (`anla_gradle_home`) kırmamak ve henüz production Functions deploy edilmediği için gereksiz APK boyutu artırmamak amacıyla **Faz 5.5'te eklenmemiştir**.
- Faz 5.6'da Blaze + Cloud Functions deploy onaylandığında BoM `34.11.0` üzerinden `implementation(libs.firebase.functions)` eklenecek ve `FirebaseFunctionsSecureAnalysisGateway` implemente edilecektir.

## 3. Google Play Closed Test Uyumu
- `com.nasrii0133.anla`, `versionCode = 3`, `versionName = "1.0.2"`, Room `v1`, DataStore anahtarları, imza yapılandırması ve privacy policy URL'si **hiç değiştirilmedi**.
- Backend hazırlığı ve deploy (onay sonrası) mevcut kapalı test kullanıcılarını etkilemeden paralel yürütülebilir; yeni AAB (`versionCode = 4`) yalnızca Faz 5.6'da Android gateway istemci aktivasyonu tamamlandığında gerekecektir.
- **Açık Güvenlik Notu:** Legacy Firebase AI Logic yolu açık kaldığı sürece eski `1.0.2` istemciler sunucu kotasını atlayabilir; bu yol Faz 5.6 final aşamasında zorunlu güncelleme sonrası kapatılacaktır.
