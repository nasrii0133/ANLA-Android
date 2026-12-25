# ANLA — Faz 5.3 Resmî Fiyatlandırma Denetimi, Statik Token Ölçümü ve Maliyet Analizi

**Kontrol Tarihi:** 25 Aralık 2026  
**Canlı Ücretli Gemini Çağrısı:** **YAPILMADI** (`LIVE COST MEASUREMENT REQUIRES USER APPROVAL`)  
**Parametrik Döviz Kuru Referansı:** `1 USD = 40,00 TRY` *(Bu değer gizli sabit değildir; yalnızca TL karşılığı fikir vermesi için açıkça belirtilen parametrik örnek kurdur. Güncel kur değişiminde tüm TL kolonları `USD * güncel_kur` formülüyle yeniden hesaplanır.)*

---

## 1. Güncel Resmî Fiyatlandırma ve Teknik Uyumluluk Tablosu

| # | Ürün / Konu | Kaynak Adı | Kaynak URL | Kontrol Tarihi | Resmî Bilgi | ANLA'ya Etkisi |
|---|---|---|---|---|---|---|
| 1 | Firebase Spark vs Blaze | Firebase Pricing | https://firebase.google.com/pricing | 2026-12-25 | Spark ücretsiz/sert kotalı (Cloud Functions yok); Blaze kullandıkça öde + tüm Spark ücretsiz kotalarını korur. | Cloud Functions 2nd Gen için Blaze zorunludur; düşük trafikte ücretsiz katman korunur. |
| 2 | Cloud Functions 2nd Gen Free Tier | Firebase / Cloud Functions Pricing | https://firebase.google.com/pricing | 2026-12-25 | Aylık 2.000.000 çağrı, 400.000 GB-sn, 200.000 GHz-sn, 5 GB egress ücretsiz. | ANLA'nın 10–1.000 kullanıcı senaryolarının tamamı Functions ücretsiz katmanında (\$0) kalır. |
| 3 | Cloud Functions 2nd Gen Runtime & Scaling | Firebase Functions Docs | https://firebase.google.com/docs/functions/manage-functions | 2026-12-25 | Node.js 20 / **Node.js 22 LTS** destekli; `minInstances=0` (boşta \$0), `maxInstances`, `concurrency` (≥1 CPU ile >1), `timeout` destekli. | `functions/package.json` `engines.node: "22"`, `minInstances: 0`, `maxInstances: 10`, `concurrency: 20`, `cpu: 1` seçildi. |
| 4 | Cloud Firestore Free Tier | Firebase Firestore Pricing | https://firebase.google.com/docs/firestore/quotas | 2026-12-25 | Günlük 50.000 okuma, 20.000 yazma, 20.000 silme, 1 GiB depolama, 10 GiB/ay egress ücretsiz. | 10.000 aylık AI işleminde günlük ~333 işlem (~2.000 okuma, ~1.000 yazma) → Firestore \$0 ücretsiz katmanında kalır. |
| 5 | Gemini 3.5 Flash-Lite (Mevcut Model) | Gemini API Pricing | https://ai.google.dev/gemini-api/docs/pricing | 2026-12-25 | Paid Tier: **\$0.30 / 1M input**, **\$2.50 / 1M output (thinking token dâhil)**. | ANLA'nın mevcut `DEFAULT_MODEL` değeri yüksek output/thinking maliyetine sahip; kontrolsüz thinking bütçesi maliyeti katlayabilir. |
| 6 | Gemini 2.5 Flash-Lite (Ekonomik Model) | Gemini API & Vertex AI Pricing | https://ai.google.dev/gemini-api/docs/pricing & https://cloud.google.com/vertex-ai/generative-ai/pricing | 2026-12-25 | Paid Tier (her iki platformda): **\$0.10 / 1M input**, **\$0.40 / 1M output (thinking dâhil)**. | Inputta **3x**, output/thinking'de **6,25x** daha ucuz! ANLA için önerilen ekonomik birincil sunucu modeli. |
| 7 | Gemini 2.5 Flash | Gemini API Pricing | https://ai.google.dev/gemini-api/docs/pricing | 2026-12-25 | Paid Tier: **\$0.30 / 1M input**, **\$2.50 / 1M output (thinking dâhil)**. | Karmaşık/uzun hukuki belge analizi veya fallback için değerlendirilebilir. |
| 8 | Thinking Token Faturalandırması | Gemini API Pricing & Thinking Docs | https://ai.google.dev/gemini-api/docs/pricing | 2026-12-25 | Thinking token'ları output token fiyatından tam olarak faturalandırılır; `usageMetadata.thoughtsTokenCount` ile ölçülür. | Sunucu gateway'de `thinkingConfig` + `maxOutputTokens` zorunlu sınırlandırılmalıdır. |
| 9 | Server SDK (`@google/genai`), `countTokens`, `usageMetadata` | Google GenAI SDK Docs | https://ai.google.dev/gemini-api/docs/tokens | 2026-12-25 | Birleşik `@google/genai` SDK hem `ai.models.countTokens` hem `response.usageMetadata` hem `thinkingConfig` destekler. | Faz 5.4 sunucu sağlayıcısı için tek önerilen Node.js/TS SDK'sıdır. |
| 10 | Gemini Developer API Prepay & Free Trial | Google Cloud Free Trial & AI Studio Billing | https://cloud.google.com/free/docs/free-cloud-features & https://ai.google.dev/gemini-api/docs/billing | 2026-12-25 | \$300 GCP deneme kredisi **AI Studio Gemini API'de kullanılamaz**; **16 Kasım 2026 sonrası** yeni/yükseltilen hesaplarda **Vertex AI'da da kullanılamaz**. AI Studio Paid Tier için **Prepay (min. \$5)** gerekir. | Ücretsiz deneme kredisine güvenilmemeli; Auto-reload kapalı Prepay finansal sigorta olarak kullanılmalıdır. |
| 11 | Cloud Build Free Tier | Cloud Build Pricing | https://cloud.google.com/build/pricing | 2026-12-25 | Aylık 2.500 build-dakika (`e2-standard-2` varsayılan havuz) ücretsiz. | Normal geliştirme deploy sıklığında \$0 kalır. |
| 12 | Artifact Registry Free Tier | Artifact Registry Pricing | https://cloud.google.com/artifact-registry/pricing | 2026-12-25 | Aylık **0.5 GB** bölgesel depolama ücretsiz; aşım ~\$0.10/GB-ay. | Eski Functions image'ları birikirse ücret çıkar; cleanup policy şarttır. |
| 13 | Secret Manager Free Tier | Secret Manager Pricing | https://cloud.google.com/secret-manager/pricing | 2026-12-25 | Aylık **6 aktif sürüm**, **10.000 erişim**, 3 rotasyon bildirimi ücretsiz. | `defineSecret` ile instance başına cache'lenerek \$0 sınırında kalınır. |
| 14 | App Check & Play Integrity | Firebase App Check & Play Integrity Docs | https://firebase.google.com/docs/app-check & https://developer.android.com/google/play/integrity | 2026-12-25 | App Check ücretsiz; Play Integrity Play Console API kotalarına tabidir (kısa TTL daha çok kota tüketir). | Varsayılan güvenli TTL korunmalı; release canlı test kapalı test AAB ile yapılmalıdır. |
| 15 | Firebase Spend Caps (AI Logic & Functions) | Firebase Pricing / Spend Caps Docs | https://firebase.google.com/docs/projects/billing/firebase-pricing-plans | 2026-12-25 | Preview; tek proje & tek servis kapsamlı; **anlık sert tavan değildir** (birkaç dk–~10 dk gecikme, aşım faturalanır). | Tek başına güvenilmez; sunucu kill switch + Prepay ile birlikte kullanılır. |

