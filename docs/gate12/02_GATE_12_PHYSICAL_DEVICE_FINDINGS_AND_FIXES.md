# ANLA — GATE 12 Fiziksel Cihaz Kullanıcı Kabul Bulguları, Kök Nedenler ve v7 Düzeltme Raporu

- **Tarih:** 27 Aralık 2026
- **Proje:** ANLA Android (`com.nasrii0133.anla`) | **Firebase:** `anla-f9e70` (`europe-west1`)
- **Branch:** `feat/ai-analysis`
- **Kapsam:** GATE 12 Closed Testing V6 (`versionCode = 6`, `versionName = "1.0.5"`) fiziksel cihaz bulgularının kök neden analizi, kalıcı kod/konfigürasyon düzeltmeleri, otomatik regresyon testleri ve Closed Testing V7 (`versionCode = 7`, `versionName = "1.0.6"`) hazırlığı.
- **Yol Haritası Uyumu:** Yeni bir faz açılmamıştır; mevcut GATE 12 kullanıcı kabul doğrulamasının devamıdır. `aiEnabled = false`, `internalTestOnly = true`, 0 canlı Gemini çağrısı, 0 Firestore mutasyonu, 0 Functions/Rules deploy, 0 Secret değişikliği korunmuştur.

---

## 1. Bulguların Sınıflandırılması ve Doğrulama Durumu

| Bulgu | Kaynak Sürüm | Durum | Kök Neden Özeti |
|---|---|---|---|
| **BULGU 1 — Google ile Kayıt / Giriş Başarısız** | **V6 Play Store (Doğrulanmış)** | **Firebase SHA-1 & Android OAuth Client CANLI DOĞRULANDI / Kod & UX Düzeltildi / Fiziksel V7 Onayı Bekliyor** | 1) Canlı Firebase SHA listesinde eksik olan Play App Signing Classic Key SHA-1 (`31410bb22381943c51dcf60c3a76b2a31c49229e`) kullanıcı tarafından eklendi; Firebase otomatik olarak `466400795086-67oe7pv7shn1mk5mm10a6374p3io3tt7.apps.googleusercontent.com` Android OAuth istemcisini (`client_type: 1`) oluşturdu ve yerel `app/google-services.json` senkronize edildi. 2) `AuthSignUpScreen` ve `AuthSignInScreen` hata banner'ları formun üstüne taşındı. 3) `AnlaNavHost` içinde `collectLatest` yerine `collect` kullanılarak ardışık `NavigateAfterAuthSuccess` + `ShowFeedback` olaylarının birbirini iptal etmesi engellendi ve doğrudan `AnlaRoutes.HOME` yönlendirmesi sağlandı. 4) `GoogleSignInHelper` & `AuthErrorMapper` OAuth/imza hatalarını `[GOOGLE_OAUTH_CONFIG_ERROR]` koduyla net sınıflandırır. |
| **BULGU 2 — Kota Tutarsızlığı (`5/5 → 4/5 → 3/5 → 5/5`)** | **V6 Play Store (Doğrulanmış)** | **Kod Düzeltildi & Otomatik + Emülatör Testleri PASS** / Fiziksel Onay Bekliyor | Oturum açık kullanıcı için sunucu (`getQuotaStatusGateway` + `analyzeDocumentGateway`) tek yetkili kaynak olmasına rağmen, yerel OCR (`processDocumentUri`) ve karşılaştırma belgesi yükleme (`processCompareDocumentUri`) hâlâ yerel DataStore sayacını (`4/5`, `3/5`) düşürüyordu; `DocumentCompareScreen` de `entitlementQuotaState` yerine ham `quotaState.remainingDocuments` okuyordu. Ardından sunucu `5/5` döndüğünde Home/Scan/Profile tekrar `5/5` gösteriyordu. Ayrıca soğuk açılış çevrimdışı hatasında doğrulanmamış `5/5` gösterilme riski vardı. |
| **BULGU 3 — Açık/Koyu Tema Kontrastı (Xiaomi)** | **Eski (V6 Öncesi) Referans Videosu — V6'da Doğrulanmamıştır** | **Önleyici Sertleştirme & WCAG AA+ Testleri PASS** / Fiziksel Xiaomi Doğrulaması Bekliyor | V6 kaynak kodunda UI ekranlarında hardcoded `Color.White`/`Color.Black` bulunmamıştır; ancak V6'da 3 gerçek kırılganlık tespit edilip kapatılmıştır: 1) `res/values-v29/themes.xml` içinde `android:forceDarkAllowed = false` yoktu (Xiaomi MIUI/HyperOS Force Dark motoru sistem koyu moddayken uygulama içi açık temayı bozabilir). 2) `MainActivity` `enableEdgeToEdge` yalnızca `onCreate` içinde `SystemBarStyle.auto` ile sistem temasını takip ediyordu. 3) `AnlaTealDark` üzerinde beyaz metin (`3.62:1`) ve `AnlaTealLight` üzerinde `primaryContainer` (`3.96:1`) WCAG AA `4.5:1` altındaydı. |

