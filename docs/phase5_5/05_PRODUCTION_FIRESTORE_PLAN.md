# 05 — Production Firestore Tasarımı ve Güvenlik Planı (Faz 5.5)

**Durum:** Production Firestore oluşturulmadı/değiştirilmedi (`APPROVAL REQUIRED`). Yerel şema, kurallar ve indeksler Faz 5.4 + 5.5 emülatör testleriyle doğrulandı (`16/16` Rules PASS, `7/7` Integration/Concurrency PASS).

## 1. Mevcut Koleksiyon Yapısı (Korundu)
- `users/{uid}` — Profil meta (istemci yalnız kendi okur, yazma `false`)
- `userQuotas/{uid}` — Sunucu yetkili kota, eşzamanlılık, dakikalık/günlük/aylık sayaçlar (istemci yalnız kendi okur, yazma `false`)
- `userEntitlements/{uid}` — Sunucu doğrulamalı FREE/PLUS/PRO (istemci yalnız kendi okur, yazma `false`)
- `userDocumentFingerprints/{uid}/items/{fp}` — Sunucu normalize SHA-256 parmak izleri (ham belge metni **yok**)
- `userOperations/{operationId}` — Atomik rezervasyon, idempotency, gerçek `usageMetadata` (istemci yalnız tekil `get`, `list` & yazma `false`)
- `systemConfig/aiControl` — Kill switch, bakım modu, global günlük limitler (istemci okuma & yazma **`false`**)
- `systemUsage/{YYYY-MM-DD}` — Günlük global istek & token sayaçları (istemci okuma & yazma **`false`**)

## 2. Production Risk ve Performans Değerlendirmesi
- **Global Counter Hotspot:** `systemUsage/{YYYY-MM-DD}` tek belge olduğu için saniyede >1 yazmada contention oluşturabilir. Kapalı test (<100 istek/gün) için sıfır sorun; >500 aktif kullanıcıda sharded counter'a (`systemUsage/{day}/shards/{0..9}`) geçiş önerilir.
- **Maliyet & Retention:** Ham OCR metni ve AI yanıtları Firestore'da saklanmaz; belgeler <1 KB'dir. Lazy `recoverExpiredReservations` ile Cloud Scheduler maliyeti **\$0**'dır.
- **Misafir Politikası:** Faz 5.5'te mevcut misafir akışı bozulmamıştır. Faz 5.6 production gateway'de **Seçenek A (AI için Google/E-posta girişi zorunlu; OCR, Hızlı Özet, Room geçmişi, TTS ve PDF export misafire açık)** önerilmektedir.
