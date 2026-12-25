# ANLA — Faz 5.3 Hedef Sunucu Mimarisi, Firestore Veri Modeli ve Güvenli Geçiş Planı

**Tarih:** 25 Aralık 2026  
**Proje:** ANLA (`com.nasrii0133.anla`)  
**Firebase Project ID:** `anla-f9e70`  
**Dal:** `feat/ai-analysis`  
**Durum:** Yalnızca yerel mimari hazırlık ve tasarım (Üretim deploy yapılmamıştır — `MANUAL APPROVAL REQUIRED`)

---

## 1. Mevcut Mimari vs. Hedef Sunucu Yetkili Mimari

```text
MEVCUT (Faz 5.2 - Korunuyor):
ANLA Android
├── Firebase Auth (Google + E-posta + Misafir)
├── Firebase App Check (Debug: DebugAppCheckProvider / Release: Play Integrity)
├── Local Room v1 (anla_document_history.db, backup hariç)
├── Local OCR (ML Kit Text Recognition 16.0.1) + PDFBox + DOCX + TXT
├── DataStore (anla_document_quota — 5 benzersiz belge, yerel SHA-256)
├── QuotaEntitlementCoordinator + LocalFreeEntitlementRepository
└── FirebaseAiTextGenerator (Firebase AI Logic SDK 17.10.1 -> gemini-3.5-flash-lite)
        ├── GeminiDocumentAnalyzer
        ├── DocumentQaService (Local RAG)
        └── DocumentComparisonService

HEDEF (Faz 5.4+ - Blaze + Cloud Functions Onayı Sonrası):
ANLA Android
├── Firebase Auth + App Check (Play Integrity)
├── Local Room (çevrimdışı geçmiş) + Local OCR + PDF/DOCX/TXT
├── DataStore (Yalnızca cache / çevrimdışı UI gösterimi — yetki otoritesi DEĞİL)
├── FutureServerEntitlementRepository + QuotaEntitlementCoordinator
└── SecureAnalysisGateway (HttpsCallable -> Cloud Functions 2nd Gen)
        │
        ▼
Firebase Cloud Functions 2nd Gen (Node.js 22 LTS, europe-west1, minInstances=0, maxInstances=10)
├── Firebase Auth ID Token Doğrulaması
├── Firebase App Check Enforcement (enforceAppCheck: true)
├── Request Validation + Sunucu SHA-256 İçerik Parmak İzi
├── Global Kill Switch & Maintenance Check (systemConfig/aiControl)
├── Atomik Firestore Transaction:
│   ├── Idempotency kontrolü (userOperations/{operationId})
│   ├── Stale reservation kurtarma (TTL: 90s)
│   ├── Plan/Entitlement doğrulama (userEntitlements/{uid})
│   ├── Kullanıcı eşzamanlılık + dakikalık/günlük hız & token bütçesi
│   ├── Global günlük istek & token tavanı (systemUsage/{YYYY-MM-DD})
│   └── Rezervasyon yazma (status: RESERVED)
├── [Transaction Dışı] Server-side Gemini Provider (@google/genai)
│   └── maxOutputTokens + thinkingBudget kontrolü + usageMetadata kaydı
└── Atomik Commit / Release:
    ├── Başarı: Benzersiz belge slotu (yeni belgeyse) + gerçek token sayaçları + COMPLETED
    └── Hata/İptal: Benzersiz belge hakkı düşülmez + aktif kilit serbest + FAILED/CANCELLED
```

---

## 2. Mevcut AI Çağrı Noktaları ve Gateway Geçiş Matrisi

ANLA'nın tüm canlı AI çağrıları tek bir soyutlama (`AiTextGenerator` → `FirebaseAiTextGenerator`) üzerinden akmaktadır; doğrudan REST/HTTP çağrısı bulunmamaktadır.

