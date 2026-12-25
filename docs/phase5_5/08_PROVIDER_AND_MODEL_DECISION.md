# 08 — AI Provider ve Model Seçim Kararı (Faz 5.5)

## 1. 7 Sağlayıcı Seçeneği Karşılaştırması

| Seçenek | Maliyet Sigortası | Sunucu Kota Güvenliği | Gizlilik (Paid) | Karmaşıklık | Karar |
|---|---|---|---|---|---|
| A. Mevcut Firebase AI Logic (İstemci) | Spend Cap (gecikmeli) | Zayıf (istemci bypass) | Free tier riskli | En düşük | Geçici olarak korunuyor (Faz 5.6'da kapatılacak) |
| B. Firebase AI Logic — Gemini Developer API | Spend Cap + Prepay | Zayıf (istemci kotası) | Paid tier iyi | Düşük | Sunucu kotası sağlamaz |
| C. Firebase AI Logic — Vertex AI | Postpaid (sert tavan yok) | Zayıf (istemci kotası) | Yüksek | Orta | Sunucu kotası sağlamaz |
| **D/G. Tam Server Gateway (Cloud Functions + `@google/genai` + Gemini Developer API Paid Prepay)** | **En Yüksek** (Prepay Auto-reload KAPALI + Kill Switch + Global Token Tavanı + Spend Cap) | **En Yüksek** (Firestore transaction + App Check + Auth + Idempotency) | **Yüksek** (Paid tier eğitimde kullanılmaz; ham metin Firestore'da saklanmaz) | Orta (Kod hazır ve test edildi) | **SEÇİLEN HEDEF MİMARİ** |
| E. Server-side Vertex AI | Postpaid (16 Kas 2026+ \$300 kredi geçersiz) | Yüksek | Kurumsal | Orta-yüksek | Yedek seçenek (`@google/genai` ile kolay geçiş) |
| F. İstemci AI Logic + Sunucu Kota | Spend Cap | Orta (eski APK bypass riski sürer) | Orta | Orta | Tam güvenlik sağlamaz |

## 2. Model Karşılaştırması (25 Aralık 2026)

| Model | Input / 1M | Output+Thinking / 1M | JSON & RAG | Öneri |
|---|---:|---:|---|---|
| **`gemini-2.5-flash-lite`** | **\$0,10** | **\$0,40** | Destekli | **Önerilen Ekonomik Sunucu Modeli** (~%78,5 tasarruf; Faz 5.6'da 5 sentetik belgeyle onaylı kalite testi sonrası) |
| `gemini-3.5-flash-lite` (Mevcut) | \$0,30 | \$2,50 | Doğrulandı | Mevcut Android kodunda korundu; erken değiştirilmedi |
| `gemini-2.5-flash` | \$0,30 | \$2,50 | Destekli | Yalnızca bütçe dahilinde tek kademeli opsiyonel fallback |
