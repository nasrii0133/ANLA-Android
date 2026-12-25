# 05 — Uzun Belge Politikası, Timeout Hizalaması ve Reservation Kurtarma (Faz 5.4)

## 1. Timeout & TTL Hizalama Analizi (Bölüm 12)

| Katman | Mevcut / Önerilen Değer | Uyum Analizi |
|---|---|---|
| **Provider çağrı timeout (`providerTimeoutMs`)** | `50 sn` (`functions/src/config/costGuardConfig.ts`) | Function timeout (`60 sn`) dolmadan sunucunun kontrollü şekilde rezervasyonu serbest bırakabilmesi için 10 sn güvenlik payı bırakır. |
| **Cloud Functions 2nd Gen timeout** | `60 sn` | Provider timeout'tan büyük; belirsiz hard-kill olasılığını azaltır. |
| **Android Gateway istemci timeout (Faz 5.5)** | `55–65 sn` (mevcut doğrudan AI Logic `45 sn`) | **Tespit edilen uyumsuzluk:** Android istemcisi 45 sn'de vazgeçerse sunucu 46–50 sn'de işi bitirip cevap dönebilir. Faz 5.5'te gateway çağrı timeout'u `65 sn` olarak ayarlanmalıdır. |
| **Reservation TTL (`reservationTtlMs`)** | `90 sn` | Function timeout (`60 sn`) + 30 sn güvenlik marjı; kilitli/çökmüş işlemlerin en geç 90 sn sonra otomatik kurtarılmasını sağlar. |

### Geç Gelen Cevap ve Kurtarma Doğrulaması
- **Faz 5.4'te Yakalanan ve Düzeltilen Bug:** Eski `commitCompleted` fonksiyonu `op.status` ve `nowMs >= op.expirationAtMs` kontrolü yapmıyordu; 95. saniyede gelen geç bir cevap süresi dolmuş rezervasyonun kilidini ikinci kez düşürebilirdi.
- **Düzeltme:** Hem `InMemoryReservationStore` hem `FirestoreReservationStore` içinde `commitCompleted` artık `op.status === "RESERVED" || "PROCESSING"` ve `nowMs < op.expirationAtMs` şartını zorunlu kılar; aksi hâlde `PROVIDER_TIMEOUT` ile reddeder ve hak tüketmez.
- **Recovery Mekanizması:** Firestore TTL otomatik silmesi gerçek zamanlı kilit temizliği için yeterli değildir (saatlerce gecikebilir). Bu nedenle `recoverExpiredReservations(uid, nowMs)` her `getQuotaStatus` ve `analyzeDocument` çağrısından önce deterministik olarak çalışır (sıfır ek Cloud Scheduler maliyeti!).

## 2. Uzun Belge ve Çoklu Chunk Politikası (Bölüm 13)

- **`20.000` karakter sınırı:** **Tek HTTP / Callable istek sınırıdır** (bellek, timeout ve tek çağrı token maliyetini korur).
- **Android mevcut chunking (`LongDocumentTextSplitter.kt`):** Tek istek `24.000`, parça hedefi `18.000`, maks. `10` parça + `1` sentez = `11` çağrı, toplam üst sınır `180.000` kar. Faz 5.5'te gateway modunda tek istek sınırı sunucuyla eşleşecek şekilde `<= 18.000–20.000` kar. hizalanacaktır.
- **Ürün Politikası Doğrulaması (Test Edildi):**
  - `documentGroupId` (64 hex SHA-256) + `chunkIndex` + `totalChunks` + `isFinalSynthesis` ile 45.000 karakterlik 3 parça + 1 sentez (4 AI çağrısı) **yalnızca 1 benzersiz belge hakkı** tüketir.
  - Her ara parça yine de dakikalık (3/dk), günlük istek (20/gün), günlük token (100K/gün) ve global tavan denetiminden geçer.
  - İlk/orta parça veya final sentez başarısız ya da iptal olursa **0 benzersiz belge hakkı** tüketilir.
- **Sentetik Test Kapsamı (Unit PASS):** `1.000`, `5.000`, `10.000`, `20.000` kabul; `20.001` red; `45.000` (3 parça + 1 sentez = 1 belge hakkı, 4 günlük istek); kısmi hata = 0 belge hakkı.
