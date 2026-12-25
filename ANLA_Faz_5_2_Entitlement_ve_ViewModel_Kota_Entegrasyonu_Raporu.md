# ANLA — Faz 5.2: Entitlement Repository ve ViewModel Kota Entegrasyonu Teknik Raporu

**Proje:** ANLA Android (`com.nasrii0133.anla`)  
**Çalışma Dalı:** `feat/ai-analysis`  
**Başlangıç Commit:** `250d70b3b4028c8e8e00c2d54d43be389805da7f`  
**Tarih:** 25 Aralık 2026  

---

## 1. Fazın Amacı ve Başlangıç Referansı (Bölüm 1–3)
Faz 5.2'nin amacı; Faz 5.1'de oluşturulan saf Kotlin üyelik/kota modellerini (`SubscriptionModels`, `QuotaPolicyEvaluator`, `EntitlementRepository`, `LocalFreeEntitlementRepository`) gerçek uygulama akışına (`AnlaAppViewModel` ve Compose ekranları) güvenli biçimde bağlamak, tek gerçek kota kaynağını korumak ve ilk açılıştaki yüklenme/hata durumlarını tutarlı yönetmektir.

- **Başlangıç Git Durumu:** `feat/ai-analysis`, `LOCAL == origin/feat/ai-analysis == 250d70b3b4028c8e8e00c2d54d43be389805da7f`, `git diff --check` temiz; `.idea/`, `app/release/`, `store-assets/week6/` (15 PNG) ve `reports/ANLA_Hafta_6_Gelisim_Raporu_EKRAN_GORUNTULU.pdf` korundu.
- **Faz 5.1 Referansı Doğrulandı:** Kotlin `2.0.21`, AGP `8.13.2`, Gradle `8.13`, Room `2.7.2`, KSP `2.0.21-1.0.28`, Firebase BoM `34.11.0`, `130/130` JVM testi, `0` yasak bağımlılık.
- **Kapsam Sınırı:** Google Play Billing, BillingClient, Purchase Token, Firebase Blaze, Firestore, Cloud Functions, sahte Plus/Pro yetkisi, Room şema değişikliği, `versionCode` artışı ve yeni AAB üretimi bu fazda **yapılmamıştır**.

---

