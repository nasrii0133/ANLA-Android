# 08 — Android Gateway Sözleşmesi, Regresyon ve Güvenlik Taraması (Faz 5.4)

## 1. Android Koruma ve Regresyon Doğrulaması

Faz 5.4'te mevcut çalışan ANLA Android üretim akışlarından (`FirebaseAiTextGenerator`, `GeminiDocumentAnalyzer`, `DocumentQaService`, `DocumentComparisonService`, `DataStoreDocumentQuotaRepository`, `AnlaDatabase` v1, `AnlaAppViewModel`, tüm Compose ekranları) **hiçbiri değiştirilmedi**. Yalnızca `SecureAnalysisGatewayUnitTest.kt` 4 ek sözleşme testiyle `11` → `15` teste genişletildi.

| Kontrol | Komut | Sonuç | Detay |
|---|---|---|---|
| **Android JVM Unit Testleri** | `.\gradlew.bat testDebugUnitTest --offline --no-daemon` | **PASS** | **154 / 154** (`0` hata, `0` skip; `15` gateway testi) |
| **Debug APK Build** | `.\gradlew.bat assembleDebug --offline --no-daemon` | **PASS** | `app-debug.apk` (`73,93 MB`), `0` Kotlin uyarısı |
| **Release APK Build** | `.\gradlew.bat assembleRelease --offline --no-daemon` | **PASS** | `app-release-unsigned.apk` (`64,74 MB`), `0` Kotlin uyarısı |
| **lintDebug** | `.\gradlew.bat lintDebug --offline --no-daemon` | **PASS** | `0` hata, `25` mevcut uyarı |
| **lintVitalRelease** | `.\gradlew.bat lintVitalRelease --offline --no-daemon` | **PASS** | `0` hata |
| **Android Instrumentation / Compose** | Çalıştırılmadı (Faz 5.4'te UI/Room/OCR/Auth kodu değişmedi) | `SKIPPED` | Önceki Faz 5.2 doğrulanmış referans: `64 / 64 PASS` |

## 2. Güvenlik ve APK İkili Tarama Sonuçları

| Tarama Hedefi | `GEMINI_API_KEY` | `AQ.Ab8RN6` | `generativelanguage` | `DebugAppCheck` | `PlayIntegrity` | `FIRESTORE_EMULATOR_HOST` | `demo-anla-local` |
|---|---:|---:|---:|---:|---:|---:|---:|
| **Debug APK** (`73,93 MB`) | 0 | 0 | 0 | **2** (Beklenen) | 0 | 0 | 0 |
| **Release APK** (`64,74 MB`) | 0 | 0 | 0 | **0** (Temiz) | **1** (Beklenen) | 0 | 0 |

- `google-services.json` yalnızca standart Firebase Android istemci kimliği içerir; gizli sunucu/service-account credential **yoktur**.
- Eski doğrudan Gemini API anahtarı kodda/APK'da yoktur; dış konsoldan manuel iptali kullanıcı onayı beklemektedir (`MANUAL APPROVAL REQUIRED`).
- Sunucu loglarında ham belge veya OCR metni **asla** yazdırılmaz (`functions/src/index.ts` yalnızca `operationType` ve `hasOperationId` loglar).
