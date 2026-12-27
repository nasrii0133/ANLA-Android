# ANLA — GATE 12: Production Default Server Gateway, Server Entitlement & Closed Testing v6 Hazırlık Raporu

- **Tarih:** 27 Aralık 2026
- **Proje:** ANLA Android (`com.nasrii0133.anla`) | **Firebase:** `anla-f9e70` (`europe-west1`)
- **Branch:** `feat/ai-analysis`
- **Release Sürümü:** `versionCode = 6`, `versionName = "1.0.5"` (önceki dağıtılmış en yüksek sürüm: Closed Testing V5 `1.0.4-internal`, `versionCode = 5`)

---

## 1. Production Default Server Gateway ve Davranış Matrisi

| Derleme Profili | `ENABLE_INTERNAL_SERVER_GATEWAY` | `ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS` | Etkin `AiGatewayMode` | Gateway Uygulaması | Dahili Tanı UI |
|---|---|---|---|---|---|
| **Normal Release (`assembleRelease` / `bundleRelease`)** | `true` | `false` | `PRODUCTION_SERVER` (`europe-west1`) | `FirebaseFunctionsSecureAnalysisGateway` + `QuotaSyncingSecureAnalysisGateway` | **KAPALI (Gizli)** |
| **Normal Debug (`assembleDebug`)** | `true` | `false` | `PRODUCTION_SERVER` (`europe-west1`) | `FirebaseFunctionsSecureAnalysisGateway` + `QuotaSyncingSecureAnalysisGateway` | **KAPALI (Gizli)** |
| **Dahili Tanı Derlemesi (`-PanlaInternalDiagnostics=true`)** | `true` | `true` | `PRODUCTION_SERVER` (`europe-west1`) | `FirebaseFunctionsSecureAnalysisGateway` + GATE 10 4 buton | **AÇIK (Internal)** |
| **Açıkça Kapalı (`-PanlaInternalServerGateway=false`)** | `false` | `false` | `DISABLED` | `UnconfiguredServerAnalysisGateway` (**Fail-Closed**) | **KAPALI (Gizli)** |
| **Release Emülatör Denemesi** | herhangi | `false` | `DISABLED` (zorunlu) | `UnconfiguredServerAnalysisGateway` (**Fail-Closed**) | **KAPALI (Gizli)** |

---

## 2. Server-Authoritative Entitlement ve Kota Mimarisi

```text
Android UI (Home / Scan / Profile / Analysis / Chat / Compare)
  └── AnlaAppViewModel
        ├── FutureServerEntitlementRepository (sunucu yetkili kota/üyelik)
        │     └── getQuotaStatusGateway (europe-west1, Auth + Play Integrity App Check)
        ├── QuotaEntitlementCoordinator (otomatik oturum senkronu + SERVER_VERIFIED otorite)
        ├── QuotaSyncingSecureAnalysisGateway → FirebaseFunctionsSecureAnalysisGateway
        │     ├── GeminiDocumentAnalyzer (uzun belge documentGroupId / chunk uyumlu)
        │     ├── DocumentQaService (Yerel RAG + sunucu gateway)
        │     └── DocumentComparisonService (iki belge karşılaştırma)
        └── OfflineRuleBasedAnalyzer (çevrimdışı ücretsiz Hızlı Özet — korundu)
```

- **Yerel Veri Temizleme Bypass Engeli:** Oturum açık kullanıcı için `EntitlementSource.SERVER_VERIFIED` geldiğinde `EntitlementQuotaUiStateMapper` ve `QuotaEntitlementCoordinator` yerel `DataStore` sayacı yerine sunucunun `consumedUniqueDocuments` değerini esas alır. Çevrimdışı/hata durumunda `CACHED_DISPLAY_ONLY` high-water-mark korunur ve asla ücretli (`PLUS`/`PRO`) yetki üretilmez.
- **Canlı Atomik Senkronizasyon:** Her başarılı `analyzeDocumentGateway` çağrısında dönen `quotaSnapshot` ek ağ isteği olmadan `FutureServerEntitlementRepository` akışına uygulanır; başarısız/iptal/kill-switch çağrılarında kota tüketilmez.