## 2. Mevcut Mimari Analizi ve Tek Gerçek Kota Kaynağı (Bölüm 4–9)
- **Eski Kota Akışı:** `AnlaAppViewModel` doğrudan `quotaManager.quotaStateFlow` okuyup `checkBeforeProcessing` / `commitSuccessfulProcessing` çağırıyordu. `DocumentQuotaState(isLoaded = false)` başlangıç değerinde `remainingDocuments = 5` döndüğü için `AnlaQuotaCard` DataStore yüklenene kadar kısa süre yanlış `5 / 5` gösterebiliyordu.
- **Tek Gerçek Kota Kaynağı (Korundu):** Kalıcı ücretsiz kullanım verisi (SHA-256 parmak izleri ve kullanılan belge sayısı) yalnızca **`DataStoreDocumentQuotaRepository` / `DocumentQuotaManager`** içinde tutulur. İkinci bir sayaç (SharedPreferences, Room tablosu veya ViewModel sayacı) oluşturulmadı.
- **Yeni Koordinasyon Mimarisi (`com.nasrii0133.anla.subscription`):**
  - **[EntitlementQuotaUiState.kt](file:///C:/Users/Public/Documents/AndroidProjects/ANLA/app/src/main/java/com/nasrii0133/anla/subscription/EntitlementQuotaUiState.kt):** Tüm ekranların paylaştığı tek immutable UI state ve saf Kotlin `EntitlementQuotaUiStateMapper` (`isLoading`, `activePlan`, `subscriptionStatus`, `entitlementSource`, `totalDocuments`, `usedDocuments`, `remainingDocuments`, `isQuotaExhausted`, `errorMessage`, `lastDecisionMessage`). UI tarafında tekrar kalan hak formülü yazılmaz.
  - **[QuotaEntitlementCoordinator.kt](file:///C:/Users/Public/Documents/AndroidProjects/ANLA/app/src/main/java/com/nasrii0133/anla/subscription/QuotaEntitlementCoordinator.kt):** `DocumentQuotaManager`, `EntitlementRepository` (`LocalFreeEntitlementRepository`) ve `QuotaPolicyEvaluator`'ı tek noktada koordine eden saf Kotlin sınıfı (Android Context ve Compose bağımlılığı yok; döngüsel bağımlılık yok).
  - **`LocalFreeEntitlementRepository` Üretim Davranışı:** `freeUsedCountProvider = { quotaManager.getCurrentState().usedDocuments }` üzerinden mevcut DataStore kaynağını okur; üretimde **yalnızca `PlanTier.FREE`**, `SubscriptionStatus.NONE` ve `EntitlementSource.LOCAL_FREE` üretir.
  - **`QuotaPolicyEvaluator` Entegrasyonu:** `AnlaAppViewModel` içinde `canStartCameraCapture()`, `processDocumentUri()` ve `processCompareDocumentUri()` artık belge işleme öncesi `quotaEntitlementCoordinator.evaluateDocumentAccess(documentHash)` kararını, işlem sonunda ise `finishDocumentProcessing(documentHash, ProcessingCompletionOutcome.SUCCEEDED / FAILED / CANCELLED)` metodunu kullanır.

---

## 3. ViewModel, StateFlow, DataStore ve İşlem Senaryoları (Bölüm 10–18)
- **StateFlow ve Coroutine Yönetimi:** `AnlaAppViewModel.quotaState` doğrudan `quotaEntitlementCoordinator.quotaState`'i paylaşır (çift DataStore collector oluşmaz). `entitlementQuotaState` `SharingStarted.WhileSubscribed(5_000L)` ile yaşam döngüsüne uyumludur. `CancellationException` hiçbir catch bloğunda yutulmaz.
- **DataStore Uyumluluğu & SHA-256 Tekilleştirme:** Mevcut `anla_document_quota` anahtarları (`used_document_count`, `processed_document_hashes`) ve SHA-256 normalizasyonu değişmeden korundu; yeniden açılışta kota korunur.
- **Mevcut İşlem Türlerine Göre Kota Tüketim Tablosu (Korundu):**

| İşlem / Akış | Ön Kontrol | Tüketim Noktası | Tekrar Belge (Aynı SHA-256) | Hata / İptal |
| --- | --- | --- | --- | --- |
| Kamera tarama başlatma | `canStartCameraCapture()` (`QuotaPolicyEvaluator`) | OCR başarılı olunca | Yeni çekim farklı hash üretebilir | Tüketmez |
| Birincil belge (`processDocumentUri`) | `evaluateDocumentAccess(hash)` | `DocumentProcessingResult.Extracted` sonrası | `AlreadyCounted` — düşmez | `FAILED`/`CANCELLED` — düşmez |
| Karşılaştırma slotları (`processCompareDocumentUri`) | `evaluateDocumentAccess(hash)` | `DocumentProcessingResult.Extracted` sonrası | `AlreadyCounted` — düşmez | `FAILED`/`CANCELLED` — düşmez |
| Gemini AI / Hızlı Özet / RAG / Karşılaştırma çalıştırma | Yok (belge zaten çıkarılmış) | Ek hak düşmez | Ek hak düşmez | Ek hak düşmez |
| Room Geçmiş / Detay / TTS / PDF / Kopyala | Yok | Ek hak düşmez | Ek hak düşmez | Ek hak düşmez |

- **Paralel İşlem Koruması:** `DataStoreDocumentQuotaRepository` içindeki `Mutex` + atomik `dataStore.edit` ile aynı hash 8 paralel çağrıda tam 1 kez, 10 farklı paralel belgede en fazla kalan hak kadar tüketilir (kalan hak asla negatif olmaz).
- **Hesap Geçişleri:** `authUserIdFlow` değiştiğinde `clearCachedEntitlementForUserSwitch(previousUid)` çağrılır; giriş, çıkış veya hesap değişimi asla sahte Premium oluşturmaz. Misafir ve hesap Room geçmişi ayrımı korunur. Mevcut yerel DataStore kotası cihaz kapsamındadır; sunucu tarafı hesap-kota birleştirmesi Faz 5.5–5.6 kapsamındadır.

---

## 4. Ekran Entegrasyonları ve Regresyon Koruma (Bölüm 19–32)
- **Ana Ekran (`HomeScreen`), Tarama (`ScanScreen`), Profil (`ProfileScreen`):** Tümü `AnlaNavHost` üzerinden ortak `entitlementQuotaState` ve `onRetryQuota = { viewModel.refreshEntitlementAndQuota() }` ile `AnlaQuotaCard`'a bağlandı. İlk yüklemede yanlış `5 / 5` yerine `"Kota bilgisi yükleniyor…"` gösterilir; hata durumunda mevcut yerel FREE kotası korunur ve `"Tekrar Dene"` sunulur.
- **Premium Ekranı (`PremiumPlanScreen`):** Minimum güvenli entegrasyonla gerçek `entitlementQuotaState` (`Mevcut Plan: Ücretsiz`) ve `SubscriptionCatalog` referans fiyatlarını (`Plus 39,99 TL/ay`, `Pro 79,99 TL/ay` — henüz satın alınabilir değil; ileride Play Billing lokalize fiyatları ile değişecek) gösterir. Eski `24,99 TL/ay` tamamen yoktur; sahte satın alma/aktif rozet yoktur.
- **Kota Dolu Durumu & Belgelerim / Room:** Kota `0 / 5` olsa bile `Belgelerim`, `HistoryDetailScreen`, TTS, PDF dışa aktarma, kopyalama ve önceden işlenmiş belgelerin tekrar açılması sorunsuz çalışır.
- **Çevrimdışı & Özellik Regresyonu:** Uçak modunda soğuk açılışta yerel kota (`Kalan: X / 5 belge`) çökmeden okunur (`OFFLINE_FATAL_COUNT=0`). Firebase Auth, Firebase AI Logic, RAG, Karşılaştırma, OCR, TTS, PDF dışa aktarma ve Room 2.7.2 hiç bozulmadı.

---

## 5. Gizlilik, Güvenlik ve Üretim Taramaları (Bölüm 33–36, 51–54)
- **Üretimde Sahte Premium Kontrolü:** `LocalFreeEntitlementRepository` ve `FreeOnlyEntitlementProvider` yalnızca `FREE` döndürür; `EntitlementQuotaUiStateMapper` sunucu doğrulanmamış (`CACHED_DISPLAY_ONLY`, `LOCAL_FREE`, `UNKNOWN`) veya hatalı kaynaklara asla `PLUS`/`PRO` yetkisi vermez.
- **Statik Kod Taraması (`app/src/main`):** `DEP_FORBIDDEN_HITS=0` (Billing, Firestore, Cloud Functions yok). `MAIN_FORBIDDEN_HITS=1` (yalnızca `SubscriptionModels.kt:126` KDoc yorumu: *"purchaseToken... tutulmaz"* — işlevsel kodda `0` eşleşme).
- **APK İkili Taraması:**
  - `app-debug.apk` (`77.516.754` B / `73,93 MB`): `keyField=False`, `directUrl=False`, `debugAppCheck=True`, `playIntegrity=False`, `billing=False`, `roomDb=True`.
  - `app-release-unsigned.apk` (`67.864.129` B / `64,72 MB`): `keyField=False`, `directUrl=False`, **`debugAppCheck=False`**, **`playIntegrity=True`**, `billing=False`, `roomDb=True`.
- **Room Şema & DataStore Kontrolü:** `app/schemas/.../1.json` ve Room dosyaları hiç değişmedi; Android Auto Backup hariç tutması korundu; `UserEntitlement` hassas veri (e-posta, token, URI) içermez.

---

## 6. Dosya Değişiklikleri (Bölüm 37–39)
- **Eklenen dosyalar:**
  - `app/src/main/java/com/nasrii0133/anla/subscription/EntitlementQuotaUiState.kt`
  - `app/src/main/java/com/nasrii0133/anla/subscription/QuotaEntitlementCoordinator.kt`
  - `app/src/test/java/com/nasrii0133/anla/subscription/EntitlementIntegrationUnitTest.kt`
  - `app/src/androidTest/java/com/nasrii0133/anla/subscription/EntitlementQuotaUiInstrumentedTest.kt`
  - `app/src/androidTest/java/com/nasrii0133/anla/subscription/Phase52ScreenshotInstrumentedTest.kt`
  - `ANLA_Faz_5_2_Entitlement_ve_ViewModel_Kota_Entegrasyonu_Raporu.md`
- **Değiştirilen dosyalar:**
  - `app/src/main/java/com/nasrii0133/anla/viewmodel/AnlaAppViewModel.kt`
  - `app/src/main/java/com/nasrii0133/anla/ui/components/AnlaComponents.kt`
  - `app/src/main/java/com/nasrii0133/anla/ui/PremiumPlanScreen.kt`
  - `app/src/main/java/com/nasrii0133/anla/ui/screens/home/HomeScreen.kt`
  - `app/src/main/java/com/nasrii0133/anla/ui/screens/scan/ScanScreen.kt`
  - `app/src/main/java/com/nasrii0133/anla/ui/screens/profile/ProfileScreen.kt`
  - `app/src/main/java/com/nasrii0133/anla/navigation/AnlaNavHost.kt`
  - `app/src/main/res/values/strings.xml`
- **Değişmeyen kritik dosyalar:** `gradle/libs.versions.toml`, `app/build.gradle.kts` (`versionCode=3`, `versionName="1.0.2"`), Room sınıfları ve `1.json`, `backup_rules.xml`, `data_extraction_rules.xml`, `FirebaseAiTextGenerator.kt`, `DocumentQuotaRepository.kt`, `store-assets/week6/` (15 PNG), `reports/ANLA_Hafta_6_Gelisim_Raporu_EKRAN_GORUNTULU.pdf`.

---

## 7. Test, Build, Lint ve Ekran Görüntüsü Sonuçları (Bölüm 40–50, 55)

| Doğrulama | Bu Fazda Çalıştırıldı mı? | Sonuç | Kanıt / Not |
| --- | --- | --- | --- |
| **JVM Birim Testleri (`testDebugUnitTest`)** | **Evet** | **139 / 139 PASS** | Önceki `130/130` (`SubscriptionPolicyUnitTest` 31, `DocumentHistoryUnitTest` 25, `DocumentQuotaManagerTest` 10 vb.) + `9` yeni kapsamlı `EntitlementIntegrationUnitTest` (DataStore restart, paralel işlem, kullanıcı değişimi, loading/error/cached/unknown, iptal) |
| **Android Çevrimdışı + Compose UI + Room Paketi** | **Evet** | **64 / 64 PASS** (`68.56s`) | İlk koşuda `PremiumPlanScreen` kaydırma altı buton için 1 başarısızlık tespit edilip `performScrollTo()` ile düzeltildi; yeniden koşuda 55 mevcut + 8 yeni `EntitlementQuotaUiInstrumentedTest` + 1 yerleşik yoklama geçti (`ROOM_BENCH_PASS`: 100 kayıt `11ms`, 1000 kayıt `56ms`, 1000 kayıt Türkçe arama `3ms`) |
| **Faz 5.2 Emülatör Ekran Görüntüsü Paketi** | **Evet (opt-in)** | **1 / 1 PASS** (`16.34s`) | 13 gerçek Android 36 emülatör PNG'si → `store-assets/phase5_2/` (`01_home_free_initial_light.png` – `13_profile_free_entitlement.png`, izole fixture state ile kullanıcı DataStore'u silinmeden) |
| **Uçak Modu + Force Stop Soğuk Açılış** | **Evet** | **PASS** | `OFFLINE_HOME_HAS_QUOTA=True`, `OFFLINE_HOME_HAS_NO_CRASH=True`, `OFFLINE_FATAL_COUNT=0`, `TotalTime=2471 ms` |
| **Canlı Firebase AI (Yerleşik Yoklama)** | **Evet** | **LIVE PASS** | `LIVE_FIREBASE_AI_PASS elapsedMs=8429`, `APP_CHECK_DEBUG_INSTALLED provider=DEBUG` |
| **Canlı Firebase AI Opt-In Paketi (`FirebaseAiLiveVerificationInstrumentedTest`)** | **Hayır (opt-in atlandı)** | **Önceki Faz 4: 4/4 LIVE PASS** | AI servis kodu değişmediğinden yeniden koşulmadı |
| **Hafta 6 E2E Opt-In Testi** | **Hayır (opt-in atlandı)** | **Önceki Faz 4: 1/1 PASS** | Room/Belgelerim değişmediğinden yeniden koşulmadı |
| **Build (`assembleDebug`, `assembleRelease`, `assembleDebugAndroidTest`)** | **Evet** | **BUILD SUCCESSFUL** (`2m 21s`) | `0` Kotlin uyarısı; Debug `73,93 MB` (`+0,83 MB`), Release `64,72 MB` (`+0,02 MB`) |
| **Lint (`lintDebug`, `lintVitalRelease`)** | **Evet** | **0 hata / 25 mevcut uyarı** | Yeni Lint uyarısı eklenmedi |

---

## 8. Bilinen Sınırlamalar, Açık Riskler ve Sonraki Fazlar (Bölüm 56–65)
- **Bilinen Sınırlamalar:** Yerel DataStore Free kotası uygulama verisi temizlenirse sıfırlanabilir; Plus/Pro satın alma henüz aktif değildir; Release Play Integrity canlı doğrulanmamıştır (`NOT TESTED`); fiziksel cihaz testleri Google Play Kapalı Test aşamasına bırakılmıştır.
- **Teknik Borçlar:** `lintDebug`'daki mevcut 2 `ModifierParameter` ve 1 `PluralsCandidate` stil uyarısı ile eski `DocumentQuotaState` parametresinin tamamen `EntitlementQuotaUiState` lehine sadeleştirilmesi Faz 5.3'te temizlenebilir.
- **Sonraki Fazlar:** Faz 5.3 (Premium ekranının tam tasarımı), Faz 5.4 (Play Billing Library), Faz 5.5 (Blaze + Cloud Functions + Firestore + RTDN), Faz 5.6 (Cloud Functions AI Gateway + sunucu atomik kota/hash + Anonymous Auth değerlendirmesi), Faz 5.7–5.8 (regresyon, yeni imzalı AAB, Play Console).
- **Dış İşlemler:** Eski istemci Gemini API anahtarının Google AI Studio/Cloud'dan manuel iptali ve kapalı test öncesi Play Integrity + Play Console yapılandırması kullanıcı kontrolündedir.

---

## 9. Git Özeti ve Faz 5.3 Geçiş Kararı (Bölüm 66–70)
- **Başarı Kriterleri:** Mimari, fonksiyonellik, UI, regresyon, teknik doğrulama ve güvenlik kriterlerinin tamamı sağlandı.
- **Politika Uyumu:** Mevcut repo politikası gereği `store-assets/` (hem `week6/` hem `phase5_2/`), `reports/`, `app/release/` ve `.idea/` commit dışı bırakıldı; yalnızca kaynak kod, testler ve bu teknik rapor commit edildi.
- **Faz 5.3 Geçiş Kararı:** **`READY`**