---

## 2. Mevcut Koddan Statik Prompt ve Token Ölçümü

Mevcut kaynak dosyalarından doğrudan ölçülen sabit sistem prompt uzunlukları (25.12.2026):

| Servis / Dosya | Sistem Prompt Uzunluğu | JSON Şema Tahmini Yük | İstemci Maksimum Bağlam Sınırı | Tahmini Sabit Üst Yük (Input Token) |
|---|---|---|---|---|
| `GeminiDocumentAnalyzer.kt` | **1.473 karakter** (196 kelime) | ~170 token (`5` alan + iç nesne) | Tek istek: `24.000` kar. / Uzun belge: `180.000` kar. (≤10 parça + 1 sentez = **11 API çağrısı**) | ~620 token |
| `DocumentQaService.kt` (RAG) | **1.397 karakter** (177 kelime) | ~130 token (`4` alan) | En fazla `5` parça, `3.800` kar. + son `4` mesaj (`4 × 280 = 1.120` kar.) | ~560 token |
| `DocumentComparisonService.kt` | **1.440 karakter** (189 kelime) | ~190 token (`7` alan) | Belge başı `6` parça, `3.600` kar. (toplam `7.200` kar.) | ~680 token |

> **Kritik Bulgu:** `FirebaseAiTextGenerator.kt` içinde şu an `maxOutputTokens` ve `thinkingConfig` tanımlı **değildir**. Türkçe metin için muhafazakâr dönüşüm katsayısı `3,3 karakter ≈ 1 token` kabul edilmiştir.

---

## 3. Sentetik Test Fixture Senaryoları (Kişisel Veri İçermez)