---

## 3. Release v6 Artefact, İmzalama ve Play Console Handoff

- **Unsigned v6 AAB:** `app/release/anla-closed-test-v6-unsigned.aab` (`41.925.578` byte, SHA-256: `AE5DF9139125C27FF09299333E64C2DB3BDED512E215D3389412460ECC6718A8`).
- **Mevcut İmzalı V5 Koruması:** `app/release/anla-internal-v5-signed-final.aab` (`43.086.300` byte, SHA-256: `D5602B9613FFFD8DFB2AC6CBC54ABB51922C37AF21A50A64D2C498C67E0B7631`) değiştirilmedi.
- **Doğrulanan Güvenlik Kanıtları (v6 Release APK & AAB):**
  - `applicationId = com.nasrii0133.anla`, `versionCode = 6`, `versionName = 1.0.5`, `debuggable = false`.
  - DEX taraması: `0` legacy AI SDK (`firebase-ai`, `vertexai`, `generativeai`), `0` doğrudan Gemini URL, `0` DEX API anahtarı, `0` `FakeSecureAnalysisGateway`, `0` `DebugAppCheckProviderFactory`, `PlayIntegrityAppCheckProviderFactory = 2`, `FirebaseFunctionsSecureAnalysisGateway = 9`, `FutureServerEntitlementRepository = 20`.
- **Kullanıcı Tarafından Yapılacak Tek İnteraktif İmzalama Adımı (Parola Paylaşılmaz):**
  1. Kopyala: `Copy-Item "C:\Users\Public\Documents\AndroidProjects\ANLA\app\release\anla-closed-test-v6-unsigned.aab" "C:\Users\Public\Documents\AndroidProjects\ANLA\app\release\anla-closed-test-v6-signed.aab"`
  2. İmzala: `& "C:\Program Files\Android\Android Studio\jbr\bin\jarsigner.exe" -verbose -sigalg SHA256withRSA -digestalg SHA-256 -keystore "C:\Users\Public\ANLA-KEYS\anla-release.jks" "C:\Users\Public\Documents\AndroidProjects\ANLA\app\release\anla-closed-test-v6-signed.aab" key0`
  3. Doğrula (`jarsigner -verify` ve upload SHA-1 `55:35:BF:CC:79:FD:AF:75:6E:6C:55:98:D6:58:9B:25:31:74:B8:BF`) ve Google Play Console Closed Testing (`ANLA-Test`) hattına yükle.

---

## 4. Güvenli Rollback ve Sonraki Aşama (FAZ 6 Handoff)

- **Anında AI Durdurma (0 Deploy):** Firestore `systemConfig/aiControl.aiEnabled = false` (şu an zaten `false` ve `internalTestOnly = true`).
- **Play Console Rollback:** Kapalı test hattında önceki imzalı V5 (`1.0.4-internal`) sürümü korunmuştur; yeni sürümde sorun çıkarsa rollout durdurulabilir.
- **Kod Rollback:** `git revert <GATE_12_COMMIT>` (veri silmez; Room v1 ve Firestore şeması değişmedi).
- **Sonraki Aşama:** Kullanıcı v6 AAB imzalama & Play Console kapalı test Play Integrity canlı doğrulamasını tamamladıktan sonra orijinal yol haritasındaki **FAZ 6 (Google Play Billing, Gerçek Premium Abonelik Akışı ve Sunucu Satın Alma Doğrulaması)** aşamasına geçilebilir.
- **GATE 12 Fiziksel Cihaz Bulguları ve v7 (`1.0.6`) Takip Raporu:** V6 kapalı test kullanıcı kabulünde tespit edilen Google Auth, kota tutarlılığı ve eski video kaynaklı tema sertleştirme düzeltmeleri için bkz. [`02_GATE_12_PHYSICAL_DEVICE_FINDINGS_AND_FIXES.md`](02_GATE_12_PHYSICAL_DEVICE_FINDINGS_AND_FIXES.md).
