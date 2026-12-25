# 02 — Güncel Blaze, Billing, Spend Cap ve Budget Araştırması (GATE 2 — Faz 5.5)

**Araştırma Tarihi:** 25 Aralık 2026 | **Kaynaklar:** `firebase.google.com`, `cloud.google.com`, `ai.google.dev`

## 1. Kritik 30 Sorunun Özet Yanıtları
1. **Blaze geçiş şartı:** Aktif bir Google Cloud Billing hesabı ve doğrulanmış ödeme yöntemi (kart) bağlanması gerekir; Spark'ın tüm ücretsiz kotaları Blaze'de **aynen korunur**.
2. **Kart doğrulama & ön ödeme:** Google Cloud Billing kart doğrulaması (geçici provizyon) ister; Blaze'e geçildiği anda boşta ücret **kesilmez** (`minInstances = 0` ve kaynak deploy edilmeden \$0).
3. **Google Cloud Billing vs Gemini Developer API:** Ayrı faturalandırma katmanlarıdır! Google AI Studio Paid Tier ayrı **Prepay planı** (min. \$5 bakiye) ile çalışır; Auto-reload kapalı tutulduğunda bakiye bitince çağrılar durur.
4. **\$300 Free Trial Kredisi:** AI Studio Gemini Developer API'de **kullanılamaz**; **16 Kasım 2026** sonrası yeni/yükseltilen hesaplarda Vertex AI / Gemini platformunda da **kullanılamaz**.
5. **Vertex AI vs Gemini Developer API:** Vertex AI postpaid (IAM tabanlı, otomatik sert bakiye sınırı yok); Gemini Developer API Paid Tier Prepay (Auto-reload kapalı iken bakiye kadar sert sigorta).
6. **Boşta / Yapılandırma Kaynaklı Gizli Maliyet Riskleri:**
   - `minInstances >= 1` (sürekli idle CPU/RAM faturası) → ANLA'da kesinlikle **`0`**.
   - Artifact Registry `>0,5 GB` birikmiş deploy container image'ları (~\$0,10/GB-ay) → **Cleanup policy zorunlu**.
   - Secret Manager `>10.000 erişim/ay` (cache olmadan her istekte erişim) → `defineSecret` cold-start cache ile \$0.
   - Multi-region Firestore (`eur3`) single-region'a göre **2x pahalı** → Single-region **`europe-west1`** seçilmeli.
7. **Spend Cap vs Budget Alert:**
   - **Budget Alert (Ücretsiz):** Yalnızca e-posta / Pub/Sub bildirimi gönderir; harcamayı **ASLA otomatik durdurmaz**.
   - **Firebase Spend Cap (Preview):** **Firebase AI Logic**, **Cloud Functions for Firebase**, App Hosting ve Extensions için desteklenir; **Firestore için desteklenmez**. Tek proje & tek servis kapsamlıdır, **~birkaç dk – 10 dk telemetri gecikmesi** olduğu için kesin anlık hard cap değildir.
   - **Pub/Sub otomatik billing kapatma:** Küçük üniversite projesi için aşırı karmaşık ve riskli (yanlışlıkla tüm Firebase projesi servislerini durdurabilir); bunun yerine **Prepay (Auto-reload KAPALI) + Server Kill Switch + Global Günlük Token/İstek Tavanı + Spend Cap + Budget Alert** çok daha güvenli ve \$0 ek maliyetlidir.
8. **Blaze açılır açılmaz ücret oluşur mu?** Hayır — hiçbir ücretli kaynak oluşturulmaz, `minInstances=0` tutulur ve ücretsiz kotalar aşılmazsa **\$0,00**.
