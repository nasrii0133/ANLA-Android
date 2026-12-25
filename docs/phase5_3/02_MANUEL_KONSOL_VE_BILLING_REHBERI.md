# ANLA — Faz 5.3 Manuel Konsol Kontrol Rehberi, Billing Doğrulama ve Maliyet Koruma Checklist

**Kontrol Tarihi:** 25 Aralık 2026  
**Proje:** ANLA (`com.nasrii0133.anla`)  
**Firebase Project ID:** `anla-f9e70`  
**ÖNEMLİ UYARI:** Bu rehberdeki hiçbir konsol değişikliği Faz 5.3 kapsamında otomatik olarak uygulanmamıştır. Ücret doğurabilecek veya bulut yapılandırmasını değiştirecek her adım **`MANUAL APPROVAL REQUIRED`** olarak işaretlenmiştir.

---

## 1. Firebase Console Manuel Kontrol Tablosu

| Ekran Yolu | Kontrol Edilecek Alan | Beklenen Durum | Ücret Riski | Onay Durumu |
|---|---|---|---|---|
| Firebase Console → `anla-f9e70` → **Project settings → General** | Project ID & Android app (`com.nasrii0133.anla`) | `anla-f9e70` ve doğru SHA-1/SHA-256 sertifikaları | Yok | Salt okunur kontrol |
| Firebase Console → **Usage and billing → Details & settings** | Mevcut plan (`Spark` / `Blaze`) | Planın doğrulanması (yerel koddan kesin doğrulanamaz) | Yok (salt okunur) | Salt okunur kontrol |
| Firebase Console → **Usage and billing → Modify plan** | Spark → Blaze yükseltme ekranı | Bağlanacak Cloud Billing hesabı seçimi | **Yüksek** (kullandıkça öde açılır) | **`MANUAL APPROVAL REQUIRED`** |
| Firebase Console → **Usage and billing → Details & settings → Budget alerts** | Mevcut bütçe uyarıları | Kullanıcının kendi seçeceği bütçe + %50 / %90 / %100 e-posta eşikleri | Yok (bütçe uyarısı ücretsiz) | **`MANUAL APPROVAL REQUIRED`** |
| Firebase Console → **Usage and billing → Spend caps** | **Firebase AI Logic Spend Cap** | Ayrı hizmet bazlı harcama tavanı (gecikmeli sigorta; kesin sert tavan değildir) | Yok (koruma mekanizması) | **`MANUAL APPROVAL REQUIRED`** |
| Firebase Console → **Usage and billing → Spend caps** | **Cloud Functions Spend Cap** | Functions için ayrı hizmet bazlı harcama tavanı (AI Logic ile birleştirilemez) | Yok (koruma mekanizması) | **`MANUAL APPROVAL REQUIRED`** |
| Firebase Console → **App Check → APIs** | Firebase AI Logic & Cloud Functions enforcement durumu | Debug/Release istemciler hazır olmadan enforcement açılmamalı | Yanlış açılırsa istemci 401/403 alır | **`MANUAL APPROVAL REQUIRED`** |
| Firebase Console → **Firestore Database** | Veritabanı oluşturulmuş mu, bölge (`europe-west1`) | Faz 5.3'te production Firestore oluşturulmadı | Ücretsiz kota üstü ücretli | **`MANUAL APPROVAL REQUIRED`** |

---

## 2. Google Cloud Console Manuel Kontrol Tablosu

