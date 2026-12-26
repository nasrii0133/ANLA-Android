# ANLA — KVKK, GDPR ve Google Play Data Safety Teknik Hazırlık Paketi (GATE 8)

- **Tarih:** 26 Aralık 2026
- **Proje:** ANLA Android (`com.nasrii0133.anla`) | **Firebase:** `anla-f9e70` (`europe-west1`)
- **Kapsam:** Yalnızca teknik envanter, veri akışı ve taslak metinlerdir. **Hukuki uygunluk garantisi değildir**; canlı yayın öncesi hukukçu incelemesi gerektirir. Canlı `privacy-policy.html` ve Google Play Data Safety beyanı bu aşamada değiştirilmemiştir.

---

## 1. Veri Akış Haritası

```text
[Kullanıcı Cihazı — ANLA Android]
  ├─ Belge Seçimi / Kamera (JPG, PNG, PDF, DOCX, TXT)
  │    ├─ Kamera geçici dosyası -> OCR sonrası/iptalde cihazdan silinir
  │    ├─ Cihaz içi ML Kit OCR / PDFBox / DOCX / TXT -> Ham metin (yalnızca RAM)
  │    ├─ Çevrimdışı Hızlı Özet / PDF Export / Pano Kopyalama -> %100 cihazda kalır
  │    ├─ Android TTS -> Sistem TTS motoru (çevrimiçi davranışı cihaz motoruna bağlı)
  │    ├─ Room (anla_document_history.db) -> Yalnızca başlık, tür, SHA-256, analiz özeti (ham dosya/tam OCR YOK; Auto Backup hariç)
  │    └─ Jetpack DataStore -> Yerel 5 ücretsiz belge kotası (SHA-256 hash listesi)
  │
  ├─ İsteğe Bağlı Giriş -> Google Firebase Authentication (+ Android Credential Manager)
  │    └─ E-posta, UID, görünen ad, e-posta doğrulama durumu (TLS/HTTPS)
  │
  ├─ Uygulama Bütünlüğü -> Firebase App Check (Release: Google Play Integrity API)
  │    └─ Kısa ömürlü bütünlük belirteci (1 saat TTL; ham belge içermez)
  │
  └─ Kullanıcı Tetikli AI (Analiz / RAG / Karşılaştırma)
       ├─ [1. Savunma] Cihaz İçi Privacy Shield (PrivacyShieldSanitizer)
       │    └─ TCKN, IBAN, kart (Luhn), telefon, e-posta, pasaport/VKN, adres, gizli anahtar -> [MASKED_*]
       │    └─ Sağlık verisi sinyali -> kullanıcı uyarısı
       ├─ [Mevcut 1.0.2 Yolu — LEGACY_CLIENT] -> Firebase AI Logic -> Google Gemini Developer API (TLS)
       └─ [Yeni Sunucu Yolu — GATE 6-B / Internal] -> Cloud Functions v2 (europe-west1)
            ├─ [2. Savunma] Sunucu Privacy Shield (privacyShield.ts)
            ├─ Cloud Firestore (europe-west1) -> Yalnızca UID, kota/token sayaçları, SHA-256 parmak izi, işlem durumu (HAM METİN YOK)
            └─ (Etkinleştirildiğinde) LiveGeminiProvider -> Google Gemini Developer API (x-goog-api-key, TLS)
```

---

## 2. Veri Kategorileri ve Saklama Tablosu

