# 11 — Production Deployment, Dry-Run Gerçekleri ve Smoke Test Planı (Faz 5.5)

## 1. Firebase CLI Dry-Run Doğrulaması
Resmî Firebase CLI dokümantasyonuna göre `firebase deploy` komutunun yerleşik `--dry-run` parametresi **yoktur**. Bu nedenle deploy öncesi doğrulama şu ücretsiz yerel zincirle yapılır:
1. `npm --prefix functions run lint` & `npm --prefix functions run build`
2. `npm --prefix functions test` & `npm --prefix functions run security:scan`
3. `firebase emulators:exec --project demo-anla-local --only auth,firestore,functions "node --test functions/lib/test/firestore.rules.test.js functions/lib/test/emulator.integration.test.js"`
4. Canlı deploy (yalnızca GATE 6 onayı sonrası!): her zaman açık proje kimliği ve `--only` hedefleriyle:
   - Örnek (ÇALIŞTIRILMADI): `firebase deploy --only firestore:rules,firestore:indexes --project anla-f9e70`
   - Örnek (ÇALIŞTIRILMADI): `firebase deploy --only functions --project anla-f9e70`

## 2. Kontrollü Production Deploy & Smoke Test Sırası (GATE 3–12)
1. **GATE 3–4 (Manuel):** Blaze aktivasyonu + Billing bütçe uyarısı (\$1/\$3/\$5) + ayrı Spend Cap'ler + Artifact Registry cleanup policy.
2. **GATE 5 (Onaylı):** Firestore `europe-west1` (Production Mode) + `systemConfig/aiControl` belgesi **`aiEnabled: false, maintenanceMode: true`** ile başlatılır.
3. **GATE 6 (Onaylı):** `firestore:rules` + `firestore:indexes` deploy → ardından `functions` deploy (`DisabledLiveGeminiProvider` kilitli).
4. **GATE 7 (Onaylı — Sıfır AI Çağrılı Smoke Test, tahmini maliyet <\$0,0001 / ücretsiz katman içi):**
   - Token'sız istek (`401`), App Check eksik istek (`401`), sahte `planTier: "PRO"` (`INVALID_REQUEST`), boş payload, Firestore istemci yazma reddi (`PERMISSION_DENIED`), Kill Switch aktif reddi (`KILL_SWITCH_ACTIVE`).
5. **GATE 8 (Ayrı Onay — Kontrollü Tek Canlı AI Smoke Test, tahmini maliyet ~\$0,0005):**
   - `firebase functions:secrets:set GEMINI_API_KEY` + Prepay bakiye (Auto-reload KAPALI) + sentetik kısa Türkçe metinle 1 analiz → `usageMetadata`, kota `0→1`, duplicate `operationId` doğrulaması.
6. **GATE 9–11 (Ayrı Onaylar):** Production AI açma → Android gateway `versionCode=4` yayını → eski API key iptali → legacy AI Logic kapatma.
