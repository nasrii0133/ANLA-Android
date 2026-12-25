# 07 — Secret Management ve API Key Güvenliği (Faz 5.5)

## 1. Kapsamlı Secret & Artifact Taraması
- **`functions/scripts/secretScan.mjs`** (kaynak kod + kurallar + config taraması): `0` secret bulgusu (`PASS`).
- **Android `local.properties`:** Yalnızca `sdk.dir` (eski `GEMINI_API_KEY` yok).
- **`google-services.json`:** Yalnızca Firebase public Android istemci yapılandırması (gizli server credential yok).
- **Debug APK & Release APK İkili Taraması:** `GEMINI_API_KEY=0`, `AQ.Ab8RN6=0`, `generativelanguage.googleapis.com=0`, `FIRESTORE_EMULATOR_HOST=0`, `demo-anla-local=0`; Release APK'da `DebugAppCheckProviderFactory=0`, `PlayIntegrityAppCheckProviderFactory=1`.

## 2. Eski Gemini API Anahtarı Durumu
- Kaynak kodda, APK'larda ve Git geçmişinde özel eski anahtar bulunmamaktadır.
- Mevcut çalışan Android uygulaması Firebase AI Logic SDK `17.10.1` kullanmaktadır.
- **İptal Koşulu (GATE 10 — `APPROVAL REQUIRED`):** Eski anahtar, Google AI Studio / Google Cloud Console'da trafik = 0 doğrulaması ve yeni sunucu gateway doğrulaması tamamlandıktan sonra **kullanıcı tarafından manuel iptal** edilmelidir. Bu fazda iptal edilmedi.

## 3. Yeni Sunucu Secret Mimarisi (`functions/.env.example`)
- Üretimde `@google/genai` (Gemini Developer API) kullanıldığında `GEMINI_API_KEY` yalnızca **Google Cloud Secret Manager** üzerinden `firebase functions:secrets:set GEMINI_API_KEY` ile tanımlanır ve 2nd Gen `defineSecret("GEMINI_API_KEY")` ile bound edilir (6 aktif sürüm + 10.000 erişim/ay ücretsiz).
- `functions/.env.example` yalnızca placeholder (`GEMINI_API_KEY=<SET_MANUALLY>`) içerir; gerçek `.env` dosyaları `.gitignore` ile engellidir.
