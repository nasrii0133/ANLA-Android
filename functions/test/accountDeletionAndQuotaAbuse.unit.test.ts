import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { describe, it } from "node:test";
import {
  AccountDeletionService,
  AuthAdminDeleter,
  InMemoryAccountDeletionStore
} from "../src/account/accountDeletionService";
import {
  InMemoryBillingVerificationStore,
  PurchaseVerificationService,
  sha256BillingHash
} from "../src/billing/purchaseVerificationService";
import {
  ANLA_ANDROID_PACKAGE_NAME,
  ANLA_PRODUCT_ID_PLUS
} from "../src/billing/playSubscriptionMapper";
import {
  GooglePlaySubscriptionV2Result,
  PlaySubscriptionsApiClient
} from "../src/billing/googlePlayDeveloperApiClient";
import {
  CLOSED_TEST_PRODUCTION_CONFIG,
  CostGuardConfig
} from "../src/config/costGuardConfig";
import { GatewayError } from "../src/errors/gatewayErrors";
import { AnalysisGatewayService } from "../src/gateway/analysisGatewayService";
import { InMemoryReservationStore } from "../src/operations/reservationService";
import { MockGeminiProvider } from "../src/providers/aiProvider";
import {
  computeKeyedIdentityFingerprint,
  extractVerifiedAuthIdentity,
  HmacKeyRing,
  normalizeVerifiedEmailForQuota,
  resolveIdentityKeys
} from "../src/security/identityFingerprint";

const TEST_KEY_V1 = "test-unit-only-hmac-secret-key-v1-must-be-at-least-32-chars!!";
const TEST_KEY_V2 = "test-unit-only-hmac-secret-key-v2-rotated-value-32-plus-chars";

const KEY_RING_V1: HmacKeyRing = {
  activeKeyVersion: "v1",
  activeKey: TEST_KEY_V1
};

const KEY_RING_V2_ROTATED: HmacKeyRing = {
  activeKeyVersion: "v2",
  activeKey: TEST_KEY_V2,
  previousKeyVersion: "v1",
  previousKey: TEST_KEY_V1
};

function docHash(seed: string): string {
  return createHash("sha256").update(seed, "utf8").digest("hex");
}

function makeTestConfig(overrides: Partial<CostGuardConfig> = {}): CostGuardConfig {
  return {
    ...CLOSED_TEST_PRODUCTION_CONFIG,
    failClosedOnMissingConfig: false,
    maxRequestsPerMinutePerUser: 50,
    maxDailyRequestsPerUser: 100,
    maxGlobalDailyRequests: 500,
    ...overrides
  };
}

class FakeAuthDeleter implements AuthAdminDeleter {
  public revokedUids: string[] = [];
  public deletedUids: string[] = [];
  public failDeleteOnce = false;

  async revokeRefreshTokens(uid: string): Promise<void> {
    this.revokedUids.push(uid);
  }

  async deleteUser(uid: string): Promise<void> {
    if (this.failDeleteOnce) {
      this.failDeleteOnce = false;
      throw new Error("Simulated transient Firebase Auth deletion error");
    }
    this.deletedUids.push(uid);
  }
}

function makeVerifiedAuth(params: {
  uid: string;
  email: string;
  emailVerified: boolean;
  signInProvider: "google.com" | "password";
  googleSub?: string | null;
  authTimeSeconds?: number;
  keyRing?: HmacKeyRing;
}) {
  const identity = extractVerifiedAuthIdentity({
    uid: params.uid,
    token: {
      email: params.email,
      email_verified: params.emailVerified,
      auth_time: params.authTimeSeconds ?? Math.floor(Date.now() / 1000),
      firebase: {
        sign_in_provider: params.signInProvider,
        identities: params.googleSub ? { "google.com": [params.googleSub] } : {}
      }
    }
  });
  const identityKeys = resolveIdentityKeys({
    identity,
    keyRing: params.keyRing ?? KEY_RING_V1,
    requireVerifiedEmailForFreeQuota: true
  });
  return {
    uid: identity.uid,
    appCheckVerified: true,
    identityKeys,
    authTimeSeconds: identity.authTimeSeconds
  };
}

