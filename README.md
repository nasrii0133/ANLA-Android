# ANLA – Akıllı Belge Açıklama Uygulaması

ANLA, kullanıcıların karmaşık belgeleri (sözleşmeler, faturalar, resmî yazılar vb.) kamera, galeri veya dosya seçici aracılığıyla tarayıp Google ML Kit OCR ve Gemini AI desteğiyle sade Türkçe olarak anlamasını sağlayan Kotlin, Jetpack Compose ve Material 3 tabanlı Android uygulamasıdır.

- **Paket Adı:** `com.nasrii0133.anla`
- **Mevcut Sürüm:** `1.0.2` (`versionCode = 3`)
- **Teknolojiler:** Kotlin `2.0.21`, Jetpack Compose (Material 3), Navigation Compose `2.8.5`, Google ML Kit Text Recognition, Google Gemini API (`gemini-3.5-flash-lite`), Android Jetpack DataStore, Firebase Authentication & Android Credential Manager, Android TextToSpeech, Android `PdfDocument`.

---

## Navigasyon Mimarisi ve Ekranlar

Uygulama Jetpack Compose `NavHost` üzerine kurulu çok ekranlı bir mimari kullanır.

### 4 Ana Alt Gezinme Sekmesi (`AnlaBottomBar`)
1. **Ana Sayfa (`home`):** Karşılama başlığı, hızlı belge alma/karşılaştırma aksiyonları, gerçek ücretsiz kullanım kotası kartı, aktif oturum kısayolu ve dürüst son belgeler alanı.
2. **Tara (`scan`):** Kamera ile tarama, galeriden fotoğraf seçme, SAF ile cihazdan görsel seçme ve desteklenen/planlanan dosya formatı bilgisi.
3. **Belgeler (`documents`):** Kalıcı belge geçmişi için hazırlanmış ekran (mevcut sürümde sahte geçmiş üretmeden dürüst boş durum + varsa yalnızca geçici aktif oturum belgesi kısayolu).
4. **Profil (`profile`):** Misafir / oturum açmış kullanıcı durumu, gerçek ücretsiz kota göstergesi, planlanan Premium bilgilendirmesi, uygulama ayarları (tema tercihi), haricî tarayıcıda açılan gizlilik politikası ve sürüm bilgisi.

### Tam Ekran Özellik ve Detay Rotaları (Alt Gezinme Gizli)
- `analysis` – **Analiz Sonucu:** OCR metni, çevrimdışı hızlı özet, Gemini AI analizi, Türkçe sesli okuma (`onRangeStart` tabanlı duraklat/devam ettir/durdur), PDF dışa aktarma ve panoya kopyalama.
- `document_chat` – **Belgeye Soru Sor (Yerel RAG):** Belge parçalarına dayalı soru-cevap ekranı.
- `comparison` – **İki Belge Karşılaştırma:** İki belgenin ortak noktalarını, farklarını, değişen tarih ve tutarlarını karşılaştırma + PDF/kopyalama.
- `settings` – **Uygulama Ayarları:** DataStore ile kalıcı Sistem / Açık / Koyu tema seçimi.
- `premium` – **ANLA Premium (Planlanan):** Ödeme/abonelik olmadan planlanan avantajların tanıtımı.
- `login`, `register`, `forgot_password`, `email_verification` – **Firebase Authentication Ekranları.**

---

## Şu Anda Çalışan Özellikler

- **Görsel formatları:** `JPG` / `JPEG` ve `PNG` (kamera, galeri ve SAF dosya seçici)
- **Belge okuma (OCR):** Google ML Kit Text Recognition (cihaz içi)
- **Çevrimdışı hızlı özet:** Kural tabanlı yerel özetleme
- **Yapay zekâ analizi:** Gemini API ile genel konu, sade Türkçe açıklama, önemli noktalar ve zor terimler
- **Yerel RAG soru-cevap:** Belge metni parçalama ve yerel bağlam seçimiyle soru-cevap
- **İki belge karşılaştırma:** Değişen tarih, ücret, yükümlülük ve fark analizi
- **Sesli okuma (TTS):** Türkçe `TextToSpeech` + `onRangeStart` tabanlı kaldığı yerden devam etme
- **PDF çıktı & kopyalama:** OCR metni, hızlı özet, AI analizi ve karşılaştırma raporunu çok sayfalı PDF olarak dışa aktarma ve panoya kopyalama
- **Ücretsiz belge kotası:** Cihaz üzerinde DataStore + SHA-256 belge kimliği ile 5 benzersiz belge hakkı (aynı belgede tekrar hak düşmez, başarısız/iptal işlemlerde hak düşmez)
- **Firebase Authentication:** Arka uç ve giriş/kayıt/doğrulama/şifre sıfırlama ekranları (misafir kullanım korunur)
- **Tema tercihi:** DataStore ile kalıcı Sistem / Açık / Koyu tema desteği

---

## Gelecek Aşamalarda Eklenecek Özellikler

- `PDF` girdi belge analizi (`DocumentProcessor` mimarisi hazır, henüz desteklenmiyor)
- `DOCX` girdi belge analizi (`DocumentProcessor` mimarisi hazır, henüz desteklenmiyor)
- `TXT` girdi belge analizi (`DocumentProcessor` mimarisi hazır, henüz desteklenmiyor)
- Kalıcı yerel/bulut belge geçmişi ve arama/filtreleme
- Google Play Billing / gerçek Premium abonelik ve ödeme akışı
- Cihazlar arası bulut senkronizasyonu ve uygulama içi hesap silme akışı

---

## Gizlilik Politikası

Yayınlanmış gizlilik politikası:  
https://nasrii0133.github.io/ANLA-Android/privacy-policy.html
