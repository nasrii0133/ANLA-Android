# 16 — Kullanıcı Onay Kapıları ve Blokaj Listesi (GATE 3–12 — Faz 5.5)

**Mevcut Durak Noktası:** **GATE 3 — Blaze Aktivasyon Onayı** (`WAITING FOR USER APPROVAL`)

| Kapı | İşlem | Beklenen Maliyet | En Kötü Makul Maliyet | Geri Alma | Durum |
|---|---|---:|---:|---|---|
| **GATE 0** | Repo & CLI salt okunur denetim | \$0 | \$0 | Gerekmez | **TAMAMLANDI** |
| **GATE 1** | Kod hardening, Emulator, Android build/test | \$0 | \$0 | Git revert | **TAMAMLANDI** |
| **GATE 2** | Güncel resmî fiyat & region araştırması | \$0 | \$0 | Gerekmez | **TAMAMLANDI** |
| **GATE 3** | Spark → Blaze yükseltme + Billing bağlantısı | \$0 (boşta) | Ücretsiz kota aşılırsa kullandıkça öde | Billing bağlantısı kesilebilir / Spark'a dönüş | **ONAY BEKLİYOR** |
| **GATE 4** | Budget Alert (\$1/\$3/\$5) + Ayrı Spend Cap'ler | \$0 | \$0 | Konsoldan sil/güncelle | **ONAY BEKLİYOR** |
| **GATE 5** | Firestore `europe-west1` (Production Mode) + `aiEnabled=false` | \$0 (50K R / 20K W ücretsiz) | Aşımda \$0,03/100K R | Kullanım durdurulur (veri silinmez) | **ONAY BEKLİYOR** |
| **GATE 6** | `firestore:rules`, `indexes` & `functions` deploy (AI KAPALI) | \$0 (2M çağrı / 2.500 build-dk ücretsiz) | Artifact Registry cleanup yoksa ~\$0,10/ay | Önceki revizyona dönüş | **ONAY BEKLİYOR** |
| **GATE 7** | Ücretsiz (AI'sız) production smoke test | \$0 (<50 çağrı, ücretsiz kota içi) | <\$0,01 | `maintenanceMode=true` | **ONAY BEKLİYOR** |
| **GATE 8** | Gemini Prepay (min. \$5, Auto-reload KAPALI) + Secret + 1 canlı smoke test | ~\$0,0005/test (+ \$5 Prepay bakiye) | En fazla \$5 Prepay bakiyesi | `aiEnabled=false`, Auto-reload kapalı | **ONAY BEKLİYOR** |
| **GATE 9** | Production AI aktivasyonu (`aiEnabled=true`) | ~\$0,03–\$0,51/ay (10–100 kullanıcı) | Günlük 100 istek/300K token tavanı (~<\$0,15/gün) | Anında `aiEnabled=false` | **ONAY BEKLİYOR** |
| **GATE 10** | Eski doğrudan Gemini API anahtarının manuel iptali | \$0 | Yeni gateway doğrulanmadıysa eski trafik kesilebilir | Yeni anahtar / AI Logic korunuyor | **ONAY BEKLİYOR** |
| **GATE 11** | Legacy Firebase AI Logic istemci yolunun kapatılması | \$0 | `1.0.2` kullanıcıları güncelleme gerekir | Spend Cap / kademeli kapatma | **ONAY BEKLİYOR** |
| **GATE 12** | Yeni kapalı test AAB (`versionCode=4`) & Play Integrity canlı test | \$0 | \$0 | Önceki kapalı test track korunur | **ONAY BEKLİYOR** |
