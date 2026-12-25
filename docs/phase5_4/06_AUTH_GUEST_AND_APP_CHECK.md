# 06 — Kimlik Doğrulama, Misafir Kullanıcı Politikası ve App Check Sınırları (Faz 5.4)

## 1. Misafir Kullanıcı Politikası Değerlendirmesi (Bölüm 15)

| Seçenek | Maliyet / Suistimal Riski | Kullanıcı Deneyimi | Gizlilik / Play Politikası | Karar |
|---|---|---|---|---|
| **Seçenek A: Giriş yapmadan sunucu AI analizi yok** (Misafir: OCR, Hızlı Özet, Room geçmişi, TTS, PDF export açık; Sunucu AI için Google/E-posta girişi zorunlu) | **En düşük** (yeniden kurulumla sınırsız anonim AI çağrısı imkânsız) | Çok dengeli: uygulama anında açılır ve offline özelliklerle denenebilir; AI'da tek tıkla Google girişi | En temiz (cihaz kimliği takibi gerekmez) | **ÖNERİLEN (Seçilen Politika)** |
| **Seçenek B: Firebase Anonymous Auth** | Yüksek (uygulama sil-yükle ile sürekli yeni anonim UID ve 5 yeni hak üretilebilir) | Yüksek | Orta | Başlangıç için önerilmez |
| **Seçenek C: Kısıtlı anonim cihaz denemesi** | Orta-yüksek (Play Veri Güvenliği cihaz kimliği beyanı ve sahtecilik riski) | Orta | Düşük (kalıcı donanım kimliği Play politikalarına aykırı risk taşır) | Önerilmez |

## 2. Auth Emulator Doğrulama Sonuçları (`EMULATOR TESTED`)
- Gerçek **Auth Emulator** (`127.0.0.1:9099`, `demo-anla-local`) üzerinde kullanıcı oluşturma, ID Token üretimi, token'sız çağrının reddi (`401`), geçerli token ile `getQuotaStatusGateway` + `analyzeDocumentGateway` çağrısı, sahte `planTier: "PRO"` reddi ve iki ayrı kullanıcı (`global_user_1` / `global_user_2`) arasında kota izolasyonu başarıyla test edildi.
- Production Firebase Authentication ve Anonymous Auth ayarlarına **dokunulmadı**.

## 3. App Check & Play Integrity Doğrulama Statüleri (Bölüm 16)

| Kontrol | Statü | Kanıt |
|---|---|---|
| Production `DEFAULT_COST_GUARD_CONFIG.enforceAppCheck = true` | `STATICALLY VERIFIED` | `functions/src/config/costGuardConfig.ts` & `functions/src/index.ts` |
| Eksik App Check başlığının `firebase-functions/v2` tarafından `401` ile reddi | `EMULATOR TESTED` | İlk emülatör koşusunda `{"verifications":{"app":"MISSING","auth":"VALID"}}` → `401 UNAUTHENTICATED` canlı gözlendi |
| `AnalysisGatewayService` içi `appCheckVerified: false` reddi | `UNIT TESTED` | `gateway.unit.test.ts` → `APP_CHECK_FAILED`, `provider.callCount === 0` |
| Debug APK'da `DebugAppCheckProviderFactory`, Release APK'da `PlayIntegrityAppCheckProviderFactory` | `STATICALLY VERIFIED` | DEX ikili tarama (`Debug=2/0`, `Release=0/1`) |
| Yerel Emülatör App Check Sınırı | Bilinen Sınır | Firebase Local Emulator Suite yerel App Check emülatörü içermediğinden `demo-anla-local` üzerinde `IS_SAFE_LOCAL_DEMO_EMULATOR` ile yalnız demo ortamında gevşetilir; `anla-f9e70` için her zaman `true` kalır. |
| Release Play Integrity Canlı Doğrulaması | **`RELEASE PLAY INTEGRITY LIVE: NOT TESTED`** | Play Console imzalı kapalı test AAB üzerinden doğrulanmalıdır |
