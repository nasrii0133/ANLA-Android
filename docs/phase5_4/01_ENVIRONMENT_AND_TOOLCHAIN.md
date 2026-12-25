# 01 — Çalışma Ortamı, Yerel Araç Kurulumu ve Bağımlılık Denetimi (Faz 5.4)

**Tarih:** 25 Aralık 2026 | **İşletim Sistemi:** Windows (PowerShell 5.1)

## 1. İzole Yerel Kurulum Özeti (Sıfır Sistem / Global Değişiklik)

Kullanıcının sistem PATH'ine, Windows kayıt defterine veya yönetici yetkilerine dokunulmadan tüm araçlar repository dışındaki izole yerel dizine (`C:\Users\Public\anla_local_tools\`) kuruldu:

| Bileşen | Sürüm | Konum / Doğrulama |
|---|---|---|
| **Node.js (LTS)** | `v22.24.0` | `C:\Users\Public\anla_local_tools\node-v22.24.0-win-x64` — `nodejs.org` SHA-256 doğrulandı |
| **npm** | `10.9.9` | Node.js 22 LTS dahili (`npm.cmd` ile ExecutionPolicy değiştirilmeden kullanıldı) |
| **Firebase CLI (`firebase-tools`)** | `16.0.1` | `C:\Users\Public\anla_local_tools\firebase-cli` (yerel prefix) |
| **Java (Android Gradle)** | OpenJDK `21.0.8` | Android Studio JBR (`C:\Program Files\Android\Android Studio\jbr`) — dokunulmadı |
| **Java (Firebase Emulator)** | Eclipse Temurin OpenJDK `25.0.5.1 LTS` | `C:\Users\Public\anla_local_tools\jdk-25` — Adoptium SHA-256 doğrulandı |
| **TypeScript** | `5.9.3` (`strict: true`) | `functions/node_modules/typescript` |
| **firebase-functions** | `6.6.0` (2nd Gen) | `functions/package-lock.json` |
| **firebase-admin** | `13.10.0` | `functions/package-lock.json` |
| **ESLint** | `9.39.5` (`eslint.config.mjs`) | `0 error, 0 warning` |
| **@firebase/rules-unit-testing** | `4.0.1` | Gerçek Firestore Emulator testleri için |
| **Test Runner** | Node.js 22 yerleşik `node --test` | Ek ağır framework gerektirmez |

## 2. Yakalanan ve Çözülen Gerçek Ortam Sorunları

1. **PowerShell ExecutionPolicy (`npm.ps1` engeli):** Sistem genelinde ExecutionPolicy gevşetilmeden `npm.cmd` ve `firebase.cmd` doğrudan kullanıldı.
2. **Firebase CLI 16.0.1 Java 25 Gereksinimi:** İlk emülatör koşusunda `firebase-tools 16.0.1`, Java 21 ile `Error: firebase-tools no longer supports Java version before 25` hatası verdi. Android Studio JBR 21'e dokunulmadan taşınabilir Eclipse Temurin JDK `25.0.5.1 LTS` izole dizine kurulup `JAVA_HOME` yalnızca emülatör oturumuna verildi ve tüm emülatörler sorunsuz çalıştı.

## 3. Bağımlılık Güvenlik Denetimi (`npm audit --omit=dev`)

- **Bulgu:** `firebase-admin@13.10.0` → `@google-cloud/firestore` → `uuid <11.1.1` üzerinden **8 adet moderate** geçişli uyarı (`GHSA-w5hq-g745-h8pq`, v3/v5/v6 buffer bounds check).
- **Karar:** Çözüm `firebase-admin@14.7.0` major kırıcı yükseltmesi gerektirdiği için `npm audit fix --force` **çalıştırılmadı**; Faz 5.5 öncesi planlı major yükseltme maddesi olarak kaydedildi. `functions/node_modules/` `.gitignore` altındadır ve commit edilmez; `functions/package-lock.json` deterministik `npm ci` uyumu için commit kapsamındadır.
