# ANLA — Faz 5.1: Üyelik Modelleri, Kota Politikası ve Güvenli Mimari Hazırlığı Raporu

**Proje:** ANLA Android (`com.nasrii0133.anla`)  
**Çalışma Dalı:** `feat/ai-analysis`  
**Başlangıç Commit:** `07e24bcb49063eef16a8916141c709c9a6c68f76`  
**Tarih:** 25 Aralık 2026  

---

## 1. Fazın Amacı
Faz 5.1'in amacı; mevcut çalışan **Free 5 benzersiz belge** kotasını, misafir kullanımını, Firebase AI Logic + App Check yapısını ve Room belge geçmişini bozmadan ANLA'nın yeni üç kademeli üyelik (**FREE / PLUS / PRO**) domain modellerini, saf Kotlin kota politikası değerlendiricisini (`QuotaPolicyEvaluator`), gelecekteki sunucu tarafı doğrulama altyapısına uygun reaktif `EntitlementRepository` arayüzünü ve deterministik JVM birim testlerini eklemektir.

Bu fazda Google Play Billing, Cloud Functions, Firestore, Blaze plan değişikliği, sahte Premium etkinleştirme veya yeni AAB üretimi yapılmamıştır.

---

## 2. Başlangıç Git Durumu
- **Aktif branch:** `feat/ai-analysis`
- **Başlangıç Local HEAD:** `07e24bcb49063eef16a8916141c709c9a6c68f76` (`Belge geçmişi testleri ve gizlilik kontrolleri tamamlandı`)
- **Başlangıç Remote HEAD (`origin/feat/ai-analysis`):** `07e24bcb49063eef16a8916141c709c9a6c68f76` (birebir eşit)
- **Korunan ilgisiz çalışma ağacı öğeleri:** `.idea/gradle.xml`, `.idea/misc.xml`, `app/release/`, `store-assets/` (içindeki `week6/` 15 PNG dahil).

---

## 3. İncelenen Mevcut Sınıflar
- **Kota katmanı:** `QuotaModels.kt`, `DocumentQuotaManager.kt`, `DocumentQuotaRepository.kt` (`DataStoreDocumentQuotaRepository`), `DocumentFingerprint.kt`, `DocumentQuotaManagerTest.kt`
- **Uygulama ve UI katmanı:** `AnlaAppViewModel.kt`, `AnlaComponents.kt` (`AnlaQuotaCard`), `PremiumPlanScreen.kt`, `ProfileScreen.kt`, `HomeScreen.kt`, `ScanScreen.kt`
- **AI ve Kimlik Doğrulama:** `FirebaseAiTextGenerator.kt`, `GeminiDocumentAnalyzer.kt`, `DocumentQaService.kt`, `DocumentComparisonService.kt`, `FirebaseAuthRepository.kt`
- **Room kalıcı geçmiş:** `AnlaDatabase.kt`, `DocumentHistoryEntity.kt`, `DocumentHistoryDao.kt`, `DocumentHistoryRepository.kt`
- **Gradle yapılandırması:** `gradle/libs.versions.toml`, `build.gradle.kts`, `app/build.gradle.kts` (`Kotlin 2.0.21`, `AGP 8.13.2`, `compileSdk 36`, `minSdk 24`, `Firebase BoM 34.11.0`, `Room 2.7.2`, `KSP 2.0.21-1.0.28`).

---

## 4. Eski Kota Mimarisi
- Önceki yapı yalnızca iki seviyeli `SubscriptionTier` (`FREE`, `PREMIUM`) ve senkron `SubscriptionEntitlementProvider` (`FreeOnlyEntitlementProvider`) üzerinden çalışıyordu.
- `DataStoreDocumentQuotaRepository`, `anla_document_quota` DataStore içinde `used_document_count` ve `processed_document_hashes` (SHA-256) anahtarlarını `Mutex` ile atomik tutar; aynı belgenin tekrarında `AlreadyCounted` döndürür, başarısız/iptal işlemlerde hak düşmez.
- `QuotaModels.kt` içinde eski tekil plan sabiti `PLANNED_PREMIUM_MONTHLY_PRICE_TRY = "24,99 TL/ay"` yalnızca `PremiumPlanScreen.kt` (2 satır) tarafından kullanılıyordu.

---