| Sentetik Fixture | Karakter Uzunluğu | Çağrı Sayısı | Tahmini Input Token | Tahmini Output Token | Thinking Token (Sınırlı: 0 / Kontrolsüz: ~600) | `gemini-3.5-flash-lite` Maliyeti (Sınırlı / Kontrolsüz) | `gemini-2.5-flash-lite` Maliyeti (Sınırlı / Kontrolsüz) |
|---|---|---|---|---|---|---|---|
| 1. Kısa belge (Fatura/Duyuru) | 1.200 kar. | 1 | 985 | 380 | 0 / 600 | \$0,00125 / \$0,00275 | \$0,00025 / \$0,00049 |
| 2. Orta belge (Kira Sözleşmesi) | 6.000 kar. | 1 | 2.440 | 650 | 0 / 800 | \$0,00236 / \$0,00436 | \$0,00050 / \$0,00082 |
| 3. Uzun belge (PDF 45.000 kar.) | 45.000 kar. | 4 (3 parça + 1 sentez) | 17.900 | 2.600 | 0 / 2.400 | \$0,01187 / \$0,01787 | \$0,00283 / \$0,00379 |
| 4. RAG Soru-Cevap (1 soru) | 3.800 kar. bağlam + 120 kar. soru | 1 | 1.750 | 320 | 0 / 500 | \$0,00133 / \$0,00258 | \$0,00030 / \$0,00050 |
| 5. İki Belge Karşılaştırma | 7.200 kar. toplam | 1 | 2.860 | 820 | 0 / 900 | \$0,00291 / \$0,00516 | \$0,00061 / \$0,00097 |

*Not: Canlı `countTokens` ve `usageMetadata` doğrulaması bu fazda çalıştırılmamıştır (`LIVE COST MEASUREMENT REQUIRES USER APPROVAL`).*

---

## 4. Aylık Maliyet Senaryoları (7 Ölçek — Tahmini)

**Varsayım (Tipik Karma İşlem Profili):** İşlem başına ortalama **2.500 input token**, **650 output token** ve sunucu tarafında **thinkingBudget = 0** (sınırlı thinking) baz alınmıştır. Parantez içinde kontrolsüz thinking (+700 thinking token/işlem) üst risk sınırı ayrıca not edilmiştir.  
**Firestore Tahmini:** İşlem başı ~6 okuma, ~3 yazma (tüm senaryolar günlük 50K okuma / 20K yazma ücretsiz katmanında kalır → **\$0,00**).  
**Cloud Functions 2nd Gen Tahmini:** İşlem başı ~2 sn çalışma, 512 MiB (tüm senaryolar aylık 2M çağrı / 400K GB-sn ücretsiz katmanında kalır → **\$0,00**).  
**Ek Servis (Artifact Registry / Secret Manager / Cloud Build):** Cleanup policy + `defineSecret` cache ile ücretsiz katman içi (**\$0,00**, cleanup yapılmazsa Artifact Registry ~\$0,10–\$0,50/ay risk).

### Tablo A — Mevcut Model (`gemini-3.5-flash-lite`: \$0,30/1M in, \$2,50/1M out) — Tahmini
| Senaryo | Input Token | Output Token | Thinking (Sınırlı) | Toplam Token | Gemini Maliyeti (USD) | Functions + Firestore + Ek (USD) | Toplam (USD) | Parametrik TRY (`1 USD = 40 TRY`) | Kontrolsüz Thinking (+700/işlem) Üst Risk (USD) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 10 kullanıcı / 50 analiz | 125.000 | 32.500 | 0 | 157.500 | \$0,119 | \$0,00 | **\$0,12** | **4,75 TL** | \$0,21 |
| 20 kullanıcı / 100 analiz | 250.000 | 65.000 | 0 | 315.000 | \$0,238 | \$0,00 | **\$0,24** | **9,50 TL** | \$0,41 |
| 50 kullanıcı / 250 analiz | 625.000 | 162.500 | 0 | 787.500 | \$0,594 | \$0,00 | **\$0,59** | **23,75 TL** | \$1,03 |
| 100 kullanıcı / 500 analiz | 1.250.000 | 325.000 | 0 | 1.575.000 | \$1,188 | \$0,00 | **\$1,19** | **47,50 TL** | \$2,06 |
| 100 kullanıcı / 1.000 AI işlemi | 2.500.000 | 650.000 | 0 | 3.150.000 | \$2,375 | \$0,00 | **\$2,38** | **95,00 TL** | \$4,13 |
| 500 kullanıcı / 5.000 AI işlemi | 12.500.000 | 3.250.000 | 0 | 15.750.000 | \$11,875 | \$0,00 | **\$11,88** | **475,00 TL** | \$20,63 |
| 1.000 kullanıcı / 10.000 AI işlemi | 25.000.000 | 6.500.000 | 0 | 31.500.000 | \$23,750 | \$0,00 | **\$23,75** | **950,00 TL** | \$41,25 |