| # | Dosya | Sınıf | Fonksiyon | Model | İşlem | Faz 5.4 Gateway Geçiş Yöntemi |
|---|---|---|---|---|---|---|
| 1 | `app/src/main/java/com/nasrii0133/anla/analysis/FirebaseAiTextGenerator.kt` | `FirebaseAiTextGenerator` | `generate(request)` | `gemini-3.5-flash-lite` (varsayılan) | Tekil Gemini çağrısı, timeout (45s), retry (2s, 5s) | Faz 5.4'te feature flag ile `SecureAnalysisGateway` adaptörüne yönlendirilecek; Faz 5.3'te **dokunulmadı**. |
| 2 | `app/src/main/java/com/nasrii0133/anla/analysis/GeminiDocumentAnalyzer.kt` | `GeminiDocumentAnalyzer` | `analyze(text)` → `analyzeSinglePrompt` | `DEFAULT_MODEL` (`gemini-3.5-flash-lite`) | Kısa belge tek istek (≤24.000 kar.), uzun belge parça (≤10) + sentez | `GatewayOperationType.DOCUMENT_ANALYSIS` + benzersiz `OperationId`. |
| 3 | `app/src/main/java/com/nasrii0133/anla/rag/DocumentQaService.kt` | `DocumentQaService` | `askQuestion(...)` | `DEFAULT_MODEL` | Yerel TF-IDF RAG bağlamı (≤5 parça, ≤3.800 kar.) ile soru-cevap | `GatewayOperationType.DOCUMENT_RAG` + `OperationId`. |
| 4 | `app/src/main/java/com/nasrii0133/anla/compare/DocumentComparisonService.kt` | `DocumentComparisonService` | `compare(...)` | `DEFAULT_MODEL` | İki belgenin temsili parçaları (belge başı ≤6 parça, ≤3.600 kar.) karşılaştırması | `GatewayOperationType.DOCUMENT_COMPARE` + `OperationId`. |
| 5 | `app/src/main/java/com/nasrii0133/anla/viewmodel/AnlaAppViewModel.kt` | `AnlaAppViewModel` | `runGeminiAnalysis()`, `askDocumentQuestion()`, `runDocumentComparison()` | Yukarıdaki 3 servis üzerinden | UI tetikleme, iptal, geçmişe kayıt | İstemci tarafında `OperationId.generate()` üretip gateway çağrısına iletecek; tekrar denemede aynı `OperationId` korunacak. |

**Doğrudan AI çağrısı bulunmayan akışlar:** Hızlı Özet (`OfflineRuleBasedAnalyzer`), Room Geçmiş görüntüleme/arama/filtreleme, PDF dışa aktarma, TTS, OCR (ML Kit cihaz içi).

---

## 3. Sunucu AI Sağlayıcı Karşılaştırması (Seçenek A vs. B vs. C)

| Kriter | Seçenek A: Gemini Developer API + `@google/genai` (Sunucu) | Seçenek B: Vertex AI + `@google/genai` (Sunucu) | Seçenek C: Mevcut Firebase AI Logic (İstemci) + Ek Önlemler |
|---|---|---|---|
| **Mevcut ANLA uyumluluğu** | Yüksek (`SecureAnalysisGateway` hazır) | Yüksek (`@google/genai` aynı SDK, `vertexai: true`) | En yüksek (zaten çalışıyor) |
| **API anahtarı / IAM** | Secret Manager (`GEMINI_API_KEY` sunucuda; 6 sürüm & 10.000 erişim/ay ücretsiz) | IAM Service Account (anahtar yok, Cloud Functions kimliğiyle doğrudan çağrı) | İstemcide gizli Gemini anahtarı yok (Firebase proxy + App Check) |
| **Ön ödeme / Faturalandırma** | Paid Tier için **Prepay (min. \$5)**; bakiye \$0 olunca otomatik durur (Auto-reload kapalıysa) | Postpaid Google Cloud Billing (otomatik sert tavan yok) | Gemini Developer API ücretsiz/paid katmanı veya Vertex AI |
| **\$300 Free Trial kredisi** | **Kullanılamaz** (Google AI Studio hariç) | **16 Kasım 2026 sonrası yeni/yükseltilen hesaplarda kullanılamaz** | Geçersiz (ücretsiz katman harici) |
| **Fiyat (`gemini-2.5-flash-lite`)** | \$0.10 / 1M input, \$0.40 / 1M output+thinking | \$0.10 / 1M input, \$0.40 / 1M output+thinking | Aynı model ücretleri |
| **Spend Cap desteği** | Prepay bakiye sınırı + Cloud Functions Spend Cap | Firebase AI Logic / Cloud Functions Spend Cap (gecikmeli, sert tavan değil) | Firebase AI Logic Spend Cap (gecikmeli) |
| **Sunucu kotası / Kill Switch** | **Tam kontrol** (Firestore transaction + rate limit + token budget + kill switch) | **Tam kontrol** (Firestore transaction + rate limit + token budget + kill switch) | **Zayıf** — istemci manipülasyonuna açık; sunucu-yetkili 5 belge kotası uygulanamaz |
| **Veri gizliliği (Paid Tier)** | Ücretli katmanda model eğitimi için kullanılmaz | Kurumsal veri koruması (model eğitimi yok) | Ücretsiz katmanda Google ürün geliştirme kullanımı riski |
| **Migration karmaşıklığı** | Orta (Cloud Functions + Secret Manager) | Orta (Cloud Functions + Vertex AI API + IAM) | Düşük ama sunucu kotasını çözmez |

