# 15 — Adım Adım Manuel Firebase Console, Billing ve Google AI Studio Rehberi (Faz 5.5)

**ÖNEMLİ GÜVENLİK UYARISI:** Kart numarası, CVV, fatura adresi, API anahtarı, Secret değeri, Auth token veya Debug App Check token'ını **ASLA** sohbete, kod içine veya GitHub'a göndermeyin! Ekran görüntüsü paylaşmadan önce gizli alanları mutlaka karartın.

---

### A. Firebase Console'a Giriş ve Proje Doğrulama
1. `https://console.firebase.google.com` adresine ANLA projesinin sahibi olan Google hesabıyla girin.
2. Proje listesinden **`anla-f9e70`** projesini seçin.
3. Sol üst dişli → **Project settings → General** ekranında Project ID'nin birebir **`anla-f9e70`** ve Android uygulamasının **`com.nasrii0133.anla`** olduğunu doğrulayın. *(Yanlış proje seçilirse yapılan tüm bütçe ve kurallar başka projeye uygulanır.)*

### B. Spark / Blaze Planını Kontrol ve Yükseltme (GATE 3 — Onayınız Sonrası)
1. Sol alttaki **Spark / Blaze** etiketine veya **Usage and billing → Details & settings** menüsüne tıklayın.
2. Mevcut plan **Spark** ise **Modify plan → Select Blaze** adımlarını izleyin.
3. Google Cloud Billing hesabınızı seçin veya oluşturun; kart doğrulamasını ve Google Cloud sözleşmesini bizzat siz onaylayın.
4. *Not:* Blaze'e geçmek tek başına para kesmez (`minInstances = 0`, henüz deploy yok).

### C. Google Cloud Billing Bütçe Uyarıları Oluşturma (GATE 4 — Ücretsiz)
1. `https://console.cloud.google.com/billing` → ANLA'ya bağlı Billing hesabını seçin.
2. Sol menü: **Budgets & alerts → CREATE BUDGET**.
3. **Scope:** Yalnızca `anla-f9e70` projesi, tüm servisler.
4. **Amount:** Başlangıç denemesi için **`$1`** (veya ilk ay hedefi **`$3`** / **`$5`**).
5. **Thresholds:** `%25`, `%50`, `%75`, `%90`, `%100` — hem **Actual** hem **Forecasted** işaretleyin; e-posta bildirimini açın.
6. *Kritik Not:* Budget Alert yalnızca e-posta gönderir; harcamayı **otomatik durdurmaz**.

### D. Firebase Spend Cap Tanımlama (GATE 4 — Önemli Ek Sigorta)
1. Firebase Console → **Usage and billing → Spend caps** bölümüne gidin.
2. **Ayrı ayrı** iki Spend Cap oluşturun (tek cap birden fazla servisi kapsamaz):
   - **Firebase AI Logic** için düşük bir harcama tavanı (ör. `$1`–`$3`).
   - **Cloud Functions for Firebase** için ayrı bir harcama tavanı (ör. `$1`–`$3`).
3. *Kritik Not:* Spend Cap ~10 dk gecikmeli çalışır; kesin anlık hard cap değildir.

### E. Artifact Registry Cleanup Policy (Deploy Öncesi — Ücretsiz Kota Koruması)
1. Google Cloud Console → **Artifact Registry → Repositories** → `europe-west1` Functions deposunu açın (ilk Functions deploy sonrası oluşur).
2. **Cleanup policies → Add cleanup policy**: En son `2` sürümü koru, eski container image'larını otomatik sil (0,5 GB ücretsiz depolama sınırını aşmamak için).

### F. Firestore Database Kontrolü (GATE 5 — Onayınız Sonrası)
1. Firebase Console → **Build → Firestore Database**.
2. Zaten veritabanı varsa **silmeyin**; yalnızca konumunu (region) not edin.
3. Henüz yoksa **Create database** → Location: **`europe-west1` (Belgium, single-region)** → **Start in production mode** seçin (**ASLA test mode açmayın!**).

### G. Google AI Studio — Prepay ve API Anahtarı (GATE 8 & GATE 10)
1. `https://aistudio.google.com` → **Billing / Plan** ekranında mevcut planı kontrol edin.
2. Paid Tier seçilecekse **Prepay (minimum `$5`)** yükleyin ve **Auto-reload: KAPALI** olduğundan emin olun.
3. Yeni sunucu anahtarını asla kod içine yazmayın; GATE 8 onayında yalnızca kendi terminalinizde `firebase functions:secrets:set GEMINI_API_KEY` ile Secret Manager'a kaydedin.
4. Eski doğrudan Gemini API anahtarını **yalnızca GATE 10'da** (yeni gateway doğrulandıktan sonra) iptal edin.

### H. Hangi Ekran Görüntüleri Güvenle Paylaşılabilir?
- **Paylaşılabilir (gizli olmayan):** Project ID (`anla-f9e70`), Plan türü (Spark/Blaze), Budget oluşturulma özeti, Spend Cap listesi, Firestore region adı, Functions deploy durumu, App Check özet metrikleri.
- **KESİNLİKLE Karartılacaklar:** API key, Secret, Billing Account ID numarası, kartın son 4 hanesi, fatura adresi, Auth/Debug token.
