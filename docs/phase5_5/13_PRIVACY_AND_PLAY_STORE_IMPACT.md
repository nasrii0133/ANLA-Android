# 13 — Gizlilik Politikası ve Google Play Data Safety Etkisi (Faz 5.5)

**Durum:** Mevcut canlı `privacy-policy.html` ve `account-deletion.html` dosyalarına bu fazda **dokunulmadı** (kullanıcı onayı olmadan canlı gizlilik metni değiştirilmez).

## 1. Sunucu Geçişi Veri Envanteri
- **Gemini API'ye Gönderilen:** Yalnızca kullanıcının başlattığı analiz/RAG/karşılaştırma için gerekli belge metni parçaları (Paid Tier'da model eğitimi için kullanılmaz).
- **Firestore'da Saklanan Metadata (Ham Belge YOK):** `uid`, tek yönlü SHA-256 belge parmak izi, `operationId`, tüketilen hak sayacı, `usageMetadata` token sayısı, zaman damgaları.
- **Firestore'da ASLA Saklanmayan:** Ham OCR metni, ham PDF/Word/görsel dosyaları, belge URI'leri, AI analiz metni gövdesi (yerel Room'da kalır).
- **Retention & Hesap Silme:** Cloud Logging varsayılan 30 gün (ham metin loglanmaz). Faz 5.6'da hesap silme akışına sunucu taraflı `users/{uid}`, `userQuotas/{uid}`, `userDocumentFingerprints/{uid}` temizleme veya anonimleştirme politikası (kota istismarını önleyecek şekilde) eklenmeli ve `privacy-policy.html` + Google Play **Data Safety** formu güncellenmelidir.
