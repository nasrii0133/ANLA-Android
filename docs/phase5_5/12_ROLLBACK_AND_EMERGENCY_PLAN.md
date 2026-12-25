# 12 — Rollback ve Acil Durdurma Planı (20 Senaryo — Faz 5.5)

**Altın Kural:** Hiçbir rollback adımında canlı kullanıcı verisi, Firebase Auth kullanıcıları veya Room geçmişi **silinmez**.

| # | Senaryo | Belirti | Acil Durdurma | Geri Dönüş Adımı | Manuel mi? |
|---:|---|---|---|---|---|
| 1 | Beklenmedik maliyet artışı | Bütçe uyarısı / Spend Cap | `systemConfig/aiControl.aiEnabled = false` | Log + `systemUsage` incele, limitleri düşür | Evet |
| 2 | Gemini aşırı kullanım | Yüksek token/istek | `aiEnabled = false` + Prepay Auto-reload kapalı | Limitleri daralt, kötüye kullanan UID'yi kısıtla | Evet |
| 3 | Kota bug'ı (çift/eksik tüketim) | Hatalı `consumedUniqueDocuments` | `freeAnalysisEnabled = false` | Kod düzelt, emulator test et, yeniden deploy | Evet |
| 4 | App Check herkesi engelliyor | Yaygın `401/APP_CHECK_FAILED` | Geçici enforcement izleme (unenforced) | Play Integrity SHA-256 & Console kaydını doğrula | Evet |
| 5 | Google Auth bozuluyor | Giriş hatası | Functions'a dokunma | OAuth Client ID & SHA-1 doğrula | Evet |
| 6 | Firestore permission hatası | `PERMISSION_DENIED` | Önceki temiz `firestore.rules` sürümünü deploy et | Rules emulator testiyle doğrula | Evet |
| 7 | Functions timeout | Yaygın `504/DEADLINE_EXCEEDED` | `maintenanceMode = true` | `providerTimeoutMs` (50s) & model hızını incele | Evet |
| 8 | Uzun belge yarıda kalıyor | Sentez hatası | Belge hakkı otomatik korunur (0 düşüm) | Chunk boyutunu 15K'ya indir | Hayır/Düşük |
| 9 | Aynı belge çift hak tüketiyor | Fingerprint uyuşmazlığı | `freeAnalysisEnabled = false` | Normalizasyon kurallarını düzelt | Evet |
| 10 | Eski sürüm kullanıcıları hata alıyor | `1.0.2` AI Logic hatası | Legacy AI Logic'i hemen kapatma | Paralel geçiş penceresini uzat | Evet |
| 11 | Production gateway erişilemiyor | `503/UNAVAILABLE` | Android feature flag `LEGACY_CLIENT` korur | Cloud Functions loglarını incele | Evet |
| 12 | Billing hesabı kapatılıyor | Tüm Blaze servisleri durur | Offline OCR/Hızlı Özet/Room çalışmaya devam eder | Billing hesabını yeniden bağla | Evet |
| 13 | Gemini Prepay bitiyor | `429/QUOTA` | Ek ücret oluşmaz (güvenli duruş) | Kullanıcı onayıyla küçük bakiye ekle | Evet |
| 14 | Yanlış region seçildi | Yüksek gecikme / fiyat | Functions'ı `europe-west1`'e taşı | Firestore konumunu oluşturmadan doğrula | Evet |
| 15 | Secret hatalı / eksik | `KILL_SWITCH_ACTIVE` / `401` | Yeni çağrılar fail-closed durur | `firebase functions:secrets:set GEMINI_API_KEY` | Evet |
| 16 | Kill Switch config okunamıyor | `KILL_SWITCH_ACTIVE` | Otomatik fail-closed (0 maliyet) | `systemConfig/aiControl` belgesini onar | Evet |
| 17 | Functions deploy başarısız | CLI hata kodu | Eski canlı revizyon korunur | `tsc` + `lint` düzelt, tekrar dene | Evet |
| 18 | Firestore rules yanlış deploy | İstemci/servis reddi | Git'ten önceki temiz `firestore.rules` deploy et | Rules test paketini koş | Evet |
| 19 | Release Play Integrity başarısız | Kapalı testte `401` | Enforcement'ı kapalı tut (monitor only) | Play Console Integrity API + SHA-256 bağla | Evet |
| 20 | Legacy client bypass açık kaldı | Eski APK'dan AI Logic çağrısı | Firebase AI Logic Spend Cap'i düşür | Zorunlu güncelleme + AI Logic kapatma | Evet |
