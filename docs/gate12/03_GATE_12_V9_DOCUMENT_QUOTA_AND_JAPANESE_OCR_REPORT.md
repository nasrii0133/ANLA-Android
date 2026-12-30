# ANLA — GATE 12 V9: Belge-Merkezli Kota, Belge Başına Özellik Hakları ve Japonca Kamera OCR Kök Neden & Düzeltme Raporu

- **Tarih:** 28 Aralık 2026
- **Proje:** ANLA Android (`com.nasrii0133.anla`) | **Firebase:** `anla-f9e70` (`europe-west1`)
- **Branch:** `feat/ai-analysis`
- **Hedef Release Sürümü:** `ANLA v1.0.8 (Build 9)` (`versionCode = 9`, `versionName = "1.0.8"`)
- **GATE 12 Durumu:** **PARTIAL / READY FOR PHYSICAL DEVICE VERIFICATION (AÇIK)** — Fiziksel cihazda Google Auth + Japonca kamera OCR + belge-merkezli kota testi tamamlanmadan GATE 12 kapatılmayacak ve FAZ 6'ya geçilmeyecektir.

---

## 1. Gerçek Kullanıcı Geri Bildirimi — Japonca Kamera OCR Kök Neden Kanıtı ve Düzeltmesi

### 1.1. Doğrulanan Kök Nedenler
1. **Birincil Kök Neden (Eksik ML Kit Japonca Modeli & Yalnızca Latin Tanıyıcı):**
   - `gradle/libs.versions.toml` ve `app/build.gradle.kts` yalnızca `com.google.mlkit:text-recognition:16.0.1` (yalnızca Latin alfabesi) bağımlılığını içeriyordu; `com.google.mlkit:text-recognition-japanese` hiç ekli değildi.
   - Hem `ImageDocumentProcessor` (kamera/galeri görselleri) hem `PdfDocumentProcessor` (taranmış PDF sayfaları) yalnızca `TextRecognizerOptions.DEFAULT_OPTIONS` (Latin) kullanıyordu.
   - **Dosya seçme hattı neden çalışıyordu?** Dijital Japonca PDF (`PdfBox` UTF-8 metin katmanı), DOCX (XML UTF-8) ve TXT (UTF-8) dosyaları ML Kit OCR hattına hiç girmeden doğrudan Unicode metin olarak çıkarıldığı için çalışıyordu. Kamera fotoğrafı ise her zaman ML Kit Latin OCR hattından geçtiği için Kanji/Hiragana/Katakana karakterlerini okuyamıyordu.
2. **İkincil Kök Nedenler:**
   - `OfflineRuleBasedAnalyzer.createQuickSummary`: Yalnızca ASCII `[.!?]\s+` ve `length > 20` filtresi kullandığından boşluksuz `。`, `！`, `？` noktalama işaretli veya kısa Japonca cümlelerde başarısız oluyordu.
   - `PdfDocumentProcessor.mergeNativeAndOcrText`: `[^a-z0-9çğıöşü]+` filtresi karma PDF'lerdeki Japonca OCR satırlarını siliyordu (`[^\p{L}\p{N}]+` ile Unicode uyumlu hâle getirildi).
   - `DocumentChunker` ve `LocalRagRetriever`: Japonca noktalama (`。！？、`) ve CJK bigram tokenizasyonu eklendi.

### 1.2. Uygulanan Düzeltme ve Android 36 Gerçek ML Kit Doğrulaması
- Resmi gömülü (çevrimdışı) ML Kit Japonca tanıyıcı (`com.google.mlkit:text-recognition-japanese:16.0.1`) eklendi (+1,3 MB AAB artışı, 11 gömülü Japonca OCR modeli Release AAB içinde doğrulandı).
- Ortak `MultiScriptOcrEngine` + saf Kotlin `OcrScriptRouter` + `OcrImageExifHelper` (EXIF 0/90/180/270 rotasyon ve yüksek çözünürlük OOM koruması) hem kamera/galeri görsellerine hem taranmış PDF sayfalarına bağlandı.
- Saf Türkçe/İngilizce belgelerde Latin tanıyıcı %100 korunur; Japonca ve iki dilli Türkçe+Japonca belgelerde Japonca karakterler ve Türkçe diakritikler birlikte korunur.
- **Gerçek ML Kit Emülatör Testi (`Medium_Phone_API_36.1`):** `JapaneseMultiScriptOcrInstrumentedTest` **4 / 4 PASS** (Hiragana/Katakana/Kanji + Hızlı Özet, 90°/270° döndürülmüş kamera görüntüsü, Türkçe/İngilizce regresyon, boş görüntü).

