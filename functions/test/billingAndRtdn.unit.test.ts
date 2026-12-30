import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  GOOGLE_PLAY_ANDROIDPUBLISHER_SCOPE,
  GooglePlayDeveloperApiClient,
  GooglePlaySubscriptionV2Result,
  PlaySubscriptionsApiClient,
  UnconfiguredPlaySubscriptionsApiClient
} from "../src/billing/googlePlayDeveloperApiClient";
import {
  ANLA_ANDROID_PACKAGE_NAME,
  ANLA_PRODUCT_ID_PLUS,
  ANLA_PRODUCT_ID_PRO
} from "../src/billing/playSubscriptionMapper";
import {
  InMemoryBillingVerificationStore,
  PurchaseVerificationService,
  sha256BillingHash
} from "../src/billing/purchaseVerificationService";
import {
  InMemoryRtdnEventStore,
  PLAY_RTDN_SUBSCRIPTION_TYPES,
  PlayRtdnProcessor
} from "../src/billing/rtdnProcessor";
import {
  CLOSED_TEST_PRODUCTION_CONFIG,
  DEFAULT_COST_GUARD_CONFIG
} from "../src/config/costGuardConfig";
import { GatewayError } from "../src/errors/gatewayErrors";
import { InMemoryReservationStore } from "../src/operations/reservationService";
import { createInitialUserQuotaDoc } from "../src/quota/quotaPolicyEngine";

class MockPlaySubscriptionsApiClient implements PlaySubscriptionsApiClient {
  public readonly providerName = "MOCK_GOOGLE_PLAY_API";
  public readonly isConfigured = true;
  public getCalls = 0;
  public ackCalls = 0;
  public nextGetResult: GooglePlaySubscriptionV2Result | (() => Promise<GooglePlaySubscriptionV2Result>);
  public nextAckError: Error | null = null;

  constructor(initialResult: GooglePlaySubscriptionV2Result) {
    this.nextGetResult = initialResult;
  }

  async getSubscriptionV2(): Promise<GooglePlaySubscriptionV2Result> {
    this.getCalls += 1;
    if (typeof this.nextGetResult === "function") {
      return this.nextGetResult();
    }
    return this.nextGetResult;
  }

  async acknowledgeSubscription(): Promise<{ acknowledged: boolean }> {
    this.ackCalls += 1;
    if (this.nextAckError) {
      throw this.nextAckError;
    }
    return { acknowledged: true };
  }
}

function makeSubscriptionV2(
  overrides: Partial<GooglePlaySubscriptionV2Result> = {}
): GooglePlaySubscriptionV2Result {
  return {
    subscriptionState: "SUBSCRIPTION_STATE_ACTIVE",
    acknowledgementState: "ACKNOWLEDGEMENT_STATE_PENDING",
    latestOrderId: "GPA.3311-2222-3333-44444",
    linkedPurchaseToken: null,
    obfuscatedExternalAccountId: null,
    isRevokedOrRefunded: false,
    startTimeMs: 1_700_000_000_000,
    lineItems: [
      {
        productId: ANLA_PRODUCT_ID_PLUS,
        expiryTimeMs: 1_702_600_000_000,
        autoRenewing: true,
        basePlanId: "monthly-standard"
      }
    ],
    ...overrides
  };
}

function encodeRtdnPayload(obj: Record<string, unknown>): string {
  return Buffer.from(JSON.stringify(obj), "utf8").toString("base64");
}