---

## 2. Yapılan Kalıcı Düzeltmeler

### 2.1 BULGU 1 — Google Authentication & OAuth Yapılandırması
- `app/src/main/java/com/nasrii0133/anla/auth/GoogleSignInHelper.kt`: Güvenli `Activity` çözümü (`findActivityOrNull`), token/secret sızdırmadan çalışan `GoogleSignInErrorClassifier` (OAuth/SHA-1 uyumsuzluğu `28444` / `status code 10` / `[16]`, ağ hatası, iptal ayrımı).
- `app/src/main/java/com/nasrii0133/anla/auth/AuthErrorMapper.kt` & `FirebaseAuthRepository.kt`: Google akışına özel `mapGoogleAuthExceptionToMessage` (yanıltıcı "E-posta veya şifre hatalı" mesajını önler).
- `app/src/main/java/com/nasrii0133/anla/ui/AuthScreens.kt`: `AuthBannerCard` hem Giriş hem Kayıt ekranlarında `AuthGoogleButton` hemen altına (ekran içi üst alana) taşındı; Google butonuna yüklenme göstergesi ve açık `MaterialTheme.colorScheme` metin alanı renkleri eklendi.
- `app/src/main/java/com/nasrii0133/anla/navigation/AnlaNavHost.kt` & `AnlaAppViewModel.kt`: `_events` kapasitesi artırılıp `emit(...)` kullanıldı; `AnlaNavHost` `viewModel.events.collectLatest` yerine `viewModel.events.collect` + ayrı `launch` Snackbar akışına geçirilerek ardışık navigasyon+snackbar iptal riski giderildi; `NavigateAfterAuthSuccess` auth yığınını temizleyip doğrudan `AnlaRoutes.HOME` (Ana Sayfa) ekranına yönlendirir.
- `app/google-services.json`: Canlı `firebase apps:sdkconfig` ile senkronize edildi (3 Android OAuth istemcisi: Play App Signing Classic Key `31410bb2...`, Debug `cd10d724...`, Upload `5535bfcc...` + Web Client ID `type=3`: `466400795086-vvgrg2qi5dcbd1pb7qev9gjcgn9ffjcn.apps.googleusercontent.com`). Identity Toolkit canlı denetiminde Google IdP etkin (`enabled=True`) ve aynı Web Client ID ile eşleşiyor.
- **Sertifika Eşleşme Notu:** SHA-1 (`31:41:0B:B2:...`) matematiksel olarak SHA-256 (`2C:93:60:7C:...`) değerinden türetilemediği ve Play Console doğrudan okunamadığı için, eklenen Classic Key SHA-1'in fiziksel cihazdaki `2C:93:60:7C:...` APK imzasının birebir karşılığı olduğu son olarak Play Store V7 fiziksel kurulumunda doğrulanacaktır.

