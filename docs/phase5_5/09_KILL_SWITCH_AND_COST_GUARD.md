# 09 — Production Kill Switch ve Maliyet Koruma Katmanları (Faz 5.5)

## 1. Çok Katmanlı Savunma (Defense-in-Depth)
1. **Billing / Prepay Sigortası:** Google AI Studio Paid Tier **Prepay (min. \$5, Auto-reload KAPALI)** + Google Cloud Billing **Budget Alerts** (\$1 / \$3 / \$5; %25, %50, %75, %90, %100).
2. **Servis Spend Cap (Preview):** Firebase AI Logic için ayrı + Cloud Functions için ayrı Spend Cap (~10 dk gecikme nedeniyle yardımcı sigorta).
3. **Altyapı Ölçek Tavanı:** `minInstances: 0`, `maxInstances: 5`, `concurrency: 10`, `timeoutSeconds: 60`, `memory: "512MiB"`.
4. **Uygulama İçi Fail-Closed Kill Switch (`systemConfig/aiControl`):** `aiEnabled`, `freeAnalysisEnabled`, `premiumAnalysisEnabled`, `maintenanceMode`, `maxGlobalDailyRequests`, `maxGlobalDailyTokens`. Belge eksik/bozuk/okunamazsa **fail-closed** (0 AI çağrısı).
5. **Kullanıcı & İşlem Tavanları:** 5 benzersiz belge, 1 eşzamanlı, 3/dk, 20/gün, 20.000 kar./istek, 2.048 output token, 0 thinking token, 100K token/gün, `maxEstimatedCostPerOperationUsd = \$0,01`.

## 2. Config Okuma Maliyeti vs Kill Switch Gecikmesi
| Yöntem | Okuma Maliyeti | Kill Switch Tepki Süresi | Öneri |
|---|---|---|---|
| **Transaction içi doğrudan Firestore okuma (Mevcut)** | İşlem başı +1 okuma (günlük 50K ücretsiz sınırda **\$0**) | **Anlık (0 sn gecikme)** | **Kapalı test ve <10K işlem/ay için EN GÜVENLİ (Seçildi)** |
| 15–30 sn In-memory cache | Daha az okuma | 15–30 sn gecikme (acil durdurmada ek çağrı kaçabilir) | Yalnız >40K okuma/gün ölçeğinde düşünülmeli |
| Functions env/params | \$0 | Yeniden deploy gerektirir (dakikalar sürer) | Acil kill switch için yavaş |

## 3. Kullanıcı Dostu Güvenli Türkçe Mesajlar
İç maliyet, token, secret veya stack trace asla kullanıcıya dönmez: *"Yapay zekâ analizi şu anda geçici olarak bakım modunda duraklatılmıştır."*, *"Günlük yapay zekâ istek limitinize ulaştınız."*, *"Analiz tamamlanamadı, belge hakkınız korunmuştur."*
