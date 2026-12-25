# 06 — Cloud Functions 2nd Gen Production Hardening Raporu (Faz 5.5)

## 1. Runtime & Bağımlılık Durumu
- **Runtime:** Node.js `22` LTS (`v22.24.0` doğrulandı), TypeScript `5.9.3` (`strict: true`), CommonJS + `ES2022`
- **SDK'lar:** `firebase-functions@6.6.0` (2nd Gen), `firebase-admin@13.10.0`, ESLint `9.39.5` (`0` hata / `0` uyarı)
- **Audit Notu:** `firebase-admin@13.10.0` → `@google-cloud/firestore` → `uuid <11.1.1` (8 moderate, `GHSA-w5hq-g745-h8pq`). `npm audit fix --force` major breaking change (`firebase-admin@14.7.0`) getirdiği için çalıştırılmadı; Faz 5.6 planlı geçişine not edildi.

## 2. Faz 5.5'te Eklenen Production Sertleştirmeleri
- `CLOSED_TEST_PRODUCTION_CONFIG` (`functions/src/config/costGuardConfig.ts`): `minInstances: 0`, `maxInstances: 5`, `concurrency: 10`, `maxGlobalDailyRequests: 100`, `maxGlobalDailyTokens: 300_000`, `maxEstimatedCostPerOperationUsd: 0.01`, `maxEstimatedDailyCostUsd: 0.15`, `failClosedOnMissingConfig: true`.
- `estimateOperationCostUsd(...)`: Bilinmeyen model adında bile yüksek fiyat katmanını varsayan muhafazakâr maliyet hesaplayıcı.
- `providerFactory.ts`: Üretimde (`anla-f9e70`) varsayılan `DISABLED`; secret yoksa veya açık onay bayrağı kapalıysa asla canlı çağrı başlatmaz; Faz 5.5'te `LIVE_GEMINI_PENDING_APPROVAL` dahi fail-closed kilitlidir.
- **Timeout Hiyerarşisi Doğrulandı:** `providerTimeoutMs (50s)` < `Function timeout (60s)` < `Android callable timeout (65s)` < `Reservation TTL (90s)`.
- **Giriş/Çıkış Güvenliği:** İstemci `planTier`/`isPremium`/`quotaOverride`/`role`/`isAdmin` alanları `INVALID_REQUEST` ile reddedilir; ham belge metni loglanmaz; boş/bozuk JSON çıktıda belge hakkı düşülmez.
