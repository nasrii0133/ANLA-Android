# ANLA — Faz 5.3 Teknik Raporu: Firebase Blaze Mimarisi, Cost Guard ve Sunucu Geçiş Hazırlığı

**Tarih:** 25 Aralık 2026  
**Proje:** ANLA Android (`com.nasrii0133.anla`)  
**Firebase Project ID:** `anla-f9e70`  
**GitHub:** `https://github.com/nasrii0133/ANLA`  
**Dal:** `feat/ai-analysis`  
**Başlangıç HEAD:** `5e00f628b2ab84e7b90289c0884a591fe0d94e34`  
**Sürüm (Korundu):** `versionCode = 3`, `versionName = "1.0.2"`

---

## 1. Yönetici Özeti

Faz 5.3, çalışan ANLA Android uygulamasını ve mevcut **Firebase AI Logic**, **Room v1**, **DataStore** ve **Faz 5.2 Entitlement/Kota** altyapısını **hiçbir şekilde bozmadan** Firebase Blaze, Cloud Functions 2nd Gen, Cloud Firestore, sunucu yetkili kota (server-authoritative quota), maliyet koruma (Cost Guard) ve güvenli AI geçidi (Secure AI Gateway) mimarisine geçiş için tam teknik hazırlığı tamamlamıştır.

- **Ücretli bulut veya canlı işlem YAPILMADI:** Blaze aktivasyonu, billing hesabı oluşturma/bağlama, ödeme yöntemi/ön ödeme, production deploy, Firestore/Rules/Functions production değişikliği ve canlı ücretli Gemini çağrısı **gerçekleştirilmemiştir** (`MANUAL APPROVAL REQUIRED`).
- **Kritik Maliyet Keşfi:** Mevcut kodda `GeminiDocumentAnalyzer.DEFAULT_MODEL = "gemini-3.5-flash-lite"` (\$0,30/1M input, **\$2,50/1M output+thinking**) kullanılmakta ve `FirebaseAiTextGenerator.kt` içinde `maxOutputTokens` ile `thinkingConfig` sınırı bulunmamaktadır. Resmî fiyatlandırma denetimine göre `gemini-2.5-flash-lite` (\$0,10/1M input, **\$0,40/1M output+thinking**) inputta **3x**, output/thinking tarafında **6,25x** daha ekonomiktir (~%78,5 tasarruf).
- **Kritik Ücretsiz Kredi Keşfi:** Google Cloud \$300 deneme kredisi **AI Studio Gemini Developer API'de kullanılamaz** ve **16 Kasım 2026 sonrası yeni/yükseltilen hesaplarda Vertex AI için de kullanılamaz**. Bu nedenle AI Studio Paid Tier için **Auto-reload KAPALI Prepay bakiye** (min. \$5) finansal sigorta olarak önerilmektedir.
- **Doğrulanan Android Çıktısı:** Yeni `com.nasrii0133.anla.gateway` soyutlaması ve 11 yeni JVM testiyle toplam **150/150 JVM testi PASS**, **Debug APK (73,93 MB) PASS**, **Release APK (64,74 MB) PASS**, **`lintDebug` 0 hata (25 mevcut uyarı)**, **`lintVitalRelease` 0 hata**, **0 Kotlin uyarısı**, Debug/Release APK güvenlik taraması temizdir.
- **Yerel Emulator Durumu:** Bu makinede `node`, `npm` ve `firebase` CLI kurulu olmadığından (yalnızca Android Studio JBR Java 21.0.8 mevcut) TypeScript derleme ve Firebase Emulator canlı çalıştırması **`EMULATOR NOT AVAILABLE`** olarak dürüstçe raporlanmış, tüm `functions/` kaynak kodu, `firestore.rules`, `firebase.json` ve test paketleri kurulum sonrası tek komutla çalışmaya hazır biçimde hazırlanmıştır.

---

## 2. Başlangıç Durumu Doğrulaması

| Kontrol | Doğrulanan Değer | Durum |
|---|---|---|
| Aktif branch | `feat/ai-analysis` | PASS |
| Başlangıç Local & Remote HEAD | `5e00f628b2ab84e7b90289c0884a591fe0d94e34` (Eşit) | PASS |
| Working tree (izlenen proje kodları) | Temiz (`.idea/gradle.xml`, `.idea/misc.xml` + korunan `app/release/`, `reports/`, `store-assets/` dokunulmadı) | PASS |
| Faz 5.1 & 5.2 kod ve raporları | Mevcut ve korunuyor | PASS |
| Hafta 6 PDF ve ekran görüntüleri | `reports/ANLA_Hafta_6_Gelisim_Raporu_EKRAN_GORUNTULU.pdf` + `store-assets/week6/` (15 PNG) + `store-assets/phase5_2/` (13 PNG) korunuyor | PASS |
| Room şema sürümü | `v1` (`app/schemas/.../AnlaDatabase/1.json`) değişmedi | PASS |
| Uygulama sürümü | `versionCode = 3`, `versionName = "1.0.2"` korundu | PASS |