## 5. Yeni Üyelik Modelleri
Yeni `com.nasrii0133.anla.subscription` paketi (saf Kotlin, Android/Compose/Firebase/Room/DataStore bağımlılığı yok) oluşturuldu:
- **`PlanTier`:** `FREE`, `PLUS`, `PRO` (`requiresAccount`, `isPaidTier`, `googlePlayProductId`).
- **`SubscriptionStatus`:** `NONE`, `ACTIVE`, `GRACE_PERIOD`, `ON_HOLD`, `PAUSED`, `CANCELLED`, `EXPIRED`, `REVOKED` (Google Play API'den gelen durumların Faz 5.5'te sunucuda açık mapping ile dönüştürüleceği uygulama içi durum modeli).
- **`EntitlementSource`:** `LOCAL_FREE`, `SERVER_VERIFIED`, `CACHED_DISPLAY_ONLY`, `UNKNOWN`.
- **`SubscriptionCatalog`:** `anla_plus` (`39,99 TL/ay` planlanan referans, aylık `100` benzersiz belge), `anla_pro` (`79,99 TL/ay` planlanan referans, sayısal belge kotası yok), `FREE` (`0 TL`, toplam `5` benzersiz belge).
- **`UserEntitlement`:** Gizlilik dostu domain/UI modeli (`plan`, `subscriptionStatus`, `userId`, `productId`, `periodStartMillis`, `periodEndMillis`, `autoRenewing`, `verifiedAtMillis`, `source`, `freeUsedDocuments`, `plusCycleUsedDocuments`, `currentCycleId`). `purchaseToken`, API anahtarı, parola veya e-posta kesinlikle içermez (yansıma testi ile doğrulanmıştır).
- **`FairUsePolicyConfig` & `FairUseUsageSnapshot`:** Pro teknik adil kullanım ayarları (kullanıcı belge kotasından ayrı).
- **`ProcessingCompletionOutcome`:** `SUCCEEDED`, `FAILED`, `CANCELLED`.
- **`QuotaDecision` (sealed interface):** `Allowed`, `AlreadyCounted`, `LimitReached`, `AccountRequired`, `EntitlementExpired`, `TemporarilyUnavailable`, `RateLimited`, `InvalidRequest`.

---

## 6. Yeni Kota Politikası
`QuotaPolicyEvaluator.kt` saf Kotlin domain sınıfı olarak oluşturuldu:
- `evaluateDocumentAccess(QuotaEvaluationRequest): QuotaDecision`:
  - Null/eksik `entitlement`, boş `documentHash`, negatif kullanım sayacı veya negatif zaman damgasını güvenli reddeder.
  - Yinelenen `operationId` için idempotent `AlreadyCounted` döndürür.
  - `EntitlementSource.UNKNOWN` ve ücretli planlarda `CACHED_DISPLAY_ONLY` / `LOCAL_FREE` kaynaklarının yeni yetki üretmesini engeller.
  - Free 5 belge, Plus aylık 100 belge (fatura dönemi `cycleId` ayrımıyla) ve Pro sınırsız + ayrı teknik hız/eşzamanlılık kurallarını değerlendirir.
- `shouldConsumeQuotaOnCompletion(outcome)`: Yalnızca `SUCCEEDED` durumunda `true`; `FAILED` ve `CANCELLED` durumlarında `false`.
- `evaluatePurchaseEligibility(entitlement, targetPlan)`: Plus/Pro satın alımında misafir kullanıcı için `AccountRequired` döndürür.
- `evaluateFairUse(config, usage)`: Pro teknik eşzamanlılık (`1`), dakikalık (`5`) ve günlük (`150`) başlangıç öneri sınırlarını belge kotasından ayrı denetler.

---

## 7. Eski Model ile Yeni Model Arasındaki Uyumluluk
- `QuotaModels.kt` içindeki `SubscriptionTier` (`FREE`, `PREMIUM`), `DocumentQuotaState`, `SubscriptionEntitlementProvider` ve `FreeOnlyEntitlementProvider` korundu; böylece `DataStoreDocumentQuotaRepository`, `DocumentQuotaManager` ve mevcut 10 `DocumentQuotaManagerTest` testi kırılmadan çalışmaya devam eder.
- `FREE_PLAN_DOCUMENT_LIMIT = SubscriptionCatalog.FREE_DOCUMENT_LIMIT` olarak tek kaynağa bağlandı.
- Çift yönlü uyumluluk köprüleri eklendi: `SubscriptionTier.toPlanTier()` ve `PlanTier.toLegacySubscriptionTier()`.
- Eski `PLANNED_PREMIUM_MONTHLY_PRICE_TRY` (`24,99 TL/ay`) kaldırıldı; `PremiumPlanScreen.kt` yeniden tasarlanmadan yalnızca iki fiyat/buton etiketi `SubscriptionCatalog` (`Plus 39,99 TL/ay • Pro 79,99 TL/ay` — planlanan) ile hizalandı.

