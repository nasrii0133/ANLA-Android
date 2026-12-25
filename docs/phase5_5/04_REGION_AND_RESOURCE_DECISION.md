# 04 — Region ve Production Kaynak Kararı (Faz 5.5)

**Tarih:** 25 Aralık 2026 | **Önerilen Tek Bölge:** **`europe-west1` (Belçika)**

## 1. Bölge Karşılaştırması

| Bölge | Cloud Functions / Run Fiyat Katmanı | Firestore Maliyeti | Türkiye'den Tahmini Gecikme | Cross-Region Risk | Karar |
|---|---|---|---|---|---|
| **`europe-west1` (Belçika)** | **Tier 1 (En ucuz AB)** | Single-region düşük (\$0,03/100K R) | ~45–60 ms | Yok (tüm servisler eş-konumlu) | **SEÇİLDİ (Önerilen)** |
| `europe-west4` (Hollanda) | Tier 1 | Single-region düşük | ~45–60 ms | Yok | İyi alternatif |
| `europe-west3` (Frankfurt) | Standart / Tier 2 (daha pahalı) | Single-region | ~40–50 ms | Yok | Maliyet nedeniyle elendi |
| `europe-central2` (Varşova) | Standart / Tier 2 | Single-region | ~35–45 ms | Yok | Maliyet nedeniyle elendi |
| `us-central1` (Iowa) | Tier 1 (baz) | Single-region | ~150–180 ms | AB/TR gecikmesi yüksek | Gecikme nedeniyle elendi |
| `eur3` (Multi-region) | — | **2x pahalı** (\$0,06/100K R, \$0,18/100K W) | ~45–65 ms | — | Üniversite bütçesi için gereksiz |

## 2. Kritik Uyarılar
- Firestore konumu ilk oluşturulduktan sonra kolayca değiştirilemez. Kullanıcı konsolda mevcut bir Firestore database olup olmadığını mutlaka doğrulamalı; yoksa **Single-region `europe-west1` (Production Mode)** seçmelidir.
- Cloud Functions (`functions/src/config/costGuardConfig.ts` → `region: "europe-west1"`), Android `GatewayEndpointConfig.DEFAULT_REGION = "europe-west1"` ve Artifact Registry aynı bölgede tutularak cross-region egress maliyeti **\$0** yapılır.
