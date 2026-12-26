# ANLA — Faz 5.6 / GATE 3–5 Canlı Yapılandırma Doğrulama Raporu (Güncel)

- **Tarih:** 25 Aralık 2026
- **Proje:** ANLA Android (`com.nasrii0133.anla`)
- **Firebase Project ID:** `anla-f9e70` (Project Number: `466400795086`)
- **Branch:** `feat/ai-analysis` | **Son Commit:** `a3b6513255766a99abc2c5c910c3239e1b1c145d`
- **Doğrulama Türü:** Salt Okunur Canlı Firebase CLI Denetimi + Onaylı Yerel Üretim Güvenlik Sertleştirmesi (Deploy YAPILMADI)
- **GATE 3–5 Sonucu:** **`PARTIAL (GATE 6 ONAYINA HAZIR)`**
*(CLI ile erişilebilen tüm canlı proje/uygulama/Firestore kaynakları ve yerel testler %100 **BAĞIMSIZ DOĞRULANDI (PASS)**; yalnızca Firebase CLI'ın desteklemediği Billing/25 TRY Bütçe/2×25 TRY Spend Cap ayarları kullanıcı konsol beyanına dayalıdır.)*

---

## 1. Bağımsız Doğrulanan vs. Kullanıcı Beyanına Dayanan Canlı Durum

| Kontrol Alanı | Doğrulama Durumu | Canlı / Gerçek Kanıt |
|---|---|---|
| Firebase CLI Oturumu | **BAĞIMSIZ DOĞRULANDI (PASS)** | `firebase 16.0.1` → `Logged in as na***@gmail.com` |
| Firebase Projesi (`anla-f9e70`) | **BAĞIMSIZ DOĞRULANDI (PASS)** | `projectId: "anla-f9e70"`, `projectNumber: "466400795086"`, `displayName: "ANLA"`, `state: "ACTIVE"` |
| Android Uygulama Kaydı | **BAĞIMSIZ DOĞRULANDI (PASS)** | `ANLA Android` (`1:466400795086:android:0c2ec55ad9124d7767339f`, `ANDROID`) |
| Firestore `(default)` DB | **BAĞIMSIZ DOĞRULANDI (PASS)** | `projects/anla-f9e70/databases/(default)`, `Type: FIRESTORE_NATIVE`, `Edition: STANDARD`, `Location: europe-west1`, `Create Time: 2026-12-25T18:13:16Z` |
| Firestore PITR & Yedeklemeler | **BAĞIMSIZ DOĞRULANDI (PASS)** | `POINT_IN_TIME_RECOVERY_DISABLED`, `No backup schedules for database (default) found.` (sıfır yedekleme maliyeti) |
| Firestore Canlı İndeksler | **BAĞIMSIZ DOĞRULANDI (PASS)** | `{"indexes": [], "fieldOverrides": []}` (GATE 6 öncesi temiz durum) |
| Canlı Cloud Functions | **BAĞIMSIZ DOĞRULANDI (BEKLENEN)** | `functions:list` → Henüz deploy edilmiş fonksiyon yok / Cloud Functions API henüz etkinleştirilmemiş (GATE 6 öncesi beklenen durum) |
| Blaze Planı, 25 TRY Bütçe, 2×25 TRY Spend Cap, Başlangıç Rules (`allow read, write: if false`) | **KULLANICI BEYANI (`USER-CONFIRMED`)** | Firebase CLI bu Billing/Spend Cap ayarlarını okuyan salt okunur uç nokta sunmadığından (`gcloud` kurulu değil) konsol beyanı esas alınmıştır |

---

## 2. Uygulanan Yerel Üretim Güvenlik Düzeltmeleri (Onaylı)

1. **`functions/src/index.ts`:**
   - `DEFAULT_COST_GUARD_CONFIG` yerine **`CLOSED_TEST_PRODUCTION_CONFIG`** bağlandı:
     - `region = "europe-west1"` (canlı Firestore `(default)` konumuyla birebir eşleşir)
     - `minInstances = 0`, `maxInstances = 5`, `concurrency = 10`, `timeoutSeconds = 60`, `memory = "512MiB"`, `cpu = 1`
     - Üretimde (`anla-f9e70`) **`failClosedOnMissingConfig = true`** (eksik/bozuk `systemConfig/aiControl` durumunda 0 AI çağrısı)
   - App Check doğrulaması `Boolean(request.app) || IS_SAFE_LOCAL_DEMO_EMULATOR` olarak sıkılaştırıldı (`enforceAppCheck: true` üretimde tavizsiz korunur).
   - Canlı Gemini sağlayıcısı `DisabledLiveGeminiProvider` / `PendingApprovalLiveProvider` ile kapalı kalmaya devam eder.
2. **`functions/test/emulator.integration.test.ts`:**
   - `Concurrency 1-2` ve `Concurrency 3-4` testlerindeki zamanlamaya dayalı 2,2 sn gecikme yerine deterministik Promise bariyeri uygulanarak kırılganlık (flakiness) tamamen giderildi.

---

## 3. Spend Cap Kapsamı ve Kalan Maliyet / Güvenlik Riskleri

- **Spend Cap Kapsamında:** Gemini Developer API (AI Logic) Spend Cap (25 TRY) + Cloud Run Functions Spend Cap (25 TRY).
- **Spend Cap KAPSAMI DIŞINDA:** Cloud Firestore, Artifact Registry (`>0,5 GB`), Cloud Build (`>2.500 dk/ay`), Secret Manager (`>6 sürüm / >10K erişim`), Cloud Logging (`>50 GiB`), Firebase Auth (`>50K MAU`), Network Egress.
- **Garantili 50 TRY Tavan Yoktur:** Spend Cap'ler ~10 dk telemetri gecikmesine sahip soft circuit-breaker'dır; gecikme sırasındaki tüketim faturalanır.
- **Kalan Açık Riskler:**
  1. Legacy `1.0.2` kapalı test istemcileri doğrudan Firebase AI Logic yolunu kullanmaya devam ediyor (GATE 11'de kapatılacak).
  2. Eski harici Gemini API anahtarı henüz iptal edilmedi (GATE 10'da iptal edilecek).
  3. `RELEASE PLAY INTEGRITY LIVE: NOT TESTED`.
  4. `firebase-admin@13.10.0` → `uuid <11.1.1` geçişli 8 moderate audit uyarısı (`GHSA-w5hq-g745-h8pq`).
  5. İlk Functions deploy sonrası Artifact Registry **Cleanup Policy** tanımlanmazsa eski container image'ları 0,5 GB sınırını aşabilir.

---

## 4. Güncel Yerel Doğrulama Sonuçları (Düzeltme Sonrası — 25 Aralık 2026)

| Kontrol | Sonuç | Sayı / Detay |
|---|---|---|
| Functions ESLint | **PASS** | `0` hata, `0` uyarı |
| Functions TypeScript (`tsc --strict`) | **PASS** | `0` hata |
| Functions Unit Tests (`gateway.unit.test.js`) | **PASS** | **`15 / 15`** |
| Secret Scan (`secretScan.mjs`) | **PASS** | `98` dosya / **`0` bulgu** |
| Live Firebase Emulator Suite (`demo-anla-local`) | **PASS** | **`23 / 23`** (`16/16` Firestore Rules + `7/7` Auth/Functions/Concurrency) |
| Android JVM Unit Tests (`testDebugUnitTest`) | **PASS** | **`155 / 155`** (`0` hata, `0` skip) |
| Android Debug & Release Build + `lintVitalRelease` | **PASS** | Debug `73,93 MB`, Release `64,74 MB`, `0` hata |

---

## 5. GATE 6 İçin Kalan Adımlar (AÇIK ONAY BEKLENİYOR — HENÜZ ÇALIŞTIRILMADI)

1. Yerel `functions/src/index.ts`, `functions/test/emulator.integration.test.ts` ve `docs/phase5_6/00_GATE_3_5_VERIFICATION_REPORT.md` değişikliklerinin commit + push onayı.
2. **GATE 6A (Firestore Rules & Indexes Deploy):**
   `firebase.cmd deploy --only firestore:rules,firestore:indexes --project anla-f9e70`
3. **GATE 6B (Cloud Functions 2nd Gen Deploy — AI KAPALI, `minInstances=0`, `maxInstances=5`, `concurrency=10`, `failClosed=true`):**
   *(Not: Bu adım `cloudfunctions`, `run`, `cloudbuild`, `artifactregistry`, `eventarc` API'lerinin etkin olmasını gerektirir.)*
   `firebase.cmd deploy --only functions --project anla-f9e70`
4. **GATE 6C (Deploy Hemen Sonrası):** Google Cloud Console → Artifact Registry → `europe-west1` deposuna Cleanup Policy eklenmesi (en son 2 sürüm kalsın, 0,5 GB ücretsiz kota koruması).
5. **Rollback:** Rules hatasında Console geçmişinden `allow read, write: if false;` sürümüne dönüş; Functions hatasında `firebase.cmd functions:delete getQuotaStatusGateway analyzeDocumentGateway --region europe-west1 --project anla-f9e70` (mevcut `1.0.2` kullanıcıları etkilenmez).
