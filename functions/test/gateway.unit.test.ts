import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { DEFAULT_COST_GUARD_CONFIG } from "../src/config/costGuardConfig";
import { estimateInputTokens } from "../src/cost/tokenBudget";
import { GatewayError } from "../src/errors/gatewayErrors";
import { AnalysisGatewayService } from "../src/gateway/analysisGatewayService";
import { InMemoryReservationStore } from "../src/operations/reservationService";
import {
  DisabledLiveGeminiProvider,
  MockGeminiProvider
} from "../src/providers/aiProvider";
import { computeServerDocumentFingerprint } from "../src/security/fingerprintPolicy";
import { validateAnalysisRequest } from "../src/validation/requestValidator";

const AUTH_OK = { uid: "user_test_1", appCheckVerified: true } as const;

describe("ANLA Server Gateway & Cost Guard Unit Tests (Faz 5.3)", () => {
  it("validates payload fields and rejects empty or oversized input", () => {
    assert.throws(
      () =>
        validateAnalysisRequest(
          "user_1",
          {
            operationId: "short",
            operationType: "DOCUMENT_ANALYSIS",
            text: "Örnek belge metni"
          },
          DEFAULT_COST_GUARD_CONFIG
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "INVALID_REQUEST"
    );

    assert.throws(
      () =>
        validateAnalysisRequest(
          "user_1",
          {
            operationId: "op_valid_12345678",
            operationType: "DOCUMENT_ANALYSIS",
            text: "a".repeat(DEFAULT_COST_GUARD_CONFIG.maxInputChars + 1)
          },
          DEFAULT_COST_GUARD_CONFIG
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "INVALID_REQUEST"
    );
  });

  it("blocks unauthenticated and missing App Check requests", async () => {
    const store = new InMemoryReservationStore(DEFAULT_COST_GUARD_CONFIG, 1_700_000_000_000);
    const provider = new MockGeminiProvider("SUCCESS");
    const service = new AnalysisGatewayService(store, provider, DEFAULT_COST_GUARD_CONFIG);

    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: "", appCheckVerified: true },
          {
            operationId: "op_unauth_123456",
            operationType: "DOCUMENT_ANALYSIS",
            text: "Kira sözleşmesi metni"
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "UNAUTHENTICATED"
    );

    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: "user_1", appCheckVerified: false },
          {
            operationId: "op_noappcheck_1234",
            operationType: "DOCUMENT_ANALYSIS",
            text: "Kira sözleşmesi metni"
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "APP_CHECK_FAILED"
    );
    assert.equal(provider.callCount, 0);
  });

  it("enforces global kill switch with zero AI provider calls", async () => {
    const now = 1_700_000_000_000;
    const store = new InMemoryReservationStore(DEFAULT_COST_GUARD_CONFIG, now);
    store.aiControl = { ...store.aiControl, aiEnabled: false };
    const provider = new MockGeminiProvider("SUCCESS");
    const service = new AnalysisGatewayService(
      store,
      provider,
      DEFAULT_COST_GUARD_CONFIG,
      () => now
    );

    await assert.rejects(
      () =>
        service.analyzeDocument(AUTH_OK, {
          operationId: "op_killswitch_1234",
          operationType: "DOCUMENT_ANALYSIS",
          text: "Elektrik faturası son ödeme tarihi 15.05.2026"
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "KILL_SWITCH_ACTIVE"
    );
    assert.equal(provider.callCount, 0);
  });

  it("consumes 1 unique document slot per distinct document and reuses slot on repeat", async () => {
    let now = 1_700_000_000_000;
    const store = new InMemoryReservationStore(DEFAULT_COST_GUARD_CONFIG, now);
    const provider = new MockGeminiProvider("SUCCESS");
    const service = new AnalysisGatewayService(
      store,
      provider,
      DEFAULT_COST_GUARD_CONFIG,
      () => now
    );

    const first = await service.analyzeDocument(AUTH_OK, {
      operationId: "op_doc1_run1_1234",
      operationType: "DOCUMENT_ANALYSIS",
      text: "Aylık kira bedeli 18.000 TL olarak belirlenmiştir."
    });
    assert.equal(first.quotaSnapshot.consumedUniqueDocuments, 1);
    assert.equal(first.quotaSnapshot.remainingUniqueDocuments, 4);

    // Aynı metnin farklı boşluklarla tekrar gönderilmesi aynı parmak izini üretir
    now += 2_000;
    const repeat = await service.analyzeDocument(AUTH_OK, {
      operationId: "op_doc1_run2_1234",
      operationType: "DOCUMENT_ANALYSIS",
      text: "  Aylık kira bedeli   18.000 TL olarak belirlenmiştir.  "
    });
    assert.equal(repeat.documentFingerprint, first.documentFingerprint);
    assert.equal(repeat.quotaSnapshot.consumedUniqueDocuments, 1);
    assert.equal(repeat.quotaSnapshot.remainingUniqueDocuments, 4);
    assert.equal(repeat.quotaSnapshot.dailyRequestCount, 2);
  });

  it("enforces idempotency on duplicate operationId and rejects payload mismatch", async () => {
    const now = 1_700_000_000_000;
    const store = new InMemoryReservationStore(DEFAULT_COST_GUARD_CONFIG, now);
    const provider = new MockGeminiProvider("SUCCESS");
    const service = new AnalysisGatewayService(
      store,
      provider,
      DEFAULT_COST_GUARD_CONFIG,
      () => now
    );

    const req = {
      operationId: "op_idem_test_12345",
      operationType: "DOCUMENT_ANALYSIS" as const,
      text: "Sözleşme süresi 12 aydır."
    };

    const res1 = await service.analyzeDocument(AUTH_OK, req);
    assert.equal(res1.reusedExistingResult, false);
    assert.equal(provider.callCount, 1);

    const res2 = await service.analyzeDocument(AUTH_OK, req);
    assert.equal(res2.reusedExistingResult, true);
    assert.equal(provider.callCount, 1);

    await assert.rejects(
      () =>
        service.analyzeDocument(AUTH_OK, {
          ...req,
          text: "Farklı bir sözleşme metni"
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "IDEMPOTENCY_CONFLICT"
    );
  });

  it("does not consume unique document quota on provider failure and releases lock", async () => {
    const now = 1_700_000_000_000;
    const store = new InMemoryReservationStore(DEFAULT_COST_GUARD_CONFIG, now);
    const failingProvider = new MockGeminiProvider("TIMEOUT");
    const service = new AnalysisGatewayService(
      store,
      failingProvider,
      DEFAULT_COST_GUARD_CONFIG,
      () => now
    );

    await assert.rejects(
      () =>
        service.analyzeDocument(AUTH_OK, {
          operationId: "op_fail_test_12345",
          operationType: "DOCUMENT_ANALYSIS",
          text: "Zaman aşımına uğrayacak test belgesi"
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "PROVIDER_TIMEOUT"
    );

    const snapshot = await service.getQuotaStatus(AUTH_OK);
    assert.equal(snapshot.consumedUniqueDocuments, 0);
    assert.equal(snapshot.remainingUniqueDocuments, 5);
    assert.equal(store.quotas.get(AUTH_OK.uid)?.activeOperationsCount, 0);
  });

  it("blocks concurrent parallel requests per user", async () => {
    const now = 1_700_000_000_000;
    const store = new InMemoryReservationStore(DEFAULT_COST_GUARD_CONFIG, now);
    const slowProvider = new MockGeminiProvider("SUCCESS", 40);
    const service = new AnalysisGatewayService(
      store,
      slowProvider,
      DEFAULT_COST_GUARD_CONFIG,
      () => now
    );

    const p1 = service.analyzeDocument(AUTH_OK, {
      operationId: "op_parallel_1_1234",
      operationType: "DOCUMENT_ANALYSIS",
      text: "Birinci paralel belge"
    });

    await assert.rejects(
      () =>
        service.analyzeDocument(AUTH_OK, {
          operationId: "op_parallel_2_1234",
          operationType: "DOCUMENT_ANALYSIS",
          text: "İkinci paralel belge"
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "RATE_LIMITED"
    );

    const res1 = await p1;
    assert.equal(res1.status, "COMPLETED");
    assert.equal(slowProvider.callCount, 1);
  });

  it("recovers stale expired reservations safely", async () => {
    let now = 1_700_000_000_000;
    const store = new InMemoryReservationStore(DEFAULT_COST_GUARD_CONFIG, now);
    const fp = computeServerDocumentFingerprint("Yarım kalan belge");

    await store.reserveAtomically({
      uid: AUTH_OK.uid,
      operationId: "op_stale_res_12345",
      operationType: "DOCUMENT_ANALYSIS",
      requestFingerprint: "req_fp_stale",
      documentFingerprint: fp,
      clientReportedHash: null,
      estimatedInputTokens: 700,
      providerName: "MOCK",
      modelName: DEFAULT_COST_GUARD_CONFIG.economicModel,
      nowMs: now
    });

    assert.equal(store.quotas.get(AUTH_OK.uid)?.activeOperationsCount, 1);

    // TTL süresi aşıldıktan sonra kurtarma
    now += DEFAULT_COST_GUARD_CONFIG.reservationTtlMs + 1_000;
    const recovered = await store.recoverExpiredReservations(AUTH_OK.uid, now);
    assert.equal(recovered, 1);
    assert.equal(store.quotas.get(AUTH_OK.uid)?.activeOperationsCount, 0);
    assert.equal(store.operations.get("op_stale_res_12345")?.status, "EXPIRED");
  });

  it("enforces daily token budget and prevents disabled live provider in Phase 5.3", async () => {
    const now = 1_700_000_000_000;
    const tightConfig = {
      ...DEFAULT_COST_GUARD_CONFIG,
      maxDailyInputTokensPerUser: 500
    };
    const store = new InMemoryReservationStore(tightConfig, now);
    const provider = new MockGeminiProvider("SUCCESS");
    const service = new AnalysisGatewayService(store, provider, tightConfig, () => now);

    assert.ok(estimateInputTokens("DOCUMENT_ANALYSIS", 200) > 500);

    await assert.rejects(
      () =>
        service.analyzeDocument(AUTH_OK, {
          operationId: "op_token_budget_12",
          operationType: "DOCUMENT_ANALYSIS",
          text: "Token bütçesini aşan örnek belge metni ".repeat(10)
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "TOKEN_BUDGET_EXCEEDED"
    );

    const disabledLive = new DisabledLiveGeminiProvider(DEFAULT_COST_GUARD_CONFIG);
    await assert.rejects(
      () => disabledLive.generateStructured(),
      (err: unknown) => err instanceof GatewayError && err.code === "KILL_SWITCH_ACTIVE"
    );
  });
});
