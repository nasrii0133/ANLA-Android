# ANLA – Akıllı Belge Açıklama Uygulaması

ANLA, kullanıcıların karmaşık belgeleri (sözleşmeler, faturalar, ders notları, resmî yazılar vb.) **JPG/JPEG, PNG, PDF, Microsoft Word (DOCX) ve TXT** formatlarında seçip cihaz içinde metne dönüştürmesini; ardından çevrimdışı hızlı özet veya **Google Gemini AI** ile sade Türkçe açıklama, yerel RAG soru-cevap, iki belge karşılaştırma, Türkçe sesli okuma (TTS) ve PDF dışa aktarma yapmasını sağlayan Kotlin, Jetpack Compose ve Material 3 tabanlı Android uygulamasıdır.

- **Paket Adı:** `com.nasrii0133.anla`
- **Mevcut Sürüm:** `1.0.2` (`versionCode = 3`)
- **Teknolojiler:** Kotlin `2.0.21`, AGP `8.13.2`, Jetpack Compose (Material 3), Navigation Compose `2.8.5`, Google ML Kit Text Recognition `16.0.1`, PdfBox-Android `2.0.27.0`, Android `PdfRenderer`, Android `PdfDocument`, Firebase Callable Cloud Functions v2 (`europe-west1`) + Sunucu Yetkili Gemini Developer API (`gemini-3.5-flash-lite`, Google Cloud Secret Manager), Firebase App Check (Play Integrity), Android Jetpack Room & DataStore `1.1.1`, Firebase Authentication & Android Credential Manager, Android TextToSpeech.

---

## Desteklenen Girdi ve Çıktı Belge Biçimleri

### Aktif Girdi Biçimleri

| Format | Çıkarma Yöntemi | Desteklenen İçerik | Desteklenmeyen / Sınırlar | Boyut / Sayfa Sınırı | Çevrimdışı Çıkarma | AI Gereksinimi |
| --- | --- | --- | --- | --- | --- | --- |
| **JPG / JPEG** | Google ML Kit OCR (`ImageDocumentProcessor`) | Fotoğraf ve taranmış görsel yazıları | Bozuk/okunamayan görseller | En fazla **20 MB** | Evet (cihaz içi) | Gemini için internet |
| **PNG** | Google ML Kit OCR (`ImageDocumentProcessor`) | Ekran görüntüsü ve belge görselleri | Bozuk/okunamayan görseller | En fazla **20 MB** | Evet (cihaz içi) | Gemini için internet |
| **PDF (Dijital)** | PdfBox-Android (`PdfDocumentProcessor`) | Seçilebilir metin, çok sayfalı sıralı içerik, Türkçe karakterler | Şifre korumalı PDF, tam görsel mizanpaj | En fazla **25 MB**, **50 sayfa** | Evet (cihaz içi) | Gemini için internet |
| **PDF (Taranmış / Karma)** | `PdfRenderer` + Google ML Kit OCR | Görsel tabanlı veya metin+görsel karma sayfalar | Şifre korumalı PDF, çok düşük çözünürlüklü taramalar | En fazla **25 MB**, **50 sayfa** | Evet (cihaz içi) | Gemini için internet |
| **DOCX (Word)** | Güvenli OOXML ZIP + SAX ayrıştırıcı (`WordDocumentProcessor`) | Paragraflar, başlıklar, temel tablolar, Türkçe karakterler | Eski `.doc`, makrolar, şifreli `.docx`, gömülü görsellerin OCR'ı, yorumlar/değişiklik takibi | En fazla **15 MB** sıkıştırılmış (**25 MB** açılmış, 500 arşiv girişi) | Evet (cihaz içi) | Gemini için internet |
| **TXT (Düz Metin)** | Akışlı UTF-8 / BOM / UTF-16 / Windows-1254 (`TextDocumentProcessor`) | Paragraflar, noktalama, Türkçe karakterler (`ç, ğ, ı, İ, ö, ş, ü`) | `.txt` uzantılı ikili (binary) dosyalar | En fazla **5 MB** | Evet (cihaz içi) | Gemini için internet |