### Önerilen Seçenek (Faz 5.3 Kararı)
- **Kısa/Orta Vadeli Öneri: Seçenek A (Cloud Functions 2nd Gen + `@google/genai` + Gemini Developer API Paid Prepay — Auto-reload KAPALI) + ekonomik model `gemini-2.5-flash-lite`.**
  - **Gerekçe 1 (Maliyet Güvenliği):** Prepay bakiye (ör. \$5 başlangıç, Auto-reload kapalı) gerçek bir finansal sigorta sağlar; Spend Cap gecikmesi olsa bile bakiye bitince ek fatura oluşmaz.
  - **Gerekçe 2 (Tam Otorite):** Sunucu kotası (5 benzersiz belge), idempotency, rate limit, token bütçesi ve acil durum kill switch tek noktadan uygulanır.
  - **Gerekçe 3 (Düşük Kilitlenme):** `@google/genai` birleşik SDK kullanıldığı için ileride kurumsal gereksinim doğarsa tek yapılandırma parametresiyle (`vertexai: true`) Seçenek B'ye (Vertex AI) geçiş mümkündür.
- **Faz 5.3 Koruma Kuralı:** Mevcut çalışan **Firebase AI Logic (Seçenek C)** entegrasyonu bu fazda **KESİNLİKLE kaldırılmamıştır**; Blaze ve sunucu doğrulaması tamamlanana kadar üretim uygulaması çalışmaya devam eder.

---

## 4. Firestore Veri Modeli ve Gizlilik Politikası

| Koleksiyon / Yol | Amaç | İstemci Okuma | İstemci Yazma | Saklanmayan Hassas Alanlar |
|---|---|---|---|---|
| `users/{uid}` | Temel kullanıcı meta verisi | Yalnızca kendi `uid` | **DENIED** (Admin SDK) | Parola, token, ham belge |
| `userQuotas/{uid}` | Sunucu yetkili kota, hız ve token sayaçları | Yalnızca kendi `uid` | **DENIED** | Ham metin, dosya yolu |
| `userEntitlements/{uid}` | Sunucu doğrulamalı üyelik katmanı (FREE/PLUS/PRO) | Yalnızca kendi `uid` | **DENIED** | `purchaseToken` (ayrı sunucu içi doğrulama koleksiyonunda tutulur) |
| `userDocumentFingerprints/{uid}/items/{fp}` | Benzersiz belge SHA-256 parmak izleri | Yalnızca kendi `uid` | **DENIED** | Ham OCR metni, belge URI, başlık |
| `userOperations/{operationId}` | Atomik rezervasyon, idempotency, gerçek `usageMetadata` | Yalnızca kendi `uid` (`get` only, `list` denied) | **DENIED** | Ham prompt / ham AI metni |
| `systemConfig/aiControl` | Global kill switch, bakım modu, global günlük limitler | **DENIED** | **DENIED** | — |
| `systemUsage/{YYYY-MM-DD}` | Global günlük istek ve token toplamları | **DENIED** | **DENIED** | Kullanıcı PII |