| Veri Kategorisi | İşlendiği Yer | Kalıcı Saklama | Saklama Süresi / Silme | AI Sağlayıcısına Gider mi? |
|---|---|---|---|---|
| Seçilen ham görsel / PDF / DOCX / TXT | Cihaz (geçici önbellek / RAM) | **Hayır** | Kamera/PDF geçici dosyası işlem bitiminde silinir | **Hayır** |
| Çıkarılan ham OCR metni | Cihaz RAM | **Hayır** (Room'a yazılmaz) | Yeni belge seçilince veya oturum kapanınca sıfırlanır | Yalnızca kullanıcı AI başlattığında **Privacy Shield maskelemesi sonrası** |
| Yerel analiz geçmişi (başlık, tür, özet, önemli noktalar, zor terimler, SHA-256) | Cihaz Room SQLite (`anla_document_history.db`) | **Evet (cihaz içi)** | Kullanıcı tekil/toplu silebilir veya hesap silmede kullanıcı kapsamı silinir; Auto Backup kapalı | **Hayır** |
| Yerel ücretsiz kota hash'leri (SHA-256) | Cihaz Jetpack DataStore | **Evet (cihaz içi)** | Uygulama verisi temizlenince / kaldırılınca silinir | **Hayır** |
| Kimlik doğrulama verileri (e-posta, UID, ad, sağlayıcı) | Firebase Authentication (Google) | **Evet (bulut)** | Profil → *Hesabı Sil* ile kalıcı silinir | **Hayır** |
| Sunucu kota, entitlement, işlem kaydı, belge SHA-256 parmak izi *(yeni gateway)* | Cloud Firestore `(default)` (`europe-west1`) | **Evet (bulut metadata)** | Henüz otomatik hesap silme temizliği eklenmedi (Bölüm 6'da risk olarak işaretli) | **Hayır** |
| Uygulama bütünlüğü sinyali | Google Play Integrity + Firebase App Check | Geçici belirteç (1 saat TTL) | Google/Firebase politikasına tabi | Yalnızca doğrulama başlığı |
| Teknik hata / çalıştırma kayıtları | Google Cloud Logging (`europe-west1`) | **Evet (sunucu logları)** | Varsayılan ~30 gün (belge metni, token, API key loglanmaz) | **Hayır** |
| Kullanıcı dışa aktardığı PDF'ler | Cihazda kullanıcının seçtiği klasör | **Evet (kullanıcı kontrolünde)** | Kullanıcı yönetir | **Hayır** |

---

## 3. Teknik Risk Listesi

1. **Regex/Sezgisel Maskeleme Sınırı (False Negative):** Serbest biçimli açık adresler, bağlamsız kişi ad-soyadları, alışılmadık OCR bozulması içeren numaralar ve bağlama bağlı sağlık/hukuki özel nitelikli veriler deterministik kurallarla %100 maskelenemez.
2. **Yurt Dışına Veri Aktarımı:** Cloud Firestore ve Cloud Functions `europe-west1` (Belçika/AB) bölgesindedir; Google Gemini Developer API ve Firebase Authentication küresel Google altyapısı üzerinden işlenebilir. KVKK m.9 kapsamı hukukçu tarafından değerlendirilmelidir.
3. **Sunucu Metadata Hesap Silme Senkronizasyonu:** Mevcut *Hesabı Sil* akışı Firebase Authentication kaydını ve cihaz içi Room geçmişini siler; ancak yeni sunucu gateway devreye alındığında Firestore'daki `userQuotas/{uid}`, `userEntitlements/{uid}`, `userDocumentFingerprints/{uid}` ve `userOperations` kayıtlarının da (kota kötüye kullanımı dengesi gözetilerek anonimleştirme veya silme ile) yönetilmesi gerekecektir.
4. **Üçüncü Taraf TTS / ML Kit Telemetrisi:** Android sistem TTS motorunun çevrimiçi sentez kullanıp kullanmaması cihaz üreticisi/ayarlarına bağlıdır; ML Kit tanılama süreçleri Google koşullarına tabidir.
5. **Eski İstemci Gemini Anahtarı / `LEGACY_CLIENT` Geçiş Riski:** Eski API anahtarı henüz harici konsoldan iptal edilmedi (GATE 10) ve `1.0.2` kullanıcıları `LEGACY_CLIENT` (Firebase AI Logic) kullanıyor.

---

## 4. Uygulama İçi Kısa Veri İşleme Bildirimi Taslağı

> **Yapay Zekâ ve Gizlilik Bilgilendirmesi (Taslak)**
>
> Belge okuma (OCR), hızlı özet, PDF kaydetme ve geçmiş saklama işlemleri cihazınızda yapılır. Yalnızca *"AI ile Analiz Et"*, *"Belgeye Soru Sor"* veya *"Belgeleri Karşılaştır"* seçeneğini başlattığınızda belgeden çıkarılan metin Google yapay zekâ hizmetine (TLS şifreli olarak) gönderilir.
>
> Gönderim öncesi **ANLA Gizlilik Kalkanı**; T.C. kimlik numarası, IBAN, kart numarası, telefon, e-posta, gizli anahtar ve benzeri tespit edilebilen hassas alanları otomatik olarak cihazınızda maskeler. Yine de otomatik maskeleme her hassas bilgiyi %100 yakalamayabileceğinden, kritik kişisel veya sağlık verileri içeren belgeleri yapay zekâya göndermeden önce kontrol etmeniz önerilir.

---

## 5. Gizlilik Politikası Güncelleme Taslağı *(Canlı `privacy-policy.html` Değiştirilmedi)*

Sunucu gateway ve Privacy Shield genel kullanıma açıldığında mevcut `privacy-policy.html` sayfasına eklenmesi önerilen 3 yeni madde taslağı:

1. **Cihaz İçi ve Sunucu Tarafı Hassas Veri Maskeleme (Privacy Shield):** *"Yapay zekâya gönderilmeden önce T.C. kimlik numarası, IBAN, banka kartı numarası, telefon numarası, e-posta adresi, gizli anahtarlar ve belirlenebilen adres/belge numaraları otomatik olarak `[MASKED_*]` yer tutucularıyla maskelenir. Teknik maskeleme veri minimizasyonu amacı taşır; serbest biçimli tüm kişisel veya özel nitelikli sağlık verilerini %100 yakalama garantisi vermez."*
2. **Sunucu Güvenlik ve Kota Altyapısı (`europe-west1`):** *"Yapay zekâ isteklerinin güvenliği, kötüye kullanımın önlenmesi ve adil kullanım kotası takibi amacıyla Google Cloud Functions ve Cloud Firestore (`europe-west1` — Belçika) altyapısı kullanılır. Bu sistemde yalnızca kullanıcı kimliği (UID), kota/token sayaçları, işlem durumu ve belgenin tek yönlü SHA-256 parmak izi tutulur; ham belge dosyası veya tam OCR metni Firestore'da saklanmaz."*
3. **Hesap Silmede Sunucu Kayıtları:** *"Hesabınızı sildiğinizde Firebase Authentication kaydınız ve cihaz içi kullanıcı geçmişiniz silinir; sunucu kota/işlem meta verileri ise yasal saklama ve kötüye kullanım önleme gereksinimleri çerçevesinde silinir veya kimliğinizle ilişkilendirilemeyecek biçimde anonimleştirilir."*

---

## 6. Hesap ve Veri Silme Akışı Değerlendirmesi

- **Mevcut Çalışan Durum (Doğrulandı):**
  - Uygulama içi *Profil → Hesabı Sil* akışı (gerektiğinde e-posta/Google yeniden kimlik doğrulamalı) Firebase Authentication kaydını siler ve ilgili `user:<uid>` Room geçmişini temizler.
  - Haricî `account-deletion.html` sayfası canlı HTTPS üzerinden yayındadır.
- **Sunucu Gateway Canlı Geçişi Öncesi Gereken Ek İş:**
  - Yeni sunucu gateway normal kullanıcılara açıldığında, Firebase Auth `beforeUserDeleted` / `deleteAccount` sunucu tetikleyicisi ile `users/{uid}`, `userEntitlements/{uid}`, `userOperations`, `userDocumentFingerprints/{uid}` ve `userQuotas/{uid}` kayıtlarının silme veya tek yönlü anonimleştirme politikası eklenmelidir.

---

## 7. Google Play Store Data Safety Teknik Veri Envanteri *(Taslak — Play Console Değiştirilmedi)*

| Play Data Safety Sorusu / Kategori | Teknik Durum | Açıklama |
|---|---|---|
| **Veri toplanıyor mu?** | Evet (isteğe bağlı girişte ve AI kullanımında) | Misafir çevrimdışı kullanımda kişisel veri toplanmaz |
| **Personal info — Email address / Name / User IDs** | Toplanır (yalnızca giriş yapılırsa) | Firebase Authentication (`Account management`, `App functionality`) |
| **App activity / User content (metinler)** | Geçici işlenir (AI başlatılırsa) | Privacy Shield ile maskelenmiş metin Google AI hizmetine iletilir; geliştirici veritabanında saklanmaz |
| **App info and performance / Device or other IDs** | İşlenir (güvenlik/doğrulama) | Play Integrity / App Check bütünlük doğrulaması (`Fraud prevention, security, and compliance`) |
| **Aktarım sırasında şifreleme (TLS/HTTPS)** | Evet | Tüm Firebase Auth, App Check, Cloud Functions, Firestore ve Gemini çağrıları HTTPS/TLS |
| **Kullanıcılar veri/hesap silme talep edebilir mi?** | Evet | Uygulama içi *Profil → Hesabı Sil* + canlı `account-deletion.html` |
| **Üçüncü taraflarla paylaşım / reklam** | Reklam **YOK**; veri satışı **YOK** | Yalnızca Google Firebase / Gemini hizmet işleyicileri |

---

## 8. Hukukçu Tarafından Doğrulanması Gereken KVKK & GDPR Konuları

1. **KVKK m.5 (Hukuki Sebep) ve m.10 (Aydınlatma Metni):** Yapay zekâya metin gönderiminde "sözleşmenin ifası" mı yoksa "açık rıza" mı esas alınacağı ve aydınlatma metninin açık rızadan ayrı sunulması.
2. **KVKK m.6 (Özel Nitelikli Kişisel Veriler):** Kullanıcıların yanlışlıkla sağlık raporu, epikriz, biyometrik veya adli sicil içeren belgeleri yüklemesi hâlinde veri sorumlusunun sorumluluk sınırı ve açık rıza/uyarı metni.
3. **KVKK m.9 (Yurt Dışına Aktarım — 2024 Değişiklikleri):** Google Cloud `europe-west1` (AB) ve Google Gemini Developer API aktarımlarında standart sözleşme (SCC) / yeterlilik kararı / istisnai aktarım şartlarının değerlendirilmesi.
4. **KVKK m.11 & Saklama/İmha Politikası:** Sunucu kota kötüye kullanımını önlemek için tutulan SHA-256 parmak izi veya anonimleştirilmiş sayaçların kişisel veri sayılıp sayılmadığı.
5. **GDPR (AB kullanıcıları hedeflenirse):** Art. 6/9 hukuki dayanakları, Google Cloud/Firebase Data Processing Addendum (DPA) kabulü, veri işleme kayıtları ve çocuk gizliliği yaş sınırı.
