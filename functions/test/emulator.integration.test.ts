import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { after, before, beforeEach, describe, it } from "node:test";
import { deleteApp, getApps, initializeApp } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getFirestore, Firestore } from "firebase-admin/firestore";
import {
  GooglePlaySubscriptionV2Result,
  PlaySubscriptionsApiClient
} from "../src/billing/googlePlayDeveloperApiClient";
import {
  ANLA_ANDROID_PACKAGE_NAME,
  ANLA_PRODUCT_ID_PLUS
} from "../src/billing/playSubscriptionMapper";
import {
  FirestoreBillingVerificationStore,
  PurchaseVerificationService
} from "../src/billing/purchaseVerificationService";
import {
  FirestoreRtdnEventStore,
  PLAY_RTDN_SUBSCRIPTION_TYPES,
  PlayRtdnProcessor
} from "../src/billing/rtdnProcessor";
import {
  CostGuardConfig,
  DEFAULT_COST_GUARD_CONFIG
} from "../src/config/costGuardConfig";
import { utcDayKey } from "../src/cost/tokenBudget";
import { GatewayError } from "../src/errors/gatewayErrors";
import { AnalysisGatewayService } from "../src/gateway/analysisGatewayService";
import { FirestoreReservationStore } from "../src/operations/reservationService";
import { MockGeminiProvider } from "../src/providers/aiProvider";

/**
 * ANLA Firebase Local Emulator Entegrasyon, Eşzamanlılık (Race Condition),
 * Auth Emulator ve Functions Emulator Uçtan Uca Test Paketi (Faz 5.4).
 *
 * KESİN GÜVENLİK:
 * - Yalnızca yerel emulator host'ları (127.0.0.1) ve demo-anla-local proje kimliği ile çalışır.
 * - Gerçek production projesi anla-f9e70'e ASLA bağlanmaz.
 * - Gerçek Gemini API çağrısı yapılmaz (MockGeminiProvider).
 */
const DEMO_PROJECT_ID = "demo-anla-local";
const APP_NAME = "anla-emulator-integration-test";

async function clearFirestoreEmulator(): Promise<void> {
  const host = process.env.FIRESTORE_EMULATOR_HOST;
  assert.ok(host, "FIRESTORE_EMULATOR_HOST tanımlı olmalı");
  const url = `http://${host}/emulator/v1/projects/${DEMO_PROJECT_ID}/databases/(default)/documents`;
  const res = await fetch(url, { method: "DELETE" });
  assert.equal(res.status, 200, "Firestore Emulator temizleme başarısız");
}

async function createAuthEmulatorUser(
  email: string,
  password: string,
  options: { emailVerified?: boolean; appName?: string } = {}
): Promise<{ localId: string; idToken: string }> {
  const authHost = process.env.FIREBASE_AUTH_EMULATOR_HOST;
  assert.ok(authHost, "FIREBASE_AUTH_EMULATOR_HOST tanımlı olmalı");
  const signUpUrl = `http://${authHost}/identitytoolkit.googleapis.com/v1/accounts:signUp?key=fake-emulator-api-key`;
  const res = await fetch(signUpUrl, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email, password, returnSecureToken: true })
  });
  const body = (await res.json()) as { localId?: string; idToken?: string; error?: unknown };
  assert.equal(res.status, 200, `Auth Emulator kullanıcı oluşturma hatası: ${JSON.stringify(body)}`);
  assert.ok(body.localId && body.idToken);

  const shouldVerify = options.emailVerified !== false;
  if (!shouldVerify) {
    return { localId: body.localId, idToken: body.idToken };
  }

  const adminApp = getApps().find((a) => a.name === (options.appName ?? APP_NAME));
  assert.ok(adminApp, "Admin app başlatılmış olmalı");
  await getAuth(adminApp).updateUser(body.localId, { emailVerified: true });

  // Doğrulanmış email_verified=true claim'li taze ID token al
  const signInUrl = `http://${authHost}/identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=fake-emulator-api-key`;
  const signInRes = await fetch(signInUrl, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email, password, returnSecureToken: true })
  });
  const signInBody = (await signInRes.json()) as { localId?: string; idToken?: string; error?: unknown };
  assert.equal(signInRes.status, 200, `Auth Emulator giriş hatası: ${JSON.stringify(signInBody)}`);
  assert.ok(signInBody.localId && signInBody.idToken);
  return { localId: signInBody.localId, idToken: signInBody.idToken };
}

async function callFunctionsEmulator(
  functionName: string,
  data: Record<string, unknown>,
  idToken?: string
): Promise<{ status: number; body: Record<string, unknown> }> {
  const url = `http://127.0.0.1:5001/${DEMO_PROJECT_ID}/europe-west1/${functionName}`;
  const headers: Record<string, string> = { "Content-Type": "application/json" };
  if (idToken) {
    headers.Authorization = `Bearer ${idToken}`;
  }
  const res = await fetch(url, {
    method: "POST",
    headers,
    body: JSON.stringify({ data })
  });
  const body = (await res.json()) as Record<string, unknown>;
  return { status: res.status, body };
}

function makeConfig(overrides: Partial<CostGuardConfig> = {}): CostGuardConfig {
  return {
    ...DEFAULT_COST_GUARD_CONFIG,
    maxRequestsPerMinutePerUser: 50,
    maxDailyRequestsPerUser: 100,
    maxGlobalDailyRequests: 500,
    ...overrides
  };
}