### Document Fingerprint Politikası ve Mahremiyet Değerlendirmesi
- İstemciden gönderilen SHA-256 dosya hash'i (`clientDocumentHash`) **körü körüne güvenilir kabul edilmez**.
- Sunucu (`functions/src/security/fingerprintPolicy.ts`), gelen normalize edilmiş metin (Unicode NFC + boşluk normalize) üzerinden kendi deterministik SHA-256 parmak izini (`serverDocumentFingerprint`) hesaplar.
- **Riskler ve Önlemler:**
  1. *Manipülasyon riski:* İstemci hep aynı sahte hash'i göndererek 5 belge sınırını aşmaya çalışabilir → Sunucu kendi metin hash'ini hesapladığı için bu saldırı engellenir.
  2. *Aynı belge tekrar maliyeti:* Kullanıcı aynı belgeyi defalarca gönderip benzersiz belge kotası tüketmeden AI çağrısı yapabilir → Aynı belge tekrarları benzersiz belge hakkı tüketmese de **dakikalık (3/dk), günlük istek (20/gün) ve günlük token (100.000/gün)** limitlerine tabidir.
  3. *Korelasyon / Sözlük saldırısı riski:* Kısa ve standart metinlerin düz SHA-256 hash'i eşleştirilebilir; bu nedenle `userDocumentFingerprints/{uid}/items/{fp}` koleksiyonu diğer kullanıcılara tamamen kapalıdır ve Faz 5.4'te sunucu-taraflı per-project HMAC-SHA256 (Secret Manager pepper) ile güçlendirilmesi önerilir.

---

## 5. Atomik Rezervasyon, Idempotency ve Kurtarma (Recovery) Tasarımı

### İşlem Yaşam Döngüsü
`PENDING` → `RESERVED` → `PROCESSING` → `COMPLETED` | `FAILED` | `CANCELLED` | `EXPIRED` | `UNKNOWN`

### 8 Adımlı Firestore Transaction (Gemini Çağrısından ÖNCE)
1. Kullanıcı kotasını (`userQuotas/{uid}`) oku (yoksa FREE=5 varsayılanıyla başlat).
2. Mevcut `userOperations/{operationId}` belgesini kontrol et:
   - Farklı `uid` veya farklı `requestFingerprint` → `IDEMPOTENCY_CONFLICT` (reddet).
   - `COMPLETED` → Yeni Gemini çağrısı yapmadan idempotent başarı dön.
   - `RESERVED`/`PROCESSING` → `OPERATION_IN_PROGRESS` (çift çağrıyı önle).
