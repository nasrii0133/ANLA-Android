# 03 — Firestore Veri Modeli ve Security Rules Emülatör Doğrulaması (Faz 5.4)

**Kurallar Dosyası:** `firestore.rules` (Varsayılan reddetme: `match /{document=**} { allow read, write: if false; }`)  
**Test Dosyası:** `functions/test/firestore.rules.test.ts` (`@firebase/rules-unit-testing@4.0.1`)  
**Çalışma Ortamı:** Gerçek Firestore Emulator (`127.0.0.1:8080`, `demo-anla-local`) — **16 / 16 PASS**

## 1. Koleksiyon Uyum Matrisi

| Koleksiyon | Servis Kodu | İstemci Okuma | İstemci Yazma |
|---|---|---|---|
| `users/{uid}` | Profil meta | Yalnız kendi `uid` | **DENIED** |
| `userQuotas/{uid}` | `FirestoreReservationStore` | Yalnız kendi `uid` | **DENIED** |
| `userEntitlements/{uid}` | `FirestoreReservationStore` | Yalnız kendi `uid` | **DENIED** |
| `userDocumentFingerprints/{uid}/items/{fp}` | `FirestoreReservationStore` | Yalnız kendi `uid` | **DENIED** |
| `userOperations/{operationId}` | `FirestoreReservationStore` | Yalnız kendi `uid` (`get` only, `list` denied) | **DENIED** |
| `systemConfig/aiControl` | `FirestoreReservationStore` | **DENIED** | **DENIED** |
| `systemUsage/{YYYY-MM-DD}` | `FirestoreReservationStore` | **DENIED** | **DENIED** |

## 2. Gerçek Emülatörde Çalıştırılan 16 Güvenlik Senaryosu

| # | Senaryo | Beklenen | Gerçek Sonuç (Emulator) | Durum |
|---:|---|---|---|---|
| 1 | Oturumsuz okuma | `PERMISSION_DENIED` | `PERMISSION_DENIED` | **PASS** |
| 2 | Oturumsuz yazma | `PERMISSION_DENIED` | `PERMISSION_DENIED` | **PASS** |
| 3 | Kullanıcının kendi kotasını değiştirmesi (okuma hariç) | Okuma OK, Yazma/Silme `DENIED` | Okuma OK, Yazma/Silme `PERMISSION_DENIED` | **PASS** |
| 4 | Başkasının kotasını / profilini / yetkisini okuması | `PERMISSION_DENIED` | `PERMISSION_DENIED` | **PASS** |
| 5 | Başkasının kotasını değiştirmesi | `PERMISSION_DENIED` | `PERMISSION_DENIED` | **PASS** |
| 6 | Kendi premium durumunu değiştirmesi | Okuma OK, Yazma `DENIED` | Okuma OK, Yazma `PERMISSION_DENIED` | **PASS** |
| 7 | Başkasına premium yetkisi vermesi | `PERMISSION_DENIED` | `PERMISSION_DENIED` | **PASS** |
| 8 | Operation status değiştirmesi | Tekil `get` OK, `update` `DENIED` | Tekil `get` OK, `update` `PERMISSION_DENIED` | **PASS** |
| 9 | İstemcinin yeni operation oluşturması | `PERMISSION_DENIED` | `PERMISSION_DENIED` | **PASS** |
| 10 | İstemcinin fingerprint eklemesi | Okuma OK, Ekleme `DENIED` | Okuma OK, Ekleme `PERMISSION_DENIED` | **PASS** |
| 11 | İstemcinin fingerprint silmesi | `PERMISSION_DENIED` | `PERMISSION_DENIED` | **PASS** |
| 12 | İstemcinin global sayaç okuması / değiştirmesi | `PERMISSION_DENIED` | `PERMISSION_DENIED` | **PASS** |
| 13 | İstemcinin kill switch okuması / değiştirmesi | `PERMISSION_DENIED` | `PERMISSION_DENIED` | **PASS** |
| 14 | İstemcinin maintenance mode değiştirmesi | `PERMISSION_DENIED` | `PERMISSION_DENIED` | **PASS** |
| 15 | Yetkisiz toplu okuma (`collection list`) | `PERMISSION_DENIED` | `PERMISSION_DENIED` | **PASS** |
| 16 | Admin/server erişimi | İzinli yazma/okuma | Başarılı okuma/yazma | **PASS** |

**Not:** `firestore.indexes.json` dosyasında `userOperations` için `(uid, status, reservedAtMs)` ve `(status, expirationAtMs)` bileşik indeksleri tanımlıdır; production'a deploy edilmemiştir.
