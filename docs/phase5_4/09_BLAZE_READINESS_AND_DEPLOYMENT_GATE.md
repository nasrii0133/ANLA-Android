# 09 — Firebase AI Logic'ten Sunucu Gateway'e Güvenli Geçiş Planı ve Blaze Kapısı (Faz 5.4)

## 1. Kritik Güvenlik Sorusu: Eski Android Sürümü Sunucu Kotasını Nasıl Bypass Edebilir? (Bölüm 25)

**Senaryo:** Yeni Android sürümü (ör. `1.1.0`) Cloud Functions Gateway + sunucu kotasına geçtiğinde, eski kapalı test sürümü (`1.0.2`) hâlâ doğrudan **Firebase AI Logic SDK** üzerinden Gemini çağrısı yapmaya devam ediyorsa ne olur?

**Neden "Sadece App Check var, güvenli" YANLIŞTIR?**
- App Check yalnızca isteğin orijinal imzalı APK'dan geldiğini kanıtlar; **eski imzalı `1.0.2` APK'sı da geçerli Play Integrity token'ı üretebilir!**
- Dolayısıyla eski sürümü elinde tutan bir kullanıcı doğrudan `firebaseai.googleapis.com` yolunu kullanarak Cloud Functions'ı tamamen atlayabilir ve yerel DataStore'u sıfırlayarak sunucu kotasını bypass edebilir.

### 4 Katmanlı Güvenli Geçiş ve Kapatma Stratejisi (Faz 5.5–5.6)
1. **Aşama 1 (Faz 5.5 — Paralel Yayılım, Kapalı Test Güvenliği):**
   - Blaze + Cloud Functions Gateway + Firestore Rules production'a deploy edilir (kullanıcı onayıyla).
   - Yeni Android sürümü (`versionCode >= 4`) remote feature flag ile Cloud Functions Gateway'i kullanır; Firebase AI Logic **hemen kapatılmaz** (mevcut `1.0.2` kullanıcıları bozulmaz), ancak Firebase AI Logic üzerine düşük ayrı **Spend Cap** + dar API kota tavanı konur.
2. **Aşama 2 (Zorunlu Güncelleme Kapısı):**
   - Play In-App Updates / minimum desteklenen sürüm kontrolü (`minSupportedVersionCode`) devreye alınır; `1.0.2` kullanıcıları yeni sürüme yönlendirilir.
3. **Aşama 3 (Doğrudan İstemci AI Yolunun Kapatılması — Faz 5.6):**
   - Tüm aktif kapalı test kullanıcıları yeni sürüme geçtikten sonra Firebase Console'dan istemci `Firebase AI Logic` erişimi / API yetkisi kapatılır veya Spend Cap minimuma çekilir; tüm AI trafiği yalnızca **Cloud Functions (`@google/genai` + Secret Manager)** üzerinden akar.
4. **Rollback:**
   - Yeni sürümde acil sorun çıkarsa Cloud Functions `systemConfig/aiControl.maintenanceMode = true` ile ücretli çağrılar anında sıfırlanır ve önceki kararlı sürüme dönülebilir.

## 2. Faz 5.5'e Geçiş Kriterleri Değerlendirmesi (Bölüm 31)

| Kriter | Durum |
|---|---|
| Node.js `v22.24.0`, npm `10.9.9`, Firebase CLI `16.0.1`, JDK `25.0.5.1` | **PASS** |
| Functions `eslint` (0 hata) + `tsc --strict` (0 hata) | **PASS** |
| TypeScript Unit Testleri (`12/12`) | **PASS** |
| Live Auth + Firestore + Functions Emulator (`23/23`: `16` Rules + `7` Concurrency/Auth/Functions) | **PASS** |
| Android JVM (`154/154`), Debug/Release Build, `lintDebug`, `lintVitalRelease`, APK Güvenlik Taraması | **PASS** |
| Sıfır harcama, Blaze kapalı, production deploy yok, canlı Gemini çağrısı yok | **PASS** |
| Açık Bekleyen Maddeler | (1) `firebase-admin@13.10.0` → `uuid` 8 moderate geçişli audit notu (major `14.x` planlı), (2) Eski Gemini API key manuel iptali, (3) `RELEASE PLAY INTEGRITY LIVE: NOT TESTED`, (4) Kullanıcı Blaze + Billing + Spend Cap + Prepay konsol onayı |

### Karar: **`READY FOR BLAZE APPROVAL`**
Tüm yerel derleme, güvenlik kuralları, eşzamanlılık, idempotency, uzun belge, timeout/TTL, kill switch, Auth/Firestore/Functions Emulator ve Android regresyon doğrulamaları **gerçek çalıştırma ile %100 kanıtlanmıştır**. Kalan adımlar yalnızca kullanıcı onayı gerektiren harici konsol / ücretli ortam işlemleridir.
