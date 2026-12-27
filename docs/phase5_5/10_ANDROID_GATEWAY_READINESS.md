# 10 — Android Gateway Production Hazırlığı ve Server-Only Enforcement (Faz 5.5 → GATE 11)

## 1. Server-Only Mod ve Fail-Closed Katmanı (`AiGatewayMode.kt` & `AnlaGatewayProvider.kt`)
- `AiGatewayMode`: `DISABLED` (varsayılan — fail-closed), `EMULATOR` (yalnızca Debug), `PRODUCTION_SERVER` (`europe-west1`).
- **GATE 11 Kapanışı:** Eski `LEGACY_CLIENT` modu, `com.google.firebase:firebase-ai` SDK bağımlılığı, `FirebaseAiTextGenerator` ve `FirebaseAiErrorMapper` tamamen kaldırılmıştır; üretim kaynaklarındaki `FakeSecureAnalysisGateway` yalnızca `app/src/test` altına taşınmıştır.
- **Release koruması (`isDebugBuild = false`):** `EMULATOR` isteği kesinlikle reddedilip `DISABLED` (`UnconfiguredServerAnalysisGateway`) durumuna düşürülür; `emulatorHost` ve `emulatorPort` `null` kalır.
- **Fail-closed kuralı:** `ENABLE_INTERNAL_SERVER_GATEWAY == false` iken veya gateway/App Check/Auth/Kill Switch reddi oluştuğunda hiçbir alternatif doğrudan AI SDK'ya veya yerel mock'a geri düşülmez.
- **Timeout hizalaması:** `GatewayEndpointConfig.DEFAULT_CALLABLE_TIMEOUT_MS = 65_000L` (`provider 50s < function 60s < Android 65s < TTL 90s`).

## 2. Firebase Functions Android SDK ve Tek Yetkili Yol
- `com.google.firebase:firebase-functions` (`22.1.0`, Firebase BoM `34.11.0`) aktiftir; `GeminiDocumentAnalyzer`, `DocumentQaService`, `DocumentComparisonService` ve `InternalGatewayDiagnosticsRunner` yalnızca `SecureAnalysisGateway` (`FirebaseFunctionsSecureAnalysisGateway`) sözleşmesini kullanır.
- Tüm AI çağrıları `Firebase Auth` + `Firebase App Check` (`Release: Play Integrity`, `FirebaseAppCheckTokenPreflight`) + çift katmanlı `Privacy Shield` üzerinden `europe-west1` Cloud Functions v2 (`analyzeDocumentGateway`, `getQuotaStatusGateway`) ucuna yönlenir.

## 3. Sürüm Politikası ve GATE 12 Aktivasyonu
- **GATE 12 (`PASS` — Kod/Artefact Hazır):** `app/build.gradle.kts` içinde `ENABLE_INTERNAL_SERVER_GATEWAY = true` (production default server gateway) ve `ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS = false` (normal son kullanıcı release ekranında dahili tanı UI gizli) olarak ayrıştırılmıştır.
- `versionCode = 6`, `versionName = "1.0.5"` olarak artırılmıştır (dağıtılmış V5 `1.0.4-internal` / `versionCode = 5` üzerine).
- `AnlaAppViewModel` artık `FutureServerEntitlementRepository` + `QuotaSyncingSecureAnalysisGateway` ile sunucu-yetkili kota/üyelik senkronizasyonu kullanır; yerel DataStore temizlenmesi sunucu kotasını sıfırlayamaz.
- Ayrıntılı GATE 12 raporu: `docs/gate12/01_GATE_12_PRODUCTION_GATEWAY_AND_RELEASE_REPORT.md`.
