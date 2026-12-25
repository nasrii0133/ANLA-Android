# 07 — Mock Gemini Sağlayıcı, Cost Guard ve Güncel Maliyet Doğrulaması (Faz 5.4)

## 1. Mock Gemini Provider Kapsamı (`UNIT TESTED` & `EMULATOR TESTED`)

`functions/src/providers/aiProvider.ts` içindeki `MockGeminiProvider` sıfır ağ çağrısı ve sıfır maliyet ile tüm hata ve başarı yollarını test eder:
- `SUCCESS`, `SUCCESS_LONG`, `EMPTY_RESPONSE`, `INVALID_JSON`, `MISSING_SCHEMA`, `TIMEOUT`, `UNAVAILABLE`, `RATE_LIMITED`, `INTERNAL_ERROR`, `SAFETY_BLOCKED`, `MISSING_USAGE_METADATA`, `HIGHER_ACTUAL_USAGE`, `AbortSignal` iptali ve çağrı sayacı (`callCount`, `calledOperationIds`).
- Üretim güvenliği: `IS_SAFE_LOCAL_DEMO_EMULATOR` dışındaki her ortamda `DisabledLiveGeminiProvider` aktif olur (`KILL_SWITCH_ACTIVE`); canlı `@google/genai` entegrasyonu kullanıcı Blaze & bütçe onayı sonrası Faz 5.5'te etkinleştirilecektir.

## 2. Fail-Closed Kill Switch Doğrulaması (`UNIT TESTED`)

`parseSystemAiControlSafely` (`functions/src/config/costGuardConfig.ts`):
- `aiEnabled=false`, `freeAnalysisEnabled=false`, `premiumAnalysisEnabled=false`, `maintenanceMode=true`, bozuk/yanlış tipli belge, `failClosedOnMissingConfig=true` iken eksik belge ve okuma hatasında **fail-closed** (`aiEnabled: false, maintenanceMode: true`) davranır; **0 provider çağrısı** üretir.

## 3. Faz 5.3 Maliyet ve Resmî Politika Yeniden Doğrulaması (25 Aralık 2026)

Tüm resmî fiyat ve kota kaynakları Faz 5.3'te (`2026-12-25`) doğrulanmış olup güncel durum özetidir (hesaba özel maddeler `MANUAL CONSOLE VERIFICATION REQUIRED`):

| Servis / Politika | Resmî Kaynak (2026-12-25) | Spark / Blaze | Ücretsiz Kota / Tavan | Ücret / Sınırlama Notu |
|---|---|---|---|---|
| **Gemini 2.5 Flash-Lite** (Önerilen Ekonomik) | `ai.google.dev/gemini-api/docs/pricing` & `cloud.google.com/vertex-ai/generative-ai/pricing` | Prepay Paid Tier | Free tier rate-limited (eğitimde kullanılabilir) | **\$0,10/1M in**, **\$0,40/1M out+thinking** |
| **Gemini 3.5 Flash-Lite** (Mevcut Android) | `ai.google.dev/gemini-api/docs/pricing` | Prepay Paid Tier | — | **\$0,30/1M in**, **\$2,50/1M out+thinking** |
| **Gemini Prepay & \$300 Deneme Kredisi** | `ai.google.dev/gemini-api/docs/billing` & `cloud.google.com/free/docs/free-cloud-features` | Prepay (min. \$5) | \$300 kredi AI Studio'da ve 16 Kas 2026+ Vertex AI'da **geçersiz** | Auto-reload KAPALI iken bakiye bitince durur (`MANUAL CONSOLE VERIFICATION REQUIRED`) |
| **Cloud Functions 2nd Gen / Cloud Run** | `firebase.google.com/pricing` | **Blaze** | 2M çağrı, 400K GB-sn, 200K GHz-sn, 5 GB egress/ay | `minInstances=0` ile boşta \$0 |
| **Cloud Firestore** | `firebase.google.com/docs/firestore/quotas` | Spark & Blaze | 50K okuma, 20K yazma, 20K silme/gün, 1 GiB | 10K AI işlem/ay → ücretsiz katmanda (\$0) |
| **Cloud Build** | `cloud.google.com/build/pricing` | Blaze | 2.500 build-dk/ay (`e2-standard-2`) | Normal deploy sıklığında \$0 |
| **Artifact Registry** | `cloud.google.com/artifact-registry/pricing` | Blaze | 0,5 GB/ay bölgesel | Aşım ~\$0,10/GB-ay → Cleanup policy şart |
| **Secret Manager** | `cloud.google.com/secret-manager/pricing` | Blaze | 6 aktif sürüm, 10K erişim/ay | `defineSecret` cache ile \$0 |
| **Spend Caps (AI Logic & Functions)** | `firebase.google.com/docs/projects/billing/firebase-pricing-plans` | Blaze (Preview) | Ayrı ayrı servis bazlı | ~10 dk gecikme; **sert tavan değildir** |
| **Cloud Scheduler** | — | Gerekmiyor | — | Lazy `recoverExpiredReservations` ile \$0 |

### 7 Ölçekli Aylık Tahmini Maliyet Özeti (Parametrik Kur: `1 USD = 40,00 TRY`, 2.500 in / 650 out / `thinkingBudget=0`)

| Ölçek | `gemini-2.5-flash-lite` (USD / TRY) | Mevcut `gemini-3.5-flash-lite` (USD / TRY) | Functions + Firestore + Ek |
|---|---:|---:|---:|
| 10 kullanıcı / 50 analiz | \$0,03 / 1,02 TL | \$0,12 / 4,75 TL | \$0,00 |
| 20 kullanıcı / 100 analiz | \$0,05 / 2,04 TL | \$0,24 / 9,50 TL | \$0,00 |
| 50 kullanıcı / 250 analiz | \$0,13 / 5,10 TL | \$0,59 / 23,75 TL | \$0,00 |
| 100 kullanıcı / 500 analiz | \$0,26 / 10,20 TL | \$1,19 / 47,50 TL | \$0,00 |
| 100 kullanıcı / 1.000 analiz | \$0,51 / 20,40 TL | \$2,38 / 95,00 TL | \$0,00 |
| 500 kullanıcı / 5.000 analiz | \$2,55 / 102,00 TL | \$11,88 / 475,00 TL | \$0,00 |
| 1.000 kullanıcı / 10.000 analiz | \$5,10 / 204,00 TL | \$23,75 / 950,00 TL | \$0,00 |