---

## 8. Entitlement Repository Kararı
Mevcut `SubscriptionEntitlementProvider` yalnızca senkron `fun currentTier(): SubscriptionTier` döndürdüğü ve `userId`, `Flow`, `Loading/Ready/Error`, sunucu yenilemesi ve kullanıcı değişiminde önbellek temizliği gereksinimlerini karşılamadığı için yeni `EntitlementRepository` arayüzü ve `EntitlementLoadState` oluşturuldu.

Üretim varsayılanı olan `LocalFreeEntitlementRepository`, sunucu tarafı doğrulama kurulana kadar **yalnızca `PlanTier.FREE` (`EntitlementSource.LOCAL_FREE`)** döndürür; üretimde hiçbir koşulda sahte Plus/Pro yetkisi vermez ve `clearCachedEntitlementForUserSwitch` ile hesap geçişinde önceki kullanıcının önbellek kaydını temizler.

---

## 9. Free / Plus / Pro Kuralları
- **FREE (`0 TL`):** Toplam `5` benzersiz belge, misafir erişimi açık, aynı SHA-256 tekrarında hak düşmez, başarısız/iptal işlemde hak düşmez, Room geçmişi korunur.
- **PLUS (`anla_plus`, planlanan `39,99 TL/ay`):** Aylık `100` benzersiz belge, Google Play fatura dönemine bağlı (`cycleId`), aynı dönemde aynı SHA-256 tekrar sayılmaz, yeni dönemde tekrar analiz yeni dönemin kotasından sayılır, Firebase Google/e-posta hesabı zorunlu.
- **PRO (`anla_pro`, planlanan `79,99 TL/ay`):** Sayısal belge kotası yok; kullanıcı belge kotasından bağımsız teknik adil kullanım kurallarına tabi (başlangıç önerisi: eşzamanlı `1`, dakikada `5`, günde `150`, `180.000` karakter, `10` bölüm — iç Gemini parça çağrıları ayrı belge olarak sayılmaz), Firebase Google/e-posta hesabı zorunlu.

---

## 10. Abonelik Durumları
- **`ACTIVE`:** `periodEndMillis` dolmadıkça geçerli; dönem bittiğinde `EntitlementExpired`.
- **`CANCELLED`:** Mevcut ödeme dönemi (`periodEndMillis`) sonuna kadar haklar korunur; dönem sonunda `EntitlementExpired`.
- **`GRACE_PERIOD`:** Ödeme yeniden deneme penceresinde (`now < periodEndMillis`) haklar geçici olarak korunur; süre aşımında `EntitlementExpired`.
- **`ON_HOLD` / `PAUSED`:** `TemporarilyUnavailable` (ücretli kota ödeme/duraklatma çözülene kadar askıda).
- **`EXPIRED` / `REVOKED` / `NONE`:** `EntitlementExpired`.
- **İleride Google Play eşlemesi (Faz 5.4–5.5):** Play Billing `ProductDetails` gerçek yerel fiyatı sağlayacak; `purchases.subscriptionsv2.get` + RTDN (Pub/Sub) sunucuda bu durumlara dönüştürülecek ve sunucu tarafından `acknowledge` edilecektir.

---

## 11. Test Sonuçları
### Bu Fazda Yeniden Çalıştırılan Testler (`testDebugUnitTest`)
- **Toplam JVM Birim Testi:** **130 / 130 PASS** (`0` başarısız, `0` hata, `0` atlanan)
  - Önceki mevcut JVM testleri (regresyon): **99 / 99 PASS** (`DocumentQuotaManagerTest` 10/10, `DocumentHistoryUnitTest` 25/25, `FirebaseAuthRepositoryTest` 17/17, `MultiFormatDocumentProcessorsTest` 13/13, `FirebaseAiLogicMigrationTest` 10/10, `TtsPlaybackTrackerTest` 6/6, `LocalRagRetrieverTest` 5/5, `TtsTextChunkerTest` 4/4, `NavigationAndDocumentArchitectureTest` 4/4, `AnalysisExportFormattingTest` 3/3, `ComparisonFormattingTest` 1/1, `ExampleUnitTest` 1/1).
  - Yeni Faz 5.1 JVM testleri (`SubscriptionPolicyUnitTest`): **31 / 31 PASS** (istenen 30 senaryonun tamamı + `UserEntitlement` gizlilik yansıma testi).

