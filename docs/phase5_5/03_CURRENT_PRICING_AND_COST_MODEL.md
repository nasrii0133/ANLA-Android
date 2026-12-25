# 03 — Güncel Servis Fiyat Tablosu ve 8 Ölçekli Maliyet Modeli (Faz 5.5)

**Kontrol Tarihi:** 25 Aralık 2026 | **Bölge:** `europe-west1` (Tier 1 / Single-Region) | **Para Birimi:** USD (Parametrik örnek TL kuru: `1 USD = 40,00 TRY` — tahmini örnek, resmi sabit değildir)

## 1. Servis Bazlı Güncel Fiyatlandırma Tablosu

| Servis | Ücretsiz Sınır | Ücret Başlangıcı | Olası Risk | Gerekli mi? | Karar |
|---|---|---|---|---|---|
| **Cloud Functions (2nd Gen)** | 2M çağrı, 400K GB-sn, 200K GHz-sn, 5 GB egress/ay | Aşımda Tier 1 `europe-west1` | `minInstances>0` veya sonsuz döngü | Evet (Sunucu Gateway) | `minInstances=0`, `maxInstances=5` |
| **Cloud Run** (2nd Gen alt katman) | 2M istek, 240K vCPU-sn, 450K GiB-sn/ay | Aşımda Tier 1 | Yukarıdakiyle ortak | Dolaylı | `concurrency=10`, `512MiB` |
| **Firestore (Single-Region)** | 1 GiB, 50K okuma, 20K yazma, 20K silme/gün, 10 GiB egress/ay | ~\$0,03/100K okuma, ~\$0,09/100K yazma | Multi-region `eur3` 2x pahalı; sıcak global sayaç retry | Evet (Sunucu Kota) | Single-region `europe-west1` |
| **Firebase Auth** | 50.000 MAU/ay (E-posta, Google, Anonim) | >50K MAU (~\$0,0055/MAU) | Telefon SMS ayrı ücretli (ANLA kullanmıyor) | Evet (Mevcut) | Koru (\$0) |
| **Firebase App Check** | Ücretsiz (Play Integrity ayrı Play Console kotası) | — | Kısa TTL fazla attestation tüketir | Evet (Mevcut) | Varsayılan güvenli TTL (\$0) |
| **Cloud Build** | 2.500 build-dk/ay (`e2-standard-2`) | Aşımda dk başı | Çok sık gereksiz deploy | Dolaylı (deploy) | Toplu planlı deploy (\$0) |
| **Artifact Registry** | 0,5 GB/ay bölgesel depolama | ~\$0,10/GB-ay | Eski deploy container birikimi | Dolaylı (deploy) | **Cleanup policy zorunlu** |
| **Secret Manager** | 6 aktif sürüm, 10.000 erişim/ay | Sürüm/erişim aşımı | Cache'siz erişim | Evet (`GEMINI_API_KEY`) | `defineSecret` cache (\$0) |
| **Cloud Logging** | 50 GiB/proje/ay (30 gün) | Aşımda GiB başı | Ham metin/debug log spam'i | Evet (minimal) | Kısa yapısal log (\$0) |
| **Cloud Scheduler** | 3 job/ay/billing account | >3 job | Gereksiz periyodik tetik | **Hayır** | Kullanma (lazy recovery, \$0) |
| **Firebase AI Logic** | Gemini API kotalarına tabi | Paid katmanda token bazlı | Mevcut istemci bypass yolu | Geçici (legacy) | Spend Cap koy, Faz 5.6'da kapat |
| **Gemini Developer API** | Free tier rate-limited (eğitimde kullanılabilir) | Paid Prepay (min. \$5): `2.5-flash-lite` \$0,10/\$0,40; `3.5-flash-lite` \$0,30/\$2,50 | Kontrolsüz thinking token | Evet (Önerilen) | Prepay (Auto-reload KAPALI) |
| **Vertex AI** | 16 Kas 2026+ \$300 kredi geçersiz | Postpaid token bazlı | Sert ön ödeme tavanı yok | **Hayır** | Şimdilik seçme |
| **Cloud Pub/Sub** | 10 GiB/ay | Aşımda GiB başı | Gereksiz bütçe otomasyon karmaşıklığı | **Hayır** | Kullanma (\$0) |

## 2. 8 Ölçekli Aylık Tahmini Maliyet Tablosu (`functions/scripts/costEstimate.mjs` Doğrulandı)

Varsayım: İşlem başı **2.500 input**, **650 output**, **0 thinking** (`thinkingBudget=0`), **~6 Firestore okuma**, **~3 yazma**, **1 Functions çağrısı** (tüm senaryolar Functions/Firestore/Logging ücretsiz katmanında kalır → altyapı **\$0,00**; deploy sabit maliyeti cleanup policy ile **\$0,00**).

| Senaryo | Input / Output Token | Firestore (R / W) | `gemini-2.5-flash-lite` (USD / ~TRY) | Mevcut `gemini-3.5-flash-lite` (USD / ~TRY) | Kötü Kullanım (+700 thinking, `2.5-flash-lite`) |
|---|---|---|---:|---:|---:|
| 10 kullanıcı / 50 analiz | 125K / 32,5K | 300 / 150 | **\$0,026** (1,02 TL) | \$0,119 (4,75 TL) | \$0,040 (1,58 TL) |
| 20 kullanıcı / 100 analiz | 250K / 65K | 600 / 300 | **\$0,051** (2,04 TL) | \$0,238 (9,50 TL) | \$0,079 (3,16 TL) |
| 50 kullanıcı / 250 analiz | 625K / 162,5K | 1.500 / 750 | **\$0,128** (5,10 TL) | \$0,594 (23,75 TL) | \$0,198 (7,90 TL) |
| 100 kullanıcı / 500 analiz | 1,25M / 325K | 3.000 / 1.500 | **\$0,255** (10,20 TL) | \$1,188 (47,50 TL) | \$0,395 (15,80 TL) |
| 100 kullanıcı / 1.000 analiz | 2,5M / 650K | 6.000 / 3.000 | **\$0,510** (20,40 TL) | \$2,375 (95,00 TL) | \$0,790 (31,60 TL) |
| 500 kullanıcı / 2.500 analiz | 6,25M / 1,625M | 15.000 / 7.500 | **\$1,275** (51,00 TL) | \$5,938 (237,50 TL) | \$1,975 (79,00 TL) |
| 1.000 kullanıcı / 5.000 analiz | 12,5M / 3,25M | 30.000 / 15.000 | **\$2,550** (102,00 TL) | \$11,875 (475,00 TL) | \$3,950 (158,00 TL) |
| 1.000 kullanıcı / 10.000 analiz | 25M / 6,5M | 60.000 / 30.000 | **\$5,100** (204,00 TL) | \$23,750 (950,00 TL) | \$7,900 (316,00 TL) |

**Minimum Başlangıç Bütçe Önerisi:** Deneme / Closed-test için Google Cloud Billing bütçe uyarısı **\$1 / \$3 / \$5** eşikleri (%25, %50, %75, %90, %100 actual + forecasted); Gemini Developer API için **tek seferlik \$5 Prepay (minimum tutar, Auto-reload KAPALI)**.