### 2.2 BULGU 2 — Tek Yetkili Sunucu Kota Kaynağı ve Ekran Tutarlılığı
- **Doğrulanan Ürün Kuralı:** FREE plan toplam **5 benzersiz belge** hakkıdır (günlük sıfırlanmaz; yalnızca teknik hız/token pencereleri UTC gün/dakika bazında sıfırlanır). Oturum açık hesaplarda kota yalnızca başarılı sunucu AI işlemleri (`analyzeDocumentGateway`: Analiz, RAG, Karşılaştırma) ile atomik olarak tüketilir; başarısız/iptal/kill-switch çağrıları 0 tüketir. Cihaz içi ML Kit OCR, PDF/DOCX/TXT metin çıkarma, karşılaştırma slotu yükleme ve `OfflineRuleBasedAnalyzer` (Hızlı Özet) sunucu kotasını düşmez.
- `app/src/main/java/com/nasrii0133/anla/subscription/QuotaEntitlementCoordinator.kt`: Oturum açık ve `FutureServerEntitlementRepository` etkin iken `finishDocumentProcessing` yerel DataStore sayacını değiştirmez (`NotConsumed` döner); misafir yerel DataStore hash'lerinin oturum açık kullanıcı değerlendirmesine sızması engellendi.
- `app/src/main/java/com/nasrii0133/anla/gateway/GatewayMigrationAdapter.kt` & `EntitlementQuotaUiState.kt`: `hasVerifiedQuota` alanı eklendi; oturum açık kullanıcı için sunucuya hiç erişilemediyse (`verifiedAtMillis == null`) yanıltıcı `5/5` yerine doğrulanmamış durum üretilir. Önceden doğrulanmış oturumlarda çevrimdışı yüksek su işareti (high-water-mark) korunur.
- `app/src/main/java/com/nasrii0133/anla/ui/DocumentCompareScreen.kt`, `AnlaNavHost.kt`, `AnlaComponents.kt`, `PremiumPlanScreen.kt`: Karşılaştırma ekranı dahil tüm ekranlar (`Home`, `Scan`, `Profile`, `Compare`, `Premium`) tek `entitlementQuotaState` kaynağına bağlandı; doğrulanmamış çevrimdışı durumda `"Kota sunucudan doğrulanamadı"` + `"Tekrar Dene"` gösterilir.

### 2.3 BULGU 3 — Tema Kontrastı, MIUI Force Dark Engeli ve Sistem Çubukları
- `app/src/main/res/values-v29/themes.xml`: `<item name="android:forceDarkAllowed">false</item>` eklendi ve `aapt2 dump resources` ile derlenmiş v7 paketinde (`0x0101058c=false`) doğrulandı.
- `app/src/main/java/com/nasrii0133/anla/MainActivity.kt`: `DisposableEffect(context, darkTheme)` ile `enableEdgeToEdge` sistem durum ve gezinme çubuklarını uygulama içi `AppThemeMode` (`SYSTEM`/`LIGHT`/`DARK`) ile canlı senkronize eder.
- `app/src/main/java/com/nasrii0133/anla/ui/theme/Color.kt`, `Theme.kt`, `SettingsScreen.kt`: `AnlaTealLight` (`#0B6E6B`), `AnlaTealDark` (`#2FD3CB` / `onPrimary #062022`), eksik `onError`/`onTertiary`/`surfaceVariant`/`outlineVariant` rolleri ve açık `RadioButtonDefaults.colors` tanımlandı. **36/36 Açık ve Koyu tema renk çifti WCAG 2.1 AA (`>= 4.5:1`)** otomatik testiyle doğrulandı.

---

## 3. Otomatik Doğrulama ve Release v7 Artefact Kanıtları