### Bu Fazda Yeniden Çalıştırılmayan Önceki Faz 4 Emülatör / Canlı Testleri
- Android emülatör enstrümantasyon testleri (önceki Faz 4 sonucu: `55/55` çevrimdışı + `1/1` E2E + `4/4` canlı Firebase AI) bu fazda **yeniden çalıştırılmadı**; gerekçesi: Faz 5.1 yalnızca saf Kotlin domain modelleri, kota politikası ve `PremiumPlanScreen` üzerinde iki planlanan etiket metni içerir; Room şeması, DAO, OCR, Firebase Auth, Firebase AI Logic, Navigasyon veya DataStore akışına dokunulmamıştır.

---

## 12. Build Sonuçları
- `.\gradlew.bat assembleDebug testDebugUnitTest lintDebug assembleRelease lintVitalRelease --offline --no-daemon`: **BUILD SUCCESSFUL** (`1m 44s`).
- **Kotlin derleme uyarıları:** `0`
- **Yeni eklenen bağımlılık:** `0` (`billing`, `firestore`, `functions` eklenmedi; `FORBIDDEN_DEP_HITS=0`).
- **APK boyutları:** `app-debug.apk` `73,10 MB` (`76.646.777` B) • `app-release-unsigned.apk` `64,70 MB` (`67.846.457` B).

---

## 13. Lint Sonuçları
- **`lintDebug`:** **0 hata**, `25` uyarı (Faz 4 ile birebir aynı — `22` harici/bağımlılık uyarısı + `3` mevcut stil uyarısı; Faz 5.1 **0 yeni uyarı** ekledi).
- **`lintVitalRelease`:** **0 hata** (`PASS`).

---

## 14. Güvenlik Sınırları
- `QuotaPolicyEvaluator` istemci tarafı domain politikasıdır; **ücretli Plus/Pro yetkisinin tek yetkili kaynağı değildir**.
- `EntitlementSource.CACHED_DISPLAY_ONLY` yalnızca çevrimdışı UI gösterimi içindir; yeni ücretli işlem yetkisi vermez.
- Üretim kodunda sahte Plus/Pro etkinleştirmesi yoktur (`LocalFreeEntitlementRepository` ve `FreeOnlyEntitlementProvider` yalnızca `FREE` döndürür).
- Gizli bilgi ve eski fiyat taraması (`SECRET_OR_STALE_PRICE_HITS=0`): API anahtarı, debug token, özel anahtar veya `24,99` kalıntısı yoktur.
- `UserEntitlement` gizlilik yansıma testi (`s31`): `purchaseToken`, `token`, `apiKey`, `password`, `secret`, `email` alanı yoktur.

---

## 15. Henüz Yapılmayan İşlemler (Sonraki Fazlar)
- Google Play Billing Library entegrasyonu (`anla_plus`, `anla_pro` gerçek fiyat ve satın alma akışı — Faz 5.4).
- Firebase Cloud Functions v2 + Cloud Firestore + Google Play Developer API (`purchases.subscriptionsv2.get`) + RTDN/Pub/Sub abonelik doğrulama ve sunucu `acknowledge` (Faz 5.5).
- Merkezi **Cloud Functions AI Gateway** (`ANLA Android → Firebase Auth / App Check → Cloud Functions AI Gateway → Sunucu kota/üyelik kontrolü → Gemini → Başarılı işlem sonrası kota kesinleştirme → Room geçmişi` — Faz 5.6).
- Yeni `PremiumPlanScreen` / `ProfileScreen` paket karşılaştırma ve abonelik yönetimi arayüzü (Faz 5.3).
- Yeni imzalı AAB üretimi, sürüm artışı ve Release Play Integrity canlı doğrulaması (Faz 5.8).

---

