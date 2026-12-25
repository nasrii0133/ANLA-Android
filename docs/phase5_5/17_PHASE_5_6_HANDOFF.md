# 17 — Faz 5.6 Geçiş ve Devir Planı (Handoff — Faz 5.5)

Faz 5.5'te tamamlanan tüm yerel kod hardening, maliyet analizi, emulator doğrulaması ve konsol rehberi tekrar edilmeden, kullanıcı GATE 3–8 onaylarını verdikten sonra Faz 5.6'da yalnızca şu gerçek üretim adımları yürütülecektir:

1. **CLI Kimlik Doğrulama & Konsol Doğrulama:** Kullanıcının `firebase login` yapması ve Blaze + Budget + Spend Cap + Firestore (`europe-west1`) durumunun doğrulanması.
2. **Canlı Sağlayıcı Entegrasyonu:** `functions/package.json`'a `@google/genai` eklenmesi, `defineSecret("GEMINI_API_KEY")` bağlanması ve `CLOSED_TEST_PRODUCTION_CONFIG` ile deploy.
3. **Artifact Registry Cleanup Policy & `firebase-admin@14.x` Audit Değerlendirmesi.**
4. **Sıfır-AI Production Smoke Test (GATE 7)** → ardından onaylı **Tek Kontrollü Canlı AI Smoke Test (GATE 8)** + 5 sentetik Türkçe belgeyle `gemini-2.5-flash-lite` vs `gemini-3.5-flash-lite` kalite/token karşılaştırması.
5. **Android `FirebaseFunctionsSecureAnalysisGateway`:** BoM `34.11.0` üzerinden `firebase-functions` eklenmesi, `AiGatewayMode.PRODUCTION_SERVER` (`65 sn` timeout) aktivasyonu, `versionCode = 4` kapalı test AAB ile **canlı Release Play Integrity doğrulaması**.
6. **Kademeli Kapatma:** Eski `1.0.2` kullanıcıları güncellendikten sonra eski API key iptali (GATE 10) ve legacy istemci Firebase AI Logic yolunun kapatılması (GATE 11), ardından `privacy-policy.html` + Google Play Data Safety güncellemesi.