| Kontrol | Sonuç |
|---|---|
| Android Debug JVM Unit Tests (`testDebugUnitTest`) | **203 / 203 PASS** |
| Android Release JVM Unit Tests (`testReleaseUnitTest`) | **203 / 203 PASS** |
| Android 36 Emülatör Compose UI Testleri (`Medium_Phone_API_36.1`) | **20 / 20 PASS** (`ThemeAndQuotaConsistencyUiInstrumentedTest` — Google Giriş/Kayıt→HOME dahil, `AuthAndProfileUiInstrumentedTest`, `EntitlementQuotaUiInstrumentedTest`) |
| Functions Unit Tests (`npm --prefix functions test`) | **27 / 27 PASS** (lint + `tsc` build temiz) |
| Firebase Local Emulator Suite (Auth + Firestore Rules + Functions) | **24 / 24 PASS** (`demo-anla-local`) |
| Instrumentation Compile (`compileDebugAndroidTestKotlin`) | **PASS** |
| Android Lint (`lintDebug` & `lintVitalRelease`) | **0 Hata** (25 bilgi/uyarı — bağımlılık sürüm & mevcut uyarılar) |
| Debug APK / Release APK / Release AAB (`bundleRelease`) | **PASS** (`versionCode = 7`, `versionName = "1.0.6"`, `debuggable = false`) |
| Release APK & AAB DEX Güvenlik Taraması & Bağımlılıklar | `legacy_firebase_ai=0`, `legacy_vertexai=0`, `legacy_generativeai=0`, `direct_gemini_url=0`, `dex_aiza_key=0`, `debug_appcheck=0`, `fake_gateway=0`, `play_integrity=2`, `prod_gateway=9`, `server_entitlement=20`, `forceDarkAllowed=false`, `default_web_client_id` doğrulandı, `FORBIDDEN_RELEASE_DEPS=0` |
| Secret & Legacy AI Scan (`npm --prefix functions run security:scan`) | **110 dosya, 0 gizli veri bulgusu; 89 Android dosyası, 0 legacy AI bulgusu** |

- **Final Unsigned V7 AAB:** `app/release/anla-closed-test-v7-unsigned.aab`
  - **Boyut:** `41.930.731` byte *(önceki unsigned V7: `41.930.727` byte — güncel `google-services.json`, `AnlaNavHost` `collect` düzeltmesi ve `[GOOGLE_OAUTH_CONFIG_ERROR]` kodu dahil temiz sıfırdan yeniden derleme)*
  - **SHA-256:** `406610682F6F3301DB36DA7ABCA9B24F3B84DD2F19B0815D159500B97F94C477` *(önceki: `7B28EC1DB27C510CD4B4BFF4C2A0D4B461D2FB59429483993CEAF53F8C66E153`)*
  - **Bundle Doğrulama:** `bundletool.jar` ortamda kurulu değil; alternatif ZIP/PB doğrulaması PASS (`732` giriş, `BundleConfig.pb=True`, `base/manifest/AndroidManifest.xml=True`, `base/resources.pb=True`, `4` DEX).
  - **Korunan Önceki İmzalı Sürümler:** `anla-internal-v5-signed-final.aab` ve `anla-closed-test-v6-signed.aab` değiştirilmedi.

---

## 4. Kullanıcı Tarafından Yapılması Zorunlu Minimum İşlemler

1. **V7 AAB'yi Mevcut `key0` ile İnteraktif İmzalayıp Closed Testing (`ANLA-Test`) Hattına Yükleyin:**
   ```powershell
   Copy-Item "C:\Users\Public\Documents\AndroidProjects\ANLA\app\release\anla-closed-test-v7-unsigned.aab" "C:\Users\Public\Documents\AndroidProjects\ANLA\app\release\anla-closed-test-v7-signed.aab"
   & "C:\Program Files\Android\Android Studio\jbr\bin\jarsigner.exe" -verbose -sigalg SHA256withRSA -digestalg SHA-256 -keystore "C:\Users\Public\ANLA-KEYS\anla-release.jks" "C:\Users\Public\Documents\AndroidProjects\ANLA\app\release\anla-closed-test-v7-signed.aab" key0
   ```
2. **Play Store Closed Testing V7 (`1.0.6`) Fiziksel Cihaz Doğrulaması:**
   - Giriş ve Kayıt ekranlarında Google ile giriş/kayıt + `HOME` yönlendirmesi + çıkış/yeniden giriş (olası `[GOOGLE_OAUTH_CONFIG_ERROR]` görülürse Play Console *App Signing* ekranında `2C:93:60:7C` SHA-256 ile eşleşen ikinci bir SHA-1 olup olmadığı kontrol edilir).
   - Belge tarama, karşılaştırma ve ekranlar arası kota tutarlılığı (`5/5` veya sunucu değeri; uçak modunda `"Kota sunucudan doğrulanamadı"`).
   - Xiaomi cihazda Sistem Koyu + ANLA Açık Tema kontrast kontrolü.