## 16. Misafir Kota Güvenliği İçin Açık Riskler
- Mevcut Free 5 belge kotası yalnızca cihaz içi DataStore'da tutulur; kullanıcı uygulama verilerini temizlerse veya uygulamayı silip yeniden yüklerse yerel sayaç sıfırlanabilir.
- Mevcut istemci Firebase AI Logic çağrılarında App Check yalnızca uygulamanın orijinal APK olduğunu doğrular; kullanıcı bazlı 5 belge iş kuralını sunucu tarafında zorlayamaz.
- Hedef mimaride misafir kullanıcıya Google/e-posta zorunluluğu getirilmeden **Firebase Anonymous Auth** veya uygun sunucu kimliklendirme + App Check birleşimi Faz 5.5–5.6'da değerlendirilecektir.

---

## 17. Gateway İçin Idempotency ve Eşzamanlılık Riskleri
- **Idempotency:** Ağ kopması veya yeniden deneme sırasında aynı isteğin iki kez kota düşmesini önlemek için her analiz isteği istemcide benzersiz bir `operationId` (UUID) taşımalı ve sunucu tarafında Firestore işlem kaydı ile tekilleştirilmelidir (`QuotaPolicyEvaluator` bu alanı şimdiden destekler).
- **Eşzamanlılık:** Aynı kullanıcının iki cihazdan veya paralel tıklamayla aynı anda kota sınırını aşmasını önlemek için Cloud Functions AI Gateway içinde **Firestore Transaction** tabanlı atomik ön-rezervasyon / kesinleştirme ve kullanıcı başına eşzamanlı 1 işlem kilidi gereklidir.
- **Bağlantı kesilmesi vs sunucu tamamlanması:** Sunucu Gemini yanıtını ürettikten sonra istemcinin ağı koparsa, aynı `operationId` ile tekrar sorgulandığında veya sonuç kesinleştirildiğinde kota çifte düşülmemeli; Gemini hata/iptal durumunda kota kesinleştirilmemelidir.
- **Gizlilik:** AI Gateway ham belge içeriğini ve OCR metnini kalıcı veritabanına veya loglara yazmamalı, yalnızca bellek içinde işleyip yanıtı döndürmelidir.

---

## 18. İstemci Hash Güvenilirliği
- Mevcut akışta belge SHA-256 özeti istemcide (`DocumentFingerprint`) hesaplanır; bu yerel Free tekilleştirmesi için yeterlidir ancak kötü niyetli bir istemci her yeni belge için sabit bir sahte hash göndererek sunucudaki "aynı hash tekrar sayılmaz" kuralını suiistimal etmeye çalışabilir.
- **Faz 5.6 çözümü:** Cloud Functions AI Gateway'e gelen belge metni veya metin parçalarının sunucu tarafında yeniden normalize edilip **sunucu tarafı SHA-256** ile doğrulanması (ve istemci hash'inin tek başına güvenilmez kabul edilmesi) gerekecektir.

---

## 19. Firebase Blaze Öncesi Maliyet ve Konsol İhtiyaçları
- Faz 5.1'de Firebase Console ve Google Play Console'da **hiçbir işlem yapılmamıştır** ve hiçbir maliyet oluşmamıştır.
- Faz 5.5–5.6'ya geçilmeden önce `anla-f9e70` için gerekecek harici adımlar:
  1. Firebase **Blaze** planına geçiş + aylık bütçe uyarısı tanımlama.
  2. **Cloud Firestore** veritabanı oluşturma ve salt-okunur istemci güvenlik kuralları.
  3. Google Play Console: Ödeme profili, `anla_plus` ve `anla_pro` abonelik ürünleri, Lisans Test kullanıcıları, Google Play Android Developer API + Service Account ve Cloud Pub/Sub RTDN bağlantısı.
  4. Eski istemci Gemini API anahtarının Google AI Studio / Google Cloud'dan manuel iptali.

---

## 20. Faz 5.2'ye Geçiş Kriterleri
- `130 / 130` JVM testi yeşil (**SAĞLANDI**).
- `assembleDebug`, `assembleRelease`, `lintDebug`, `lintVitalRelease` 0 hata / 0 Kotlin uyarısı (**SAĞLANDI**).
- Free 5 belge kotası ve Room geçmişi regresyonsuz korunmuş (**SAĞLANDI**).
- Üretim kodunda sahte Premium yok (**SAĞLANDI**).
- **Sonraki adım (Faz 5.2):** `AnlaAppViewModel` içine `EntitlementRepository` (`LocalFreeEntitlementRepository`) ve `QuotaPolicyEvaluator` bağlanarak Free kota + misafir/hesap geçiş izolasyonunun mevcut ViewModel akışıyla hizalanması.

---