---

## 3. Mevcut Mimari ve Firebase Ürün Envanteri

### 3.1 Android Teknik Altyapısı (`gradle/libs.versions.toml`, `app/build.gradle.kts`)
- **Kotlin:** `2.0.21` | **AGP:** `8.13.2` | **Gradle Wrapper:** `8.13` | **Java Target:** `11` (JBR OpenJDK `21.0.8`)
- **SDK:** `compileSdk = 36`, `targetSdk = 36`, `minSdk = 24`
- **Firebase BoM:** `34.11.0` → `firebase-auth`, `firebase-ai`, `firebase-appcheck`, `firebase-appcheck-debug` (`debugImplementation`), `firebase-appcheck-playintegrity` (`releaseImplementation`), Google Services Plugin `4.6.0`
- **Veri ve İşleme:** Room `2.7.2` (KSP `2.0.21-1.0.28`), DataStore Preferences `1.1.1`, ML Kit Text Recognition `16.0.1`, PDFBox Android `2.0.27.0`, Credential Manager `1.5.0`, Google ID `1.1.1`, Navigation Compose `2.8.5`, Compose BoM `2024.09.00`
- **Serialization:** Android yerleşik `org.json.JSONObject` / `JSONArray` (ek serialization kütüphanesi yok)
- **R8/ProGuard:** `release.isMinifyEnabled = false` (`proguard-rules.pro` varsayılan şablon; minify ileriki fazda ayrıca test edilerek açılmalıdır)

### 3.2 Firebase AI Logic Konfigürasyonu (`FirebaseAiTextGenerator.kt`)
- **Provider:** `GenerativeBackend.googleAI()` (Firebase yönetilen Gemini Developer API proxy)
- **Model:** `GeminiDocumentAnalyzer.DEFAULT_MODEL = "gemini-3.5-flash-lite"`
- **GenerationConfig:** `responseMimeType = "application/json"`, `responseSchema = <service schema>`
- **Eksik Cost-Guard Alanları:** `temperature`, `topP`, `topK`, `maxOutputTokens`, `thinkingConfig` (budget/level), `countTokens` ve `usageMetadata` erişimi mevcut istemci kodunda **tanımlı değildir**.
- **Timeout / Retry / Cancellation:** `timeoutMs = 45_000L`, `retryDelaysMs = [2_000L, 5_000L]` (toplam 3 deneme, yalnızca `retryable = true` hatalarda), `ensureActive()` + `CancellationException` yeniden fırlatma mevcut.
- **App Check:** `AnlaApplication.onCreate()` → `AppCheckProviderInstaller.install()`. Debug APK'da `DebugAppCheckProviderFactory`, Release APK'da `PlayIntegrityAppCheckProviderFactory`. `RELEASE PLAY INTEGRITY LIVE: NOT TESTED`.

### 3.3 Mevcut AI Çağrı Noktaları (Tam Envanter)
| Dosya | Sınıf | Fonksiyon | Model | İşlem |
|---|---|---|---|---|
| `analysis/FirebaseAiTextGenerator.kt` | `FirebaseAiTextGenerator` | `generate(request)` | `gemini-3.5-flash-lite` | Tekil Firebase AI Logic `generateContent` çağrısı + retry/timeout |
| `analysis/GeminiDocumentAnalyzer.kt` | `GeminiDocumentAnalyzer` | `analyze(text)` → `analyzeSinglePrompt` | `DEFAULT_MODEL` | Belge analizi (≤24K tek çağrı; 24K–180K arası ≤10 parça + 1 sentez = maks. 11 çağrı) |
| `rag/DocumentQaService.kt` | `DocumentQaService` | `askQuestion(...)` | `DEFAULT_MODEL` | Yerel TF-IDF RAG bağlamıyla soru-cevap (≤5 parça, ≤3.800 kar.) |
| `compare/DocumentComparisonService.kt` | `DocumentComparisonService` | `compare(...)` | `DEFAULT_MODEL` | İki belge karşılaştırma (belge başı ≤6 parça, ≤3.600 kar.) |
| `viewmodel/AnlaAppViewModel.kt` | `AnlaAppViewModel` | `runGeminiAnalysis`, `askDocumentQuestion`, `runDocumentComparison` | Yukarıdaki servisler | UI tetikleme, iptal, Room geçmişine kayıt |