describe("ANLA Firebase Local Emulator Entegrasyon & Concurrency Testleri (demo-anla-local)", () => {
  let db: Firestore;

  before(() => {
    assert.ok(process.env.FIRESTORE_EMULATOR_HOST, "FIRESTORE_EMULATOR_HOST gerekli");
    assert.ok(process.env.FIREBASE_AUTH_EMULATOR_HOST, "FIREBASE_AUTH_EMULATOR_HOST gerekli");
    const app = initializeApp({ projectId: DEMO_PROJECT_ID }, APP_NAME);
    db = getFirestore(app);
  });

  beforeEach(async () => {
    await clearFirestoreEmulator();
  });

  after(async () => {
    for (const app of getApps()) {
      if (app.name === APP_NAME) {
        await deleteApp(app);
      }
    }
  });

  it("Auth Emulator + Functions Emulator uçtan uca: yetkisiz istek reddedilir, yetkili kullanıcı mock analiz alır", async () => {
    // 1. Oturumsuz çağrı reddedilmeli (401 UNAUTHENTICATED)
    const unauthRes = await callFunctionsEmulator("getQuotaStatusGateway", {});
    assert.notEqual(unauthRes.status, 200);

    // 2. Auth Emulator'da sentetik test kullanıcısı oluştur
    const alice = await createAuthEmulatorUser(
      `alice_${Date.now()}@anla.local`,
      "TestPass123!"
    );

    // 3. Yetkili getQuotaStatusGateway -> FREE 0/5
    const quotaRes = await callFunctionsEmulator("getQuotaStatusGateway", {}, alice.idToken);
    assert.equal(quotaRes.status, 200, `Beklenen 200, gelen: ${JSON.stringify(quotaRes.body)}`);
    const quotaResult = quotaRes.body.result as Record<string, unknown>;
    assert.equal(quotaResult.uid, alice.localId);
    assert.equal(quotaResult.planTier, "FREE");
    assert.equal(quotaResult.consumedUniqueDocuments, 0);
    assert.equal(quotaResult.remainingUniqueDocuments, 5);

    // 4. Yetkili analyzeDocumentGateway -> MockGeminiProvider (0 gerçek Gemini çağrısı)
    const analyzeRes = await callFunctionsEmulator(
      "analyzeDocumentGateway",
      {
        operationId: `op_fn_emu_${Date.now()}`,
        operationType: "DOCUMENT_ANALYSIS",
        text: "Kira sözleşmesi aylık 20.000 TL ve 12 ay sürelidir."
      },
      alice.idToken
    );
    assert.equal(analyzeRes.status, 200, `Beklenen 200, gelen: ${JSON.stringify(analyzeRes.body)}`);
    const analyzeResult = analyzeRes.body.result as Record<string, unknown>;
    assert.equal(analyzeResult.status, "COMPLETED");
    assert.equal(analyzeResult.provider, "MOCK_GEMINI_EMULATOR");
    const updatedQuota = analyzeResult.quotaSnapshot as Record<string, unknown>;
    assert.equal(updatedQuota.consumedUniqueDocuments, 1);
    assert.equal(updatedQuota.remainingUniqueDocuments, 4);

    // 5. İstemci premium spoofing Functions Emulator üzerinden de reddedilir
    const spoofRes = await callFunctionsEmulator(
      "analyzeDocumentGateway",
      {
        operationId: `op_fn_spoof_${Date.now()}`,
        operationType: "DOCUMENT_ANALYSIS",
        text: "Sahte premium denemesi",
        planTier: "PRO"
      },
      alice.idToken
    );
    assert.notEqual(spoofRes.status, 200);
  });

  it("Concurrency 1-2: Aynı belge için eşzamanlı 2 ve 10 istek -> en fazla 1 belge hakkı tüketilir", async () => {
    const now = Date.now();
    const cfg = makeConfig({ maxConcurrentPerUser: 1 });
    const store = new FirestoreReservationStore(db, cfg);
    // Deterministik in-flight çakışma: 1. istek Firestore rezervasyonunu aldıktan sonra bekletilir,
    // 2. istek aktif rezervasyon varken gelip RATE_LIMITED alır.
    let releaseFirst!: () => void;
    const gate = new Promise<void>((resolve) => {
      releaseFirst = resolve;
    });
    let firstEntered!: () => void;
    const enteredPromise = new Promise<void>((resolve) => {
      firstEntered = resolve;
    });
    const gatedProvider = new MockGeminiProvider("SUCCESS", 0);
    const origGen = gatedProvider.generateStructured.bind(gatedProvider);
    gatedProvider.generateStructured = async (req) => {
      firstEntered();
      await gate;
      return origGen(req);
    };

    const service = new AnalysisGatewayService(store, gatedProvider, cfg, () => now);
    const auth = { uid: "race_same_2", appCheckVerified: true };

    const p1 = service.analyzeDocument(auth, {
      operationId: "op_race_same_2_a1",
      operationType: "DOCUMENT_ANALYSIS",
      text: "Aynı belge eşzamanlı 2 istek metni"
    });
    await enteredPromise;

    await assert.rejects(
      () =>
        service.analyzeDocument(auth, {
          operationId: "op_race_same_2_b2",
          operationType: "DOCUMENT_ANALYSIS",
          text: "Aynı belge eşzamanlı 2 istek metni"
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "RATE_LIMITED"
    );
    releaseFirst();
    const ok1 = await p1;
    assert.equal(ok1.status, "COMPLETED");
    assert.equal((await service.getQuotaStatus(auth)).consumedUniqueDocuments, 1);

    // Aynı belge için eşzamanlı 10 istek (Firestore retry serileştirmesi olsa bile benzersiz belge hakkı YALNIZCA 1!)
    const auth10 = { uid: "race_same_10", appCheckVerified: true };
    const provider10 = new MockGeminiProvider("SUCCESS", 40);
    const service10 = new AnalysisGatewayService(store, provider10, cfg, () => now);
    const tenResults = await Promise.allSettled(
      Array.from({ length: 10 }, (_, idx) =>
        service10.analyzeDocument(auth10, {
          operationId: `op_race_same10_${String(idx).padStart(2, "0")}`,
          operationType: "DOCUMENT_ANALYSIS",
          text: "Aynı belge eşzamanlı 10 istek metni"
        })
      )
    );
    const fulfilled10 = tenResults.filter((r) => r.status === "fulfilled").length;
    assert.ok(fulfilled10 >= 1, "En az 1 istek başarılı olmalı");
    const snap10 = await service10.getQuotaStatus(auth10);
    assert.equal(snap10.consumedUniqueDocuments, 1);
    assert.equal(snap10.remainingUniqueDocuments, 4);
  });

  it("Concurrency 3-4: Farklı belgeler için eşzamanlı 2 ve 10 istek -> 5 belge kotası ASLA aşılmaz", async () => {
    const now = Date.now();
    const cfg = makeConfig({ maxConcurrentPerUser: 1 });
    const store = new FirestoreReservationStore(db, cfg);

    let releaseFirst!: () => void;
    const gate = new Promise<void>((resolve) => {
      releaseFirst = resolve;
    });
    let firstEntered!: () => void;
    const enteredPromise = new Promise<void>((resolve) => {
      firstEntered = resolve;
    });
    const gatedProvider = new MockGeminiProvider("SUCCESS", 0);
    const origGen = gatedProvider.generateStructured.bind(gatedProvider);
    gatedProvider.generateStructured = async (req) => {
      firstEntered();
      await gate;
      return origGen(req);
    };

    const service = new AnalysisGatewayService(store, gatedProvider, cfg, () => now);
    const auth = { uid: "race_diff_2", appCheckVerified: true };

    const p1 = service.analyzeDocument(auth, {
      operationId: "op_race_diff_2_a1",
      operationType: "DOCUMENT_ANALYSIS",
      text: "Farklı belge A"
    });
    await enteredPromise;

    await assert.rejects(
      () =>
        service.analyzeDocument(auth, {
          operationId: "op_race_diff_2_b2",
          operationType: "DOCUMENT_ANALYSIS",
          text: "Farklı belge B"
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "RATE_LIMITED"
    );
    releaseFirst();
    const ok1 = await p1;
    assert.equal(ok1.status, "COMPLETED");
    assert.equal((await service.getQuotaStatus(auth)).consumedUniqueDocuments, 1);

    // 10 farklı belge eşzamanlı -> Firestore transaction retry'ları serileştirse bile EN FAZLA 5 belge tüketilebilir!
    const auth10 = { uid: "race_diff_ten", appCheckVerified: true };
    const provider10 = new MockGeminiProvider("SUCCESS", 40);
    const service10 = new AnalysisGatewayService(store, provider10, cfg, () => now);
    const tenDiff = await Promise.allSettled(
      Array.from({ length: 10 }, (_, idx) =>
        service10.analyzeDocument(auth10, {
          operationId: `op_race_diff10_${String(idx).padStart(2, "0")}`,
          operationType: "DOCUMENT_ANALYSIS",
          text: `Farklı belge numara ${idx}`
        })
      )
    );
    const fulfilledCount = tenDiff.filter((r) => r.status === "fulfilled").length;
    assert.ok(fulfilledCount >= 1 && fulfilledCount <= 5, `Beklenen 1..5, gelen: ${fulfilledCount}`);
    const snap = await service10.getQuotaStatus(auth10);
    assert.equal(snap.consumedUniqueDocuments, fulfilledCount);
    assert.ok(snap.consumedUniqueDocuments <= 5);
    assert.ok(snap.remainingUniqueDocuments >= 0);
  });

  it("Concurrency 5-6: Son belge hakkı (4/5 dolu) varken eşzamanlı 2 ve 10 farklı belge -> asla 5'i aşmaz", async () => {
    const now = Date.now();
    const cfg = makeConfig({ maxConcurrentPerUser: 10, maxRequestsPerMinutePerUser: 50 });
    const store = new FirestoreReservationStore(db, cfg);
    const provider = new MockGeminiProvider("SUCCESS", 20);
    const service = new AnalysisGatewayService(store, provider, cfg, () => now);

    // Önce 4 benzersiz belge tüket
    const auth = { uid: "race_last_slot", appCheckVerified: true };
    for (let i = 1; i <= 4; i++) {
      await service.analyzeDocument(auth, {
        operationId: `op_seed_slot_${i}_123`,
        operationType: "DOCUMENT_ANALYSIS",
        text: `Ön dolum benzersiz belge ${i}`
      });
    }
    assert.equal((await service.getQuotaStatus(auth)).remainingUniqueDocuments, 1);

    // Son 1 hak için 10 farklı belgeyi gerçek paralel Firestore transaction ile gönder
    const strictCfg = makeConfig({ maxConcurrentPerUser: 1 });
    const strictStore = new FirestoreReservationStore(db, strictCfg);
    const strictProvider = new MockGeminiProvider("SUCCESS", 30);
    const strictService = new AnalysisGatewayService(strictStore, strictProvider, strictCfg, () => now);

    const results = await Promise.allSettled(
      Array.from({ length: 10 }, (_, idx) =>
        strictService.analyzeDocument(auth, {
          operationId: `op_last_slot_${String(idx).padStart(2, "0")}_1`,
          operationType: "DOCUMENT_ANALYSIS",
          text: `Son hak yarışan belge ${idx}`
        })
      )
    );

    assert.equal(results.filter((r) => r.status === "fulfilled").length, 1);
    const finalQuota = await strictService.getQuotaStatus(auth);
    assert.equal(finalQuota.consumedUniqueDocuments, 5);
    assert.equal(finalQuota.remainingUniqueDocuments, 0);
  });

  it("Concurrency 7-8 & Idempotency: Aynı operationId eşzamanlı istekte YALNIZCA 1 provider çağrısı ve farklı payload conflict", async () => {
    const now = Date.now();
    const cfg = makeConfig({ maxConcurrentPerUser: 5 });
    const store = new FirestoreReservationStore(db, cfg);
    const provider = new MockGeminiProvider("SUCCESS", 40);
    const service = new AnalysisGatewayService(store, provider, cfg, () => now);
    const auth = { uid: "race_idem_user", appCheckVerified: true };

    const sameOpId = "op_concurrent_idem_1";
    const parallelSameOp = await Promise.allSettled([
      service.analyzeDocument(auth, {
        operationId: sameOpId,
        operationType: "DOCUMENT_ANALYSIS",
        text: "İdempotent belge içeriği"
      }),
      service.analyzeDocument(auth, {
        operationId: sameOpId,
        operationType: "DOCUMENT_ANALYSIS",
        text: "İdempotent belge içeriği"
      })
    ]);

    // Firestore retry serileştirse bile provider YALNIZCA 1 kez çağrılmalı (2. ya OPERATION_IN_PROGRESS ya reusedExistingResult=true)
    const freshFulfilled = parallelSameOp.filter(
      (r) => r.status === "fulfilled" && r.value.reusedExistingResult === false
    ).length;
    assert.equal(freshFulfilled, 1);
    assert.equal(provider.callCount, 1);

    // Tamamlandıktan sonra aynı operationId -> ikinci provider çağrısı OLMADAN reusedExistingResult = true
    const replay = await service.analyzeDocument(auth, {
      operationId: sameOpId,
      operationType: "DOCUMENT_ANALYSIS",
      text: "İdempotent belge içeriği"
    });
    assert.equal(replay.reusedExistingResult, true);
    assert.equal(provider.callCount, 1);

    // Aynı operationId farklı payload -> IDEMPOTENCY_CONFLICT
    await assert.rejects(
      () =>
        service.analyzeDocument(auth, {
          operationId: sameOpId,
          operationType: "DOCUMENT_ANALYSIS",
          text: "Değiştirilmiş farklı belge içeriği"
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "IDEMPOTENCY_CONFLICT"
    );
  });

  it("Concurrency 14 & Multi-user: Global günlük limitin son hakkı için farklı kullanıcıların yarışı", async () => {
    const now = Date.now();
    const dayKey = utcDayKey(now);
    // Global günlük limiti 10, başlangıçta 9 kullanılmış olarak ayarla (son 1 global hak!)
    await db.collection("systemConfig").doc("aiControl").set({
      aiEnabled: true,
      freeAnalysisEnabled: true,
      premiumAnalysisEnabled: false,
      maintenanceMode: false,
      maxGlobalDailyRequests: 10,
      maxGlobalDailyTokens: 500_000,
      updatedAtMs: now
    });
    await db.collection("systemUsage").doc(dayKey).set({
      dayKeyUtc: dayKey,
      totalRequests: 9,
      totalInputTokens: 9000,
      totalOutputTokens: 2000,
      totalThinkingTokens: 0,
      totalTokens: 11000,
      updatedAtMs: now
    });

    const cfg = makeConfig({ maxGlobalDailyRequests: 10 });
    const store = new FirestoreReservationStore(db, cfg);
    const provider = new MockGeminiProvider("SUCCESS", 0);
    const service = new AnalysisGatewayService(store, provider, cfg, () => now);

    // İlk kullanıcı son global hakkı tüketir
    const ok1 = await service.analyzeDocument(
      { uid: "global_user_1", appCheckVerified: true },
      {
        operationId: "op_global_last_01",
        operationType: "DOCUMENT_ANALYSIS",
        text: "Son global hak belgesi"
      }
    );
    assert.equal(ok1.status, "COMPLETED");

    // İkinci kullanıcı global limit dolduğu için GLOBAL_LIMIT_EXCEEDED alır ve 0 provider çağrısı gider
    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: "global_user_2", appCheckVerified: true },
          {
            operationId: "op_global_over_02",
            operationType: "DOCUMENT_ANALYSIS",
            text: "Limiti aşan ikinci kullanıcı belgesi"
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "GLOBAL_LIMIT_EXCEEDED"
    );
    assert.equal(provider.callCount, 1);

    // Farklı kullanıcılar arası kota izolasyonu doğrulaması
    const u1Quota = await service.getQuotaStatus({ uid: "global_user_1", appCheckVerified: true });
    const u2Quota = await service.getQuotaStatus({ uid: "global_user_2", appCheckVerified: true });
    assert.equal(u1Quota.consumedUniqueDocuments, 1);
    assert.equal(u2Quota.consumedUniqueDocuments, 0);
  });

  it("Firestore Emulator üzerinde süresi dolmuş (expired) rezervasyon kurtarılır ve yeni işlem açılır", async () => {
    let now = Date.now();
    const cfg = makeConfig({ reservationTtlMs: 90_000 });
    const store = new FirestoreReservationStore(db, cfg);
    const auth = { uid: "stale_emu_user", appCheckVerified: true };

    await store.reserveAtomically({
      uid: auth.uid,
      operationId: "op_stale_emu_0001",
      operationType: "DOCUMENT_ANALYSIS",
      requestFingerprint: "req_fp_stale_emu",
      documentFingerprint: "a".repeat(64),
      clientReportedHash: null,
      estimatedInputTokens: 600,
      providerName: "MOCK_GEMINI_EMULATOR",
      modelName: cfg.economicModel,
      nowMs: now
    });

    // TTL dolmadan yeni işlem reddedilir
    const provider = new MockGeminiProvider("SUCCESS");
    const serviceBeforeExpiry = new AnalysisGatewayService(store, provider, cfg, () => now + 30_000);
    await assert.rejects(
      () =>
        serviceBeforeExpiry.analyzeDocument(auth, {
          operationId: "op_before_expiry_2",
          operationType: "DOCUMENT_ANALYSIS",
          text: "TTL dolmadan gelen istek"
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "RATE_LIMITED"
    );

    // TTL (90s) geçtikten sonra otomatik kurtarılır ve yeni işlem başarıyla tamamlanır
    now += 95_000;
    const serviceAfterExpiry = new AnalysisGatewayService(store, provider, cfg, () => now);
    const ok = await serviceAfterExpiry.analyzeDocument(auth, {
      operationId: "op_after_expiry_03",
      operationType: "DOCUMENT_ANALYSIS",
      text: "TTL sonrası yeni analiz belgesi"
    });
    assert.equal(ok.status, "COMPLETED");
    assert.equal(ok.quotaSnapshot.consumedUniqueDocuments, 1);

    const oldOpSnap = await db.collection("userOperations").doc("op_stale_emu_0001").get();
    assert.equal(oldOpSnap.data()?.status, "EXPIRED");
  });

  it("Firestore Emulator üzerinde kontrollü test hesabı izolasyonu ve atomik maxTestDailyRequests=1 yarış koruması çalışır", async () => {
    const now = Date.now();
    await db.collection("systemConfig").doc("aiControl").set({
      aiEnabled: true,
      freeAnalysisEnabled: false,
      premiumAnalysisEnabled: false,
      maintenanceMode: false,
      maxGlobalDailyRequests: 1,
      maxGlobalDailyTokens: 20_000,
      updatedAtMs: now,
      internalTestOnly: true,
      allowedTestUids: ["emu_tester_a", "emu_tester_b"],
      maxTestDailyRequests: 1
    });

    const cfg = makeConfig({ failClosedOnMissingConfig: true });
    const store = new FirestoreReservationStore(db, cfg);
    const provider = new MockGeminiProvider("SUCCESS", 60);
    const service = new AnalysisGatewayService(store, provider, cfg, () => now);

    // 1. Genel kullanıcı reddedilir (0 AI çağrısı)
    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: "emu_regular_user", appCheckVerified: true },
          {
            operationId: "op_emu_iso_reg_01",
            operationType: "DOCUMENT_ANALYSIS",
            text: "Genel kullanıcı belgesi"
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "KILL_SWITCH_ACTIVE"
    );
    assert.equal(provider.callCount, 0);

    // 2. İki yetkili test UID eşzamanlı yarıştığında Firestore transaction ile en fazla 1 analiz geçer
    const [rA, rB] = await Promise.allSettled([
      service.analyzeDocument(
        { uid: "emu_tester_a", appCheckVerified: true },
        {
          operationId: "op_emu_iso_race_a",
          operationType: "DOCUMENT_ANALYSIS",
          text: "Sentetik test belgesi A"
        }
      ),
      service.analyzeDocument(
        { uid: "emu_tester_b", appCheckVerified: true },
        {
          operationId: "op_emu_iso_race_b",
          operationType: "DOCUMENT_ANALYSIS",
          text: "Sentetik test belgesi B"
        }
      )
    ]);

    const passed = [rA, rB].filter((r) => r.status === "fulfilled");
    const failed = [rA, rB].filter((r) => r.status === "rejected");
    assert.equal(passed.length, 1);
    assert.equal(failed.length, 1);
    assert.equal(provider.callCount, 1);

    const daySnap = await db.collection("systemUsage").doc(utcDayKey(now)).get();
    assert.equal(daySnap.data()?.totalRequests, 1);
    assert.equal(daySnap.data()?.activeReservedRequests, 0);
  });

  it("Functions Emulator uçtan uca: registerDocumentScanGateway + consumeDocumentFeatureGateway + eşzamanlı tarama + 0/5 özellik hakkı", async () => {
    const user = await createAuthEmulatorUser(
      `doc_centric_${Date.now()}@anla.local`,
      "TestPass123!"
    );
    const docFp1 = "1".repeat(64);
    const fileHash1 = "a".repeat(64);

    // 1. Yeni belge tarama kaydı -> CONSUMED (5/5 -> 4/5)
    const scan1 = await callFunctionsEmulator(
      "registerDocumentScanGateway",
      {
        operationId: `op_emu_scan1_${Date.now()}`,
        documentFingerprint: docFp1,
        sourceFileHash: fileHash1,
        extractionFeature: "ocrExtraction"
      },
      user.idToken
    );
    assert.equal(scan1.status, 200, `Beklenen 200, gelen: ${JSON.stringify(scan1.body)}`);
    const scan1Result = scan1.body.result as Record<string, unknown>;
    assert.equal(scan1Result.status, "CONSUMED");
    assert.equal((scan1Result.quotaSnapshot as Record<string, unknown>).remainingUniqueDocuments, 4);

    // 2. Aynı belge (aynı fileHash ile farklı içerik/tekrar tarama) -> ALREADY_COUNTED (4/5 kalır)
    const scan1Dup = await callFunctionsEmulator(
      "registerDocumentScanGateway",
      {
        operationId: `op_emu_scan1_dup_${Date.now()}`,
        documentFingerprint: docFp1,
        sourceFileHash: fileHash1,
        extractionFeature: "ocrExtraction"
      },
      user.idToken
    );
    assert.equal(scan1Dup.status, 200);
    const scan1DupResult = scan1Dup.body.result as Record<string, unknown>;
    assert.equal(scan1DupResult.status, "ALREADY_COUNTED");
    assert.equal((scan1DupResult.quotaSnapshot as Record<string, unknown>).remainingUniqueDocuments, 4);

    // 3. Yerel özellik tüketimi (quickSummary: limit=1, ana tarama kotası 4/5 değişmez)
    const feat1 = await callFunctionsEmulator(
      "consumeDocumentFeatureGateway",
      {
        operationId: `op_emu_feat1_${Date.now()}`,
        documentFingerprint: docFp1,
        featureKey: "quickSummary"
      },
      user.idToken
    );
    assert.equal(feat1.status, 200);
    const feat1Res = feat1.body.result as Record<string, unknown>;
    assert.equal(feat1Res.status, "CONSUMED");
    assert.equal((feat1Res.quotaSnapshot as Record<string, unknown>).remainingUniqueDocuments, 4);

    const feat1Again = await callFunctionsEmulator(
      "consumeDocumentFeatureGateway",
      {
        operationId: `op_emu_feat2_${Date.now()}`,
        documentFingerprint: docFp1,
        featureKey: "quickSummary"
      },
      user.idToken
    );
    assert.equal(feat1Again.status, 200);
    assert.equal((feat1Again.body.result as Record<string, unknown>).status, "ALREADY_USED");
  });

  it("FAZ 6 Firestore & Functions Emulator: atomik satın alma doğrulama, çapraz hesap replay reddi, eşzamanlı doğrulama, RTDN iptal ve FREE kota koruma", async () => {
    const now = Date.now();
    const cfg = makeConfig();
    const billingStore = new FirestoreBillingVerificationStore(db, cfg);
    const rtdnStore = new FirestoreRtdnEventStore(db);
    const resStore = new FirestoreReservationStore(db, cfg);

    // 1) Mevcut FREE kullanıcı 2 belge taramış olsun (3/5 kalan)
    const uidOwner = `emu_bill_owner_${now}`;
    const uidAttacker = `emu_bill_attacker_${now}`;
    for (let i = 1; i <= 2; i++) {
      await resStore.registerDocumentScanAtomically({
        uid: uidOwner,
        operationId: `op_emu_free_seed_${i}_${now}`,
        requestFingerprint: `${i}`.repeat(64),
        documentFingerprint: `${i + 4}`.repeat(64),
        sourceFileHash: null,
        extractionFeature: "ocrExtraction",
        nowMs: now
      });
    }
    const beforeUpgrade = await resStore.getQuotaSnapshot(uidOwner, now);
    assert.equal(beforeUpgrade.consumedUniqueDocuments, 2);
    assert.equal(beforeUpgrade.remainingUniqueDocuments, 3);

    let mockSubState: GooglePlaySubscriptionV2Result = {
      subscriptionState: "SUBSCRIPTION_STATE_ACTIVE",
      acknowledgementState: "ACKNOWLEDGEMENT_STATE_PENDING",
      latestOrderId: `GPA.EMU.${now}`,
      linkedPurchaseToken: null,
      obfuscatedExternalAccountId: null,
      isRevokedOrRefunded: false,
      startTimeMs: now - 1000,
      lineItems: [
        {
          productId: ANLA_PRODUCT_ID_PLUS,
          expiryTimeMs: now + 30 * 86_400_000,
          autoRenewing: true,
          basePlanId: "monthly-standard"
        }
      ]
    };
    let ackCalls = 0;
    const mockPlayApi: PlaySubscriptionsApiClient = {
      providerName: "EMULATOR_MOCK_PLAY_API",
      isConfigured: true,
      async getSubscriptionV2() {
        return mockSubState;
      },
      async acknowledgeSubscription() {
        ackCalls += 1;
        return { acknowledged: true };
      }
    };

    const verifySvc = new PurchaseVerificationService(billingStore, mockPlayApi, cfg, () => now);
    const token = `emu_play_token_${now}_abcdef123456`;

    // 2) Eşzamanlı 2 doğrulama isteği -> ikisi de tutarlı PLUS döner, FREE 2/5 korunur
    const [rA, rB] = await Promise.allSettled([
      verifySvc.verifyGooglePlayPurchase(
        { uid: uidOwner, appCheckVerified: true },
        {
          operationId: `bill_emu_conc_1_${now}`,
          packageName: ANLA_ANDROID_PACKAGE_NAME,
          productId: ANLA_PRODUCT_ID_PLUS,
          purchaseToken: token
        }
      ),
      verifySvc.verifyGooglePlayPurchase(
        { uid: uidOwner, appCheckVerified: true },
        {
          operationId: `bill_emu_conc_2_${now}`,
          packageName: ANLA_ANDROID_PACKAGE_NAME,
          productId: ANLA_PRODUCT_ID_PLUS,
          purchaseToken: token
        }
      )
    ]);
    assert.equal(rA.status, "fulfilled");
    assert.equal(rB.status, "fulfilled");
    assert.ok(ackCalls >= 1);

    const afterUpgrade = await resStore.getQuotaSnapshot(uidOwner, now);
    assert.equal(afterUpgrade.planTier, "PLUS");
    assert.equal(afterUpgrade.subscriptionStatus, "ACTIVE");
    assert.equal(afterUpgrade.consumedUniqueDocuments, 2, "FREE kullanım sıfırlanmamalı");
    assert.equal(afterUpgrade.remainingUniqueDocuments, 3);
    assert.equal(afterUpgrade.plusMonthlyDocumentLimit, 100);

    // 3) Farklı kullanıcı (uidAttacker) aynı token'ı kullanırsa -> PURCHASE_TOKEN_OWNERSHIP_CONFLICT
    await assert.rejects(
      () =>
        verifySvc.verifyGooglePlayPurchase(
          { uid: uidAttacker, appCheckVerified: true },
          {
            operationId: `bill_emu_steal_${now}`,
            packageName: ANLA_ANDROID_PACKAGE_NAME,
            productId: ANLA_PRODUCT_ID_PLUS,
            purchaseToken: token
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "PURCHASE_TOKEN_OWNERSHIP_CONFLICT"
    );
    const attackerQuota = await resStore.getQuotaSnapshot(uidAttacker, now);
    assert.equal(attackerQuota.planTier, "FREE");

    // 4) RTDN REVOKED -> kullanıcı anında FREE'ye düşer ama mevcut 2/5 FREE kullanımı korunur!
    mockSubState = {
      ...mockSubState,
      subscriptionState: "SUBSCRIPTION_STATE_CANCELED",
      isRevokedOrRefunded: true
    };
    const rtdnProc = new PlayRtdnProcessor(billingStore, rtdnStore, mockPlayApi, () => now + 5_000);
    const rtdnPayload = Buffer.from(
      JSON.stringify({
        version: "1.0",
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        eventTimeMillis: String(now + 4_000),
        subscriptionNotification: {
          version: "1.0",
          notificationType: PLAY_RTDN_SUBSCRIPTION_TYPES.REVOKED,
          purchaseToken: token,
          subscriptionId: ANLA_PRODUCT_ID_PLUS
        }
      }),
      "utf8"
    ).toString("base64");
    const rtdnRes = await rtdnProc.processPubSubMessage({
      messageId: `emu_rtdn_revoke_${now}`,
      dataBase64: rtdnPayload
    });
    assert.equal(rtdnRes.outcome, "PROCESSED");
    assert.equal(rtdnRes.effectivePlan, "FREE");

    const afterRevoke = await resStore.getQuotaSnapshot(uidOwner, now + 6_000);
    assert.equal(afterRevoke.planTier, "FREE");
    assert.equal(afterRevoke.consumedUniqueDocuments, 2, "İptal sonrası önceki FREE kullanım korunmalı");
    assert.equal(afterRevoke.remainingUniqueDocuments, 3);

    // 5a) Canlı Functions Emulator callable çapraz hesap token reddi (HTTP 403 PURCHASE_TOKEN_OWNERSHIP_CONFLICT)
    const authUser = await createAuthEmulatorUser(`bill_call_${now}@anla.local`, "TestPass123!");
    const callableConflict = await callFunctionsEmulator(
      "verifyGooglePlayPurchaseGateway",
      {
        operationId: `bill_emu_conf_${now}`,
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PLUS,
        purchaseToken: token
      },
      authUser.idToken
    );
    assert.equal(callableConflict.status, 403);
    const conflictErrBody = callableConflict.body.error as Record<string, unknown>;
    assert.equal(
      (conflictErrBody.details as Record<string, unknown>).gatewayCode,
      "PURCHASE_TOKEN_OWNERSHIP_CONFLICT"
    );

    // 5b) Canlı Functions Emulator callable taze token ile fail-closed kontrolü (HTTP 400 BILLING_PROVIDER_UNCONFIGURED)
    const callableFailClosed = await callFunctionsEmulator(
      "verifyGooglePlayPurchaseGateway",
      {
        operationId: `bill_emu_call_${now}`,
        packageName: ANLA_ANDROID_PACKAGE_NAME,
        productId: ANLA_PRODUCT_ID_PLUS,
        purchaseToken: `emu_fresh_token_${now}_xyz987654321`
      },
      authUser.idToken
    );
    assert.equal(callableFailClosed.status, 400);
    const errBody = callableFailClosed.body.error as Record<string, unknown>;
    assert.equal(
      (errBody.details as Record<string, unknown>).gatewayCode,
      "BILLING_PROVIDER_UNCONFIGURED"
    );
  });

  it("Hesap silme ve yeniden kayıt uçtan uca (Auth + Firestore + Functions Emulator): ücretsiz kota sıfırlanamaz", async () => {
    const ts = Date.now();
    const sharedEmail = `abuse.check.${ts}@gmail.com`;
    const dotAliasEmail = `a.b.u.s.e.check.${ts}+retry@gmail.com`;
    const fp = (s: string) => createHash("sha256").update(s, "utf8").digest("hex");

    // 1) Doğrulanmamış e-posta ile kayıt -> ücretsiz tarama engellenir ve kota ifşa edilmez
    const unverified = await createAuthEmulatorUser(`unver_${ts}@example.com`, "TestPass123!", {
      emailVerified: false
    });
    const unvQuota = await callFunctionsEmulator("getQuotaStatusGateway", {}, unverified.idToken);
    assert.equal(unvQuota.status, 200);
    const unvRes = unvQuota.body.result as Record<string, unknown>;
    assert.equal(unvRes.emailVerificationRequired, true);
    assert.equal(unvRes.remainingUniqueDocuments, 0);

    const unvScan = await callFunctionsEmulator(
      "registerDocumentScanGateway",
      {
        operationId: `scan_unv_${ts}_01`,
        documentFingerprint: fp(`unv-doc-${ts}`),
        extractionFeature: "ocrExtraction"
      },
      unverified.idToken
    );
    assert.notEqual(unvScan.status, 200);
    const unvErr = unvScan.body.error as Record<string, unknown>;
    assert.equal(
      (unvErr.details as Record<string, unknown>).gatewayCode,
      "EMAIL_VERIFICATION_REQUIRED"
    );

    // 2) Doğrulanmış hesapla 2 belge tara -> 3/5 kalır
    const user1 = await createAuthEmulatorUser(sharedEmail, "TestPass123!", { emailVerified: true });
    for (let i = 1; i <= 2; i++) {
      const scanRes = await callFunctionsEmulator(
        "registerDocumentScanGateway",
        {
          operationId: `scan_del1_${ts}_0${i}`,
          documentFingerprint: fp(`del-doc-${ts}-${i}`),
          extractionFeature: "pdfProcessing"
        },
        user1.idToken
      );
      assert.equal(scanRes.status, 200, JSON.stringify(scanRes.body));
    }
    const qBeforeDel = (await callFunctionsEmulator("getQuotaStatusGateway", {}, user1.idToken))
      .body.result as Record<string, unknown>;
    assert.equal(qBeforeDel.consumedUniqueDocuments, 2);
    assert.equal(qBeforeDel.remainingUniqueDocuments, 3);

    // 3) deleteAccountGateway ile hesabı sil -> kişisel veriler + Auth hesabı silinir, ledger korunur
    const delRes = await callFunctionsEmulator("deleteAccountGateway", {}, user1.idToken);
    assert.equal(delRes.status, 200, JSON.stringify(delRes.body));
    const delBody = delRes.body.result as Record<string, unknown>;
    assert.equal(delBody.status, "DELETED");
    assert.equal(delBody.deletedPersonalData, true);
    assert.equal(delBody.quotaHistoryPreservedForAntiAbuse, true);

    const oldQuotaDoc = await db.collection("userQuotas").doc(user1.localId).get();
    assert.equal(oldQuotaDoc.exists, false, "Eski UID userQuotas kaydı silinmiş olmalı");

    // Eski silinmiş UID'nin geç kalan ID tokenı reddedilir
    const staleCall = await callFunctionsEmulator("getQuotaStatusGateway", {}, user1.idToken);
    assert.notEqual(staleCall.status, 200);

    // 4) Aynı e-postanın Gmail nokta/+alias varyasyonuyla YENİ UID ile yeniden kayıt -> 3/5 hak!
    const user2 = await createAuthEmulatorUser(dotAliasEmail, "TestPass123!", { emailVerified: true });
    assert.notEqual(user2.localId, user1.localId, "Firebase yeni UID üretmiş olmalı");

    const qRecreated = (await callFunctionsEmulator("getQuotaStatusGateway", {}, user2.idToken))
      .body.result as Record<string, unknown>;
    assert.equal(qRecreated.consumedUniqueDocuments, 2);
    assert.equal(qRecreated.remainingUniqueDocuments, 3);

    // 5) Kalan 3 haktan 2'sini daha tara (kalan = 1), ardından 3 paralel tarama yarışı -> en fazla 1 başarılı!
    for (let i = 3; i <= 4; i++) {
      const r = await callFunctionsEmulator(
        "registerDocumentScanGateway",
        {
          operationId: `scan_del2_${ts}_0${i}`,
          documentFingerprint: fp(`del-doc-${ts}-${i}`),
          extractionFeature: "ocrExtraction"
        },
        user2.idToken
      );
      assert.equal(r.status, 200);
    }

    const parallelLast = await Promise.all([
      callFunctionsEmulator(
        "registerDocumentScanGateway",
        {
          operationId: `scan_race_${ts}_A1`,
          documentFingerprint: fp(`race-doc-${ts}-A`),
          extractionFeature: "ocrExtraction"
        },
        user2.idToken
      ),
      callFunctionsEmulator(
        "registerDocumentScanGateway",
        {
          operationId: `scan_race_${ts}_B2`,
          documentFingerprint: fp(`race-doc-${ts}-B`),
          extractionFeature: "ocrExtraction"
        },
        user2.idToken
      ),
      callFunctionsEmulator(
        "registerDocumentScanGateway",
        {
          operationId: `scan_race_${ts}_C3`,
          documentFingerprint: fp(`race-doc-${ts}-C`),
          extractionFeature: "ocrExtraction"
        },
        user2.idToken
      )
    ]);
    const okParallel = parallelLast.filter((r) => r.status === 200).length;
    assert.equal(okParallel, 1, `Son kredi yarışında en fazla 1 istek başarılı olmalı, gelen=${okParallel}`);

    const qExhausted = (await callFunctionsEmulator("getQuotaStatusGateway", {}, user2.idToken))
      .body.result as Record<string, unknown>;
    assert.equal(qExhausted.consumedUniqueDocuments, 5);
    assert.equal(qExhausted.remainingUniqueDocuments, 0);

    // 6) 0/5 iken hesabı tekrar sil ve yeniden kayıt ol -> 0/5 kalmalı!
    const del2 = await callFunctionsEmulator("deleteAccountGateway", {}, user2.idToken);
    assert.equal(del2.status, 200);

    const user3 = await createAuthEmulatorUser(sharedEmail, "TestPass123!", { emailVerified: true });
    const qAfterSecondDelete = (await callFunctionsEmulator("getQuotaStatusGateway", {}, user3.idToken))
      .body.result as Record<string, unknown>;
    assert.equal(qAfterSecondDelete.consumedUniqueDocuments, 5);
    assert.equal(qAfterSecondDelete.remainingUniqueDocuments, 0);

    // 7) Gizlilik ve Firestore Native TTL (Timestamp) kontrolü
    const ledgerSnap = await db.collection("quotaIdentityLedger").get();
    assert.ok(ledgerSnap.size >= 1);
    for (const d of ledgerSnap.docs) {
      const data = d.data();
      const json = JSON.stringify({ id: d.id, data });
      assert.equal(json.includes(sharedEmail), false);
      assert.equal(json.includes(dotAliasEmail), false);
      assert.equal(json.includes("abuse.check"), false);
      assert.ok(
        data.expireAt && typeof data.expireAt.toMillis === "function",
        "quotaIdentityLedger.expireAt Firestore Native Timestamp olmalı (A3 TTL uyumluluğu)"
      );
    }

    const tombSnap = await db.collection("deletedAccounts").doc(user1.localId).get();
    assert.equal(tombSnap.exists, true);
    const tombData = tombSnap.data();
    assert.ok(
      tombData?.expireAt && typeof tombData.expireAt.toMillis === "function",
      "deletedAccounts.expireAt Firestore Native Timestamp olmalı (A3 TTL uyumluluğu)"
    );
  });

  it("V12 Emulator: V11 eski istemci doğrudan Auth silme (bypass) onAuthUserDeletedCleanup ile yakalanır ve aynı belge tekrarında çift düşüm olmaz", async () => {
    const ts = Date.now();
    const legacyEmail = `v11.legacy.${ts}@gmail.com`;
    const fp = (s: string) => createHash("sha256").update(s, "utf8").digest("hex");

    // 1) Eski V11 kullanıcısı 2 belge tarar -> 3/5 kalır
    const v11User = await createAuthEmulatorUser(legacyEmail, "TestPass123!", { emailVerified: true });
    const doc1 = fp(`v11-emu-doc-1-${ts}`);
    const doc2 = fp(`v11-emu-doc-2-${ts}`);
    for (const [idx, docFp] of [doc1, doc2].entries()) {
      const res = await callFunctionsEmulator(
        "registerDocumentScanGateway",
        {
          operationId: `scan_v11emu_${ts}_${idx}`,
          documentFingerprint: docFp,
          extractionFeature: "ocrExtraction"
        },
        v11User.idToken
      );
      assert.equal(res.status, 200, JSON.stringify(res.body));
    }

    // 2) Eski V11 deleteAccountGateway'i ATLAYARAK doğrudan Auth hesabını siler!
    const authHost = process.env.FIREBASE_AUTH_EMULATOR_HOST;
    assert.ok(authHost, "FIREBASE_AUTH_EMULATOR_HOST tanımlı olmalı");
    const authDeleteRes = await fetch(
      `http://${authHost}/identitytoolkit.googleapis.com/v1/accounts:delete?key=demo-api-key`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ idToken: v11User.idToken })
      }
    );
    assert.equal(authDeleteRes.status, 200, "Auth Emulator doğrudan hesap silmeyi kabul etmeli");

    // 3) onAuthUserDeletedCleanup tetikleyicisinin Firestore'da tombstoning & temizliği bitirmesini bekle
    let tombstoneDone = false;
    for (let attempt = 0; attempt < 30; attempt++) {
      const snap = await db.collection("deletedAccounts").doc(v11User.localId).get();
      if (snap.exists && snap.data()?.status === "DELETED") {
        tombstoneDone = true;
        break;
      }
      await new Promise((r) => setTimeout(r, 250));
    }
    assert.equal(tombstoneDone, true, "onAuthUserDeletedCleanup V11 bypass silmesini yakalayıp DELETED mühürlemeli");

    const purgedQuota = await db.collection("userQuotas").doc(v11User.localId).get();
    assert.equal(purgedQuota.exists, false, "V11 doğrudan silmede kişisel userQuotas verisi temizlenmeli");

    // 4) Aynı e-posta ile yeniden kayıt -> 3/5 kalmalı (5/5'e sıfırlanmaz!)
    const recreated = await createAuthEmulatorUser(legacyEmail, "TestPass123!", { emailVerified: true });
    const qRecreated = (await callFunctionsEmulator("getQuotaStatusGateway", {}, recreated.idToken))
      .body.result as Record<string, unknown>;
    assert.equal(qRecreated.consumedUniqueDocuments, 2);
    assert.equal(qRecreated.remainingUniqueDocuments, 3);

    // 5) Hesap silme öncesi taranan AYNI doc1 tekrar taranırsa çift hak düşmez (ALREADY_COUNTED, 3/5 kalır)
    const dupRes = await callFunctionsEmulator(
      "registerDocumentScanGateway",
      {
        operationId: `scan_v11emu_dup_${ts}`,
        documentFingerprint: doc1,
        extractionFeature: "ocrExtraction"
      },
      recreated.idToken
    );
    assert.equal(dupRes.status, 200, JSON.stringify(dupRes.body));
    const dupBody = dupRes.body.result as Record<string, unknown>;
    assert.equal(dupBody.status, "ALREADY_COUNTED");
    assert.equal((dupBody.quotaSnapshot as Record<string, unknown>).remainingUniqueDocuments, 3);

    // 6) YENİ doc3 taranırsa 1 hak düşer (3/5 -> 2/5)
    const newRes = await callFunctionsEmulator(
      "registerDocumentScanGateway",
      {
        operationId: `scan_v11emu_new_${ts}`,
        documentFingerprint: fp(`v11-emu-doc-3-${ts}`),
        extractionFeature: "pdfProcessing"
      },
      recreated.idToken
    );
    assert.equal(newRes.status, 200, JSON.stringify(newRes.body));
    const newBody = newRes.body.result as Record<string, unknown>;
    assert.equal(newBody.status, "CONSUMED");
    assert.equal((newBody.quotaSnapshot as Record<string, unknown>).remainingUniqueDocuments, 2);
  });
});
