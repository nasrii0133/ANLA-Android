# 04 — Sunucu Kota, Eşzamanlılık (Race Condition), Idempotency ve Parmak İzi Politikası (Faz 5.4)

## 1. Gerçek Firestore Emülatöründe Yakalanan Kritik Concurrency Bulgusu

İlk emülatör testinde 40 ms gecikmeli mock sağlayıcıya karşı 10 paralel istek gönderildiğinde Firestore'un yerleşik **optimistic concurrency transaction retry** mekanizmasının çatışan işlemleri ~100–1000 ms üstel gecikmeyle yeniden denediği gözlemlendi:
- İlk istek 40 ms'de tamamlanıp `activeOperationsCount` kilidini 0'a çektiği için yeniden denenen sonraki işlemler sırayla çalışabildi; buna rağmen 10 farklı belgenin **yalnızca 5'i** onaylandı ve **tam 5/5 sınırında durdu** (asla 6 olmadı, kalan hak asla negatif olmadı).
- Aynı belge için 10 paralel istekte Firestore retry'ları serileşse bile benzersiz belge hakkı **yalnızca 1** tüketildi.
- Aynı `operationId` için 2 paralel istekte ikinci işlem yeniden denediğinde `COMPLETED` durumunu görerek `reusedExistingResult: true` döndü ve **`provider.callCount === 1`** korundu.
- Provider süresi 2.200 ms'ye çıkarılarak gerçek çakışan in-flight istekler test edildiğinde 2. istek anında `RATE_LIMITED` ile reddedildi.
- **Sınır notu:** Yerel tek-node Firestore Emulator, Google Cloud'un çok bölgeli dağıtık yük karakteristiğiyle birebir özdeş değildir; ancak transaction atomikliği ve retry semantiği birebir doğrulandı.

## 2. Idempotency ve Cevap Kaybı Problemi (Bölüm 11 — Karşılaştırma)

Senaryo: Sunucu Gemini analizini başarıyla tamamlayıp `COMPLETED` işaretledi, fakat HTTP cevabı Android'e ulaşmadan internet kesildi.

| Seçenek | Gizlilik | Maliyet / Çift Gemini | Kullanıcı Deneyimi | Öneri |
|---|---|---|---|---|
| **Seçenek A: Kısa süreli şifreli/TTL sonuç cache'i (Firestore, ör. 15 dk TTL)** | Analiz özeti geçici olarak sunucuda tutulur (ham belge tutulmaz, hesap silmede silinir) | **0** çift Gemini çağrısı; düşük Firestore yazma maliyeti | Mükemmel: tekrar denemede anında sonuç döner | Faz 5.5+ için gizlilik politikası güncellemesi + kullanıcı onayıyla değerlendirilebilir |
| **Seçenek B: Yalnızca istemci Room cache + sunucu durum takibi** | **En yüksek gizlilik** (sunucuda hiç analiz metni tutulmaz) | Cevap yolda kaybolursa kullanıcı yeni `operationId` ile tekrar isterse 2. çağrı maliyeti doğar | Kabul edilebilir; nadir kopmada kullanıcı tekrar dener (aynı belge olduğu için **2. belge hakkı düşmez!**) | **Faz 5.4/5.5 başlangıç önerisi** (Gizlilik politikasıyla %100 uyumlu) |
| **Seçenek C: Kontrollü yeniden deneme (yeni `operationId`, aynı belge)** | Yüksek | Benzersiz belge hakkı tüketilmez; dakikalık/günlük token bütçesi uygulanır | Basit ve şeffaf | Seçenek B ile doğal olarak birleşir |

**Karar:** Faz 5.4'te **Seçenek B + C** uygulanır; production'da kullanıcı onayı ve gizlilik politikası güncellemesi olmadan sunucuda analiz metni/sonuç gövdesi **saklanmaz**.

## 3. DataStore → Sunucu Kotası Geçiş Politikası (Bölüm 26)

| Durum | Güvenli Sunucu Politikası |
|---|---|
| İstemci "ben 3/5 kullandım" bildirimi | **GÜVENİLMEZ** — sunucu kotası istemci beyanıyla oluşturulmaz. |
| Yeni veya mevcut kullanıcı ilk sunucu bağlantısı | Sunucu `0/5` ile başlar (hak kaybı sıfır; tek seferlik yumuşak geçiş avantajı global günlük limit + token bütçesi ile sınırlıdır). |
| Uygulama verisi silme / cihaz değiştirme | Sunucu `userQuotas/{uid}` ve `userDocumentFingerprints/{uid}` kalıcı olduğu için kota sıfırlanmaz. |
| Yerel SHA-256 (dosya baytı) vs Sunucu SHA-256 (normalize metin) | Mevcut DataStore ham dosya baytının SHA-256'sını alır; sunucu ise normalize edilmiş Unicode NFC metin + görünmez karakter temizliği üzerinden SHA-256 üretir. Bu sayede aynı içeriğin farklı PDF/JPG yeniden kaydedilmiş kopyaları dahi sunucuda tek belge olarak tanınır. |