*Doğrudan REST/OkHttp/HttpURLConnection Gemini çağrısı: **0**. Streaming: **Kullanılmıyor**. Geçmiş belgeden AI çağrısı: **Yok**.*

### 3.4 Auth, Kota, Entitlement ve Güvenlik Taraması
- **Auth:** Google Sign-In (Credential Manager) + E-posta/Şifre + Misafir kullanım. Anonymous Auth **kullanılmıyor**. `currentAuthUser` → `activeOwnerScope` (Room `guest` / `uid` izolasyonu) ve `authUserIdFlow` (`QuotaEntitlementCoordinator` kullanıcı değişiminde önbellek temizler).
- **Kota & Entitlement:** `DataStoreDocumentQuotaRepository` (`anla_document_quota`, 5 benzersiz belge, SHA-256) + `QuotaEntitlementCoordinator` + `LocalFreeEntitlementRepository` + `QuotaPolicyEvaluator`.
- **Güvenlik Taraması:** Kaynak kod, `local.properties` (yalnızca `sdk.dir`), Debug APK ve Release APK'da `GEMINI_API_KEY`, `AQ.Ab8RN6`, `generativelanguage.googleapis.com`, emulator host veya hardcoded debug token **0 eşleşme**. Git geçmişinde `AIzaSy` yalnızca `9cd4daa` commit'indeki standart Firebase Android yapılandırma dosyası `app/google-services.json` içinde yer almaktadır; eski özel Gemini API anahtarı (`AQ.Ab8...`) Git geçmişinde **0 commit** ile hiç commit edilmemiştir.

---

## 4. Hedef Mimari, Provider Seçimi ve Maliyet Analizi Özeti

Ayrıntılı tablolar, kaynak URL'leri, 5 sentetik fixture ve 7 ölçek senaryosu ayrı dokümanlara ayrılmıştır:
- **Hedef Mimari, Firestore Veri Modeli, Transaction/Idempotency ve Migration Planı:** `docs/phase5_3/01_MIMARI_VE_MIGRATION_PLANI.md`
- **Manuel Firebase / GCP / AI Studio Konsol Rehberi ve 27 Maddelik Cost Guard Checklist:** `docs/phase5_3/02_MANUEL_KONSOL_VE_BILLING_REHBERI.md`
- **Resmî Fiyatlandırma Denetimi (15 Kaynak), Statik Prompt Ölçümü ve 7 Senaryolu Maliyet Tabloları:** `docs/phase5_3/03_MALIYET_VE_TOKEN_ANALIZI.md`

### Kısa Özet
1. **Önerilen Provider:** Seçenek A — **Cloud Functions 2nd Gen (`Node.js 22 LTS`, `europe-west1`) + `@google/genai` + Gemini Developer API Paid Tier (Prepay, Auto-reload KAPALI)**; kurumsal geçiş gerekirse aynı `@google/genai` SDK ile Vertex AI'a geçiş kolaydır.
2. **Önerilen Ekonomik Model:** **`gemini-2.5-flash-lite`** (\$0,10/1M in, \$0,40/1M out+thinking) + `maxOutputTokens = 2048` + `thinkingBudget = 0`.
3. **Analiz Başına Tahmini Maliyet (2.500 in / 650 out / 0 thinking):**
   - Mevcut `gemini-3.5-flash-lite`: ~**\$0,00238 / işlem** (~0,095 TL @ 40 TRY/USD)
   - Önerilen `gemini-2.5-flash-lite`: ~**\$0,00051 / işlem** (~0,020 TL @ 40 TRY/USD) — **~%78,5 tasarruf**
4. **Aylık Ölçek Özeti (`gemini-2.5-flash-lite`, `1 USD = 40 TRY` parametrik):**
   - 10 kullanıcı / 50 analiz: **\$0,03** (~1,02 TL)
   - 100 kullanıcı / 500 analiz: **\$0,26** (~10,20 TL)
   - 100 kullanıcı / 1.000 AI işlemi: **\$0,51** (~20,40 TL)
   - 1.000 kullanıcı / 10.000 AI işlemi: **\$5,10** (~204,00 TL) — Functions & Firestore ücretsiz katmanında (\$0).
