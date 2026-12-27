# ANLA — Canlı Gemini Geçiş, Secret Manager ve Legacy Kapanış Runbook (GATE 9)

- **Tarih:** 26–27 Aralık 2026
- **Proje:** ANLA (`com.nasrii0133.anla`) | **Firebase:** `anla-f9e70` | **Bölge:** `europe-west1`
- **GATE 10 Durumu:** **`PASS`** (27 Aralık 2026 — fiziksel Play Store V5 `1.0.4-internal` cihazından `analyzeDocumentGateway` revizyon `analyzedocumentgateway-00006-xux` ve `GEMINI_API_KEY` v3 ile 1 kontrollü canlı analiz `g10live_925069594c12426b83a6be332cc23dc1` `COMPLETED`, token `188/250/438`, kota `5/5 → 4/5`, ardından kill switch anında `aiEnabled=false` olarak kapatıldı ve canlı doğrulandı).
- **GATE 11 Durumu:** **`PASS`** (27 Aralık 2026 — `com.google.firebase:firebase-ai`, `FirebaseAiTextGenerator`, `FirebaseAiErrorMapper`, `LEGACY_CLIENT` ve üretim kaynaklarındaki `FakeSecureAnalysisGateway` kaldırıldı; tüm Android AI servisleri yalnızca `SecureAnalysisGateway` / `FirebaseFunctionsSecureAnalysisGateway` üzerinden sunucu-yetkili fail-closed modele bağlandı).

---

## 1. Resmî Model ve REST API Doğrulaması (`ai.google.dev`)

- **Eski/Kısıtlı Model Düzeltmesi:** `gemini-2.5-flash-lite` eski nesil/kısıtlı erişim ve `gemini-2.5-flash` kullanımdan kaldırılmış olduğu için `costGuardConfig.ts` ve `LiveGeminiProvider` varsayılanı resmî güncel ekonomik model olan **`gemini-3.5-flash-lite`** olarak güncellendi.
- **Endpoint:** `POST https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent`
- **Kimlik Doğrulama:** Yalnızca HTTP `x-goog-api-key` başlığı (URL query string ve loglarda kesinlikle yer almaz).
- **Gemini 3.x Yapılandırması:** `generationConfig.responseMimeType = "application/json"`, `maxOutputTokens <= 2048`, `thinkingConfig: { thinkingLevel: "minimal" }` (eski `temperature` alanı Gemini 3.x için gönderilmez).
- **Güvenlik Zinciri (Her Çağrıdan Önce):**
  1. Firebase Functions v2 `enforceAppCheck: true` + `request.auth.uid`
  2. `requestValidator.ts` (yasaklı yetki alanları + 20.000 karakter sınırı + SHA-256 parmak izi)
  3. Firestore atomik kota/cost-guard/kill-switch/idempotency rezervasyonu (`systemConfig/aiControl` fail-closed)
  4. İstemci + Sunucu **Privacy Shield** (`[MASKED_*]`)
  5. Prompt-injection izolasyonu (`<BELGE_METNI>` / `<BELGE_PARCALARI>` / `<BELGE_1>` + `<BELGE_2>`)

---

## 2. Güvenli Secret Manager Kurulumu (Anahtar Sohbete Yapıştırılmaz)

Canlı sunucu Gemini aktivasyonu onaylandığında kullanıcı kendi terminalinde API anahtarını doğrudan Google Cloud Secret Manager'a girer:

```powershell
$env:PATH = "C:\Users\Public\anla_local_tools\node-v22.24.0-win-x64;C:\Users\Public\anla_local_tools\firebase-cli\node_modules\.bin;" + $env:PATH
firebase.cmd functions:secrets:set GEMINI_API_KEY --project anla-f9e70
```

- Anahtar hiçbir zaman Git'e, `.env` dosyasına, `local.properties` dosyasına, Gradle'a, APK/AAB içine veya sohbet penceresine yazılmaz.
- Secret Manager aktif sürümler için küçük depolama/erişim ücreti oluşturabilir (Spend Cap kapsamı dışındadır).

---

## 3. Tek Sentetik Canlı Gemini Testi Ön Koşulları

1. Kullanıcıdan açık canlı ücretli çağrı onayı alınması.
2. `GEMINI_API_KEY` gizli anahtarının Secret Manager'da tanımlı olması ve `defineSecret("GEMINI_API_KEY")` ile yalnız `analyzeDocumentGateway` fonksiyonuna bağlanması.
3. Firestore `systemConfig/aiControl` belgesinin kontrollü test limitleriyle (`maxGlobalDailyRequests: 10`, `maxGlobalDailyTokens: 50000`, `aiEnabled: true`, `maintenanceMode: false`) oluşturulması.
4. Fiziksel Play-dağıtımlı cihaz üzerinden kişisel veri içermeyen kısa sentetik metinle **yalnızca 1** canlı çağrı yapılıp `usageMetadata`, JSON doğrulaması ve kota güncellemesinin doğrulanması.
5. Tahmini tek çağrı maliyeti (`gemini-3.5-flash-lite`, ~800 giriş + ~250 çıkış token): ~**\$0,0009** (< 0,05 TL); ancak kesin tutar yalnızca Google Cloud Billing Console'da (gecikmeli olarak) doğrulanır.

---

## 4. Eski Doğrudan Gemini Anahtarı ve `LEGACY_CLIENT` Kapanış Kaydı (GATE 10–12)

1. **GATE 10 (`PASS`):** `GEMINI_API_KEY` v3 yalnızca `analyzeDocumentGateway` fonksiyonuna (`Secret Manager`) bağlandı; gerçek cihaz Play Integrity + Auth + Privacy Shield + `LiveGeminiProvider` (`gemini-3.5-flash-lite`) uçtan uca doğrulandı ve `aiEnabled=false` ile güvenli kapatıldı.
2. **GATE 11 (`PASS` — Server-Only AI Enforcement):**
   - Android istemcisinden `com.google.firebase:firebase-ai` SDK'sı, `FirebaseAiTextGenerator`, `FirebaseAiErrorMapper` ve `AiGatewayMode.LEGACY_CLIENT` tamamen kaldırıldı.
   - `GeminiDocumentAnalyzer`, `DocumentQaService` ve `DocumentComparisonService` yalnızca `SecureAnalysisGateway` (`FirebaseFunctionsSecureAnalysisGateway` → `europe-west1` `analyzeDocumentGateway`) üzerinden çalışır; varsayılan `ENABLE_INTERNAL_SERVER_GATEWAY=false` derlemelerinde fail-closed (`UnconfiguredServerAnalysisGateway`) davranır.
   - İstemci tarafında Gemini API anahtarı, Secret Manager erişimi, doğrudan Gemini endpoint'i veya alternatif/legacy AI fallback yolu kesinlikle yasaktır ve kalıcı otomatik güvenlik testleriyle (`ServerOnlyAiEnforcementSecurityTest.kt`, `secretScan.mjs`) zorlanır.
   - Dahili doğrulama ekranı (`InternalGatewayDiagnosticsScreen`) ve 4 güvenli gateway testi yalnızca `-PanlaInternalServerGateway=true` derlemelerinde korunur.
3. **GATE 12 (Sıradaki Aşama):** Production default sunucu gateway aktivasyonu (`v5+` / kapalı test dağıtımı) ve kontrollü üretim açılışı.