---

## 2. Belge-Merkezli Ana Tarama Kotası ve Belge Başına Bağımsız Özellik Hakları

- **Ana Tarama Kotası:** `1 benzersiz belge = 1 tarama hakkı` (FREE = toplam 5 benzersiz belge, günlük reset yok). Hak yalnızca yeni benzersiz belge başarıyla çıkarılıp kaydedildiğinde atomik olarak düşer; iptal, başarısız OCR, boş belge veya aynı belge tekrarında hak düşmez.
- **Katmanlı Benzersiz Belge Kimliği (`DocumentIdentityResolver`):** Ham dosya SHA-256 + sunucu `fingerprintPolicy.ts` ile birebir aynı NFC/görünmez-karakter/boşluk normalize metin SHA-256 kimliği. Farklı açı/ışıkla tekrar çekilen fiziksel fotoğrafın OCR varyasyonu teknik sınır olarak raporlanır; gevşek benzerlik ile kota bypass yapılmaz.
- **Belge Başına Bağımsız Özellik Hakları (`limit = 1`):** `OCR_EXTRACTION`, `PDF_PROCESSING`, `DOCX_PROCESSING`, `TXT_PROCESSING`, `QUICK_SUMMARY`, `PDF_EXPORT`, `AI_ANALYSIS` (mevcut birleşik Gemini analizi), `DOCUMENT_QA` (kayıtlı yanıt cache), `DOCUMENT_COMPARE` (sıradan bağımsız A-B / B-A kanonik çift kimliği + kayıtlı sonuç cache).
- **0/5 Ana Kota Kuralı:** `0/5` durumunda yeni benzersiz belge engellenir; ancak mevcut 5 belgenin kullanılmamış özellikleri kullanılmaya ve kayıtlı sonuçları görüntülenmeye devam eder.
- **Backend (`functions/` & `firestore.rules`):** `registerDocumentScanGateway` ve `consumeDocumentFeatureGateway` (`europe-west1`, `enforceAppCheck=true`, `GEMINI_API_KEY` sırrına erişmez — en az yetki, `aiEnabled=false` iken çalışır) eklendi; `analyzeDocumentGateway` ve `getQuotaStatusGateway` geriye dönük uyumlu (`policyVersion=2`) güncellendi. `aiEnabled=false`, `internalTestOnly=true`, 0 canlı Gemini çağrısı ve 0 üretim Firestore veri mutasyonu korundu.

---

## 3. V9 Release Artefact ve Doğrulama Özeti

- **Unsigned V9 AAB:** `app/release/anla-closed-test-v9-unsigned.aab`
  - **Sürüm:** `versionCode = 9`, `versionName = "1.0.8"`, `applicationId = com.nasrii0133.anla`
  - **Boyut:** `43.250.157` byte
  - **SHA-256:** `65633FC60554FB68D9D4374BCA8DB716DF915EE5C610CC5052A28D45323B6A70`
  - **Önceki Artefact'lar Korundu:** V4, V5, V6, V7 ve V8 AAB dosyaları değiştirilmedi.
- **Test Sonuçları:**
  - Android Debug JVM: **218 / 218 PASS**
  - Android Release JVM: **218 / 218 PASS**
  - Android 36 Emülatör (Gerçek ML Kit Japonca OCR + Compose UI + Auth): **18 / 18 PASS** (`4/4` ML Kit Japonca OCR + `8/8` Tema/Kota/Özellik Hakları UI + `6/6` Auth/Profil UI)
  - Functions Unit: **28 / 28 PASS** (`eslint` + `tsc` 0 hata)
  - Firebase Local Emulator Suite: **26 / 26 PASS** (`17/17` Firestore Rules + `9/9` Functions Emulator)
  - Android Lint: **0 hata** (`28` uyarı)
  - Secret Scan: **0 bulgu**; Release DEX: `PlayIntegrity=2`, `DebugAppCheck=0`, `JapaneseTextRecognizerOptions=2`, `11` gömülü Japonca OCR modeli, `legacy AI=0`, `API key=0`.