5. **Firebase Sunucu Hazırlığı (Repo İçi):**
   - `firebase.json`, `.firebaserc` (`anla-f9e70`), `firestore.rules`, `firestore.indexes.json`
   - `functions/` (TypeScript strict, ESLint 9 flat config, Node 22 LTS, `firebase-functions ^6.3.2`, `firebase-admin ^13.2.0`): `costGuardConfig.ts`, `gatewayErrors.ts`, `fingerprintPolicy.ts`, `requestValidator.ts`, `tokenBudget.ts`, `quotaPolicyEngine.ts`, `reservationService.ts`, `aiProvider.ts`, `analysisGatewayService.ts`, `index.ts` ve `test/gateway.unit.test.ts` + `test/firestore.rules.test.ts`.
6. **Android Gateway Hazırlığı (Mevcut AI Yolu Korundu):**
   - `app/src/main/java/com/nasrii0133/anla/gateway/GatewayModels.kt`
   - `app/src/main/java/com/nasrii0133/anla/gateway/SecureAnalysisGateway.kt`
   - `app/src/main/java/com/nasrii0133/anla/gateway/GatewayMigrationAdapter.kt`
   - `app/src/test/java/com/nasrii0133/anla/gateway/SecureAnalysisGatewayUnitTest.kt` (11 yeni JVM testi)

---

## 5. Risk Matrisi

| Risk | Olasılık | Etki | Mevcut / Planlanan Önlem |
|---|---|---|---|
| Kontrolsüz thinking token maliyeti (`$2.50/1M`) | Yüksek | Yüksek | Sunucu gateway'de `thinkingBudget=0` + `maxOutputTokens=2048` + `gemini-2.5-flash-lite` |
| Spend Cap gecikmesi (~10 dk) nedeniyle bütçe aşımı | Orta | Yüksek | Prepay bakiye (Auto-reload KAPALI) + sunucu `systemConfig/aiControl` global günlük 100 istek / 500K token + kill switch |
| İstemci DataStore temizlenerek 5 belge sınırının aşılması | Yüksek | Orta | Faz 5.4'te sunucu yetkili Firestore `userQuotas/{uid}` + `userDocumentFingerprints/{uid}` |
| Sahte belge hash'i ile kota atlatma | Orta | Orta | Sunucu normalize metin üzerinden kendi SHA-256 parmak izini hesaplar |
| Aynı belgeyi tekrar göndererek AI maliyet şişirme | Orta | Orta | Benzersiz belge kotasından bağımsız dakikalık (3/dk), günlük (20/gün) ve token (100K/gün) limitleri |
| Belirsiz timeout sonrası çift Gemini çağrısı | Orta | Orta | `OperationId` idempotency + `GatewayRetryPolicy` (`isAmbiguousTimeout` otomatik tekrar YASAK) |
| Yeni sahte hesap açma istismarı | Orta | Orta | Anonymous Auth yok; Play Integrity App Check + e-posta doğrulama + global günlük limit |
| Artifact Registry 0.5 GB aşımı | Orta | Düşük | Cloud Console Cleanup Policy (`MANUAL APPROVAL REQUIRED`) |
| Release Play Integrity canlı doğrulanmamış olması | Yüksek | Yüksek | `RELEASE PLAY INTEGRITY LIVE: NOT TESTED`; Play Console kapalı test imzalı AAB ile doğrulanmalı |
| Eski Gemini API anahtarının dış konsolda hâlâ açık kalması | Orta | Yüksek | Kullanıcı tarafından Google AI Studio/GCP'den manuel iptal (`MANUAL APPROVAL REQUIRED`) |

---

## 6. Faz 5.3 Test ve Doğrulama Sonuçları

> **Dürüstlük İlkesi:** Yalnızca Faz 5.3 kapsamında gerçekten çalıştırılan komutlar `PASS` olarak raporlanmıştır. Önceki fazların emülatör/canlı sonuçları yeni çalıştırılmış gibi sunulmamıştır.