### Aktif Çıktı Biçimi
- **PDF Analiz Raporu (`DocumentPdfExporter`):** Belge içeriği, çevrimdışı hızlı özet, Gemini AI analizi (belge adı, belge türü, analiz tarihi, sade açıklama, önemli noktalar, zor terimler) ve iki belge karşılaştırma raporu çok sayfalı Türkçe PDF olarak Android SAF üzerinden kaydedilebilir.

### Önemli Kavram Farkları ve Sınırlamalar
- **PDF Girdi vs PDF Çıktı:** PDF girdi kullanıcının seçtiği PDF belgesini okumak içindir; PDF çıktı ise ANLA'nın oluşturduğu analiz/özet sonucunu yeni bir PDF olarak dışa aktarır (kaynak belge üzerine yazılmaz).
- **Dijital PDF vs Taranmış PDF:** Dijital PDF'lerde metin doğrudan `PdfBox-Android` ile çıkarılır; metin katmanı olmayan taranmış sayfalarda ise `PdfRenderer` ile sınırlı çözünürlükte görüntü üretilip mevcut Google ML Kit OCR motoruna aktarılır.
- **DOCX vs Eski `.doc`:** Yalnızca modern OOXML `.docx` desteklenir; eski Word 97–2003 (`.doc`) biçimi desteklenmez.
- **Gömülü Görseller ve Şifreli Belgeler:** Word (`.docx`) içindeki gömülü görsellerin OCR ile okunması ve şifre korumalı PDF/Word dosyalarının açılması bu sürümde desteklenmemektedir.
- **Yerel Çıkarma ve Sunucu-Yetkili Yapay Zekâ Ayrımı (GATE 11):** Belge metninin çıkarılması, hızlı özet, kopyalama, PDF dışa aktarma ve yerel geçmiş cihaz üzerinde çevrimdışı çalışır. AI analizi, belgeye soru sor (RAG) ve iki belge karşılaştırma istekleri **yalnızca Firebase Callable Cloud Functions (`europe-west1`) sunucu geçidi** üzerinden yürütülür; Android istemcisinde doğrudan Gemini API anahtarı veya istemci-tarafı Firebase AI Logic SDK'sı bulunmaz. Gönderim öncesinde çift katmanlı **Privacy Shield** hassas verileri maskeler; Auth, Play Integrity App Check veya kill switch engeli durumunda uygulama **fail-closed** davranır ve alternatif doğrudan AI yoluna düşmez. Ham ikili PDF/Word dosyaları sunucuya gönderilmez.

---

## Navigasyon Mimarisi ve Ekranlar

- **4 Ana Alt Gezinme Sekmesi:** `Ana Sayfa` (`home`), `Tara` (`scan`), `Belgeler` (`documents`), `Profil` (`profile`)
- **Tam Ekran Özellik Rotaları (Alt gezinme gizli):** `analysis` (**Analiz Sonucu**), `document_chat` (**Belgeye Soru Sor / Local RAG**), `comparison` (**İki Belge Karşılaştırma**), `settings` (**Uygulama Ayarları**), `premium` (**ANLA Premium – Planlanan**), `login`, `register`, `forgot_password`, `email_verification`.

---

## Ücretsiz Kota ve Kimlik Doğrulama

- **Ücretsiz Belge Kotası:** Cihaz üzerinde `DataStore` ve kaynak dosya baytlarından hesaplanan akışlı **SHA-256** parmak izi ile **5 benzersiz belge** hakkı sunulur (JPG, PNG, PDF, DOCX ve TXT için ortak). Aynı belge tekrar açıldığında ek hak düşmez; başarısız, boş, bozuk, şifreli, desteklenmeyen veya iptal edilen işlemler hak düşmez.
- **Firebase Authentication:** Arka uç ve giriş/kayıt/doğrulama/şifre sıfırlama ekranları mevcuttur; misafir kullanım korunur.

---

## Gelecek Aşamalarda Eklenecek Özellikler

- Kalıcı yerel/bulut belge geçmişi ve arama/filtreleme
- Google Play Billing / gerçek Premium abonelik ve ödeme akışı
- Cihazlar arası bulut senkronizasyonu ve uygulama içi hesap silme akışı

---

## Gizlilik Politikası

https://nasrii0133.github.io/ANLA-Android/privacy-policy.html