---

## 4. GATE 12 Kanıta Dayalı Kapanış Denetimi Eki (30 Aralık 2026)

- **V9 Fiziksel Google Auth Doğrulaması (`VERIFIED PASS`):**
  - Kullanıcı V9 (`1.0.8` / `versionCode = 9`) imzalı AAB'yi Play Console Closed Testing (`ANLA-Test`) hattına yükledi ve gerçek cihazda Play Store üzerinden kurdu.
  - İlk denemede ekranda görünen gerçek Play Active App Signing SHA-1 (`F3:39:4F:D0:C6:3B:4F:44:EE:1D:EA:12:9E:5B:59:48:66:A7:6E:2B`) Firebase Console Android app kayıtlarına eklendi; yeni derleme gerektirmeden mevcut V9 kurulumunda Google ile giriş/kayıt çalıştı.
  - Salt okunur canlı Firebase doğrulaması (`30.12.2026`): `firebase.googleapis.com` üzerinde 4 SHA-1 (`cd10...` Debug, `5535...` Upload `key0`, `3141...` Play Classic, `f339...` Play Active) ve 3 SHA-256 (`4f77...`, `a197...`, `2c93...`) kayıtlı; `identitytoolkit` üzerinde toplam `5` kullanıcı (`google.com: 3`, `password: 3`) ile Google oturumunun canlı oluştuğu bağımsız doğrulandı.
  - **Üretim Güvenlik Sertleştirmesi:** `GoogleSignInErrorClassifier` içine `f339...` eklendi; normal son kullanıcı üretim derlemelerinde (`!BuildConfig.DEBUG && !BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS`) ham APK SHA-1 ve `[GOOGLE_OAUTH_*]` iç tanı kodlarının gösterimi kaldırıldı (dahili/debug derlemelerde korundu).
- **Canlı Production Güvenlik & Kota Durumu (`VERIFIED PASS`):**
  - Canlı 4 Cloud Functions v2 (`europe-west1`, `nodejs22`, `512MiB`): `getQuotaStatusGateway`, `registerDocumentScanGateway`, `consumeDocumentFeatureGateway`, `analyzeDocumentGateway`.
  - Canlı `systemConfig/aiControl`: `aiEnabled=false`, `internalTestOnly=true`, `freeAnalysisEnabled=false`, `premiumAnalysisEnabled=false`, `maintenanceMode=false`, `maxGlobalDailyRequests=1`, `maxGlobalDailyTokens=20000`, `maxTestDailyRequests=1`, `allowedTestUidsCount=1`.
  - Canlı `userQuotas`: `2` kayıt (`consumedUniqueDocuments=2` ve `1`), `userEntitlements`: `2` kayıt; hiçbir canlı kullanıcı verisi değiştirilmedi veya sıfırlanmadı.
- **Fiziksel Japonca Kamera OCR Durumu (`PENDING PHYSICAL VALIDATION`):**
  - Tüm otomatik ve Android 36 gerçek gömülü ML Kit Japonca OCR testleri **4/4 PASS** olmasına karşın, kullanıcının kız kardeşi tarafından yapılacak gerçek fiziksel kamera testi henüz tamamlanmadığından GATE 12 dürüstçe **`CONDITIONAL PASS / PENDING PHYSICAL VALIDATION (ONLY PHYSICAL JAPANESE CAMERA OCR REMAINING)`** olarak kayıt altına alınmıştır.
  - FAZ 6 (Google Play Billing) yerel kod, sunucu doğrulama/RTDN, emulator ve test uygulaması, V9 Closed Testing dağıtımına dokunmadan paralel olarak tamamlanmıştır (bkz. `docs/phase6/01_PHASE_6_GOOGLE_PLAY_BILLING_AND_READINESS.md`).
