# ANLA — FAZ 6: Google Play Billing, Sunucu Satın Alma Doğrulaması, RTDN ve Production Hazırlık Dokümanı

- **Tarih:** 30 Aralık 2026
- **Proje:** ANLA Android (`com.nasrii0133.anla`) | **Firebase:** `anla-f9e70` (`europe-west1`)
- **Branch:** `feat/ai-analysis`
- **GATE 12 Durumu:** `CONDITIONAL PASS / PENDING PHYSICAL VALIDATION` (yalnız fiziksel cihaz Japonca kamera OCR doğrulaması bekliyor; Google Auth, Play Integrity, belge-merkezli kota, tema/UI ve AI güvenlik sınırları doğrulandı).
- **FAZ 6 Durumu:** **YEREL İMPLEMENTASYON VE OTOMATİK/EMÜLATÖR DOĞRULAMASI TAMAMLANDI** (`PRODUCTION DEPLOY & REAL PLAY SANDBOX TEST AWAITING USER APPROVAL`).

---

## 1. Resmî Ürün Kimlikleri, Fiyat Referansları ve PLUS Kota Kararı

| Plan | Ürün Kimliği | Hedef Referans Fiyat | Resmî Belge Kotası | Hesap Gereksinimi | Kaynak |
|---|---|---|---|---|---|
| **FREE** | — | `0 TL` | Toplam **5 benzersiz belge** (belge-merkezli tarama + belge başına 1'er bağımsız özellik hakkı) | Hayır (misafir destekli) | `SubscriptionModels.kt`, `quotaPolicyEngine.ts` |
| **PLUS** | `anla_plus` | `39,99 TL/ay` *(yalnız referans; canlı UI fiyatı Play `ProductDetails`'ten okunur)* | Aylık **100 benzersiz belge** (`cycleId` fatura dönemi bazlı) | Evet (Google / E-posta) | `SubscriptionModels.kt`, `costGuardConfig.ts`, `ANLA_Faz_5_1` |
| **PRO** | `anla_pro` | `79,99 TL/ay` *(yalnız referans; canlı UI fiyatı Play `ProductDetails`'ten okunur)* | Sayısal belge sınırı yok; ayrı teknik adil kullanım (`1` eşzamanlı, `5`/dk, `150`/gün) | Evet (Google / E-posta) | `SubscriptionModels.kt`, `quotaPolicyEngine.ts` |

> **PLUS 50 vs. 100 Tutarsızlığı Çözümü:** Repository içindeki tüm kaynak kod (`SubscriptionModels.kt`, `QuotaPolicyEvaluator.kt`, `EntitlementQuotaUiState.kt`, `functions/src/config/costGuardConfig.ts`) ve Faz 5.1 onay raporu (`ANLA_Faz_5_1_Uyelik_Modelleri_ve_Kota_Politikasi_Raporu.md`) eksiksiz biçimde **`100` benzersiz belge/ay** değerini kullanmaktadır; repo içinde `50 belge/ay` kaydı bulunmamaktadır. Bu nedenle yetkili teknik değer `100` olarak korunmuş ve `costGuardConfig.ts` üzerinden yapılandırılabilir tutulmuştur.

---

## 2. Seçilen Bağımlılıklar ve Uyumluluk

- **Android Google Play Billing Library:** `com.android.billingclient:billing-ktx:8.0.0` (`gradle/libs.versions.toml` → `billingKtx = "8.0.0"`).
  - **Seçim Gerekçesi:** Google Play Billing Library 8+ gereksinimini (`PendingPurchasesParams`, `QueryProductDetailsResult`, `enableAutoServiceReconnection`, `SubscriptionUpdateParams.ReplacementMode`) karşılar; aynı zamanda Maven POM doğrulamasında `kotlin-stdlib:1.4.0` kullandığından ANLA'nın mevcut `Kotlin 2.0.21` / `AGP 8.13.2` / `compileSdk 36` / `minSdk 24` mimarisiyle %100 uyumludur (`billing-ktx 8.1.0+` ve `9.x` `kotlin-stdlib 2.2.10/2.3.0` gerektirerek Kotlin 2.0.21 ile metadata uyumsuzluğu oluşturur).

---

## 3. Uçtan Uca Güvenlik ve Entitlement Mimarisi

```text
Android (PremiumPlanScreen / ProfileScreen / AnlaAppViewModel)
  └── SubscriptionPurchaseCoordinator
        ├── GooglePlayBillingClientGateway (BillingClient 8.0.0)
        │     ├── queryProductDetailsAsync (anla_plus, anla_pro)
        │     ├── launchBillingFlow (obfuscatedAccountId = SHA-256(salt+uid), upgrade/downgrade)
        │     ├── queryPurchasesAsync (geri yükleme / process death kurtarma)
        │     └── ASLA tek başına acknowledge veya yetki vermez!
        └── SecureAnalysisGateway.verifyGooglePlayPurchase(...)
              └── FirebaseFunctionsSecureAnalysisGateway -> verifyGooglePlayPurchaseGateway (europe-west1)
                    ├── Auth + App Check enforcement + yasaklı yetki alanı reddi
                    ├── GooglePlayDeveloperApiClient (androidpublisher v3 subscriptionsv2.get)
                    │     [Üretimde ANLA_ENABLE_PLAY_BILLING_API=true olmadan FAIL-CLOSED]
                    ├── Atomik Firestore Transaction:
                    │     ├── purchaseTokens/{sha256(token)} çapraz hesap replay koruması (403)
                    │     ├── userEntitlements/{uid} (SERVER_VERIFIED, revision++, validUntilMs)
                    │     ├── userQuotas/{uid} (FREE consumedUniqueDocuments ASLA sıfırlanmaz!)
                    │     └── userOperations/{operationId} idempotency
                    └── Sunucu taraflı acknowledgeSubscription (double-ack korumalı)

Google Play RTDN (Cloud Pub/Sub) -> PlayRtdnProcessor
  ├── Base64 DeveloperNotification doğrulaması + packageName/productId filtresi
  ├── subscriptionEvents/{messageId} duplicate teslimat engeli
  ├── eventTimeMillis out-of-order koruması (REVOKED=12 her zaman işlenir)
  ├── Bildirime tek başına güvenmez -> Play Developer API v3 re-query
  └── Atomik userEntitlements/{uid} + userQuotas/{uid} güncellemesi (FREE kullanım korunur)
```

### Güvenlik Garantileri
1. **Ham `purchaseToken` Sıfır Sızıntı:** Ne Android log/toString çıktısında ne Cloud Logging'de ne Firestore'da ham `purchaseToken` saklanır veya yazdırılır; yalnızca `SHA-256(purchaseToken)` (`purchaseTokens/{tokenHash}`) ve loglarda ilk 12 karakter (`tokenHashPrefix`) kullanılır.
2. **Firestore Kuralları (`firestore.rules`):** `purchaseTokens/{tokenHash}` ve `subscriptionEvents/{eventId}` koleksiyonları tüm istemcilere `allow read, write: if false;` ile tamamen kapalıdır (`18/18` emulator kural testi PASS).
3. **En Az Yetki İlkesi:** `verifyGooglePlayPurchaseGateway` yalnızca `CALLABLE_OPTIONS` kullanır; `GEMINI_API_KEY` sırrına erişmez (sır yalnız `analyzeDocumentGateway`'e bağlıdır).
4. **Mevcut FREE Kullanıcı Geçişi:** `buildUpdatedQuotaPreservingFreeUsage` mevcut `consumedUniqueDocuments` (örn. `2/5` veya `4/5`) değerini PLUS/PRO yükseltmesinde ve abonelik bitişi/iptali sonrası FREE'ye dönüşte eksiksiz korur; hiçbir belge veya hak silinmez/sıfırlanmaz.

---

## 4. Üretim Deploy, Play Console ve Sandbox Test Gereksinimleri (HENÜZ ÇALIŞTIRILMADI)

Aşağıdaki işlemler kullanıcı onayı ve dış konsol yetkisi gerektirdiğinden **otomatik olarak uygulanmamıştır**:

1. **Google Play Console Ürün Kurulumu (`MANUAL APPROVAL REQUIRED`):**
   - `anla_plus` (Base plan aylık, hedef referans `39,99 TL/ay`) ve `anla_pro` (Base plan aylık, hedef referans `79,99 TL/ay`) abonelik ürünlerinin Play Console → Monetize → Subscriptions altında oluşturulması.
   - License Tester hesaplarının tanımlanması.
2. **Google Play Developer API & Service Account Yetkilendirmesi (`MANUAL APPROVAL REQUIRED`):**
   - `androidpublisher.googleapis.com` API'sinin etkinleştirilmesi ve Cloud Functions servis hesabına Play Console → Users and permissions üzerinden yalnız abonelik okuma/onaylama (*View financial data / Manage orders & subscriptions*) yetkisinin verilmesi.
3. **Cloud Pub/Sub RTDN Altyapısı (`MANUAL APPROVAL REQUIRED`):**
   - `anla-play-rtdn` Pub/Sub topic oluşturulması, `google-play-developer-notifications@system.gserviceaccount.com` hesabına `roles/pubsub.publisher` verilmesi, Play Console → Monetization setup → Real-time developer notifications bağlantısı ve onay sonrası `onMessagePublished` Cloud Function deploy'u.
4. **Backend & Rules Deploy (`MANUAL APPROVAL REQUIRED`):**
   - `firebase.cmd deploy --only firestore:rules --project anla-f9e70`
   - `ANLA_ENABLE_PLAY_BILLING_API=true` ortam yapılandırması ile `firebase.cmd deploy --only functions:verifyGooglePlayPurchaseGateway,functions:getQuotaStatusGateway,functions:registerDocumentScanGateway,functions:consumeDocumentFeatureGateway,functions:analyzeDocumentGateway --project anla-f9e70`
5. **Gerçek Play Sandbox Testi (`NOT_RUN — REQUIRES PLAY CONSOLE PRODUCTS & LICENSE TESTER`):**
   - Yeni sürüm (`versionCode = 10` / `1.1.0`) imzalı AAB yalnızca yukarıdaki adımlar onaylandığında üretilip Closed/Internal Testing üzerinden gerçek lisans test kartıyla doğrulanmalıdır.

---

## 5. FAZ 7 ve FAZ 8–12 Kalan Kapsam Sınırı

- **FAZ 7 (Üyelik UX & Abonelik Deneyimi — Henüz Başlanmadı):** Zengin plan karşılaştırma tablosu, yenileme/son geçerlilik tarihi takvimi, grace period / account hold / paused eylem banner'ları, Play In-App Messaging entegrasyonu, yükseltme/düşürme onay diyaloğu ve abonelik geçmişi özeti.
- **FAZ 8–12 (Yayın Öncesi Kapanış ve Canlı Açılış):**
  - **Faz 5.7 / KVKK Kapanışı:** Canlı `privacy-policy.html` & Play Console Data Safety güncellemesi, hukukçu incelemesi, hesap silmede sunucu Firestore kayıtlarının otomatik temizliği/anonimleştirilmesi.
  - **Faz 5.8 / Operasyonel Sertleştirme:** Release R8/ProGuard minification + keep doğrulaması, Crashlytics & Cloud Monitoring alarmları, `firebase-admin@14.x` geçişi.
  - **Play Console Üretim Erişimi & Aşamalı Açılış:** Üretim erişimi başvurusu (kullanıcı yürütüyor) → Onay → Kontrollü AI aktivasyonu (`aiEnabled=true`, `internalTestOnly=false` açık onayla) → Production release gönderimi → Kademeli (staged) public rollout.