## 21. Değiştirilen ve Eklenen Dosyalar
- **Yeni eklenenler:**
  - `app/src/main/java/com/nasrii0133/anla/subscription/SubscriptionModels.kt`
  - `app/src/main/java/com/nasrii0133/anla/subscription/QuotaPolicyEvaluator.kt`
  - `app/src/main/java/com/nasrii0133/anla/subscription/EntitlementRepository.kt`
  - `app/src/test/java/com/nasrii0133/anla/subscription/SubscriptionPolicyUnitTest.kt`
  - `ANLA_Faz_5_1_Uyelik_Modelleri_ve_Kota_Politikasi_Raporu.md`
- **Değiştirilenler:**
  - `app/src/main/java/com/nasrii0133/anla/quota/QuotaModels.kt`
  - `app/src/main/java/com/nasrii0133/anla/ui/PremiumPlanScreen.kt`

---

## 22. Bilinen Eksikler ve Varsayımlar
- Google Play Billing kütüphane sürümü Faz 5.4 öncesinde resmi Google dokümantasyonundan yeniden doğrulanarak eklenecektir.
- Pro adil kullanım sayısal eşikleri (`1` eşzamanlı, `5`/dk, `150`/gün) yapılandırılabilir başlangıç önerisidir; gerçek kullanım verisi olmadan nihai kabul edilmemiştir.
- Release Play Integrity henüz canlı doğrulanmamıştır (`NOT TESTED`).

---

## 23. Faz 4 Regresyon Durumu
- Room şeması (`app/schemas/.../1.json`), `AnlaDatabase`, `DocumentHistoryEntity`, `DocumentHistoryDao`, `DocumentHistoryRepository`, `DocumentsScreen` ve `HistoryDetailScreen` hiç değiştirilmemiştir.
- `DocumentHistoryUnitTest`: **25 / 25 PASS** (bu fazda yeniden çalıştırıldı).
- Faz 4 teknik raporu ve `store-assets/week6/` (15 PNG) aynen korunmuştur.

---

## 24. Nihai PASS / FAIL Tablosu

| Kontrol | Durum | Kanıt |
| --- | --- | --- |
| Üyelik modelleri (`FREE/PLUS/PRO`, `SubscriptionStatus`, `UserEntitlement`) | **PASS** | `SubscriptionModels.kt` (saf Kotlin, 0 dış bağımlılık) |
| `QuotaPolicyEvaluator` saf Kotlin domain politikası | **PASS** | `QuotaPolicyEvaluator.kt` (Android/Firebase bağımlılığı yok) |
| `EntitlementRepository` + `LocalFreeEntitlementRepository` | **PASS** | `EntitlementRepository.kt` (üretimde yalnızca `FREE`) |
| Eski Free 5 belge kotası & geriye dönük uyum | **PASS** | `DocumentQuotaManagerTest` `10/10 PASS`, `QuotaModels.kt` köprüleri |
| Eski `24,99 TL/ay` temizliği & yeni katalog hizalaması | **PASS** | `SECRET_OR_STALE_PRICE_HITS=0`, `SubscriptionCatalog` (`39,99` / `79,99`) |
| Yeni Faz 5.1 JVM birim testleri | **PASS** | `SubscriptionPolicyUnitTest`: `31 / 31 PASS` |
| Mevcut JVM regresyon testleri | **PASS** | `99 / 99 PASS` (toplam `130 / 130 PASS`) |
| `assembleDebug` & `assembleRelease` | **PASS** | `BUILD SUCCESSFUL`, `0` Kotlin uyarısı |
| `lintDebug` & `lintVitalRelease` | **PASS** | `0` hata (`lintDebug`: 25 mevcut uyarı, 0 yeni) |
| Üretimde sahte Premium & gizli bilgi taraması | **PASS** | `0` sahte Premium aktivasyonu, `0` sızıntı, `0` yasak bağımlılık |
| Android enstrümantasyon / canlı Firebase testleri | **NOT RE-RUN** | Faz 5.1 kapsamı saf Kotlin domain + 2 etiket; önceki Faz 4 sonuçları (`55/55` + `4/4` canlı) geçerli |
| Release Play Integrity | **NOT TESTED** | İmzalı Google Play Kapalı Test aşamasında doğrulanacak |
| Google Play Billing / Cloud Functions / Firestore | **NOT APPLICABLE (Faz 5.1 kapsam dışı)** | Faz 5.4–5.6'ya bırakıldı |
