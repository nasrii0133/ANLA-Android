# 01 — Başlangıç Production Denetimi (GATE 0 — Faz 5.5)

**Tarih:** 25 Aralık 2026 | **Dal:** `feat/ai-analysis` | **Başlangıç HEAD:** `537004b258f125bcc0a699d73d72596f13dc88b0`

## 1. Gerçek Repository Doğrulaması
- **Package:** `com.nasrii0133.anla` | **Version:** `versionCode = 3`, `versionName = "1.0.2"`
- **Build:** Kotlin `2.0.21`, AGP `8.13.2`, Gradle `8.13`, `compileSdk = 36`, `targetSdk = 36`, `minSdk = 24`
- **Firebase:** BoM `34.11.0`, `firebase-ai`, `firebase-auth`, `firebase-appcheck` (Debug: `DebugAppCheckProviderFactory`, Release: `PlayIntegrityAppCheckProviderFactory`), `google-services.json` → `project_id = anla-f9e70`
- **Yerel Veriler:** Room `2.7.2` (`AnlaDatabase` v1, backup hariç), DataStore `1.1.1` (`anla_document_quota`, 5 benzersiz belge)
- **Mevcut AI Modeli:** `GeminiDocumentAnalyzer.DEFAULT_MODEL = "gemini-3.5-flash-lite"`

## 2. Firebase CLI & Production Cloud Durumu (Salt Okunur Kontrol)
- `firebase --version` = `16.0.1`
- `firebase login:list` = `No authorized accounts, run "firebase login"`
- `gcloud` = `NOT_FOUND`
- **Sonuç:** Üretim bulut hesabı üzerinde yetkili oturum bulunmadığından `anla-f9e70` projesinin canlı **Spark/Blaze planı**, **Billing hesabı**, **canlı Firestore database**, **canlı Functions** ve **canlı App Check enforcement** durumu **`UNKNOWN`** olarak raporlanmıştır (tahmin edilmemiştir).

## 3. İşlem Sınıflandırması
- **Otomatik Yapılan (Sıfır Maliyet):** Kod hardening (`CLOSED_TEST_PRODUCTION_CONFIG`, `providerFactory`, `AiGatewayMode`, `secretScan.mjs`, `costEstimate.mjs`), ESLint/tsc/unit/emulator/Android JVM/build/lint/APK tarama, güncel fiyat & region araştırması, 19 adet Faz 5.5 dokümanı.
- **Manuel & Onay Gerektiren (GATE 3+):** `firebase login`, Spark→Blaze geçişi, Billing hesabı + kart doğrulama, bütçe uyarıları, Spend Cap'ler, Artifact Registry cleanup policy, Firestore database oluşturma, Rules & Functions deploy, Secret Manager `GEMINI_API_KEY`, tek kontrollü canlı AI smoke test, eski API key iptali.