| Ekran Yolu | Kontrol Edilecek Alan | Beklenen Durum | Ücret Riski | Onay Durumu |
|---|---|---|---|---|
| Google Cloud Console → **Billing → Account management** | Bağlı Billing Account & para birimi | Aktif faturalandırma hesabı ve para birimi (USD/TRY) | Ödeme yöntemi gerekir | **`MANUAL APPROVAL REQUIRED`** |
| Google Cloud Console → **Billing → Credits / Free Trial** | \$300 / 90 gün Free Trial uygunluğu | Kişisel hesaba erişim olmadan doğrulanamaz. **Not:** 16 Kasım 2026 sonrası yeni/yükseltilen hesaplarda \$300 kredi Vertex AI/Gemini API için **kullanılamaz**. | Yanlış varsayım doğrudan kart ücreti doğurur | Salt okunur kontrol |
| Google Cloud Console → **Billing → Budgets & alerts** | Aylık bütçe + e-posta / Pub/Sub bildirimleri | Kullanıcının belirleyeceği tavan için %25, %50, %80, %100 uyarıları (bildirim gönderir, **hizmeti otomatik durdurmaz**) | Ücretsiz | **`MANUAL APPROVAL REQUIRED`** |
| Google Cloud Console → **APIs & Services → Enabled APIs** | `cloudfunctions.googleapis.com`, `run.googleapis.com`, `cloudbuild.googleapis.com`, `artifactregistry.googleapis.com`, `secretmanager.googleapis.com`, `firestore.googleapis.com` | Yalnızca gerekli API'ler etkinleştirilmeli | Kullanım kotası üstü ücretli | **`MANUAL APPROVAL REQUIRED`** |
| Google Cloud Console → **Artifact Registry → Repositories** | Container image boyutu & **Cleanup Policy** | 0.5 GB/ay ücretsiz sınırı aşmamak için eski image revizyonlarını silen cleanup kuralı | >0.5 GB için ~\$0.10/GB-ay | **`MANUAL APPROVAL REQUIRED`** |
| Google Cloud Console → **Cloud Build → History** | Aylık build dakikası | 2.500 build-dakika/ay (`e2-standard-2`) ücretsiz sınırın altında kalma | Aşım ücretli | Salt okunur kontrol |
| Google Cloud Console → **IAM & Admin → Quotas** | Gemini API / Cloud Functions günlük ve dakikalık kotaları | API bazlı sert tavan kotaları | Koruma mekanizması | **`MANUAL APPROVAL REQUIRED`** |

---

## 3. Google AI Studio Manuel Kontrol Tablosu

| Ekran Yolu | Kontrol Edilecek Alan | Beklenen Durum | Ücret Riski | Onay Durumu |
|---|---|---|---|---|
| Google AI Studio → **API keys** | Proje bağlantısı (`anla-f9e70`) ve eski anahtar listesi | Eski istemci Gemini API anahtarının tespiti ve manuel iptal hazırlığı | Anahtar sızıntısı riski | **`MANUAL APPROVAL REQUIRED`** |
| Google AI Studio → **Billing / Plan** | Free Tier vs. Paid Tier (**Prepay**) durumu | Paid Tier seçilecekse **Prepay bakiye (min. \$5)** ve **Auto-reload: KAPALI** | Ön ödeme tutarı kadar sınırlı risk | **`MANUAL APPROVAL REQUIRED`** |
| Google AI Studio → **Pricing / Rate Limits** | `gemini-2.5-flash-lite` vs `gemini-3.5-flash-lite` güncel birim fiyat & RPM/TPM/RPD | `gemini-2.5-flash-lite` (\$0.10/\$0.40) doğrulaması | Bilgi kontrolü | Salt okunur kontrol |