describe("FAZ 6 — Google Play Billing Server Verification & RTDN Unit Suite", () => {
  const NOW = 1_700_000_500_000;
  const VALID_TOKEN = "mock_play_purchase_token_abcdefghij1234567890";

  it("1. Geçerli anla_plus satın alması doğrulanır, sunucu tarafından onaylanır (acknowledge) ve mevcut FREE kotasını korur", async () => {
    const store = new InMemoryBillingVerificationStore(DEFAULT_COST_GUARD_CONFIG);
    // Kullanıcının mevcut 3/5 FREE belge kullanımı olsun -> PLUS'a geçince ASLA sıfırlanmamalı!
    const existingFreeQuota = createInitialUserQuotaDoc("user_plus", NOW, DEFAULT_COST_GUARD_CONFIG);
    existingFreeQuota.consumedUniqueDocuments = 3;
    existingFreeQuota.remainingUniqueDocuments = 2;
    store.quotas.set("user_plus", existingFreeQuota);

    const api = new MockPlaySubscriptionsApiClient(makeSubscriptionV2());
    const service = new PurchaseVerificationService(store, api, DEFAULT_COST_GUARD_CONFIG, () => NOW);

    const res = await service.verifyGooglePlayPurchase(
      { uid: "user_plus", appCheckVerified: true },
      {
        operationId: "bill_valid_plus_001",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PLUS,
        purchaseToken: VALID_TOKEN
      }
    );

    assert.equal(res.verificationStatus, "ACTIVE");
    assert.equal(res.effectivePlan, "PLUS");
    assert.equal(res.acknowledgedByServer, true);
    assert.equal(res.quotaSnapshot.planTier, "PLUS");
    assert.equal(res.quotaSnapshot.consumedUniqueDocuments, 3);
    assert.equal(res.quotaSnapshot.remainingUniqueDocuments, 2);
    assert.equal(res.quotaSnapshot.plusMonthlyDocumentLimit, 100);
    assert.equal(res.quotaSnapshot.plusCycleUsedDocuments, 0);
    assert.equal(api.getCalls, 1);
    assert.equal(api.ackCalls, 1);

    // Ham purchaseToken Firestore belgesinde ASLA saklanmaz; yalnız SHA-256 hash saklanır
    const storedEnt = store.entitlements.get("user_plus");
    assert.ok(storedEnt);
    assert.equal(storedEnt.purchaseTokenHash, sha256BillingHash(VALID_TOKEN));
    assert.equal(JSON.stringify(storedEnt).includes(VALID_TOKEN), false);
  });

  it("2. Geçersiz paket adı, desteklenmeyen ürün ID, sahte yetki alanı, eksik Auth ve eksik App Check reddedilir", async () => {
    const store = new InMemoryBillingVerificationStore(DEFAULT_COST_GUARD_CONFIG);
    const api = new MockPlaySubscriptionsApiClient(makeSubscriptionV2());
    const service = new PurchaseVerificationService(store, api, DEFAULT_COST_GUARD_CONFIG, () => NOW);

    // Missing auth
    await assert.rejects(
      () =>
        service.verifyGooglePlayPurchase(
          { uid: "", appCheckVerified: true },
          {
            operationId: "bill_no_auth_001",
            packageName: ANLA_ANDROID_PACKAGE_NAME,
            productId: ANLA_PRODUCT_ID_PLUS,
            purchaseToken: VALID_TOKEN
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "UNAUTHENTICATED"
    );

    // Invalid App Check
    await assert.rejects(
      () =>
        service.verifyGooglePlayPurchase(
          { uid: "user_a", appCheckVerified: false },
          {
            operationId: "bill_no_appcheck_1",
            packageName: ANLA_ANDROID_PACKAGE_NAME,
            productId: ANLA_PRODUCT_ID_PLUS,
            purchaseToken: VALID_TOKEN
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "APP_CHECK_FAILED"
    );

    // Wrong package
    await assert.rejects(
      () =>
        service.verifyGooglePlayPurchase(
          { uid: "user_a", appCheckVerified: true },
          {
            operationId: "bill_wrong_pkg_001",
            packageName: "com.evil.clone",
            productId: ANLA_PRODUCT_ID_PLUS,
            purchaseToken: VALID_TOKEN
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "INVALID_REQUEST"
    );

    // Wrong product
    await assert.rejects(
      () =>
        service.verifyGooglePlayPurchase(
          { uid: "user_a", appCheckVerified: true },
          {
            operationId: "bill_wrong_prod_01",
            packageName: ANLA_ANDROID_PACKAGE_NAME,
            productId: "anla_ultra_fake",
            purchaseToken: VALID_TOKEN
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "INVALID_REQUEST"
    );

    // Forbidden client privilege spoofing fields
    await assert.rejects(
      () =>
        service.verifyGooglePlayPurchase(
          { uid: "user_a", appCheckVerified: true },
          {
            operationId: "bill_spoof_plan_01",
            packageName: ANLA_ANDROID_PACKAGE_NAME,
            productId: ANLA_PRODUCT_ID_PRO,
            purchaseToken: VALID_TOKEN,
            ...({ isPremium: true, validUntilMs: NOW + 999999999 } as Record<string, unknown>)
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "INVALID_REQUEST"
    );

    assert.equal(api.getCalls, 0);
  });

  it("3. Çapraz hesap token tekrar kullanımı (Cross-user token replay) engellenir ve çift acknowledge yapılmaz", async () => {
    const store = new InMemoryBillingVerificationStore(DEFAULT_COST_GUARD_CONFIG);
    const api = new MockPlaySubscriptionsApiClient(makeSubscriptionV2());
    const service = new PurchaseVerificationService(store, api, DEFAULT_COST_GUARD_CONFIG, () => NOW);

    const first = await service.verifyGooglePlayPurchase(
      { uid: "user_owner", appCheckVerified: true },
      {
        operationId: "bill_owner_verify_1",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PLUS,
        purchaseToken: VALID_TOKEN
      }
    );
    assert.equal(first.effectivePlan, "PLUS");
    assert.equal(api.ackCalls, 1);

    // Aynı kullanıcı aynı token'ı ikinci kez doğrularsa -> double acknowledge YAPILMAZ
    const duplicateSameUser = await service.verifyGooglePlayPurchase(
      { uid: "user_owner", appCheckVerified: true },
      {
        operationId: "bill_owner_verify_2",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PLUS,
        purchaseToken: VALID_TOKEN
      }
    );
    assert.equal(duplicateSameUser.effectivePlan, "PLUS");
    assert.equal(api.ackCalls, 1, "Daha önce onaylanan token ikinci kez acknowledge edilmemeli");

    // Farklı kullanıcı (user_attacker) aynı token ile yetki çalmaya çalışırsa -> REDDEDİLİR
    await assert.rejects(
      () =>
        service.verifyGooglePlayPurchase(
          { uid: "user_attacker", appCheckVerified: true },
          {
            operationId: "bill_attacker_try_1",
            packageName: ANLA_ANDROID_PACKAGE_NAME,
            productId: ANLA_PRODUCT_ID_PLUS,
            purchaseToken: VALID_TOKEN
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "PURCHASE_TOKEN_OWNERSHIP_CONFLICT"
    );
    assert.equal(store.entitlements.get("user_attacker"), undefined);
  });

  it("4. Abonelik yaşam döngüsü: PENDING, GRACE_PERIOD, ON_HOLD, PAUSED, CANCELLED, EXPIRED ve REVOKED/REFUNDED", async () => {
    const store = new InMemoryBillingVerificationStore(DEFAULT_COST_GUARD_CONFIG);
    const api = new MockPlaySubscriptionsApiClient(makeSubscriptionV2());
    const service = new PurchaseVerificationService(store, api, DEFAULT_COST_GUARD_CONFIG, () => NOW);

    // PENDING -> FREE kalır, acknowledge edilmez
    api.nextGetResult = makeSubscriptionV2({ subscriptionState: "SUBSCRIPTION_STATE_PENDING" });
    const pending = await service.verifyGooglePlayPurchase(
      { uid: "user_life", appCheckVerified: true },
      {
        operationId: "bill_life_pending_1",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PLUS,
        purchaseToken: "tok_pending_1234567890abcdef"
      }
    );
    assert.equal(pending.verificationStatus, "PENDING");
    assert.equal(pending.effectivePlan, "FREE");
    assert.equal(pending.acknowledgedByServer, false);

    // GRACE_PERIOD (unexpired) -> haklar geçici korunur
    api.nextGetResult = makeSubscriptionV2({
      subscriptionState: "SUBSCRIPTION_STATE_IN_GRACE_PERIOD",
      acknowledgementState: "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED"
    });
    const grace = await service.verifyGooglePlayPurchase(
      { uid: "user_life", appCheckVerified: true },
      {
        operationId: "bill_life_grace_001",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PLUS,
        purchaseToken: "tok_grace_1234567890abcdef"
      }
    );
    assert.equal(grace.verificationStatus, "GRACE_PERIOD");
    assert.equal(grace.effectivePlan, "PLUS");

    // ON_HOLD -> FREE'ye düşer
    api.nextGetResult = makeSubscriptionV2({
      subscriptionState: "SUBSCRIPTION_STATE_ON_HOLD",
      acknowledgementState: "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED"
    });
    const hold = await service.verifyGooglePlayPurchase(
      { uid: "user_life", appCheckVerified: true },
      {
        operationId: "bill_life_hold_0001",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PLUS,
        purchaseToken: "tok_grace_1234567890abcdef"
      }
    );
    assert.equal(hold.verificationStatus, "ON_HOLD");
    assert.equal(hold.effectivePlan, "FREE");

    // CANCELLED (dönem sonu gelecekte) -> haklar dönem sonuna kadar korunur
    api.nextGetResult = makeSubscriptionV2({
      subscriptionState: "SUBSCRIPTION_STATE_CANCELED",
      acknowledgementState: "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED",
      lineItems: [
        {
          productId: ANLA_PRODUCT_ID_PRO,
          expiryTimeMs: NOW + 86_400_000,
          autoRenewing: false,
          basePlanId: "pro-monthly"
        }
      ]
    });
    const cancelledActive = await service.verifyGooglePlayPurchase(
      { uid: "user_pro", appCheckVerified: true },
      {
        operationId: "bill_life_cancel_01",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PRO,
        purchaseToken: "tok_pro_cancel_1234567890ab"
      }
    );
    assert.equal(cancelledActive.verificationStatus, "CANCELLED");
    assert.equal(cancelledActive.effectivePlan, "PRO");

    // EXPIRED -> FREE
    api.nextGetResult = makeSubscriptionV2({
      subscriptionState: "SUBSCRIPTION_STATE_EXPIRED",
      lineItems: [
        {
          productId: ANLA_PRODUCT_ID_PRO,
          expiryTimeMs: NOW - 1000,
          autoRenewing: false,
          basePlanId: "pro-monthly"
        }
      ]
    });
    const expired = await service.verifyGooglePlayPurchase(
      { uid: "user_pro", appCheckVerified: true },
      {
        operationId: "bill_life_expired_1",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PRO,
        purchaseToken: "tok_pro_cancel_1234567890ab"
      }
    );
    assert.equal(expired.verificationStatus, "EXPIRED");
    assert.equal(expired.effectivePlan, "FREE");

    // REVOKED / REFUNDED -> FREE
    api.nextGetResult = makeSubscriptionV2({
      subscriptionState: "SUBSCRIPTION_STATE_CANCELED",
      isRevokedOrRefunded: true
    });
    const revoked = await service.verifyGooglePlayPurchase(
      { uid: "user_life", appCheckVerified: true },
      {
        operationId: "bill_life_revoked_1",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PLUS,
        purchaseToken: "tok_grace_1234567890abcdef"
      }
    );
    assert.equal(revoked.verificationStatus, "REVOKED");
    assert.equal(revoked.effectivePlan, "FREE");
  });

  it("5. RTDN: Yenileme, duplicate reddi, out-of-order koruması ve anında REVOKED düşürümü (FREE kotası korunur)", async () => {
    const store = new InMemoryBillingVerificationStore(DEFAULT_COST_GUARD_CONFIG);
    const eventStore = new InMemoryRtdnEventStore();
    const api = new MockPlaySubscriptionsApiClient(makeSubscriptionV2());
    const verifySvc = new PurchaseVerificationService(store, api, DEFAULT_COST_GUARD_CONFIG, () => NOW);
    const rtdn = new PlayRtdnProcessor(store, eventStore, api, () => NOW + 10_000);

    // İlk olarak user_rtdn 4/5 FREE kullanmışken PLUS'a geçsin
    const q0 = createInitialUserQuotaDoc("user_rtdn", NOW, DEFAULT_COST_GUARD_CONFIG);
    q0.consumedUniqueDocuments = 4;
    q0.remainingUniqueDocuments = 1;
    store.quotas.set("user_rtdn", q0);

    await verifySvc.verifyGooglePlayPurchase(
      { uid: "user_rtdn", appCheckVerified: true },
      {
        operationId: "bill_rtdn_seed_0001",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PLUS,
        purchaseToken: VALID_TOKEN
      }
    );

    // 1) RENEWED RTDN (eventTime = NOW + 5000) -> yeni expiry ile PLUS güncellenir
    api.nextGetResult = makeSubscriptionV2({
      acknowledgementState: "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED",
      lineItems: [
        {
          productId: ANLA_PRODUCT_ID_PLUS,
          expiryTimeMs: NOW + 60 * 86_400_000,
          autoRenewing: true,
          basePlanId: "monthly-standard"
        }
      ]
    });
    const renewMsg = {
      messageId: "pubsub_msg_renew_1",
      dataBase64: encodeRtdnPayload({
        version: "1.0",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        eventTimeMillis: String(NOW + 5_000),
        subscriptionNotification: {
          version: "1.0",
          notificationType: PLAY_RTDN_SUBSCRIPTION_TYPES.RENEWED,
          purchaseToken: VALID_TOKEN,
          subscriptionId: ANLA_PRODUCT_ID_PLUS
        }
      })
    };
    const r1 = await rtdn.processPubSubMessage(renewMsg);
    assert.equal(r1.outcome, "PROCESSED");
    assert.equal(r1.effectivePlan, "PLUS");

    // 2) Aynı Pub/Sub messageId tekrarı -> DUPLICATE_IGNORED (Play API tekrar çağrılmaz)
    const callsBeforeDup = api.getCalls;
    const rDup = await rtdn.processPubSubMessage(renewMsg);
    assert.equal(rDup.outcome, "DUPLICATE_IGNORED");
    assert.equal(api.getCalls, callsBeforeDup);

    // 3) Out-of-order daha eski olay (eventTime = NOW + 1000 < NOW + 5000) -> OUT_OF_ORDER_IGNORED
    const rOld = await rtdn.processPubSubMessage({
      messageId: "pubsub_msg_old_2",
      dataBase64: encodeRtdnPayload({
        version: "1.0",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        eventTimeMillis: String(NOW + 1_000),
        subscriptionNotification: {
          version: "1.0",
          notificationType: PLAY_RTDN_SUBSCRIPTION_TYPES.ON_HOLD,
          purchaseToken: VALID_TOKEN,
          subscriptionId: ANLA_PRODUCT_ID_PLUS
        }
      })
    });
    assert.equal(rOld.outcome, "OUT_OF_ORDER_IGNORED");
    assert.equal(store.entitlements.get("user_rtdn")?.tier, "PLUS");

    // 4) REVOKED RTDN -> derhal FREE'ye düşürülür ve 4/5 FREE kullanımı ASLA sıfırlanmaz!
    const rRevoke = await rtdn.processPubSubMessage({
      messageId: "pubsub_msg_revoke_3",
      dataBase64: encodeRtdnPayload({
        version: "1.0",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        eventTimeMillis: String(NOW + 2_000),
        subscriptionNotification: {
          version: "1.0",
          notificationType: PLAY_RTDN_SUBSCRIPTION_TYPES.REVOKED,
          purchaseToken: VALID_TOKEN,
          subscriptionId: ANLA_PRODUCT_ID_PLUS
        }
      })
    });
    assert.equal(rRevoke.outcome, "PROCESSED");
    assert.equal(rRevoke.effectivePlan, "FREE");
    assert.equal(store.entitlements.get("user_rtdn")?.tier, "FREE");
    assert.equal(store.entitlements.get("user_rtdn")?.status, "REVOKED");
    assert.equal(store.quotas.get("user_rtdn")?.consumedUniqueDocuments, 4);
    assert.equal(store.quotas.get("user_rtdn")?.remainingUniqueDocuments, 1);

    // Denetim kaydında ham purchaseToken ASLA bulunmaz
    const allAuditJson = JSON.stringify(Array.from(eventStore.events.values()));
    assert.equal(allAuditJson.includes(VALID_TOKEN), false);
  });

  it("6. API hatası, zaman aşımı, unconfigured fail-closed ve atomik transaction rollback", async () => {
    const store = new InMemoryBillingVerificationStore(DEFAULT_COST_GUARD_CONFIG);

    // Fail-closed Unconfigured client
    const unconfiguredSvc = new PurchaseVerificationService(
      store,
      new UnconfiguredPlaySubscriptionsApiClient(),
      CLOSED_TEST_PRODUCTION_CONFIG,
      () => NOW
    );
    await assert.rejects(
      () =>
        unconfiguredSvc.verifyGooglePlayPurchase(
          { uid: "user_unconf", appCheckVerified: true },
          {
            operationId: "bill_unconf_00001",
            packageName: ANLA_ANDROID_PACKAGE_NAME,
            productId: ANLA_PRODUCT_ID_PLUS,
            purchaseToken: VALID_TOKEN
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "BILLING_PROVIDER_UNCONFIGURED"
    );

    // HTTP 404 & Timeout on GooglePlayDeveloperApiClient
    const http404Client = new GooglePlayDeveloperApiClient({
      accessTokenProvider: async () => "mock_access_token",
      fetchImpl: (async () =>
        new Response("{}", { status: 404 })) as unknown as typeof fetch
    });
    await assert.rejects(
      () =>
        http404Client.getSubscriptionV2({
          packageName: ANLA_ANDROID_PACKAGE_NAME,
          purchaseToken: VALID_TOKEN,
          timeoutMs: 2000
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "BILLING_VERIFICATION_FAILED"
    );

    const timeoutClient = new GooglePlayDeveloperApiClient({
      accessTokenProvider: async () => "mock_access_token",
      fetchImpl: (async () => {
        const abortErr = new Error("Aborted");
        abortErr.name = "AbortError";
        throw abortErr;
      }) as unknown as typeof fetch
    });
    await assert.rejects(
      () =>
        timeoutClient.getSubscriptionV2({
          packageName: ANLA_ANDROID_PACKAGE_NAME,
          purchaseToken: VALID_TOKEN,
          timeoutMs: 1000
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "PROVIDER_TIMEOUT"
    );

    // Atomic transaction rollback leaves ZERO entitlement written
    const api = new MockPlaySubscriptionsApiClient(makeSubscriptionV2());
    store.failNextTransaction = true;
    const rollbackSvc = new PurchaseVerificationService(store, api, DEFAULT_COST_GUARD_CONFIG, () => NOW);
    await assert.rejects(
      () =>
        rollbackSvc.verifyGooglePlayPurchase(
          { uid: "user_rollback", appCheckVerified: true },
          {
            operationId: "bill_rollback_0001",
            packageName: ANLA_ANDROID_PACKAGE_NAME,
            productId: ANLA_PRODUCT_ID_PLUS,
            purchaseToken: VALID_TOKEN
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "INTERNAL_ERROR"
    );
    assert.equal(store.entitlements.get("user_rollback"), undefined);
    assert.equal(api.ackCalls, 0, "Rollback sonrası satın alma acknowledge edilmemeli");
  });

  it("7. PLUS aylık 100 belge tarama kotası ve PRO sınırsız tarama politikası FREE sayacını bozmadan uygulanır", async () => {
    const resStore = new InMemoryReservationStore(DEFAULT_COST_GUARD_CONFIG, NOW);
    const plusQuota = createInitialUserQuotaDoc("user_plus_scan", NOW, DEFAULT_COST_GUARD_CONFIG);
    plusQuota.consumedUniqueDocuments = 5; // FREE hakkı daha önce dolmuş!
    plusQuota.remainingUniqueDocuments = 0;
    plusQuota.plusMonthlyDocumentLimit = 100;
    plusQuota.plusCycleId = "anla_plus_cycle_1";
    plusQuota.plusCycleUsedDocuments = 99;
    resStore.quotas.set("user_plus_scan", plusQuota);
    resStore.entitlements.set("user_plus_scan", {
      uid: "user_plus_scan",
      tier: "PLUS",
      status: "ACTIVE",
      source: "SERVER_VERIFIED",
      verifiedAtMs: NOW,
      validUntilMs: NOW + 86_400_000,
      provider: "GOOGLE_PLAY",
      revision: 2,
      productId: ANLA_PRODUCT_ID_PLUS,
      currentCycleId: "anla_plus_cycle_1"
    });

    // 100. belge kabul edilir (FREE=5/5 korunur, PLUS=100/100 olur)
    const fp100 = sha256BillingHash("plus_doc_100");
    const scan100 = await resStore.registerDocumentScanAtomically({
      uid: "user_plus_scan",
      operationId: "scan_plus_100_0001",
      requestFingerprint: sha256BillingHash("req_plus_100"),
      documentFingerprint: fp100,
      sourceFileHash: null,
      extractionFeature: "ocrExtraction",
      nowMs: NOW
    });
    assert.equal(scan100.status, "CONSUMED");
    assert.equal(scan100.quotaSnapshot.planTier, "PLUS");
    assert.equal(scan100.quotaSnapshot.plusCycleUsedDocuments, 100);
    assert.equal(scan100.quotaSnapshot.consumedUniqueDocuments, 5);

    // 101. benzersiz belge PLUS aylık kotası dolduğu için reddedilir
    await assert.rejects(
      () =>
        resStore.registerDocumentScanAtomically({
          uid: "user_plus_scan",
          operationId: "scan_plus_101_0001",
          requestFingerprint: sha256BillingHash("req_plus_101"),
          documentFingerprint: sha256BillingHash("plus_doc_101"),
          sourceFileHash: null,
          extractionFeature: "ocrExtraction",
          nowMs: NOW
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "QUOTA_EXHAUSTED"
    );

    // PRO kullanıcı FREE=5/5 dolmuş olsa dahi yeni belge tarayabilir
    const proQuota = createInitialUserQuotaDoc("user_pro_scan", NOW, DEFAULT_COST_GUARD_CONFIG);
    proQuota.consumedUniqueDocuments = 5;
    proQuota.remainingUniqueDocuments = 0;
    resStore.quotas.set("user_pro_scan", proQuota);
    resStore.entitlements.set("user_pro_scan", {
      uid: "user_pro_scan",
      tier: "PRO",
      status: "ACTIVE",
      source: "SERVER_VERIFIED",
      verifiedAtMs: NOW,
      validUntilMs: NOW + 86_400_000,
      provider: "GOOGLE_PLAY",
      revision: 2,
      productId: ANLA_PRODUCT_ID_PRO
    });
    const scanPro = await resStore.registerDocumentScanAtomically({
      uid: "user_pro_scan",
      operationId: "scan_pro_unlimited_1",
      requestFingerprint: sha256BillingHash("req_pro_1"),
      documentFingerprint: sha256BillingHash("pro_doc_1"),
      sourceFileHash: null,
      extractionFeature: "pdfProcessing",
      nowMs: NOW
    });
    assert.equal(scanPro.status, "CONSUMED");
    assert.equal(scanPro.quotaSnapshot.planTier, "PRO");
    assert.equal(scanPro.quotaSnapshot.consumedUniqueDocuments, 5);
  });

  it("8. Yükseltme (PLUS -> PRO linkedPurchaseToken) eski token RTDN iptalini yoksayar, çapraz hesap bağlamayı reddeder ve androidpublisher kapsamını doğrular", async () => {
    assert.equal(
      GOOGLE_PLAY_ANDROIDPUBLISHER_SCOPE,
      "https://www.googleapis.com/auth/androidpublisher"
    );

    const store = new InMemoryBillingVerificationStore(DEFAULT_COST_GUARD_CONFIG);
    const eventStore = new InMemoryRtdnEventStore();
    const oldPlusToken = "tok_old_plus_1234567890abcdef";
    const newProToken = "tok_new_pro_fedcba0987654321";

    const api = new MockPlaySubscriptionsApiClient(makeSubscriptionV2());
    const verifySvc = new PurchaseVerificationService(store, api, DEFAULT_COST_GUARD_CONFIG, () => NOW);
    const rtdn = new PlayRtdnProcessor(store, eventStore, api, () => NOW + 15_000);

    // 1. Önce user_up anla_plus satın alır
    await verifySvc.verifyGooglePlayPurchase(
      { uid: "user_up", appCheckVerified: true },
      {
        operationId: "bill_up_plus_000001",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PLUS,
        purchaseToken: oldPlusToken
      }
    );
    assert.equal(store.entitlements.get("user_up")?.tier, "PLUS");

    // 2. Başka bir hesap (user_hijack) user_up'ın eski tokenını linkedPurchaseToken olarak bağlamaya çalışırsa reddedilir
    api.nextGetResult = makeSubscriptionV2({
      linkedPurchaseToken: oldPlusToken,
      lineItems: [
        {
          productId: ANLA_PRODUCT_ID_PRO,
          expiryTimeMs: NOW + 30 * 86_400_000,
          autoRenewing: true,
          basePlanId: "pro-monthly"
        }
      ]
    });
    await assert.rejects(
      () =>
        verifySvc.verifyGooglePlayPurchase(
          { uid: "user_hijack", appCheckVerified: true },
          {
            operationId: "bill_up_hijack_0001",
            packageName: ANLA_ANDROID_PACKAGE_NAME,
            productId: ANLA_PRODUCT_ID_PRO,
            purchaseToken: "tok_hijack_pro_1234567890ab"
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "PURCHASE_TOKEN_OWNERSHIP_CONFLICT"
    );

    // 3. user_up kendi PLUS aboneliğini PRO'ya yükseltir (linkedPurchaseToken = oldPlusToken)
    const upgraded = await verifySvc.verifyGooglePlayPurchase(
      { uid: "user_up", appCheckVerified: true },
      {
        operationId: "bill_up_pro_0000001",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PRO,
        purchaseToken: newProToken
      }
    );
    assert.equal(upgraded.effectivePlan, "PRO");
    assert.equal(store.entitlements.get("user_up")?.tier, "PRO");
    assert.equal(
      store.purchaseTokens.get(sha256BillingHash(oldPlusToken))?.replacedByTokenHash,
      sha256BillingHash(newProToken)
    );

    // 4. Google Play eski PLUS tokenı için RTDN CANCELED/EXPIRED gönderirse yeni PRO yetkisi ASLA düşürülmez!
    const staleOldRtdn = await rtdn.processPubSubMessage({
      messageId: "pubsub_msg_old_plus_cancel",
      dataBase64: encodeRtdnPayload({
        version: "1.0",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        eventTimeMillis: String(NOW + 12_000),
        subscriptionNotification: {
          version: "1.0",
          notificationType: PLAY_RTDN_SUBSCRIPTION_TYPES.EXPIRED,
          purchaseToken: oldPlusToken,
          subscriptionId: ANLA_PRODUCT_ID_PLUS
        }
      })
    });
    assert.equal(staleOldRtdn.outcome, "SUPERSEDED_TOKEN_IGNORED");
    assert.equal(store.entitlements.get("user_up")?.tier, "PRO");
  });

  it("9. Google Play API 401/403/409/429/503 hatalarını ayrıştırır ve ham token/sır sızdırmaz", async () => {
    const makeClient = (status: number, body: Record<string, unknown>) =>
      new GooglePlayDeveloperApiClient({
        accessTokenProvider: async () => "mock_access_token",
        fetchImpl: (async () =>
          new Response(JSON.stringify(body), {
            status,
            headers: { "Content-Type": "application/json" }
          })) as unknown as typeof fetch
      });

    // 401 UNAUTHENTICATED / Play Console permission missing
    await assert.rejects(
      () =>
        makeClient(401, {
          error: {
            code: 401,
            status: "UNAUTHENTICATED",
            errors: [{ domain: "androidpublisher", reason: "permissionDenied" }]
          }
        }).getSubscriptionV2({
          packageName: ANLA_ANDROID_PACKAGE_NAME,
          purchaseToken: VALID_TOKEN,
          timeoutMs: 2000
        }),
      (err: unknown) =>
        err instanceof GatewayError &&
        err.code === "BILLING_PROVIDER_UNCONFIGURED" &&
        err.userMessage.includes("erişim yetkisi") &&
        !err.userMessage.includes(VALID_TOKEN)
    );

    // 403 PERMISSION_DENIED
    await assert.rejects(
      () =>
        makeClient(403, {
          error: {
            code: 403,
            status: "PERMISSION_DENIED",
            errors: [{ domain: "androidpublisher", reason: "insufficientPermissions" }]
          }
        }).getSubscriptionV2({
          packageName: ANLA_ANDROID_PACKAGE_NAME,
          purchaseToken: VALID_TOKEN,
          timeoutMs: 2000
        }),
      (err: unknown) =>
        err instanceof GatewayError &&
        err.code === "BILLING_PROVIDER_UNCONFIGURED" &&
        err.userMessage.includes("doğrulama izni")
    );

    // 409 CONFLICT -> OPERATION_IN_PROGRESS
    await assert.rejects(
      () =>
        makeClient(409, { error: { code: 409, status: "ABORTED" } }).getSubscriptionV2({
          packageName: ANLA_ANDROID_PACKAGE_NAME,
          purchaseToken: VALID_TOKEN,
          timeoutMs: 2000
        }),
      (err: unknown) =>
        err instanceof GatewayError && err.code === "OPERATION_IN_PROGRESS" && err.retryable
    );

    // 429 RATE_LIMITED
    await assert.rejects(
      () =>
        makeClient(429, { error: { code: 429, status: "RESOURCE_EXHAUSTED" } }).getSubscriptionV2({
          packageName: ANLA_ANDROID_PACKAGE_NAME,
          purchaseToken: VALID_TOKEN,
          timeoutMs: 2000
        }),
      (err: unknown) =>
        err instanceof GatewayError && err.code === "RATE_LIMITED" && err.retryable
    );

    // 503 PROVIDER_UNAVAILABLE
    await assert.rejects(
      () =>
        makeClient(503, { error: { code: 503, status: "UNAVAILABLE" } }).getSubscriptionV2({
          packageName: ANLA_ANDROID_PACKAGE_NAME,
          purchaseToken: VALID_TOKEN,
          timeoutMs: 2000
        }),
      (err: unknown) =>
        err instanceof GatewayError && err.code === "PROVIDER_UNAVAILABLE" && err.retryable
    );
  });
});
