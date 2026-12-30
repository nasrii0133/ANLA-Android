# ANLA — FAZ 6: Google Play Billing Gerçek Entegrasyon, Sunucu Doğrulaması, RTDN ve Sandbox Test Hazırlık Dokümanı

- **Tarih:** 30 Aralık 2026
- **Proje:** ANLA Android (`com.nasrii0133.anla`) | **Firebase / GCP:** `anla-f9e70` (Project Number: `466400795086`, Bölge: `europe-west1`)
- **Branch:** `feat/ai-analysis`
- **V10 Sürümü:** `versionCode = 10` / `versionName = "1.0.9"` (V9 `anla-closed-test-v9-unsigned.aab` dokunulmadan korunmuştur)
- **Durum Ayrımı:**
  - `IMPLEMENTATION PASS` (Android BillingClient 8.0.0, sunucu doğrulaması, `androidpublisher` OAuth scope, `linkedPurchaseToken` yükseltme/düşürme atomik geçişi, `handlePlayRtdnPubSub` Pub/Sub tetikleyicisi, Firestore kuralları, otomatik/emülatör testleri, V10 unsigned release AAB)
  - `PLAY CONSOLE CONFIGURATION PENDING` (Play Console ürünleri `anla_plus`/`anla_pro`, base planlar, Türkiye `TRY` fiyatları, License Testers, servis hesabı Play Console yetkisi ve RTDN Pub/Sub bağlantısı manuel konsol adımları gerektirir)
  - `BACKEND DEPLOY PENDING` (Kullanıcı onayı olmadan production Functions deploy, Firestore Rules deploy, `androidpublisher.googleapis.com` etkinleştirme ve canlı `anla-play-rtdn` Pub/Sub topic oluşturma yapılmamıştır)
  - `REAL SANDBOX PURCHASE PENDING` (Play Console ürünleri, License Tester, backend deploy ve imzalı V10 Closed/Internal Testing dağıtımı tamamlandıktan sonra fiziksel cihazda yürütülecektir)
  - `PHYSICAL DEVICE VERIFICATION PENDING` (Gerçek cihazda sandbox satın alma ve V9/V10 Japonca kamera OCR doğrulaması henüz yapılmamıştır)

---

## 1. Resmî Ürün Kimlikleri, Fiyatlar ve Kota Politikası