### Örnek Maliyet Koruma Seçenekleri (Kullanıcı Bütçesi Varsayılmamıştır)
> **Not:** Kullanıcının kesin aylık bütçesi bilinmediği için sabit bir TL bütçesi tanımlanmamıştır. Aşağıdakiler yalnızca mimari koruma seçenekleridir:
- **Seçenek 1 — Sıfır Ek Bakiye / Yerel Geliştirme:** Blaze açılmadan yerel Firebase Emulator + `MockGeminiProvider` ile tüm sunucu/kurallar/gateway akışlarının testi (Maliyet: \$0).
- **Seçenek 2 — Kontrollü Kapalı Test (Prepay Sigortalı):** Blaze açılır, Functions `minInstances=0` / `maxInstances=10` tutulur, Gemini Developer API için **Auto-reload KAPALI** tek seferlik küçük Prepay bakiye (min. \$5) tanımlanır + Firebase AI Logic & Cloud Functions ayrı Spend Cap'leri + Cloud Billing bütçe bildirimleri + Firestore `systemConfig/aiControl` global günlük 100 istek sınırı devreye alınır.
- **Önemli Uyarı:** Firebase Spend Cap **kesin/anlık fatura tavanı değildir**; telemetri gecikmesi (birkaç dakika, yoğun API'lerde ~10 dk) nedeniyle eşik üstü küçük aşımlar faturalandırılabilir. Bu yüzden Spend Cap, sunucu-taraflı kill switch ve Prepay (Auto-reload kapalı) ile birlikte kullanılmalıdır.

---

## 4. Eski Gemini API Anahtarı Manuel İptal Rehberi (`MANUAL APPROVAL REQUIRED`)

Faz 5.3 güvenlik taraması sonucunda kaynak kodda, `local.properties` dosyasında, Gradle yapılandırmasında ve güncel Debug/Release APK ikililerinde eski doğrudan Gemini API anahtarı bulunmamaktadır. Mevcut çalışan ANLA uygulaması Gemini'ye **Firebase AI Logic SDK (`17.10.1`)** üzerinden erişmektedir.

**İptal Öncesi Doğrulama Adımları:**
1. Google AI Studio → **API keys** ve Google Cloud Console → **APIs & Services → Credentials** ekranında eski anahtarı (son karakterleriyle) ayırt edin; Firebase'in otomatik oluşturduğu Android `google-services.json` anahtarıyla **karıştırmayın**!
2. Eski anahtarın son 7 günde trafik almadığını (0 istek) grafikten doğrulayın.
3. Doğrulama tamamlandığında yalnızca eski doğrudan Gemini API anahtarını **Delete / Revoke** edin (`MANUAL APPROVAL REQUIRED`).
4. İptal sonrasında ANLA uygulamasının Firebase AI Logic üzerinden çalışmaya devam ettiğini tek bir doğrulama testiyle kontrol edin.

---

## 5. Yerel Sistem Kurulum Gereksinimleri (Emulator İçin — `MANUAL APPROVAL REQUIRED`)

Bu bilgisayarda Faz 5.3 kontrolünde tespit edilen araç durumu:
- **Java:** Android Studio JBR ile **OpenJDK 21.0.8** mevcut (`C:\Program Files\Android\Android Studio\jbr\bin\java.exe`).
- **Node.js / npm:** Kurulu değil (`NOT_FOUND`).
- **Firebase CLI:** Kurulu değil (`NOT_FOUND`).

Kullanıcı onayı sonrası yerel TypeScript derleme ve Firebase Emulator testlerini çalıştırmak için gereken komutlar:
```powershell
# 1. Node.js 22 LTS kurulumu (MANUAL APPROVAL REQUIRED)
winget install OpenJS.NodeJS.LTS

# 2. Firebase CLI kurulumu (MANUAL APPROVAL REQUIRED)
npm install -g firebase-tools

# 3. Functions bağımlılıkları, lint, build ve birim testleri (Yerel, $0 maliyet)
cd C:\Users\Public\Documents\AndroidProjects\ANLA\functions
npm install
npm run lint
npm run build
npm test

# 4. İzole demo projesiyle Firestore Rules Emulator testleri (Yerel, $0 maliyet)
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
cd C:\Users\Public\Documents\AndroidProjects\ANLA
firebase emulators:exec --project demo-anla-local --only firestore "npm --prefix functions run test:rules"
```

---

## 6. Maliyet Koruma Checklist (27 Madde)

| # | Maliyet Koruma Mekanizması | Durum | ANLA Teknik Uygulanabilirlik ve Sınırlama Notu |
|---|---|---|---|
| 1 | Billing budget alert | `REQUIRES MANUAL APPROVAL` | Google Cloud Console'da ücretsiz kurulur; yalnızca bildirim/PubSub üretir, harcamayı otomatik durdurmaz. |
| 2 | Firebase AI Logic Spend Cap | `AVAILABLE WITH LIMITATION` | Preview özellik; tek proje & tek servis kapsamlıdır, ~birkaç dk–10 dk gecikme nedeniyle kesin sert tavan değildir (`REQUIRES MANUAL APPROVAL`). |
| 3 | Cloud Functions Spend Cap | `AVAILABLE WITH LIMITATION` | Preview özellik; AI Logic'ten ayrı tanımlanmalıdır; gecikmeli çalışır (`REQUIRES BLAZE`, `REQUIRES MANUAL APPROVAL`). |
| 4 | Provider-specific quota (RPM/TPM/RPD) | `REQUIRES MANUAL APPROVAL` | Google Cloud / AI Studio API kotaları üzerinden konsoldan kısıtlanabilir. |
| 5 | Requests per minute (RPM) | `AVAILABLE` | `functions/src/quota/quotaPolicyEngine.ts` içinde kullanıcı başı 3 istek/dk olarak tanımlandı. |
| 6 | Tokens per minute (TPM) | `AVAILABLE WITH LIMITATION` | Sunucu kodunda günlük token bütçesi + API seviyesi TPM kotası ile birlikte uygulanır. |
| 7 | Requests per day (RPD) | `AVAILABLE` | Kullanıcı başı 20/gün ve global 100/gün (`systemUsage/{day}`) olarak kodlandı. |
| 8 | Token estimate (pre-flight) | `AVAILABLE` | `functions/src/cost/tokenBudget.ts` (Türkçe 3.3 kar/token) + Faz 5.4'te `@google/genai` `countTokens` ile doğrulanabilir. |
| 9 | Actual usage metadata | `AVAILABLE` | `@google/genai` `response.usageMetadata` (`promptTokenCount`, `candidatesTokenCount`, `thoughtsTokenCount`) desteği şemada hazır (`userOperations` & `systemUsage`). |
| 10 | `maxOutputTokens` | `AVAILABLE` | Mevcut Android kodunda eksikti; sunucu gateway yapılandırmasında `2048` tavanı tanımlandı. |
| 11 | Thinking limit (`thinkingConfig`) | `AVAILABLE` | Thinking token'ları output fiyatından faturalanır; sunucu gateway'de `thinkingBudgetTokens = 0` (veya `LOW`) politikası eklendi. |
| 12 | Cloud Functions `maxInstances` | `AVAILABLE` | `functions/src/index.ts` içinde `maxInstances: 10` olarak tanımlandı (`REQUIRES BLAZE`). |
| 13 | Cloud Functions `minInstances = 0` | `AVAILABLE` | Boşta bekleme ücreti (idle billing) sıfırlandı (`minInstances: 0`). |
| 14 | Cloud Functions `concurrency` | `AVAILABLE` | 2nd Gen `cpu: 1` + `concurrency: 20` ile gereksiz container çoğalması azaltıldı. |
| 15 | Cloud Functions `timeout` | `AVAILABLE` | `timeoutSeconds: 60` ile sonsuz/asılı istek maliyeti sınırlandı. |
| 16 | Firestore read/write optimizasyonu | `AVAILABLE` | İşlem başı ~6 okuma + ~3 yazma (2 transaction); günlük 50K okuma / 20K yazma ücretsiz katmanında kalır. |
| 17 | Firestore document size | `AVAILABLE` | Ham OCR metni ve AI yanıt gövdesi Firestore'da saklanmaz; belgeler <1 KB tutulur. |
| 18 | Artifact Registry storage | `AVAILABLE WITH LIMITATION` | 0.5 GB/ay ücretsiz; her deploy eski container bırakabileceğinden cleanup policy (`REQUIRES MANUAL APPROVAL`) zorunludur. |
| 19 | Cloud Build frequency | `AVAILABLE WITH LIMITATION` | 2.500 build-dk/ay ücretsiz; gereksiz sık deploy'dan kaçınılmalıdır (`REQUIRES BLAZE`). |
| 20 | Secret Manager usage | `AVAILABLE WITH LIMITATION` | 6 aktif sürüm + 10.000 erişim/ay ücretsiz; cold-start başına 1 kez `defineSecret` ile okunarak 10K sınırı korunur (`REQUIRES BLAZE`). |
| 21 | Logging volume | `AVAILABLE WITH LIMITATION` | Ham belge/prompt loglanmaz; yalnızca kısa yapısal hata/durum logları yazılır. |
| 22 | Log retention | `REQUIRES MANUAL APPROVAL` | Cloud Logging varsayılan 30 gün saklama süresi konsoldan kontrol edilmelidir. |
| 23 | Monitoring | `REQUIRES MANUAL APPROVAL` | Cloud Monitoring + Billing uyarıları Blaze geçişinde etkinleştirilmelidir. |
| 24 | Global kill switch | `AVAILABLE` | `systemConfig/aiControl` (`aiEnabled`, `maintenanceMode`, `freeAnalysisEnabled`, `premiumAnalysisEnabled`) — kapalıyken 0 Gemini çağrısı. |
| 25 | User-level kill switch | `AVAILABLE WITH LIMITATION` | Faz 5.4'te `userQuotas/{uid}` içine `blocked: boolean` alanı eklenerek bireysel blokaj genişletilebilir. |
| 26 | Feature flag (client rollback) | `AVAILABLE` | Mevcut Firebase AI Logic yolu korunuyor; Faz 5.4 geçişi geri alınabilir bayrakla yapılacak. |
| 27 | Manual billing disable procedure | `REQUIRES MANUAL APPROVAL` | Acil durumda Google Cloud Console → Billing → Disable billing (tüm ücretli servisleri durdurur) veya `systemConfig/aiControl.aiEnabled = false`. |