### Tablo B — Önerilen Ekonomik Model (`gemini-2.5-flash-lite`: \$0,10/1M in, \$0,40/1M out) — Tahmini
| Senaryo | Input Token | Output Token | Thinking (Sınırlı) | Toplam Token | Gemini Maliyeti (USD) | Functions + Firestore + Ek (USD) | Toplam (USD) | Parametrik TRY (`1 USD = 40 TRY`) | Kontrolsüz Thinking (+700/işlem) Üst Risk (USD) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 10 kullanıcı / 50 analiz | 125.000 | 32.500 | 0 | 157.500 | \$0,026 | \$0,00 | **\$0,03** | **1,02 TL** | \$0,04 |
| 20 kullanıcı / 100 analiz | 250.000 | 65.000 | 0 | 315.000 | \$0,051 | \$0,00 | **\$0,05** | **2,04 TL** | \$0,08 |
| 50 kullanıcı / 250 analiz | 625.000 | 162.500 | 0 | 787.500 | \$0,128 | \$0,00 | **\$0,13** | **5,10 TL** | \$0,20 |
| 100 kullanıcı / 500 analiz | 1.250.000 | 325.000 | 0 | 1.575.000 | \$0,255 | \$0,00 | **\$0,26** | **10,20 TL** | \$0,40 |
| 100 kullanıcı / 1.000 AI işlemi | 2.500.000 | 650.000 | 0 | 3.150.000 | \$0,510 | \$0,00 | **\$0,51** | **20,40 TL** | \$0,79 |
| 500 kullanıcı / 5.000 AI işlemi | 12.500.000 | 3.250.000 | 0 | 15.750.000 | \$2,550 | \$0,00 | **\$2,55** | **102,00 TL** | \$3,95 |
| 1.000 kullanıcı / 10.000 AI işlemi | 25.000.000 | 6.500.000 | 0 | 31.500.000 | \$5,100 | \$0,00 | **\$5,10** | **204,00 TL** | \$7,90 |

> **Maliyet Tasarrufu Sonucu:** `gemini-2.5-flash-lite` + `thinkingBudget=0` kullanımı, mevcut `gemini-3.5-flash-lite` modeline göre **~%78,5 daha düşük AI maliyeti** (analiz başına ~\$0,00051 vs ~\$0,00238) sağlar.

---

## 5. Model Karşılaştırması ve Geçiş Stratejisi

| Kriter | `gemini-3.5-flash-lite` (Mevcut) | `gemini-2.5-flash-lite` (Önerilen Ekonomik) | `gemini-2.5-flash` (Yüksek Kalite / Fallback) |
|---|---|---|---|
| Input / Output (1M token) | \$0,30 / \$2,50 | **\$0,10 / \$0,40** | \$0,30 / \$2,50 |
| Türkçe belge analizi | Doğrulandı (Faz 3.1 canlı PASS) | Çok iyi (Faz 5.4'te canlı A/B kalite doğrulaması önerilir) | Yüksek karmaşık hukuki/sözleşme kalitesi |
| Structured JSON | Destekli | Destekli | Destekli |
| RAG / Karşılaştırma | Destekli | Destekli | Destekli |
| Thinking maliyeti kontrolü | Yüksek risk (output \$2,50/1M) | Düşük risk (output \$0,40/1M + `thinkingBudget=0`) | Yüksek risk (output \$2,50/1M; yalnızca kontrollü fallback) |
| `@google/genai` & Sağlayıcı | Gemini API | Gemini API & Vertex AI | Gemini API & Vertex AI |

- **Önerilen Ekonomik Birincil Sunucu Modeli (Faz 5.4+):** `gemini-2.5-flash-lite` (`maxOutputTokens=2048`, `thinkingBudget=0`), **canlı A/B Türkçe kalite doğrulaması sonrası** aktive edilmelidir.
- **Mevcut Korunan Model (Faz 5.3):** `gemini-3.5-flash-lite` (mevcut çalışan Android akışında değiştirilmedi).
- **Fallback Politikası:** Birincil modelde geçici `503/UNAVAILABLE` veya model kullanılamaz hatasında üst maliyet sınırı aşmayacak şekilde tek kademeli yedek (`gemini-2.5-flash` yalnızca açık maliyet bütçesi içindeyse veya güvenli Türkçe hata mesajı).
- **Migration Riski:** `gemini-2.5-flash-lite` Türkçe hukuki terim çıkarımında daha kısa yanıtlar üretebilir; Faz 5.4'te sentetik 5 Türkçe belge ile tek seferlik kontrollü canlı kalite testi (`MANUAL APPROVAL REQUIRED`) yapılmalıdır.
