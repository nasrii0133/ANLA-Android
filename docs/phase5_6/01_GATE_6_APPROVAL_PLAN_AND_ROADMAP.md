# ANLA — GATE 6-A / 6-B Onay Planı ve Sonrası Güvenlik Yol Haritası

- **Tarih:** 26 Aralık 2026
- **Proje:** ANLA (`com.nasrii0133.anla`) | **Firebase Project ID:** `anla-f9e70` | **Bölge:** `europe-west1`
- **Branch:** `feat/ai-analysis`
- **Durum:** Yalnızca onay planı — Bu dokümandaki hiçbir deploy komutu **çalıştırılmamıştır**.

---

## 1. GATE 6 Kapsam Ayrımı (Mevcut Durum)

| Durum Kategorisi | İşlemler |
|---|---|
| **Tamamlanmış İşlemler** | Blaze aktivasyonu (kullanıcı), 25 TRY bütçe + 2×25 TRY Spend Cap (kullanıcı), Firestore `(default)` `STANDARD` / `europe-west1` / `PITR_DISABLED` / `0` yedekleme (CLI ile bağımsız doğrulandı), `firebase login` (`na***@gmail.com`), Faz 5.4 & 5.5 tüm yerel/emülatör/Android doğrulamaları. |
| **Local Olarak Tamamlanan İşlemler** | `functions/src/index.ts` üretim sertleştirmesi (`CLOSED_TEST_PRODUCTION_CONFIG`, `minInstances=0`, `maxInstances=5`, `concurrency=10`, `failClosedOnMissingConfig=true`, `enforceAppCheck=true`, `IS_SAFE_LOCAL_DEMO_EMULATOR`, canlı AI kapalı) + `functions/test/emulator.integration.test.ts` deterministik bariyer düzeltmesi + `docs/phase5_6/00_GATE_3_5_VERIFICATION_REPORT.md`. |
| **Commit / Push Bekleyen İşlemler** | Yukarıdaki 3 dosya + bu onay planı dokümanı (`01_GATE_6_APPROVAL_PLAN_AND_ROADMAP.md`) — bu adımda commit & push edilerek güvenceye alınır. |
| **Production Onayı & Deployment Bekleyen** | **GATE 6-A** (Firestore Rules & Indexes deploy) ve **GATE 6-B** (Cloud Functions 2nd Gen deploy — AI kapalı, gerekli GCP API'leri) + deploy hemen sonrası Artifact Registry Cleanup Policy. |
| **Canlı Doğrulama Bekleyen İşlemler** | **GATE 7** (AI'sız production smoke test: Auth/App Check/Rules/Kill Switch), **GATE 8** (Prepay + Secret + tek kontrollü canlı AI testi), **Release Play Integrity canlı testi**, **GATE 10** (eski API key iptali), **GATE 11** (legacy istemci AI yolunun kapatılması). |

---

## 2. GATE 6-A ve GATE 6-B Net Onay Planı (`HENÜZ ÇALIŞTIRILMADI`)

### 2.1 GATE 6-A — Firestore Security Rules & Indexes Deploy (Ayrı Açık Onay Gerekir)
- **Komut (çalıştırılmadı):**
  ```powershell
  firebase.cmd deploy --only firestore:rules,firestore:indexes --project anla-f9e70
  ```
- **Firestore Indexes Gerekliliği:** `firestore.indexes.json` yalnızca 2 bileşik indeks tanımlar (`userOperations`: `uid+status+reservedAtMs` ve `status+expirationAtMs`). Bunlar `recoverExpiredReservations` ve kullanıcı işlem sorgularının production'da `FAILED_PRECONDITION (missing index)` hatası vermeden çalışması için gereklidir. Boş koleksiyonda depolama maliyeti **\$0,00**'dır.
- **Güvenlik Etkisi:** Tüm istemci yazmaları (`userQuotas`, `userEntitlements`, `userOperations`, `userDocumentFingerprints`, `systemConfig`, `systemUsage`) kapalı kalır; mevcut `1.0.2` uygulaması Firestore kullanmadığı için kapalı test kullanıcıları etkilenmez.
- **Maliyet Riski:** **\$0,00** (deploy ücretsizdir; canlı trafik yoktur).
- **Canlı Doğrulama:** `firebase.cmd firestore:indexes --project anla-f9e70` ile 2 indeksin `READY` durumu ve Firebase Console → Firestore → Rules üzerinden kuralların yayında olduğu doğrulanır.
- **Rollback:** Firebase Console → Firestore → Rules → geçmiş revizyondan başlangıç `allow read, write: if false;` kuralına tek tıkla dönüş (veri silinmez).

### 2.2 GATE 6-B — Cloud Functions 2nd Gen Deploy (AI KAPALI — Ayrı Açık Onay Gerekir)
- **Komut (çalıştırılmadı):**
  ```powershell
  firebase.cmd deploy --only functions --project anla-f9e70
  ```
- **Deploy Edilecek Fonksiyonlar (`europe-west1`):**
  - `getQuotaStatusGateway` (`minInstances=0`, `maxInstances=5`, `concurrency=10`, `memory=512MiB`, `cpu=1`, `timeoutSeconds=60`, `enforceAppCheck=true`)
  - `analyzeDocumentGateway` (aynı kaynak sınırları + **`failClosedOnMissingConfig=true`** + **`DisabledLiveGeminiProvider`** → 0 canlı Gemini çağrısı)
- **Gerekli GCP API'leri (İlk 2nd Gen Deploy Sırasında Etkinleşir):**
  `cloudfunctions.googleapis.com`, `run.googleapis.com`, `cloudbuild.googleapis.com`, `artifactregistry.googleapis.com`, `eventarc.googleapis.com`.
- **Artifact Registry Cleanup Policy (Deploy Hemen Sonrası Zorunlu):**
  Google Cloud Console → Artifact Registry → `europe-west1` Functions deposu → Cleanup policy (yalnızca en son `2` revizyonu tut, eski container image'larını sil; 0,5 GB ücretsiz depolama sınırını aşmamak için).
- **Maliyet Riskleri:**
  - `minInstances = 0` olduğu için boşta compute maliyeti **\$0,00**.
  - Cloud Build (2.500 dk/ay) ve Functions (2M çağrı/ay) ücretsiz katman içindedir.
  - **Kapsam Dışı Riskler:** Artifact Registry (`>0,5 GB`, ~\$0,10/GB-ay) ve Cloud Firestore Spend Cap kapsamı dışındadır; Spend Cap'ler ~10 dk gecikmeli çalışır.
- **Canlı Doğrulama:** `firebase.cmd functions:list --project anla-f9e70` ile her iki fonksiyonun `europe-west1` / `v2` / `ACTIVE` olduğu ve ardından GATE 7 onayıyla AI'sız smoke test (token'sız `401`, App Check eksik `401`, Kill Switch / `DisabledLiveGeminiProvider` `KILL_SWITCH_ACTIVE`) doğrulanır.
- **Rollback:** `firebase.cmd functions:delete getQuotaStatusGateway analyzeDocumentGateway --region europe-west1 --project anla-f9e70` (mevcut `1.0.2` kullanıcıları legacy Firebase AI Logic kullandığı için kesinti yaşanmaz).

### 2.3 Kullanıcıdan Gereken Ayrı Açık Onaylar
1. **Onay 1 (GATE 6-A):** Firestore Rules + 2 bileşik indeksin `anla-f9e70` üzerine deploy edilmesi.
2. **Onay 2 (GATE 6-B):** Gerekli 2nd Gen GCP API'lerinin etkinleşmesi ve AI-kapalı Cloud Functions'ın `europe-west1` bölgesine deploy edilmesi + hemen ardından Artifact Registry Cleanup Policy tanımlanması.
3. **Onay 3 (GATE 7 — Sonraki Adım):** AI çağrısı yapmayan ücretsiz production smoke test.

---

## 3. Hocanın Güvenlik Geri Bildirimi — Post-GATE 6 Yol Haritası Entegrasyonu

Mevcut GATE 6 akışını bozmadan, GATE 6 tamamlandıktan sonraki güvenlik doğrulama ve **Privacy Shield** aşamalarına şu 4 gereksinim resmi olarak bağlanmıştır:

| # | Hocanın Gereksinimi | Bağlandığı Aşama | Hedef Kapsam ve Doğrulama Kriteri |
|---:|---|---|---|
| 1 | **Release App Check'in Play Integrity ile canlı doğrulanması** | **Post-GATE 6 / GATE 7–12 (Canlı Güvenlik Doğrulaması)** | Play Console kapalı test imzalı Release AAB (`com.nasrii0133.anla`) üzerinde `PlayIntegrityAppCheckProviderFactory` token üretimi, Cloud Functions `enforceAppCheck: true` kabulü ve Firebase Console → App Check metriklerinde doğrulanmış canlı istek kanıtı (`RELEASE PLAY INTEGRITY LIVE: NOT TESTED` durumunun kapatılması). |
| 2 | **Server Gateway ve Firestore güvenlik kurallarının production durumunun netleştirilmesi** | **GATE 6-A/6-B + GATE 7 (Canlı Doğrulama)** | Production'da aktif `firestore.rules`, `europe-west1` Cloud Functions 2nd Gen, istemci yazma reddi (`PERMISSION_DENIED`), fail-closed `systemConfig/aiControl` ve legacy istemci bypass'ının kapanış takviminin (GATE 11) doğrulanabilir raporlanması. |
| 3 | **Gemini öncesinde cihaz üzerinde kişisel veri maskeleme ve veri minimizasyonu** | **Privacy Shield Aşaması (Post-GATE 6 / Faz 5.7)** | OCR/PDF/Word/TXT metni Gemini/Gateway'e gönderilmeden önce cihaz üzerinde deterministik PII maskeleme (T.C. Kimlik No, IBAN, telefon, e-posta, kart numarası vb. için geri döndürülebilir/yerel yer tutucu maskeleme + kullanıcı bilgilendirmesi) ve yalnız analiz için gereken metnin iletilmesi. |
| 4 | **KVKK kapsamında hukuki dayanak, bilgilendirme ve veri saklama koşullarının değerlendirilmesi** | **Privacy Shield & Uyum Aşaması (Post-GATE 6 / Faz 5.7)** | KVKK m.5/m.6/m.9/m.10 çerçevesinde açık rıza / yurt dışına aktarım (Gemini / Google Cloud `europe-west1`) bilgilendirmesi, `privacy-policy.html` ve Google Play Data Safety güncellemesi, Firestore metadata + Cloud Logging 30 gün saklama ve hesap silmede sunucu kayıtlarının temizleme/anonimleştirme politikası. |