3. Belge parmak izinin (`userDocumentFingerprints/{uid}/items/{fp}`) kayıtlı olup olmadığını kontrol et.
4. `userEntitlements/{uid}` üzerinden etkin planı doğrula (Faz 5.3'te yalnız FREE).
5. Kullanıcı eşzamanlılık (`<=1`), dakikalık (`<=3`), günlük istek (`<=20`) ve günlük token (`<=100.000`) limitlerini denetle.
6. Global kill switch (`systemConfig/aiControl`) ve global günlük istek/token tavanını (`systemUsage/{day}`) denetle.
7. `userOperations/{operationId}` kaydını `RESERVED` + `expirationAtMs = now + 90s` olarak yaz; `activeOperationsCount` ve `minuteRequestCount` sayaçlarını artır.
8. Transaction'ı commit et. **Gemini API çağrısı KESİNLİKLE transaction dışında yapılır.**

### Kurtarma Senaryoları
| Senaryo | Sunucu / İstemci Davranışı | Benzersiz Belge Hakkı |
|---|---|---|
| **Stale reservation (Function crash)** | `expirationAtMs` (90s) aşılınca bir sonraki istekte veya zamanlanmış temizlikte `EXPIRED` işaretlenir, `activeOperationsCount` düşürülür. | Tüketilmez |
| **Gemini timeout (belirsiz durum)** | `GatewayRetryPolicy` otomatik ikinci çağrı YAPMAZ (`isAmbiguousTimeout=true`); rezervasyon serbest bırakılır, kullanıcı bilinçli tekrar başlatır. | Tüketilmez |
| **Gemini başarı / Firestore commit hatası** | Operasyon TTL sonrası kurtarılır; loglarda `usageMetadata` izlenir. | Çift tüketim olmaz |
| **Client iptali (Cancellation)** | İstemci coroutine iptali yayılır; sunucu hata/iptal yakalarsa `CANCELLED` yazar ve kilidi açar. | Tüketilmez |
| **Duplicate request (aynı `operationId`)** | İkinci Gemini çağrısı yapılmaz; mevcut sonuç/durum döndürülür. | Çift tüketim olmaz |
| **Parallel request (eşzamanlı 2 istek)** | Firestore transaction seri işler; ikinci istek `RATE_LIMITED` alır. | Limit aşılamaz |

---

## 6. DataStore → Sunucu Migration Planı ve Misafir/Hesap Politikası

### Hedef Kaynak Önceliği (`GatewayMigrationAdapter`)
1. `SERVER_VERIFIED` sunucu anlık görüntüsü (tek yetkili otorite)
2. `CACHED_DISPLAY_ONLY` önbellek (yalnızca UI gösterimi — ücretli yetki ve sunucu AI erişimi **vermez**)
3. `LOCAL_FREE` çevrimdışı durum (yerel Hızlı Özet, OCR ve Room geçmişi için)
4. `UNKNOWN` / hata durumu

### Mevcut DataStore Koruma ve Geçiş Kuralları
- Mevcut DataStore dosya adı (`anla_document_quota`) ve anahtarları (`used_document_count`, `processed_document_hashes`) **bozulmamıştır**.
- Room v1 şeması (`app/schemas/com.nasrii0133.anla.history.AnlaDatabase/1.json`) **değiştirilmemiştir**.
- **Yerel sayaç güvenilirlik kuralı:** Yerel DataStore'daki `usedDocuments` değeri sunucuya körü körüne "yetkili kota" olarak aktarılmaz (çünkü kullanıcı uygulama verisini temizleyerek yerel sayacı sıfırlayabilir).
- **Adalet ve Risk Dengesi:**
  - *Haksız ek hak riski:* Mevcut cihazda 3 belge işlemiş kullanıcı sunucuya ilk kez giriş yaptığında sunucu 0'dan başlarsa +3 ek ücretsiz hak kazanabilir.
  - *Hak kaybı riski:* Başka cihazdan giriş yapan kullanıcıda eski cihaz verisini zorla düşmek haksız hak kaybı doğurabilir.
  - *Önerilen İlk Senkronizasyon Politikası:* İlk kimlik doğrulamalı sunucu anlık görüntüsünde sunucu `0/5` ile başlar (mevcut kapalı test kullanıcıları hak kaybetmez); tek seferlik yumuşak geçiş avantajı global günlük limit + token bütçesi ile sınırlandırılır.
- **Misafir Kullanıcı Politikası:** Misafir kullanıcılar cihaz içi OCR, Hızlı Özet, Room geçmişi, TTS ve PDF export özelliklerini ücretsiz kullanmaya devam edebilir. Faz 5.4'te sunucu-yetkili AI Gateway etkinleştirildiğinde sunucu AI çağrıları için **Firebase Authentication (Google veya E-posta girişi)** zorunlu tutulması önerilir (Anonymous Auth kullanılmamakta olup yeni hesap açma istismarı App Check + Play Integrity + e-posta doğrulama + global günlük limit ile sınırlandırılacaktır).
- **Geri Alınabilirlik (Rollback):** Android tarafında tek bir feature flag (`USE_SERVER_AI_GATEWAY = false` varsayılan) ile acil durumda yerel Firebase AI Logic yoluna sıfır şema değişikliğiyle dönülebilir.

---

## 7. App Check, Play Integrity ve Eski Gemini API Anahtarı Durumu

- **Debug App Check:** `app/src/debug/java/com/nasrii0133/anla/security/AppCheckProviderInstaller.kt` → `DebugAppCheckProviderFactory` (yalnızca `debugImplementation`, release APK'da derlenmez).
- **Release App Check:** `app/src/release/java/com/nasrii0133/anla/security/AppCheckProviderInstaller.kt` → `PlayIntegrityAppCheckProviderFactory` (`releaseImplementation`).
- **Debug Token Güvenliği:** Repo içinde hardcoded debug token bulunmamaktadır.
- **Canlı Play Integrity Durumu:** `RELEASE PLAY INTEGRITY LIVE: NOT TESTED` (mevcut debug App Check canlı PASS sonucu release doğrulaması olarak sayılmaz; Play Console kapalı test imzalı AAB üzerinden doğrulanmalıdır).
- **Eski Gemini API Anahtarı:** Kaynak kod, `local.properties`, `app/build.gradle.kts` ve Debug/Release APK taramasında eski doğrudan Gemini API anahtarı (`GEMINI_API_KEY` / `AQ.Ab8...`) **0 eşleşme** ile temizdir. Ancak eski anahtarın dış konsoldan (Google AI Studio / Google Cloud Credentials) kullanıcı tarafından manuel iptali hâlâ beklemektedir (`MANUAL APPROVAL REQUIRED`).