| Test / Kontrol | Komut | Çalıştırıldı mı? | Sonuç | Test / Bulgu Sayısı | Hata | Süre | Skip / Not |
|---|---|---|---|---|---:|---:|---|
| Android JVM Unit Testleri (Tümü) | `.\gradlew.bat testDebugUnitTest --offline --no-daemon` | Evet | **PASS** | **150 / 150** (139 mevcut + 11 yeni gateway) | 0 | 131 sn (toplu Gradle) | Yeni `SecureAnalysisGatewayUnitTest` 11/11 PASS |
| Android Debug Build | `.\gradlew.bat assembleDebug --offline --no-daemon` | Evet | **PASS** | `app-debug.apk` (73,93 MB) | 0 | Toplu Gradle | 0 Kotlin uyarısı |
| Android Release Build | `.\gradlew.bat assembleRelease --offline --no-daemon` | Evet | **PASS** | `app-release-unsigned.apk` (64,74 MB) | 0 | Toplu Gradle | 0 Kotlin uyarısı |
| Android Debug Lint | `.\gradlew.bat lintDebug --offline --no-daemon` | Evet | **PASS** | 0 hata, 25 mevcut uyarı | 0 | Toplu Gradle | Yeni uyarı eklenmedi |
| Android Release Vital Lint | `.\gradlew.bat lintVitalRelease --offline --no-daemon` | Evet | **PASS** | 0 hata | 0 | Toplu Gradle | Temiz |
| Debug & Release APK Güvenlik Taraması | PowerShell DEX + Manifest taraması | Evet | **PASS** | 0 secret / 0 emulator leak | 0 | <3 sn | Release'te `DebugAppCheckProviderFactory=0`, `PlayIntegrity=1` |
| TypeScript Compile / ESLint / Unit Test | `npm install / lint / build / test` | **Hayır** | **SKIPPED** | — | — | — | `NODE/NPM NOT INSTALLED` (sistem kurulumu kullanıcı onayı gerektirir) |
| Firebase Emulator (Auth/Firestore/Functions/Rules) | `firebase emulators:exec ...` | **Hayır** | **SKIPPED** | — | — | — | `EMULATOR NOT AVAILABLE` (`node`, `npm`, `firebase` CLI kurulu değil; Java 21.0.8 JBR mevcut) |
| Android Offline Instrumentation / Compose | `connectedDebugAndroidTest` | **Hayır** | **SKIPPED** | Önceki Faz 5.2 referansı: 64/64 PASS | — | — | Faz 5.3'te UI/ViewModel/Room/OCR/RAG/TTS/PDF koduna dokunulmadı; saf Kotlin gateway JVM testleriyle doğrulandı |
| Canlı Ücretli Gemini / `countTokens` Testi | — | **Hayır** | **SKIPPED** | — | — | — | `LIVE COST MEASUREMENT REQUIRES USER APPROVAL` (Faz 5.3 kuralı gereği yasak) |
| Release Play Integrity Canlı Testi | — | **Hayır** | **NOT TESTED** | — | — | — | `RELEASE PLAY INTEGRITY LIVE: NOT TESTED` |

---

## 7. Kullanıcı Onayı Gerektiren İşlemler ve Sonraki Faz (Faz 5.4) Ön Koşulları

### `MANUAL APPROVAL REQUIRED` İşlemleri
1. Yerel makineye **Node.js 22 LTS** ve **Firebase CLI** kurulumu (yerel `functions` test ve emulator doğrulaması için — \$0).
2. Google AI Studio / Google Cloud Console'dan eski doğrudan **Gemini API anahtarının manuel iptali**.
3. Firebase Console ve Google Cloud Console'da **Spark/Blaze durumu, Billing hesabı, Free Trial uygunluğu** kontrolü.
4. Onay verilirse: **Spark → Blaze yükseltme**, **Billing Bütçe Bildirimleri**, ayrı **Firebase AI Logic Spend Cap** + **Cloud Functions Spend Cap**, **Artifact Registry Cleanup Policy** ve **Auto-reload KAPALI Prepay bakiye** kurulumu.
5. Onay verilirse: Firestore veritabanı (`europe-west1`), `firestore.rules`, `firestore.indexes.json` ve Cloud Functions deploy'u.
6. Onay verilirse: `gemini-2.5-flash-lite` ile kontrollü 5 sentetik belge canlı kalite ve `usageMetadata` ölçümü.

### Faz 5.4 Kararı
- **Karar:** **`CONDITIONAL READY`**
- **Gerekçe:** Android mimarisi, `SecureAnalysisGateway` soyutlaması (150/150 JVM PASS, Debug/Release/Lint temiz), Firestore veri modeli, Security Rules, Cloud Functions 2nd Gen TypeScript kaynak kodu, maliyet analizi ve manuel konsol rehberleri eksiksiz hazırdır. Faz 5.4'e (yerel emulator çalıştırma + onaylı Blaze sunucu entegrasyonu) geçmeden önce yalnızca kullanıcı onayıyla: (a) yerel Node.js 22 LTS + Firebase CLI kurulumu ile `functions` build/lint/unit/emulator rules testlerinin canlı çalıştırılması ve (b) Blaze + Billing + Spend Cap + Prepay konsol onaylarının verilmesi gerekmektedir.