| Plan | Product ID | Resmî Fiyat (Türkiye) | Belge Kotası | Özellik Hakları | Hesap Gereksinimi |
|---|---|---|---|---|---|
| **FREE** | — | `0 TL` | Toplam **5 benzersiz belge** (belge-merkezli) | Belge başına bağımsız hak (`1` temel analiz, `1` RAG, `1` karşılaştırma; aynı belge tekrar kota düşmez) | Hayır (misafir destekli) |
| **PLUS** | `anla_plus` | **`39,99 TL/ay`** *(canlı UI Play `ProductDetails`'ten okunur)* | Aylık **100 benzersiz belge** (`cycleId` fatura dönemi bazlı) | Belge-merkezli haklar korunur; FREE geçmişi sıfırlanmaz | Evet (Google / E-posta) |
| **PRO** | `anla_pro` | **`79,99 TL/ay`** *(canlı UI Play `ProductDetails`'ten okunur)* | **Sınırsız belge** (teknik adil kullanım: `1` eşzamanlı, `5`/dk, `150`/gün) | Belge-merkezli haklar korunur; FREE geçmişi sıfırlanmaz | Evet (Google / E-posta) |

- **Otomatik Yenileme:** Her iki abonelik (`anla_plus`, `anla_pro`) aylık otomatik yenilenebilir (`Auto-renewing`, period `P1M`) base plan olarak yapılandırılır.
- **Tutarlılık:** Repository içindeki tüm Android (`SubscriptionModels.kt`, `QuotaPolicyEvaluator.kt`, `EntitlementQuotaUiState.kt`, `QuotaEntitlementCoordinator.kt`) ve sunucu (`functions/src/config/costGuardConfig.ts`, `functions/src/quota/quotaPolicyEngine.ts`) kaynak kodları ile Faz 5.1/6 roadmap belgeleri %100 uyumludur.

---

## 2. Canlı Firebase / GCP Salt-Okunur Denetim Bulguları (`anla-f9e70` / `466400795086`)

| Bileşen | Canlı Durum (Salt-Okunur Doğrulandı) | Üretim Sandbox Öncesi Gereksinim |
|---|---|---|
| Canlı Cloud Functions v2 (`europe-west1`, `512 MiB`, `nodejs22`) | 4 fonksiyon `ACTIVE`: `analyzeDocumentGateway`, `consumeDocumentFeatureGateway`, `getQuotaStatusGateway`, `registerDocumentScanGateway` | Onay sonrası `verifyGooglePlayPurchaseGateway` + `handlePlayRtdnPubSub` + güncel mevcut 4 fonksiyon deploy edilmeli |
| Cloud Functions Çalışma Servis Hesabı | `466400795086-compute@developer.gserviceaccount.com` (`ACTIVE`) | Play Console → Users & permissions altında yalnızca *View financial data, orders, and cancellation survey responses* ve *Manage orders and subscriptions* verilmesi (veya ayrı en-az-yetkili billing SA atanması) |
| `androidpublisher.googleapis.com` | **`DISABLED`** | Onay ile GCP üzerinde etkinleştirilmeli |
| `pubsub.googleapis.com` | **`ENABLED`** | Hazır |
| `cloudfunctions.googleapis.com` / `firestore.googleapis.com` / `playintegrity.googleapis.com` | **`ENABLED`** | Hazır |
| Canlı Cloud Pub/Sub Topic'leri | **`[]` (0 topic)** | Onay ile `anla-play-rtdn` oluşturulup `google-play-developer-notifications@system.gserviceaccount.com` hesabına `roles/pubsub.publisher` verilmesi |
| Canlı `systemConfig/aiControl` | `aiEnabled=false`, `internalTestOnly=true`, `freeAnalysisEnabled=false`, `premiumAnalysisEnabled=false`, `maintenanceMode=false`, `allowedTestUids.count=1` | Değiştirilmedi; AI kapalı, canlı Gemini çağrısı `0` |

---

## 3. Uçtan Uca Teknik Mimari ve Sertleştirmeler

### 3.1 Android İstemci (`BillingClient 8.0.0`)
- **`com.android.billingclient:billing-ktx:8.0.0`:** Kotlin `2.0.21` / AGP `8.13.2` / `compileSdk 36` ile doğrulanmış uyumlu sürüm.
- **`GooglePlayBillingClientGateway`:** `queryProductDetailsAsync` (`anla_plus`, `anla_pro`), Play'den gerçek yerelleştirilmiş fiyat okuma, ürünler Play'de yoksa dürüst hata gösterimi (sahte satın alma akışı yok), `launchBillingFlow` (`obfuscatedAccountId = SHA-256(salt + uid)`, `SubscriptionUpdateParams` upgrade/downgrade desteği), `queryPurchasesAsync` ile geri yükleme / process death kurtarma. İstemci tek başına `acknowledgePurchase` çağırmaz ve `PLUS`/`PRO` yetkisi vermez.
- **`SubscriptionPurchaseCoordinator` & `AnlaAppViewModel`:**
  - `onActivityResumed()` tetiklendiğinde giriş yapmış kullanıcı için `syncPurchasesIfStale(minIntervalMs = 30_000L)` ile bekleyen satın almalar / Play abonelik ekranı dönüşü / process death sonrası otomatik ve hız-sınırlı sunucu doğrulaması yapılır (hesap değişiminde sayaç sıfırlanır).
  - `QuotaEntitlementCoordinator.registerDocumentScan()` dönüş değerleri `PLUS` (`100 - plusCycleUsedDocuments`) ve `PRO` (`Int.MAX_VALUE`) için doğru kalan belge sayısını döner.

### 3.2 Sunucu Doğrulaması, Google Play Developer API ve RTDN
- **`GooglePlayDeveloperApiClient` (`functions/src/billing/googlePlayDeveloperApiClient.ts`):**
  - `google-auth-library` (`^10.0.0`) ile açık **`https://www.googleapis.com/auth/androidpublisher`** OAuth scope'u üzerinden `purchases.subscriptionsv2.get` ve `purchases.subscriptions.acknowledge` çağırır (default ADC token scope eksikliğini önler).
  - Üretimde `ANLA_ENABLE_PLAY_BILLING_API=true` olmadan fail-closed (`UnconfiguredPlaySubscriptionsApiClient`) çalışır.
- **`verifyGooglePlayPurchaseGateway` (`functions/src/billing/purchaseVerificationService.ts`):**
  - Firebase Auth + App Check zorunlu; yasaklı istemci yetki alanları reddedilir; paket adı (`com.nasrii0133.anla`) ve ürün ID allowlist (`anla_plus`, `anla_pro`) kontrol edilir.
  - Ham `purchaseToken` asla loglanmaz veya Firestore'a yazılmaz; yalnızca `SHA-256(purchaseToken)` (`purchaseTokens/{tokenHash}`) saklanır.
  - **Atomik `linkedPurchaseToken` Yükseltme/Düşürme Koruması:** `PLUS → PRO` yükseltmesinde eski `linkedPurchaseToken` atomik transaction içinde doğrulanır; başka UID'ye aitse `PURCHASE_TOKEN_OWNERSHIP_CONFLICT` ile reddedilir, aynı kullanıcıya aitse `EXPIRED` + `replacedByTokenHash` olarak işaretlenir.
  - Sunucu taraflı `acknowledgeSubscription` çağrılır (sandbox'ta 3 dk / production'da 3 gün içinde otomatik iptal/iadeyi önler).
  - Mevcut FREE kullanıcı geçmişi (`consumedUniqueDocuments`) yükseltme ve abonelik bitişinde asla sıfırlanmaz.
- **RTDN Pub/Sub Tetikleyicisi (`handlePlayRtdnPubSub` — `functions/src/index.ts`, `functions/src/billing/rtdnProcessor.ts`):**
  - Cloud Functions v2 `onMessagePublished` (`topic: ANLA_PLAY_RTDN_TOPIC || "anla-play-rtdn"`, `region: europe-west1`, `minInstances: 0`, `maxInstances: 5`, `concurrency: 10`, `512MiB`).
  - **En Az Yetki:** `GEMINI_API_KEY` sırrına erişmez (sır yalnız `analyzeDocumentGateway`'e bağlıdır).
  - Base64 `DeveloperNotification` doğrulaması, `subscriptionEvents/{messageId}` duplicate koruması, `eventTimeMillis` out-of-order koruması (`REVOKED=12` öncelikli), **`SUPERSEDED_TOKEN_IGNORED`** koruması (eski yükseltilmiş PLUS token'ına gelen gecikmeli `CANCELED`/`EXPIRED` bildirimi yeni PRO üyeliğini düşürmez), ve bildirim sonrası mutlaka Google Play API v3 re-query ile atomik güncelleme.
- **Firestore Kuralları (`firestore.rules`):** `purchaseTokens/{tokenHash}` ve `subscriptionEvents/{eventId}` tüm istemcilere `allow read, write: if false;` ile kapalıdır (`18/18` emulator kural testi PASS).

---

## 4. Resmî Google Play Sandbox / License Testing Koşulları (Resmî Dokümantasyon Doğrulandı)

- **Hızlandırılmış Yenileme (1 Aylık Abonelik):** Sandbox ortamında aylık abonelik her **5 dakikada** bir yenilenir; en fazla **6 kez** yenilenir ve ardından otomatik iptal edilerek sona erer.
- **Onay (Acknowledgement) Süresi:** Sandbox test satın almaları **3 dakika** içinde sunucu tarafından onaylanmazsa (üretimde 3 gün) Google Play tarafından otomatik iptal ve iade edilir — `verifyGooglePlayPurchaseGateway` içindeki sunucu taraflı `acknowledgeSubscription` bu gereksinimi doğrudan karşılar.
- **Test Kartları:** License Tester hesabına cihazda *"Test card, always approves"* (başarılı satın alma), *"Test card, always declines"* (reddedilen ödeme), *"Slow test card, approves after a few minutes"* (bekleyen satın alma / `PENDING`) seçenekleri sunulur ve gerçek ücret çekilmez.

---

## 5. Gerçek Cihaz Sandbox Satın Alma Test Planı (12 Senaryo)

> **Ön Koşul:** Play Console ürünleri (`anla_plus`, `anla_pro`) aktif, License Tester tanımlı, `androidpublisher.googleapis.com` ve `anla-play-rtdn` etkin, backend/rules deploy edilmiş ve imzalı V10 (`1.0.9`) Google Play Internal/Closed Testing üzerinden fiziksel cihaza kurulmuş olmalıdır.

| # | Senaryo | Uygulama Adımı | Beklenen Doğrulanabilir Sonuç |
|---|---|---|---|
| **1** | **FREE → PLUS** | Giriş yapılmış FREE hesapla (`anla_plus`, 39,99 TL/ay) *"Test card, always approves"* ile satın al | Play Billing akışı başarılı → `verifyGooglePlayPurchaseGateway` çağrılır → sunucu `subscriptionsv2.get` + `acknowledgeSubscription` yürütür → `userEntitlements/{uid}.plan=PLUS`, `source=SERVER_VERIFIED`, UI `100` aylık kota gösterir, 3 dk sonra otomatik iade olmaz |
| **2** | **PLUS → PRO** | Aktif PLUS hesapta `anla_pro` (79,99 TL/ay) yükseltmesini başlat | `SubscriptionUpdateParams` + `linkedPurchaseToken` ile geçiş yapılır → eski PLUS token `replacedByTokenHash` ile işaretlenir → `plan=PRO`, sınırsız belge + fair-use görünür; eski PLUS token'ına gelen RTDN `SUPERSEDED_TOKEN_IGNORED` ile PRO'yu düşürmez |
| **3** | **Satın alma iptali** | Ödeme ekranında geri tuşuna bas / iptal et (veya Play Aboneliklerim ekranından iptal et) | Ödeme sheet iptalinde `USER_CANCELED` güvenli mesajı, yetki değişmez; aktif abonelik iptalinde dönem sonuna kadar erişim korunur (`autoRenewEnabled=false`), süre bitiminde FREE'ye döner |
| **4** | **Satın alımı geri yükleme** | Uygulama önbelleğini temizle veya yeni cihazda aynı hesapla `Satın Alımları Geri Yükle`ye bas | `queryPurchasesAsync` aktif Play satın almasını bulur → `verifyGooglePlayPurchaseGateway` doğrular → mevcut PLUS/PRO üyeliği geri yüklenir |
| **5** | **Uygulamayı kapatıp açma** | Uygulamayı Force Stop yap ve yeniden aç | `getQuotaStatusGateway` + `syncPurchasesIfStale()` sunucudan doğrulanmış PLUS/PRO durumunu korur; FREE'ye düşüş veya yanlış sayaç olmaz |
| **6** | **Çıkış yapıp tekrar giriş yapma** | Profilden çıkış yap (misafir FREE görünümünü doğrula), aynı hesapla tekrar giriş yap | Çıkışta istemci önbelleği temizlenir; tekrar girişte sunucudan aynı PLUS/PRO üyeliği ve kullanım geçmişi geri gelir |
| **7** | **Abonelik süresi dolması** | Sandbox hızlandırılmış 6 yenileme (~30 dk) bitimini bekle | RTDN `EXPIRED` / re-query sonrası `userEntitlements/{uid}` → `FREE`; önceki FREE `consumedUniqueDocuments` (örn. `2/5`) eksiksiz korunur, sıfırlanmaz |
| **8** | **Başka ANLA hesabında aynı satın alımı kullanma denemesi** | Aynı Play hesabının kurulu olduğu cihazda farklı ANLA UID'si ile giriş yapıp `Geri Yükle`ye bas | `purchaseTokens/{tokenHash}` çapraz hesap çakışmasını yakalar → HTTP 403 / `PURCHASE_TOKEN_OWNERSHIP_CONFLICT` reddi → 2. ANLA hesabı FREE kalır |
| **9** | **Sunucu doğrulama başarısızlığı** | Uçak modu / ağ kesintisi veya `Test card, always declines` ile dene | İstemci tek başına PLUS/PRO yetkisi vermez (fail-closed); anlamlı Türkçe hata ve yeniden deneme akışı gösterilir; ağ geri gelince `onActivityResumed` / `Geri Yükle` ile senkronize olur |
| **10** | **Satın alma sonrası belge kotası güncellemesi** | PLUS'a geçtikten sonra yeni belge tara (`registerDocumentScanGateway`) ve aynı belgeyi tekrar tara | Yeni belge `1/100` (`99` kalan) düşer; aynı belgenin tekrarı ve belge içi özellik hakları ek kota düşmez |
| **11** | **PRO adil kullanım politikası** | PRO üyelikte belge tarama ve ardışık istek sınır davranışını doğrula | Sayısal aylık belge sınırı uygulanmaz (`Sınırsız`); sunucu tarafında `1` eşzamanlı, `5`/dk ve `150`/gün teknik fair-use sınırları aktif kalır |
| **12** | **RTDN ile abonelik değişikliği senkronizasyonu** | Play Store Aboneliklerim'den iptal/yenileme/pause tetikle ve `handlePlayRtdnPubSub` Cloud Logging + Firestore kaydını kontrol et | `subscriptionEvents/{messageId}` kaydedilir → Play API v3 re-query yapılır → `userEntitlements/{uid}` ve uygulama içi durum uygulama kapalıyken bile güncel kalır |

---

## 6. V10 Unsigned Release AAB Bilgileri ve İmzalama Komutu

- **Sürüm:** `versionCode = 10` | `versionName = "1.0.9"` | `applicationId = com.nasrii0133.anla`
- **Dosya Yolu:** `C:\Users\Public\Documents\AndroidProjects\ANLA\app\release\anla-closed-test-v10-unsigned.aab`
- **Boyut:** `43.498.221` byte
- **SHA-256:** `117C237C61D663A340EE761161997F01B5F01B3CA0C96A7FB4E2CD956EB84F38`
- **Güvenlik Denetimi:** `BundleConfig.pb=True`, `debuggable=False`, `PlayIntegrityAppCheckProviderFactory=2`, `DebugAppCheckProviderFactory=0`, `GooglePlayBillingClientGateway=28`, `SubscriptionPurchaseCoordinator=41`, `verifyGooglePlayPurchaseGateway=1`, `JapaneseTextRecognizerOptions=2`, `MLKIT_OCR_ASSETS_COUNT=5`, `LEGACY_FIREBASE_AI=0`, `DIRECT_GEMINI_ENDPOINT=0`, `RAW_API_KEY_PREFIX=0`.
- **V9 Korundu:** `app/release/anla-closed-test-v9-unsigned.aab` (`43.250.157` byte, SHA-256 `65633FC60554FB68D9D4374BCA8DB716DF915EE5C610CC5052A28D45323B6A70`) değiştirilmedi.
- **Doğrulanmış Otomatik/Emülatör Testleri:** Android Debug JVM `225/225`, Android Release JVM `225/225`, Android 36 Emülatör Enstrümantasyon `26/26` (`JapaneseMultiScriptOcrInstrumentedTest 4/4`, `ThemeAndQuotaConsistencyUiInstrumentedTest 8/8`, `AuthAndProfileUiInstrumentedTest 6/6`, `EntitlementQuotaUiInstrumentedTest 8/8`), Functions Birim `36/36`, Firebase Local Emulator Suite `28/28` (`18/18` Firestore Rules + `10/10` Integration), Secret & Legacy AI Taraması `124/0` + `98/0`.

**Mevcut `key0` Keystore ile Yerel PowerShell İmzalama Komutu (yalnız kullanıcı terminalinde parola interaktif girilerek):**

```powershell
Copy-Item "C:\Users\Public\Documents\AndroidProjects\ANLA\app\release\anla-closed-test-v10-unsigned.aab" "C:\Users\Public\Documents\AndroidProjects\ANLA\app\release\anla-closed-test-v10-signed.aab"
& "C:\Program Files\Android\Android Studio\jbr\bin\jarsigner.exe" -verbose -sigalg SHA256withRSA -digestalg SHA-256 -keystore "C:\Users\Public\ANLA-KEYS\anla-release.jks" "C:\Users\Public\Documents\AndroidProjects\ANLA\app\release\anla-closed-test-v10-signed.aab" key0
```

---

## 7. Kullanıcı Onayı Bekleyen Üretim & Play Console Adımları (Kısa Kontrol Listesi)

1. **Google Play Console (Manuel):**
   - *Monetize → Subscriptions*: `anla_plus` (Aylık otomatik yenilenebilir base plan, Türkiye `39,99 TL`) ve `anla_pro` (Aylık otomatik yenilenebilir base plan, Türkiye `79,99 TL`) ürünlerini oluşturup etkinleştirin.
   - *Setup → License testing*: Test Google hesaplarını License Tester listesine ekleyin (`RESPOND_NORMALLY`).
   - *Users and permissions*: Cloud Functions çalışma hesabını (`466400795086-compute@developer.gserviceaccount.com` veya onaylayacağınız özel billing SA'yı) davet edip ANLA uygulaması için yalnızca *View financial data, orders, and cancellation survey responses* + *Manage orders and subscriptions* yetkilerini verin.
   - *Monetization setup → Real-time developer notifications*: Topic adı `projects/anla-f9e70/topics/anla-play-rtdn` olarak bağlayın (topic onay sonrası oluşturulduğunda).
2. **GCP / Firebase Canlı Aktivasyon (Açık Kullanıcı Onayı Gerektirir — Henüz Çalıştırılmadı):**
   - `androidpublisher.googleapis.com` API etkinleştirme (`anla-f9e70`).
   - `anla-play-rtdn` Cloud Pub/Sub topic oluşturma + `google-play-developer-notifications@system.gserviceaccount.com` için `roles/pubsub.publisher` ekleme.
   - `firebase deploy --only firestore:rules --project anla-f9e70`.
   - `ANLA_ENABLE_PLAY_BILLING_API=true` yapılandırmasıyla `verifyGooglePlayPurchaseGateway`, `handlePlayRtdnPubSub` ve mevcut 4 Cloud Function'ın `europe-west1` production deploy'u.
3. **İmzalı V10 Yüklemesi & Sandbox Testi:**
   - V10 AAB'yi `key0` ile imzalayıp Play Console Internal/Closed Testing kanalına yükleyin, ardından Bölüm 5'teki 12 senaryoyu fiziksel cihazda doğrulayın.
