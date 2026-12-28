# ANLA — GATE 12 Fiziksel Cihaz Kullanıcı Kabul Bulguları, V7 Kök Neden Kanıtları ve V8 Kalıcı Düzeltme Raporu

- **Tarih:** 28 Aralık 2026
- **Proje:** ANLA Android (`com.nasrii0133.anla`) | **Firebase:** `anla-f9e70` (`europe-west1`)
- **Branch:** `feat/ai-analysis`
- **Güncel Sürüm Hazırlığı:** `versionCode = 8`, `versionName = "1.0.7"` (Play Console'a yüklenmiş V7 `1.0.6` üzerine)
- **GATE 12 Durumu:** **READY FOR DEVICE TEST (AÇIK)** — Fiziksel cihaz onayı olmadan GATE 12 kapatılmayacak ve FAZ 6'ya geçilmeyecektir.
- **Üretim Güvenlik Sınırları:** `aiEnabled = false`, `internalTestOnly = true`, `freeAnalysisEnabled = false`, `premiumAnalysisEnabled = false`, `maintenanceMode = false`, 0 canlı Gemini çağrısı, 0 Firestore mutasyonu, 0 Functions deploy, 0 Secret değişikliği.

---

## 1. V7 Fiziksel Cihaz Sonuçları ve Geri Çekilen Önceki PASS Kararları

- **Fiziksel cihazda DOĞRULANAN (PASS) özellikler:** Tema & Xiaomi kontrast okunabilirliği, ML Kit hızlı özet, e-posta kayıt & doğrulama e-postası, belge tarama, Gemini bakım/kapalı mesajı.
- **Fiziksel cihaz açısından GERİ ÇEKİLEN önceki PASS kararları:**
  - Önceki V7 raporundaki *Google login / register fiziksel hazır* kabulü geri çekildi (V7'de hem Giriş hem Kayıt ekranında Google hesabı seçildikten sonra pencere kapanıp sessizce aynı ekranda kalındı).
  - Önceki kota kullanıcı doğrulama kabulü geri çekildi (tarama ekranında hak azalmaması resmi politikaya göre doğru olsa da kullanıcıya açıklığı ve `ON_RESUME` yenilemesi iyileştirildi).

---

## 2. Kanıtlanan Gerçek Kök Nedenler (V7)

### 2.1 BUG 1 & BUG 2 — Google Giriş ve Kayıt Sessiz Başarısızlık Kök Nedenleri
1. **Canlı Firebase Auth Kanıtı (`identitytoolkit.googleapis.com/v1/projects/anla-f9e70/accounts:query`):**
   - Projede toplam `3` kullanıcı vardır ve **3'ü de yalnızca `providers=[password]`** kaydıdır (**0 `google.com` kullanıcısı**).
   - Bu bulgu, yürütmenin **`FirebaseAuth.signInWithCredential(...)` aşamasına HİÇ ulaşmadığını** ve zincirin `GoogleSignInHelper.requestGoogleIdToken()` → `CredentialManager.getCredential()` aşamasında durduğunu kesin olarak kanıtlar.
2. **`credentials-play-services-auth:1.5.0` Bytecode Kanıtı (`CredentialProviderGetSignInIntentController.handleResponse` & `maybeReportErrorResultCodeGet`):**
   - `maybeReportErrorResultCodeGet` (bytecode 12–68): `resultCode == Activity.RESULT_CANCELED (0)` durumunda `data: Intent?` içeriğini hiç okumadan **`GetCredentialCancellationException("activity is cancelled by the user.")`** üretir.
   - `handleResponse` (bytecode 175–205): `SignInClient.getSignInCredentialFromIntent(data)` çağrısı **`ApiException(statusCode = 16)`** (`[16] Account reauth failed` / OAuth SHA-1 doğrulama reddi) fırlattığında dahi bunu **`GetCredentialCancellationException(apiException.message)`** içine sarar.
   - **V7 Kod Hatası (`GoogleSignInHelper.kt` & `AnlaAppViewModel.kt`):** `catch (_: GetCredentialCancellationException)` bloğu `e.message` içeriğini hiç incelemeden doğrudan `GoogleSignInCredentialResult.Cancelled` döndürüyor, `AnlaAppViewModel` ise `Cancelled -> Unit` yaparak **%100 sessiz** kalıyordu.
3. **Play App Signing Sertifika Eşleşmesi Riski (Bağımsız Doğrulanamayan Blocker):**
   - GATE 10 gerçek cihaz fotoğrafında yüklü APK'nın SHA-256 imzası `2C:93:60:7C:...` olarak doğrulanmıştı (Classic `A1:97:36:E4:...` ile HTTP 403 alınmış, `2C:93:60:7C:...` eklenince Play Integrity PASS olmuştu).
   - Kullanıcının Play Console → *Classic Key* altından eklediği `31:41:0B:B2:...` SHA-1 değerinin `2C:93:60:7C:...` sertifikasına mı yoksa `A1:97:36:E4:...` sertifikasına mı ait olduğu çevrimdışı türetilemez. V8 artık başarısızlık durumunda yüklü APK'nın genel (public) SHA-1 parmak izini yerel `PackageManager` üzerinden karşılaştırır ve eşleşmiyorsa sessiz iptal yerine **`[GOOGLE_OAUTH_SHA1_MISMATCH]` + genel APK SHA-1** mesajını ekranda görünür kılar.
4. **Lifecycle / Event Kanalı Riski:** `MutableSharedFlow(replay = 0)` yerine `Channel<AnlaUiEvent>(Channel.BUFFERED)` (`receiveAsFlow()`) ve `AnlaNavHost` üzerinde oturum açmış kullanıcı güvenlik ağı (`LaunchedEffect`) eklendi.

### 2.2 BUG 3 — Belge Kotası Resmi Politikası ve V7 Gözleminin Açıklaması
- **Resmi Politika ([quotaPolicyEngine.ts](../../functions/src/quota/quotaPolicyEngine.ts)):** FREE plan toplam **5 benzersiz belge** hakkıdır (günlük sıfırlanmaz). Oturum açık hesaplarda kota yalnızca başarılı sunucu AI işlemlerinde (`DOCUMENT_ANALYSIS`, `DOCUMENT_RAG`, `DOCUMENT_COMPARE`) tüketilir. Cihaz içi ML Kit OCR tarama, PDF/DOCX/TXT okuma, karşılaştırma slot hazırlığı ve `OfflineRuleBasedAnalyzer` Hızlı Özet **kota tüketmez**.
- **V7 Gözlemi ("Tarama ekranında hak azalmıyor"):** Resmi politikaya göre **DOĞRUDUR** (`aiEnabled=false` iken hak düşmemelidir). V6'daki `4/5 → 3/5 → 5/5` hatası cihaz içi OCR'ın yerel DataStore'u düşürüp sonra sunucu `5/5` değeriyle ezilmesinden kaynaklanıyordu.
- **V8 İyileştirmeleri:** Kota kartı metni (`"Ücretsiz AI belge hakkı"` / *"Tarama ve hızlı özet ücretsizdir; hak yalnızca başarılı AI analizinde düşer."*) netleştirildi ve `MainActivity` `ON_RESUME` yaşam döngüsüne `refreshIfStale()` sunucu kota yenilemesi eklendi.

---

## 3. V8 Otomatik Doğrulama ve Release Artefact Kanıtları

| Kontrol | Sonuç |
|---|---|
| Android Debug JVM Unit Tests (`testDebugUnitTest`) | **211 / 211 PASS** |
| Android Release JVM Unit Tests (`testReleaseUnitTest`) | **211 / 211 PASS** |
| Android 36 Emülatör Compose UI (`Medium_Phone_API_36.1`) | **21 / 21 PASS** |
| Functions Lint + `tsc` Build + Unit Tests | **27 / 27 PASS** |
| Firebase Local Emulator Suite (Auth + Firestore Rules + Functions) | **24 / 24 PASS** |
| Android Lint (`lintDebug` & `lintVitalRelease`) | **0 Hata** (25 mevcut/bağımlılık uyarısı) |
| Release Security & DEX Scan (V8 APK & AAB) | `legacy AI=0`, `direct Gemini=0`, `DEX API key=0`, `DebugAppCheck=0`, `PlayIntegrity=2`, `prod_gateway=9`, `server_entitlement=20`, `google_auth_pipeline=10`, `debuggable=false`, `forceDarkAllowed=false` |
| Secret Scan (`npm --prefix functions run security:scan`) | **111 dosya, 0 bulgu; 90 Android dosyası, 0 legacy AI bulgusu** |

- **Unsigned V8 AAB:** `app/release/anla-closed-test-v8-unsigned.aab`
  - **Version:** `versionCode = 8`, `versionName = "1.0.7"`
  - **Boyut:** `41.941.891` byte
  - **SHA-256:** `A2F09EF38B0BF727B22F98EC8A505215D086271003C2E8AE20E5A3E90F13A8B6`
  - **Önceki Artefact'lar Korundu:** V5, V6 ve V7 AAB dosyaları değiştirilmedi.

---

## 4. Kullanıcı Tarafından Yapılacak Minimum Aksiyon

1. **V8 AAB İmzalama (`key0`):**
   ```powershell
   Copy-Item "C:\Users\Public\Documents\AndroidProjects\ANLA\app\release\anla-closed-test-v8-unsigned.aab" "C:\Users\Public\Documents\AndroidProjects\ANLA\app\release\anla-closed-test-v8-signed.aab"
   & "C:\Program Files\Android\Android Studio\jbr\bin\jarsigner.exe" -verbose -sigalg SHA256withRSA -digestalg SHA-256 -keystore "C:\Users\Public\ANLA-KEYS\anla-release.jks" "C:\Users\Public\Documents\AndroidProjects\ANLA\app\release\anla-closed-test-v8-signed.aab" key0
   ```
2. **Play Console Closed Testing (`ANLA-Test`) V8 Yüklemesi ve Fiziksel Test:**
   - Giriş/Kayıt ekranında Google ile devam et → hesap seç.
   - Başarılı olursa doğrudan `HOME` ekranına geçer.
   - Başarısız olursa artık **asla sessiz kalmaz**: ekranda kesin Türkçe hata mesajı ve `[GOOGLE_OAUTH_SHA1_MISMATCH]` + yüklü APK'nın genel SHA-1'i görünür (bu durumda yalnızca o SHA-1'in Firebase Android app fingerprints listesine eklenmesiyle V8 yeniden derlenmeden Google girişi açılır).