describe("ANLA Hesap Silme & Ücretsiz Kota Suistimal Koruması — Birim ve Güvenlik Testleri", () => {
  it("1. E-posta normalizasyonu sağlayıcıya duyarlıdır (Gmail nokta/+alias birleşir, diğer sağlayıcılar bozulmaz)", () => {
    assert.equal(
      normalizeVerifiedEmailForQuota("  A.Li.Veli+test99@GoogleMail.COM "),
      "aliveli@gmail.com"
    );
    assert.equal(
      normalizeVerifiedEmailForQuota("aliveli@gmail.com"),
      "aliveli@gmail.com"
    );
    // Kurumsal / üniversite / Outlook / Yahoo alan adlarında noktalar korunur (farklı kullanıcılar çakışmaz)
    assert.equal(
      normalizeVerifiedEmailForQuota("ali.veli@universite.edu.tr"),
      "ali.veli@universite.edu.tr"
    );
    assert.notEqual(
      normalizeVerifiedEmailForQuota("ali.veli@outlook.com"),
      normalizeVerifiedEmailForQuota("aliveli@outlook.com")
    );
    assert.equal(normalizeVerifiedEmailForQuota("gecersiz-eposta"), null);
    assert.equal(normalizeVerifiedEmailForQuota("a@b@c.com"), null);
    assert.equal(normalizeVerifiedEmailForQuota("   "), null);
  });

  it("2. HMAC-SHA256 parmak izi deterministiktir, anahtara bağlıdır, sürüm taşır ve eksik anahtarda fail-closed olur", () => {
    const fp1 = computeKeyedIdentityFingerprint({
      secretKey: TEST_KEY_V1,
      keyVersion: "v1",
      identityType: "VERIFIED_EMAIL",
      canonicalValue: "kullanici@gmail.com"
    });
    const fp2 = computeKeyedIdentityFingerprint({
      secretKey: TEST_KEY_V1,
      keyVersion: "v1",
      identityType: "VERIFIED_EMAIL",
      canonicalValue: "kullanici@gmail.com"
    });
    const fpOtherKey = computeKeyedIdentityFingerprint({
      secretKey: TEST_KEY_V2,
      keyVersion: "v2",
      identityType: "VERIFIED_EMAIL",
      canonicalValue: "kullanici@gmail.com"
    });

    assert.equal(fp1, fp2);
    assert.ok(fp1.startsWith("v1_"));
    assert.ok(fpOtherKey.startsWith("v2_"));
    assert.notEqual(fp1, fpOtherKey);
    assert.equal(fp1.includes("kullanici"), false);

    // Eksik veya kısa anahtar fail-closed hata verir
    assert.throws(
      () =>
        computeKeyedIdentityFingerprint({
          secretKey: "too-short-key",
          keyVersion: "v1",
          identityType: "VERIFIED_EMAIL",
          canonicalValue: "kullanici@gmail.com"
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "INTERNAL_ERROR"
    );
  });

  it("3. Google hesabı: 2 tarama -> hesap sil -> aynı Google hesabı yeni UID ile kayıt -> tam 3/5 hak", async () => {
    const now = 1_770_000_000_000;
    const cfg = makeTestConfig();
    const store = new InMemoryReservationStore(cfg, now);
    const gateway = new AnalysisGatewayService(store, new MockGeminiProvider(), cfg, () => now);
    const delStore = new InMemoryAccountDeletionStore(store, cfg);
    const authDeleter = new FakeAuthDeleter();
    const deletionService = new AccountDeletionService(delStore, authDeleter, cfg, () => now);

    const googleUid1 = makeVerifiedAuth({
      uid: "uid_google_old_1",
      email: "a.test.user+1@gmail.com",
      emailVerified: true,
      signInProvider: "google.com",
      googleSub: "google-sub-12345",
      authTimeSeconds: Math.floor(now / 1000)
    });

    // 2 benzersiz belge tara
    for (let i = 1; i <= 2; i++) {
      const r = await gateway.registerDocumentScan(googleUid1, {
        operationId: `scan_g1_doc0000${i}`,
        documentFingerprint: docHash(`g1-doc-${i}`),
        extractionFeature: "ocrExtraction"
      });
      assert.equal(r.status, "CONSUMED");
    }
    assert.equal((await gateway.getQuotaStatus(googleUid1)).remainingUniqueDocuments, 3);

    // Hesabı sil
    const delRes = await deletionService.deleteAccount(googleUid1);
    assert.equal(delRes.status, "DELETED");
    assert.equal(delRes.deletedPersonalData, true);
    assert.equal(delRes.quotaHistoryPreservedForAntiAbuse, true);
    assert.equal(store.quotas.has("uid_google_old_1"), false);
    assert.equal(store.entitlements.has("uid_google_old_1"), false);
    assert.equal(store.operations.size, 0);
    assert.deepEqual(authDeleter.deletedUids, ["uid_google_old_1"]);

    // Eski silinmiş UID'nin geç kalan tokenıyla istek -> ACCOUNT_DELETED
    await assert.rejects(
      () => gateway.getQuotaStatus(googleUid1),
      (err: unknown) => err instanceof GatewayError && err.code === "ACCOUNT_DELETED"
    );

    // Aynı Google hesabı (nokta/alias varyasyonu bile olsa) YENİ UID ile yeniden kayıt olur
    const googleUid2 = makeVerifiedAuth({
      uid: "uid_google_new_2",
      email: "atestuser@gmail.com",
      emailVerified: true,
      signInProvider: "google.com",
      googleSub: "google-sub-12345",
      authTimeSeconds: Math.floor(now / 1000)
    });

    const recreatedQuota = await gateway.getQuotaStatus(googleUid2);
    assert.equal(recreatedQuota.consumedUniqueDocuments, 2);
    assert.equal(recreatedQuota.remainingUniqueDocuments, 3);

    // Kalan 3 hak kullanılabilir, 4. yeni belge QUOTA_EXHAUSTED ile engellenir
    for (let i = 3; i <= 5; i++) {
      const r = await gateway.registerDocumentScan(googleUid2, {
        operationId: `scan_g2_doc0000${i}`,
        documentFingerprint: docHash(`g2-doc-${i}`),
        extractionFeature: "pdfProcessing"
      });
      assert.equal(r.status, "CONSUMED");
    }
    await assert.rejects(
      () =>
        gateway.registerDocumentScan(googleUid2, {
          operationId: "scan_g2_doc00006",
          documentFingerprint: docHash("g2-doc-6"),
          extractionFeature: "pdfProcessing"
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "QUOTA_EXHAUSTED"
    );
  });

  it("4. Google & Normal E-posta sağlayıcı geçişi ve 5/5 tüketim -> sil -> yeniden kayıt -> 0/5 hak", async () => {
    const now = 1_770_000_010_000;
    const cfg = makeTestConfig();
    const store = new InMemoryReservationStore(cfg, now);
    const gateway = new AnalysisGatewayService(store, new MockGeminiProvider(), cfg, () => now);
    const delStore = new InMemoryAccountDeletionStore(store, cfg);
    const deletionService = new AccountDeletionService(delStore, new FakeAuthDeleter(), cfg, () => now);

    // Normal doğrulanmış e-posta ile 5 belge tara
    const emailUid1 = makeVerifiedAuth({
      uid: "uid_email_old_1",
      email: "user.example@domain.org",
      emailVerified: true,
      signInProvider: "password",
      authTimeSeconds: Math.floor(now / 1000)
    });
    for (let i = 1; i <= 5; i++) {
      await gateway.registerDocumentScan(emailUid1, {
        operationId: `scan_e1_doc0000${i}`,
        documentFingerprint: docHash(`e1-doc-${i}`),
        extractionFeature: "txtProcessing"
      });
    }
    assert.equal((await gateway.getQuotaStatus(emailUid1)).remainingUniqueDocuments, 0);

    // Hesabı sil ve aynı doğrulanmış e-postayla (bu kez Google veya tekrar e-posta ile) yeniden aç
    await deletionService.deleteAccount(emailUid1);

    const switchedGoogleUid = makeVerifiedAuth({
      uid: "uid_google_after_email",
      email: "user.example@domain.org",
      emailVerified: true,
      signInProvider: "google.com",
      googleSub: "sub-switched-1",
      authTimeSeconds: Math.floor(now / 1000)
    });

    const snap = await gateway.getQuotaStatus(switchedGoogleUid);
    assert.equal(snap.consumedUniqueDocuments, 5);
    assert.equal(snap.remainingUniqueDocuments, 0);

    await assert.rejects(
      () =>
        gateway.registerDocumentScan(switchedGoogleUid, {
          operationId: "scan_sw_doc00001",
          documentFingerprint: docHash("sw-doc-1"),
          extractionFeature: "ocrExtraction"
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "QUOTA_EXHAUSTED"
    );
  });

  it("5. Hiç tarama yapmadan hesap silme -> yeniden kayıt -> 5/5 hak korunur; farklı yeni kullanıcılar 5/5 alır", async () => {
    const now = 1_770_000_020_000;
    const cfg = makeTestConfig();
    const store = new InMemoryReservationStore(cfg, now);
    const gateway = new AnalysisGatewayService(store, new MockGeminiProvider(), cfg, () => now);
    const delStore = new InMemoryAccountDeletionStore(store, cfg);
    const deletionService = new AccountDeletionService(delStore, new FakeAuthDeleter(), cfg, () => now);

    const zeroUid1 = makeVerifiedAuth({
      uid: "uid_zero_1",
      email: "yeni.kullanici@universite.edu.tr",
      emailVerified: true,
      signInProvider: "password",
      authTimeSeconds: Math.floor(now / 1000)
    });
    assert.equal((await gateway.getQuotaStatus(zeroUid1)).remainingUniqueDocuments, 5);
    await deletionService.deleteAccount(zeroUid1);

    const zeroUid2 = makeVerifiedAuth({
      uid: "uid_zero_2",
      email: "yeni.kullanici@universite.edu.tr",
      emailVerified: true,
      signInProvider: "password",
      authTimeSeconds: Math.floor(now / 1000)
    });
    assert.equal((await gateway.getQuotaStatus(zeroUid2)).remainingUniqueDocuments, 5);

    // Aynı cihaz/ağdaki farklı gerçek yeni kullanıcı 5/5 tam hak alır
    const siblingUid = makeVerifiedAuth({
      uid: "uid_sibling_1",
      email: "kardes.kullanici@universite.edu.tr",
      emailVerified: true,
      signInProvider: "password",
      authTimeSeconds: Math.floor(now / 1000)
    });
    assert.equal((await gateway.getQuotaStatus(siblingUid)).remainingUniqueDocuments, 5);
  });

  it("6. Doğrulanmamış e-posta başkasının kotasını okuyamaz/ele geçiremez ve ücretsiz tarama yapamaz", async () => {
    const now = 1_770_000_030_000;
    const cfg = makeTestConfig();
    const store = new InMemoryReservationStore(cfg, now);
    const gateway = new AnalysisGatewayService(store, new MockGeminiProvider(), cfg, () => now);

    const victimAuth = makeVerifiedAuth({
      uid: "uid_victim",
      email: "victim@example.com",
      emailVerified: true,
      signInProvider: "password",
      authTimeSeconds: Math.floor(now / 1000)
    });
    await gateway.registerDocumentScan(victimAuth, {
      operationId: "scan_victim_0001",
      documentFingerprint: docHash("victim-doc-1"),
      extractionFeature: "pdfProcessing"
    });
    assert.equal((await gateway.getQuotaStatus(victimAuth)).remainingUniqueDocuments, 4);

    // Saldırgan doğrulanmamış aynı e-posta ile sorgu yapar
    const unverifiedAuth = makeVerifiedAuth({
      uid: "uid_unverified_attacker",
      email: "victim@example.com",
      emailVerified: false,
      signInProvider: "password",
      authTimeSeconds: Math.floor(now / 1000)
    });
    const unverifiedSnap = await gateway.getQuotaStatus(unverifiedAuth);
    assert.equal(unverifiedSnap.emailVerificationRequired, true);
    assert.equal(unverifiedSnap.consumedUniqueDocuments, 0);
    assert.equal(unverifiedSnap.remainingUniqueDocuments, 0);

    await assert.rejects(
      () =>
        gateway.registerDocumentScan(unverifiedAuth, {
          operationId: "scan_attack_0001",
          documentFingerprint: docHash("attack-doc-1"),
          extractionFeature: "ocrExtraction"
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "EMAIL_VERIFICATION_REQUIRED"
    );
  });

  it("7. Mevcut kullanıcı tembel migrasyonu (4/5, 3/5, 0/5 haklarını sıfırlamaz) ve anahtar rotasyonu (v1 -> v2)", async () => {
    const now = 1_770_000_040_000;
    const cfg = makeTestConfig();
    const store = new InMemoryReservationStore(cfg, now);
    const gateway = new AnalysisGatewayService(store, new MockGeminiProvider(), cfg, () => now);

    // Eski sistemde ledger'ı olmayan mevcut kullanıcı (2 harcanmış = 3/5 kalan)
    store.quotas.set("uid_legacy_3_left", {
      uid: "uid_legacy_3_left",
      planTier: "FREE",
      quotaVersion: 2,
      freeUniqueDocumentLimit: 5,
      consumedUniqueDocuments: 2,
      remainingUniqueDocuments: 3,
      activeOperationsCount: 0,
      minuteWindowStartMs: now,
      minuteRequestCount: 0,
      dayKeyUtc: "2026-12-30",
      dailyRequestCount: 0,
      dailyTokenCount: 0,
      monthKeyUtc: "2026-12",
      monthlyRequestCount: 0,
      monthlyTokenCount: 0,
      quotaPeriodStartMs: now,
      quotaPeriodEndMs: null,
      lastUpdatedAtMs: now,
      createdAtMs: now
    });

    const legacyAuthV1 = makeVerifiedAuth({
      uid: "uid_legacy_3_left",
      email: "legacy.user@gmail.com",
      emailVerified: true,
      signInProvider: "google.com",
      googleSub: "legacy-sub-1",
      keyRing: KEY_RING_V1
    });

    // İlk çağrıda mevcut 2 harcama korunur ve v1 ledger'a tembel migrasyon yapılır
    const snap1 = await gateway.getQuotaStatus(legacyAuthV1);
    assert.equal(snap1.consumedUniqueDocuments, 2);
    assert.equal(snap1.remainingUniqueDocuments, 3);

    // Anahtar v1 -> v2 rotasyonu sonrasında aynı kullanıcı silinip yeniden açılsa bile eski v1 kaydı okunur
    const delStore = new InMemoryAccountDeletionStore(store, cfg);
    await new AccountDeletionService(delStore, new FakeAuthDeleter(), cfg, () => now).deleteAccount(legacyAuthV1);

    const rotatedAuthV2 = makeVerifiedAuth({
      uid: "uid_legacy_rotated_v2",
      email: "legacy.user@gmail.com",
      emailVerified: true,
      signInProvider: "google.com",
      googleSub: "legacy-sub-1",
      keyRing: KEY_RING_V2_ROTATED
    });

    const snapAfterRotation = await gateway.getQuotaStatus(rotatedAuthV2);
    assert.equal(snapAfterRotation.consumedUniqueDocuments, 2);
    assert.equal(snapAfterRotation.remainingUniqueDocuments, 3);
  });

  it("8. Son kredi yarış durumu (concurrent), 100x idempotency tekrarı, kısmi silme kurtarma ve gizlilik denetimi", async () => {
    const now = 1_770_000_050_000;
    const cfg = makeTestConfig();
    const store = new InMemoryReservationStore(cfg, now);
    const gateway = new AnalysisGatewayService(store, new MockGeminiProvider(), cfg, () => now);

    const auth = makeVerifiedAuth({
      uid: "uid_race_user",
      email: "race.user@example.com",
      emailVerified: true,
      signInProvider: "password",
      authTimeSeconds: Math.floor(now / 1000)
    });

    // İlk 4 benzersiz belgeyi tara (kalan = 1)
    for (let i = 1; i <= 4; i++) {
      await gateway.registerDocumentScan(auth, {
        operationId: `scan_race_init_${i}`,
        documentFingerprint: docHash(`race-init-${i}`),
        extractionFeature: "ocrExtraction"
      });
    }

    // 100x aynı operationId idempotency tekrarı ekstra kredi tüketmez
    for (let k = 0; k < 100; k++) {
      const rep = await gateway.registerDocumentScan(auth, {
        operationId: "scan_race_init_1",
        documentFingerprint: docHash("race-init-1"),
        extractionFeature: "ocrExtraction"
      });
      assert.equal(rep.consumedScanSlot, false);
    }
    assert.equal((await gateway.getQuotaStatus(auth)).remainingUniqueDocuments, 1);

    // Kalan = 1 iken 3 paralel farklı belge tarama isteği -> en fazla 1 başarılı
    const parallelResults = await Promise.allSettled([
      gateway.registerDocumentScan(auth, {
        operationId: "scan_race_last_A",
        documentFingerprint: docHash("race-last-A"),
        extractionFeature: "ocrExtraction"
      }),
      gateway.registerDocumentScan(auth, {
        operationId: "scan_race_last_B",
        documentFingerprint: docHash("race-last-B"),
        extractionFeature: "ocrExtraction"
      }),
      gateway.registerDocumentScan(auth, {
        operationId: "scan_race_last_C",
        documentFingerprint: docHash("race-last-C"),
        extractionFeature: "ocrExtraction"
      })
    ]);
    const okCount = parallelResults.filter((r) => r.status === "fulfilled").length;
    const failCount = parallelResults.filter((r) => r.status === "rejected").length;
    assert.equal(okCount, 1);
    assert.equal(failCount, 2);
    assert.equal((await gateway.getQuotaStatus(auth)).remainingUniqueDocuments, 0);

    // Kısmi hesap silme hatası -> sahte başarı dönmez, DELETING çiti açık kalır, tekrar deneme idempotent tamamlar
    const delStore = new InMemoryAccountDeletionStore(store, cfg);
    delStore.failAtPurgeStep = true;
    const fakeAuth = new FakeAuthDeleter();
    const deletionService = new AccountDeletionService(delStore, fakeAuth, cfg, () => now);

    await assert.rejects(() => deletionService.deleteAccount(auth));
    assert.equal(store.deletedAccounts.get("uid_race_user")?.status, "DELETING");
    await assert.rejects(
      () => gateway.getQuotaStatus(auth),
      (err: unknown) => err instanceof GatewayError && err.code === "ACCOUNT_DELETED"
    );

    const retryRes = await deletionService.deleteAccount(auth);
    assert.equal(retryRes.status, "DELETED");
    assert.equal(store.deletedAccounts.get("uid_race_user")?.status, "DELETED");

    // Gizlilik denetimi: quotaIdentityLedger içinde ham e-posta, gizli anahtar, belge veya token yok
    for (const [key, ledger] of store.ledgers.entries()) {
      const serialized = JSON.stringify({ key, ledger });
      assert.equal(serialized.includes("race.user@example.com"), false);
      assert.equal(serialized.includes(TEST_KEY_V1), false);
      assert.equal(serialized.includes("race-last-"), false);
      assert.ok(ledger.retentionExpiresAtMs > now, "Süresiz olmayan saklama süresi tanımlı olmalı");
    }
  });

  it("9. Hesap silme aktif Google Play aboneliğini yanlışlıkla iptal etmez ve purchaseToken replay kilidini korur", async () => {
    const now = 1_770_000_060_000;
    const cfg = makeTestConfig();
    const resStore = new InMemoryReservationStore(cfg, now);
    const billingStore = new InMemoryBillingVerificationStore(cfg);
    billingStore.quotas.set("uid_paid_1", {
      ...resStore.quotas.get("uid_paid_1")!,
      uid: "uid_paid_1",
      planTier: "FREE",
      quotaVersion: 2,
      freeUniqueDocumentLimit: 5,
      consumedUniqueDocuments: 3,
      remainingUniqueDocuments: 2,
      activeOperationsCount: 0,
      minuteWindowStartMs: now,
      minuteRequestCount: 0,
      dayKeyUtc: "2026-12-30",
      dailyRequestCount: 0,
      dailyTokenCount: 0,
      monthKeyUtc: "2026-12",
      monthlyRequestCount: 0,
      monthlyTokenCount: 0,
      quotaPeriodStartMs: now,
      quotaPeriodEndMs: null,
      lastUpdatedAtMs: now,
      createdAtMs: now
    });

    const token = "play_purchase_token_paid_user_9876543210";
    const mockPlayApi: PlaySubscriptionsApiClient = {
      providerName: "MOCK_PLAY_UNIT",
      isConfigured: true,
      async getSubscriptionV2(): Promise<GooglePlaySubscriptionV2Result> {
        return {
          subscriptionState: "SUBSCRIPTION_STATE_ACTIVE",
          acknowledgementState: "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED",
          latestOrderId: "GPA.3333-4444-5555-66666",
          linkedPurchaseToken: null,
          obfuscatedExternalAccountId: null,
          isRevokedOrRefunded: false,
          startTimeMs: now - 1_000,
          lineItems: [
            {
              productId: ANLA_PRODUCT_ID_PLUS,
              expiryTimeMs: now + 30 * 86_400_000,
              autoRenewing: true,
              basePlanId: "anla-plus-monthly"
            }
          ]
        };
      },
      async acknowledgeSubscription() {
        return { acknowledged: true };
      }
    };

    const billingService = new PurchaseVerificationService(billingStore, mockPlayApi, cfg, () => now);
    const verified = await billingService.verifyGooglePlayPurchase(
      { uid: "uid_paid_1", appCheckVerified: true },
      {
        operationId: "op_bill_paid_001",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PLUS,
        purchaseToken: token
      }
    );
    assert.equal(verified.effectivePlan, "PLUS");

    // Reservation store ile entitlement/quota/token paylaşımı kur ve hesabı sil
    resStore.entitlements.set("uid_paid_1", billingStore.entitlements.get("uid_paid_1")!);
    resStore.quotas.set("uid_paid_1", billingStore.quotas.get("uid_paid_1")!);
    const delStore = new InMemoryAccountDeletionStore(
      {
        ...resStore,
        purchaseTokens: billingStore.purchaseTokens
      },
      cfg
    );
    const paidAuth = makeVerifiedAuth({
      uid: "uid_paid_1",
      email: "paid.user@example.com",
      emailVerified: true,
      signInProvider: "google.com",
      googleSub: "paid-sub-1",
      authTimeSeconds: Math.floor(now / 1000)
    });

    const delRes = await new AccountDeletionService(delStore, new FakeAuthDeleter(), cfg, () => now).deleteAccount(paidAuth);
    assert.equal(delRes.hadActiveGooglePlaySubscription, true);

    // Eski satın alma token kaydı replay kilidi için korunmuş olmalı
    const tokenHash = sha256BillingHash(token);
    const owned = billingStore.purchaseTokens.get(tokenHash);
    assert.ok(owned);
    assert.equal(owned.uid, "uid_paid_1");
    assert.ok(owned.ownerAccountDeletedAtMs !== null);

    // Farklı bir kullanıcı aynı satın alma tokenını tekrar kullanmaya çalışırsa engellenir!
    await assert.rejects(
      () =>
        billingService.verifyGooglePlayPurchase(
          { uid: "uid_other_hijacker", appCheckVerified: true },
          {
            operationId: "op_bill_hijack_001",
            packageName: ANLA_ANDROID_PACKAGE_NAME,
            productId: ANLA_PRODUCT_ID_PLUS,
            purchaseToken: token
          }
        ),
      (err: unknown) =>
        err instanceof GatewayError && err.code === "PURCHASE_TOKEN_OWNERSHIP_CONFLICT"
    );

    // Eski silinmiş UID stale token ile tekrar doğrulama yapamaz
    billingStore.deletedAccounts.set("uid_paid_1", resStore.deletedAccounts.get("uid_paid_1")!);
    await assert.rejects(
      () =>
        billingService.verifyGooglePlayPurchase(
          { uid: "uid_paid_1", appCheckVerified: true },
          {
            operationId: "op_bill_stale_001",
            packageName: ANLA_ANDROID_PACKAGE_NAME,
            productId: ANLA_PRODUCT_ID_PLUS,
            purchaseToken: token
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "ACCOUNT_DELETED"
    );
  });

  it("10. Eski auth_time ile hesap silme REQUIRES_RECENT_LOGIN ile reddedilir", async () => {
    const now = 1_770_000_070_000;
    const cfg = makeTestConfig({ accountDeletionRecentAuthMaxAgeSeconds: 300 });
    const store = new InMemoryReservationStore(cfg, now);
    const delStore = new InMemoryAccountDeletionStore(store, cfg);
    const deletionService = new AccountDeletionService(delStore, new FakeAuthDeleter(), cfg, () => now);

    const staleAuth = makeVerifiedAuth({
      uid: "uid_stale_login",
      email: "stale@example.com",
      emailVerified: true,
      signInProvider: "password",
      authTimeSeconds: Math.floor(now / 1000) - 600
    });

    await assert.rejects(
      () => deletionService.deleteAccount(staleAuth),
      (err: unknown) => err instanceof GatewayError && err.code === "REQUIRES_RECENT_LOGIN"
    );
  });

  it("11. V11 eski istemci doğrudan Auth silme (bypass) sunucu handleDirectAuthUserDeleted ile yakalanır ve idempotent çalışır", async () => {
    const now = 1_770_000_080_000;
    const cfg = makeTestConfig();
    const store = new InMemoryReservationStore(cfg, now);
    const gateway = new AnalysisGatewayService(store, new MockGeminiProvider("SUCCESS"), cfg, () => now);
    const delStore = new InMemoryAccountDeletionStore(store, cfg);
    const deletionService = new AccountDeletionService(delStore, new FakeAuthDeleter(), cfg, () => now);

    // Eski V11 kullanıcısı 2 belge tarıyor (userQuotas=2/5)
    const v11Auth = makeVerifiedAuth({
      uid: "uid_v11_legacy",
      email: "legacy.v11@example.com",
      emailVerified: true,
      signInProvider: "password"
    });
    for (let i = 1; i <= 2; i++) {
      await gateway.registerDocumentScan(v11Auth, {
        operationId: `scan_v11_legacy_0${i}`,
        documentFingerprint: docHash(`v11-doc-${i}`),
        extractionFeature: "ocrExtraction"
      });
    }

    // Eski V11 deleteAccountGateway çağırmadan doğrudan firebaseUser.delete() yaptı ->
    // Sunucuda onAuthUserDeletedCleanup (handleDirectAuthUserDeleted) tetiklenir
    const triggerRes = await deletionService.handleDirectAuthUserDeleted({
      uid: "uid_v11_legacy",
      identityKeys: v11Auth.identityKeys
    });
    assert.equal(triggerRes.status, "DELETED");
    assert.equal(triggerRes.quotaHistoryPreservedForAntiAbuse, true);
    assert.equal(store.quotas.has("uid_v11_legacy"), false);
    assert.equal(store.deletedAccounts.get("uid_v11_legacy")?.status, "DELETED");

    // İdempotent tekrar tetikleme deletionCount'u iki kez artırmaz
    const ledgerKey = v11Auth.identityKeys!.primaryEmailFingerprint!;
    const countAfterFirst = store.ledgers.get(ledgerKey)?.deletionCount;
    await deletionService.handleDirectAuthUserDeleted({
      uid: "uid_v11_legacy",
      identityKeys: v11Auth.identityKeys
    });
    assert.equal(store.ledgers.get(ledgerKey)?.deletionCount, countAfterFirst);

    // Aynı e-postayla yeniden kayıt olunca 3/5 hak devralınır (5/5'e sıfırlanmaz!)
    const recreated = makeVerifiedAuth({
      uid: "uid_v11_recreated",
      email: "legacy.v11@example.com",
      emailVerified: true,
      signInProvider: "password"
    });
    const qAfter = await gateway.getQuotaStatus(recreated);
    assert.equal(qAfter.consumedUniqueDocuments, 2);
    assert.equal(qAfter.remainingUniqueDocuments, 3);
  });

  it("12. Hesap silme + yeniden kayıt sonrası aynı belge tekrar taranırsa çift kredi düşmez; yeni belge kredi düşer (A5/A6)", async () => {
    const now = 1_770_000_090_000;
    const cfg = makeTestConfig();
    const store = new InMemoryReservationStore(cfg, now);
    const gateway = new AnalysisGatewayService(store, new MockGeminiProvider("SUCCESS"), cfg, () => now);
    const delStore = new InMemoryAccountDeletionStore(store, cfg);
    const deletionService = new AccountDeletionService(delStore, new FakeAuthDeleter(), cfg, () => now);

    const auth1 = makeVerifiedAuth({
      uid: "uid_dup_1",
      email: "dup.continuity@example.com",
      emailVerified: true,
      signInProvider: "password",
      authTimeSeconds: Math.floor(now / 1000)
    });

    const docA = docHash("same-document-across-recreation");
    const docB = docHash("brand-new-document-after-recreation");

    // 1. Belge A'yı tara (5 -> 4)
    const r1 = await gateway.registerDocumentScan(auth1, {
      operationId: "scan_dup_cont_001",
      documentFingerprint: docA,
      extractionFeature: "pdfProcessing"
    });
    assert.equal(r1.status, "CONSUMED");
    assert.equal(r1.quotaSnapshot.remainingUniqueDocuments, 4);

    // 2. Hesabı sil
    await deletionService.deleteAccount(auth1);

    // Gizlilik: Ledger'da ham docA SHA-256 değeri değil yalnızca anahtarlı HMAC belirteci tutulur
    const ledger = store.ledgers.get(auth1.identityKeys!.primaryEmailFingerprint!);
    assert.ok(ledger);
    assert.equal(ledger.consumedDocKeyedHashes?.length, 1);
    assert.equal(JSON.stringify(ledger).includes(docA), false, "Ham belge SHA-256 defterde saklanmamalı");

    // 3. Aynı e-posta ile yeni hesap oluştur ve AYNI Belge A'yı tekrar tara -> ALREADY_COUNTED (4/5 kalır!)
    const auth2 = makeVerifiedAuth({
      uid: "uid_dup_2",
      email: "dup.continuity@example.com",
      emailVerified: true,
      signInProvider: "password"
    });
    const rSame = await gateway.registerDocumentScan(auth2, {
      operationId: "scan_dup_cont_002",
      documentFingerprint: docA,
      extractionFeature: "pdfProcessing"
    });
    assert.equal(rSame.status, "ALREADY_COUNTED");
    assert.equal(rSame.consumedScanSlot, false);
    assert.equal(rSame.quotaSnapshot.consumedUniqueDocuments, 1);
    assert.equal(rSame.quotaSnapshot.remainingUniqueDocuments, 4);

    // 4. YENİ Belge B'yi tara -> CONSUMED (4 -> 3)
    const rNew = await gateway.registerDocumentScan(auth2, {
      operationId: "scan_dup_cont_003",
      documentFingerprint: docB,
      extractionFeature: "ocrExtraction"
    });
    assert.equal(rNew.status, "CONSUMED");
    assert.equal(rNew.quotaSnapshot.consumedUniqueDocuments, 2);
    assert.equal(rNew.quotaSnapshot.remainingUniqueDocuments, 3);
  });

  it("13. E-posta + Google SUB kimlik birleştirmesinde farklı belgeler eksik sayılmaz ve çift kredi açılmaz (A5)", async () => {
    const now = 1_770_000_095_000;
    const cfg = makeTestConfig();
    const store = new InMemoryReservationStore(cfg, now);
    const gateway = new AnalysisGatewayService(store, new MockGeminiProvider("SUCCESS"), cfg, () => now);

    // Hesap 1: Yalnızca doğrulanmış e-posta ile 2 belge (Doc1, Doc2)
    const emailOnly = makeVerifiedAuth({
      uid: "uid_merge_e1",
      email: "merge.user@gmail.com",
      emailVerified: true,
      signInProvider: "password"
    });
    await gateway.registerDocumentScan(emailOnly, {
      operationId: "scan_merge_00001",
      documentFingerprint: docHash("merge-doc-1"),
      extractionFeature: "ocrExtraction"
    });
    await gateway.registerDocumentScan(emailOnly, {
      operationId: "scan_merge_00002",
      documentFingerprint: docHash("merge-doc-2"),
      extractionFeature: "ocrExtraction"
    });

    // Hesap 2: Yalnızca Google SUB (ör. farklı alias veya doğrudan SUB defteri) üzerinde ayrı 1 belge (Doc3)
    const googleCombined = makeVerifiedAuth({
      uid: "uid_merge_g2",
      email: "m.e.r.g.e.user+test@googlemail.com",
      emailVerified: true,
      signInProvider: "google.com",
      googleSub: "google-sub-merge-77"
    });
    const doc3Token = googleCombined.identityKeys!.deriveDocumentTokens!(docHash("merge-doc-3")).activeToken;
    store.ledgers.set(googleCombined.identityKeys!.googleSubFingerprint!, {
      fingerprintVersion: 1,
      keyVersion: "v1",
      identityType: "GOOGLE_SUB",
      freeUniqueDocumentLimit: 5,
      consumedUniqueDocuments: 1,
      consumedDocKeyedHashes: [doc3Token],
      activeFreeSlotReservations: 0,
      initialGrantIssuedAtMs: now - 5_000,
      currentBoundUid: null,
      boundUidCount: 1,
      deletionCount: 1,
      lastDeletedAtMs: now - 1_000,
      lastActivityAtMs: now - 1_000,
      retentionExpiresAtMs: now + 365 * 86_400_000,
      updatedAtMs: now - 1_000
    });

    // Birleştirilmiş kimlik (Email + Google SUB) okunduğunda küme birleşimi: {Doc1, Doc2} U {Doc3} = 3/5!
    const mergedSnap = await gateway.getQuotaStatus(googleCombined);
    assert.equal(mergedSnap.consumedUniqueDocuments, 3);
    assert.equal(mergedSnap.remainingUniqueDocuments, 2);
  });

  it("14. Ücretli PLUS/PRO müşteri hesabı silip AYNI doğrulanmış kimlikle yeniden oluşturunca aboneliğini güvenle geri yükler; farklı kullanıcı yine reddedilir (A8)", async () => {
    const now = 1_770_000_100_000;
    const cfg = makeTestConfig();
    const resStore = new InMemoryReservationStore(cfg, now);
    const billingStore = new InMemoryBillingVerificationStore(cfg);

    const token = "play_token_same_identity_safe_restore_12345";
    const mockPlayApi: PlaySubscriptionsApiClient = {
      providerName: "MOCK_PLAY_UNIT",
      isConfigured: true,
      async getSubscriptionV2(): Promise<GooglePlaySubscriptionV2Result> {
        return {
          subscriptionState: "SUBSCRIPTION_STATE_ACTIVE",
          acknowledgementState: "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED",
          latestOrderId: "GPA.7777-8888-9999-00001",
          linkedPurchaseToken: null,
          obfuscatedExternalAccountId: null,
          isRevokedOrRefunded: false,
          startTimeMs: now - 10_000,
          lineItems: [
            {
              productId: ANLA_PRODUCT_ID_PLUS,
              expiryTimeMs: now + 30 * 86_400_000,
              autoRenewing: true,
              basePlanId: "anla-plus-monthly"
            }
          ]
        };
      },
      async acknowledgeSubscription() {
        return { acknowledged: true };
      }
    };

    const billingService = new PurchaseVerificationService(billingStore, mockPlayApi, cfg, () => now);
    const ownerAuth1 = makeVerifiedAuth({
      uid: "uid_paid_owner_1",
      email: "paying.customer@gmail.com",
      emailVerified: true,
      signInProvider: "google.com",
      googleSub: "paying-google-sub-42",
      authTimeSeconds: Math.floor(now / 1000)
    });

    // 1. Gerçek müşteri PLUS satın alımını doğrular (HMAC kimlik parmak izleri tokena bağlanır)
    const firstVerify = await billingService.verifyGooglePlayPurchase(ownerAuth1, {
      operationId: "op_safe_restore_1",
      packageName: ANLA_ANDROID_PACKAGE_NAME,
      productId: ANLA_PRODUCT_ID_PLUS,
      purchaseToken: token
    });
    assert.equal(firstVerify.effectivePlan, "PLUS");

    // 2. Müşteri ANLA hesabını siler -> ownerAccountDeletedAtMs işaretlenir
    resStore.entitlements.set("uid_paid_owner_1", billingStore.entitlements.get("uid_paid_owner_1")!);
    resStore.quotas.set("uid_paid_owner_1", billingStore.quotas.get("uid_paid_owner_1")!);
    const delStore = new InMemoryAccountDeletionStore(
      {
        ...resStore,
        purchaseTokens: billingStore.purchaseTokens,
        deletedAccounts: billingStore.deletedAccounts
      },
      cfg
    );
    await new AccountDeletionService(delStore, new FakeAuthDeleter(), cfg, () => now).deleteAccount(ownerAuth1);

    // 3. FARKLI kullanıcı (hijacker) aynı tokenı ele geçirmeyi dener -> KESİN REDDEDİLİR!
    const hijackerAuth = makeVerifiedAuth({
      uid: "uid_attacker_999",
      email: "attacker@example.com",
      emailVerified: true,
      signInProvider: "google.com",
      googleSub: "attacker-google-sub-999"
    });
    await assert.rejects(
      () =>
        billingService.verifyGooglePlayPurchase(hijackerAuth, {
          operationId: "op_safe_restore_hijack",
          packageName: ANLA_ANDROID_PACKAGE_NAME,
          productId: ANLA_PRODUCT_ID_PLUS,
          purchaseToken: token
        }),
      (err: unknown) =>
        err instanceof GatewayError && err.code === "PURCHASE_TOKEN_OWNERSHIP_CONFLICT"
    );

    // 4. AYNI müşteri (yeni UID ama aynı doğrulanmış kimlik) Satın Alımları Geri Yükle yapar -> BAŞARILI!
    const ownerAuth2 = makeVerifiedAuth({
      uid: "uid_paid_owner_2",
      email: "paying.customer@gmail.com",
      emailVerified: true,
      signInProvider: "google.com",
      googleSub: "paying-google-sub-42"
    });
    const restored = await billingService.verifyGooglePlayPurchase(ownerAuth2, {
      operationId: "op_safe_restore_2",
      packageName: ANLA_ANDROID_PACKAGE_NAME,
      productId: ANLA_PRODUCT_ID_PLUS,
      purchaseToken: token
    });
    assert.equal(restored.effectivePlan, "PLUS");
    const updatedTokenDoc = billingStore.purchaseTokens.get(sha256BillingHash(token));
    assert.equal(updatedTokenDoc?.uid, "uid_paid_owner_2");
    assert.equal(updatedTokenDoc?.restoredFromDeletedUid, "uid_paid_owner_1");
    assert.equal(updatedTokenDoc?.ownerAccountDeletedAtMs, null);
  });
});
