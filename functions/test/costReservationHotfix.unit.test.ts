import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  CLOSED_TEST_PRODUCTION_CONFIG,
  GEMINI3_MINIMAL_THINKING_RESERVE_TOKENS,
  computeWorstCaseReservation,
  createDefaultAiControlDoc,
  estimateOperationCostUsd
} from "../src/config/costGuardConfig";
import { estimateInputTokens, utcDayKey } from "../src/cost/tokenBudget";
import { GatewayError } from "../src/errors/gatewayErrors";
import { AnalysisGatewayService } from "../src/gateway/analysisGatewayService";
import {
  InMemoryReservationStore,
  ReservationStore
} from "../src/operations/reservationService";
import {
  MockGeminiProvider,
  ProviderGenerationRequest,
  ServerAiProvider
} from "../src/providers/aiProvider";
import { LiveGeminiProvider } from "../src/providers/liveGeminiProvider";
import { computeServerDocumentFingerprint } from "../src/security/fingerprintPolicy";
import { PlanTier, UserEntitlementDoc } from "../src/shared/types";

function makeActiveEntitlement(
  uid: string,
  tier: PlanTier,
  nowMs: number,
  validUntilMs: number = nowMs + 86_400_000
): UserEntitlementDoc {
  return {
    uid,
    tier,
    status: tier === "FREE" ? "NONE" : "ACTIVE",
    source: "SERVER_VERIFIED",
    verifiedAtMs: nowMs,
    validUntilMs: tier === "FREE" ? null : validUntilMs,
    provider: tier === "FREE" ? "NONE" : "GOOGLE_PLAY",
    revision: 1,
    productId: tier === "PRO" ? "anla_pro" : tier === "PLUS" ? "anla_plus" : null,
    currentCycleId: tier === "PLUS" ? "cyc_hotfix_plus_1" : null
  };
}

function createProdConfigWithControl(
  nowMs: number,
  overrides: Partial<ReturnType<typeof createDefaultAiControlDoc>> = {}
) {
  const cfg = { ...CLOSED_TEST_PRODUCTION_CONFIG };
  // Mevcut günlük limit değerleri (0.15 USD / 300.000 token / 100 istek) korunur
  assert.equal(cfg.maxEstimatedDailyCostUsd, 0.15);
  assert.equal(cfg.maxGlobalDailyTokens, 300_000);
  assert.equal(cfg.maxGlobalDailyRequests, 100);
  const store = new InMemoryReservationStore(cfg, nowMs);
  store.aiControl = {
    aiEnabled: true,
    internalTestOnly: false,
    freeAnalysisEnabled: false,
    premiumAnalysisEnabled: true,
    maintenanceMode: false,
    maxGlobalDailyRequests: 100,
    maxGlobalDailyTokens: 300_000,
    maxGlobalDailyCostUsd: 0.15,
    updatedAtMs: nowMs,
    ...overrides
  };
  return { cfg, store };
}

describe("11. Backend Cost Reservation Hotfix — Plan-Duyarlı Output+Thinking, Eşzamanlılık ve Belirsiz Maliyet Koruması", () => {
  it("1-3. FREE (2.048), PLUS (4.096) ve PRO (8.192) planları için tam output + thinking token ve maliyet rezervasyonu yapılır", () => {
    const cfg = CLOSED_TEST_PRODUCTION_CONFIG;
    const estInput = 1_000;

    const freeRes = computeWorstCaseReservation({
      model: cfg.economicModel,
      effectivePlan: "FREE",
      estimatedInputTokens: estInput,
      config: cfg
    });
    const plusRes = computeWorstCaseReservation({
      model: cfg.economicModel,
      effectivePlan: "PLUS",
      estimatedInputTokens: estInput,
      config: cfg
    });
    const proRes = computeWorstCaseReservation({
      model: cfg.economicModel,
      effectivePlan: "PRO",
      estimatedInputTokens: estInput,
      config: cfg
    });

    assert.equal(freeRes.reservedOutputTokens, 2_048);
    assert.equal(plusRes.reservedOutputTokens, 4_096);
    assert.equal(proRes.reservedOutputTokens, 8_192);

    assert.equal(freeRes.reservedThinkingTokens, GEMINI3_MINIMAL_THINKING_RESERVE_TOKENS);
    assert.equal(plusRes.reservedThinkingTokens, GEMINI3_MINIMAL_THINKING_RESERVE_TOKENS);
    assert.equal(proRes.reservedThinkingTokens, GEMINI3_MINIMAL_THINKING_RESERVE_TOKENS);

    assert.equal(freeRes.reservedTokenBudget, 1_000 + 2_048 + 256);
    assert.equal(plusRes.reservedTokenBudget, 1_000 + 4_096 + 256);
    assert.equal(proRes.reservedTokenBudget, 1_000 + 8_192 + 256);

    // gemini-3.5-flash-lite: input $0.30/1M, output+thinking $2.50/1M
    assert.equal(freeRes.reservedCostUsd, estimateOperationCostUsd({ model: cfg.economicModel, inputTokens: 1_000, outputTokens: 2_048, thinkingTokens: 256 }));
    assert.equal(plusRes.reservedCostUsd, estimateOperationCostUsd({ model: cfg.economicModel, inputTokens: 1_000, outputTokens: 4_096, thinkingTokens: 256 }));
    assert.equal(proRes.reservedCostUsd, estimateOperationCostUsd({ model: cfg.economicModel, inputTokens: 1_000, outputTokens: 8_192, thinkingTokens: 256 }));

    // Eski hata (2.048 tavanı) artık PLUS ve PRO'yu küçümsemez:
    assert.ok(plusRes.reservedCostUsd > freeRes.reservedCostUsd);
    assert.ok(proRes.reservedCostUsd > plusRes.reservedCostUsd);
    assert.ok(proRes.reservedCostUsd > 0.021);
  });

  it("4-5. Global maliyet sınırında (0.15 USD) tam sınır kabul edilir, 0.000001 USD aşım 0 provider çağrısıyla reddedilir", async () => {
    const now = Date.UTC(2026, 11, 31, 10, 0, 0);
    const dayKey = utcDayKey(now);
    const { cfg, store } = createProdConfigWithControl(now);
    const provider = new MockGeminiProvider("SUCCESS");
    const service = new AnalysisGatewayService(store, provider, cfg, () => now);

    const uidPro1 = "uid_cost_bound_pro1";
    const uidPro2 = "uid_cost_bound_pro2";
    store.entitlements.set(uidPro1, makeActiveEntitlement(uidPro1, "PRO", now));
    store.entitlements.set(uidPro2, makeActiveEntitlement(uidPro2, "PRO", now));

    const sampleText = "Maliyet sınır testi belgesi.";
    const estIn = estimateInputTokens("DOCUMENT_ANALYSIS", sampleText.length);
    const proBudget = computeWorstCaseReservation({
      model: cfg.economicModel,
      effectivePlan: "PRO",
      estimatedInputTokens: estIn,
      config: cfg
    });

    // Tam 0.15 USD sınırına eşit toplam: KABUL
    store.dailyUsage.set(dayKey, {
      dayKeyUtc: dayKey,
      totalRequests: 5,
      activeReservedRequests: 0,
      activeReservedTokens: 0,
      activeReservedCostUsd: 0,
      totalEstimatedCostUsd: Number((0.15 - proBudget.reservedCostUsd).toFixed(6)),
      totalInputTokens: 10_000,
      totalOutputTokens: 2_000,
      totalThinkingTokens: 0,
      totalTokens: 12_000,
      updatedAtMs: now
    });
    const okRes = await service.analyzeDocument(
      { uid: uidPro1, appCheckVerified: true },
      { operationId: "op_cost_exact_ok_01", operationType: "DOCUMENT_ANALYSIS", text: sampleText }
    );
    assert.equal(okRes.status, "COMPLETED");
    assert.equal(provider.callCount, 1);

    // 0.15 USD sınırını 0.000001 USD aşacak başlangıç maliyeti: RED (0 ek provider çağrısı!)
    store.dailyUsage.set(dayKey, {
      dayKeyUtc: dayKey,
      totalRequests: 6,
      activeReservedRequests: 0,
      activeReservedTokens: 0,
      activeReservedCostUsd: 0,
      totalEstimatedCostUsd: Number((0.15 - proBudget.reservedCostUsd + 0.000001).toFixed(6)),
      totalInputTokens: 12_000,
      totalOutputTokens: 2_500,
      totalThinkingTokens: 0,
      totalTokens: 14_500,
      updatedAtMs: now
    });
    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: uidPro2, appCheckVerified: true },
          { operationId: "op_cost_over_rej_02", operationType: "DOCUMENT_ANALYSIS", text: sampleText }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "GLOBAL_LIMIT_EXCEEDED"
    );
    assert.equal(provider.callCount, 1);
  });

  it("6-7. Global token sınırında (300.000) output+thinking dahil tam sınır kabul edilir, 1 token aşım reddedilir", async () => {
    const now = Date.UTC(2026, 11, 31, 10, 10, 0);
    const dayKey = utcDayKey(now);
    const { cfg, store } = createProdConfigWithControl(now);
    const provider = new MockGeminiProvider("SUCCESS");
    const service = new AnalysisGatewayService(store, provider, cfg, () => now);

    const uidPlus1 = "uid_tok_bound_plus1";
    const uidPlus2 = "uid_tok_bound_plus2";
    store.entitlements.set(uidPlus1, makeActiveEntitlement(uidPlus1, "PLUS", now));
    store.entitlements.set(uidPlus2, makeActiveEntitlement(uidPlus2, "PLUS", now));

    const sampleText = "Global token sınırı doğrulama belgesi.";
    const estIn = estimateInputTokens("DOCUMENT_ANALYSIS", sampleText.length);
    const plusBudget = computeWorstCaseReservation({
      model: cfg.economicModel,
      effectivePlan: "PLUS",
      estimatedInputTokens: estIn,
      config: cfg
    });
    // Eski hata: yalnızca estIn (~632) kontrol edilirdi; şimdi estIn + 4096 + 256 (~4984) kontrol edilir!
    assert.equal(plusBudget.reservedTokenBudget, estIn + 4_096 + 256);

    // Tam 300.000'e eşit rezervasyon: KABUL
    store.dailyUsage.set(dayKey, {
      dayKeyUtc: dayKey,
      totalRequests: 10,
      activeReservedRequests: 0,
      activeReservedTokens: 0,
      activeReservedCostUsd: 0,
      totalEstimatedCostUsd: 0.05,
      totalInputTokens: 300_000 - plusBudget.reservedTokenBudget,
      totalOutputTokens: 0,
      totalThinkingTokens: 0,
      totalTokens: 300_000 - plusBudget.reservedTokenBudget,
      updatedAtMs: now
    });
    const okRes = await service.analyzeDocument(
      { uid: uidPlus1, appCheckVerified: true },
      { operationId: "op_tok_exact_ok_001", operationType: "DOCUMENT_ANALYSIS", text: sampleText }
    );
    assert.equal(okRes.status, "COMPLETED");
    assert.equal(provider.callCount, 1);

    // Input tek başına 300.000 altında olsa dahi output+thinking eklenince 300.001 oluyor -> RED!
    store.dailyUsage.set(dayKey, {
      dayKeyUtc: dayKey,
      totalRequests: 11,
      activeReservedRequests: 0,
      activeReservedTokens: 0,
      activeReservedCostUsd: 0,
      totalEstimatedCostUsd: 0.05,
      totalInputTokens: 300_000 - plusBudget.reservedTokenBudget + 1,
      totalOutputTokens: 0,
      totalThinkingTokens: 0,
      totalTokens: 300_000 - plusBudget.reservedTokenBudget + 1,
      updatedAtMs: now
    });
    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: uidPlus2, appCheckVerified: true },
          { operationId: "op_tok_over_rej_002", operationType: "DOCUMENT_ANALYSIS", text: sampleText }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "GLOBAL_LIMIT_EXCEEDED"
    );
    assert.equal(provider.callCount, 1);
  });

  it("8. 2, 3 ve 10 eşzamanlı farklı PRO kullanıcısı rezervasyonunda 0.15 USD tavanı ASLA aşılmaz", async () => {
    const now = Date.UTC(2026, 11, 31, 10, 20, 0);
    const dayKey = utcDayKey(now);
    const sampleText = "Eşzamanlı PRO maliyet rezervasyon yarış testi belgesi.";
    const estIn = estimateInputTokens("DOCUMENT_ANALYSIS", sampleText.length);
    const proBudget = computeWorstCaseReservation({
      model: CLOSED_TEST_PRODUCTION_CONFIG.economicModel,
      effectivePlan: "PRO",
      estimatedInputTokens: estIn,
      config: CLOSED_TEST_PRODUCTION_CONFIG
    });
    // Her PRO çağrısı ~0.0213 USD rezerve eder -> 0.15 USD tavanına en fazla floor(0.15 / 0.0213) = 7 eşzamanlı PRO sığar!
    const maxExpectedAt015 = Math.floor(0.15 / proBudget.reservedCostUsd);
    assert.equal(maxExpectedAt015, 7);

    // 2 eşzamanlı farklı PRO kullanıcı -> 2/2 kabul, aktif rezervasyon tam 2 * proBudget
    for (const concurrencyCount of [2, 3, 10]) {
      const { cfg, store } = createProdConfigWithControl(now);
      let peakInFlightCost = 0;
      let peakInFlightTokens = 0;
      const slowSpyProvider: ServerAiProvider = {
        providerName: "SPY_CONCURRENT",
        async generateStructured(req: ProviderGenerationRequest) {
          const usageNow = store.dailyUsage.get(dayKey);
          peakInFlightCost = Math.max(peakInFlightCost, usageNow?.activeReservedCostUsd ?? 0);
          peakInFlightTokens = Math.max(peakInFlightTokens, usageNow?.activeReservedTokens ?? 0);
          await new Promise((r) => setTimeout(r, 15));
          return {
            provider: "SPY_CONCURRENT",
            model: req.model,
            structuredJson: JSON.stringify({ summary: "Eşzamanlı analiz tamamlandı." }),
            usage: {
              promptTokenCount: estIn,
              candidatesTokenCount: 8_192, // En kötü senaryo tam 8.192 output token üretse bile!
              thoughtsTokenCount: 256,
              totalTokenCount: estIn + 8_192 + 256
            }
          };
        }
      };
      const service = new AnalysisGatewayService(store, slowSpyProvider, cfg, () => now);
      for (let i = 0; i < concurrencyCount; i++) {
        store.entitlements.set(`uid_conc_${concurrencyCount}_${i}`, makeActiveEntitlement(`uid_conc_${concurrencyCount}_${i}`, "PRO", now));
      }

      const settled = await Promise.allSettled(
        Array.from({ length: concurrencyCount }, (_, i) =>
          service.analyzeDocument(
            { uid: `uid_conc_${concurrencyCount}_${i}`, appCheckVerified: true },
            {
              operationId: `op_conc_${concurrencyCount}_usr_${i}_01`,
              operationType: "DOCUMENT_ANALYSIS",
              text: sampleText
            }
          )
        )
      );
      const okCount = settled.filter((r) => r.status === "fulfilled").length;
      const expectedOk = Math.min(concurrencyCount, maxExpectedAt015);
      assert.equal(okCount, expectedOk, `concurrency=${concurrencyCount} için beklenen=${expectedOk}`);
      assert.ok(peakInFlightCost <= 0.15 + 1e-6, `Peak reserved cost (${peakInFlightCost}) <= 0.15 olmalı`);
      assert.ok(peakInFlightTokens <= 300_000);

      const finalDay = store.dailyUsage.get(dayKey);
      assert.equal(finalDay?.activeReservedRequests, 0);
      assert.equal(finalDay?.activeReservedTokens, 0);
      assert.equal(finalDay?.activeReservedCostUsd, 0);
      assert.ok(
        (finalDay?.totalEstimatedCostUsd ?? 0) <= 0.15 + 1e-6,
        `En kötü senaryo 8192 output tokenla dahi toplam maliyet (${finalDay?.totalEstimatedCostUsd}) 0.15 USD sınırını ASLA aşmamalı!`
      );
    }
  });

  it("9. Uzun belge chunk + final synthesis maliyetlerinin tamamı rezerve edilir ve commit edilir", async () => {
    const now = Date.UTC(2026, 11, 31, 10, 30, 0);
    const dayKey = utcDayKey(now);
    const { cfg, store } = createProdConfigWithControl(now);
    const uidPro = "uid_chunk_pro_1";
    store.entitlements.set(uidPro, makeActiveEntitlement(uidPro, "PRO", now));

    const provider = new MockGeminiProvider("SUCCESS");
    const service = new AnalysisGatewayService(store, provider, cfg, () => now);
    const groupFp = computeServerDocumentFingerprint("100 sayfalık PRO uzun belge grup testi");

    // 2 ara chunk + 1 final synthesis = 3 çağrı (tümü 0.15 USD altına sığar)
    await service.analyzeDocument(
      { uid: uidPro, appCheckVerified: true },
      {
        operationId: "op_pro_chk_0_0001",
        operationType: "DOCUMENT_ANALYSIS",
        text: "SAYFA 1\nBölüm 1 uzun belge metni ".repeat(200),
        documentGroupId: groupFp,
        chunkIndex: 0,
        totalChunks: 2,
        isFinalSynthesis: false,
        pageCount: 100
      }
    );
    await service.analyzeDocument(
      { uid: uidPro, appCheckVerified: true },
      {
        operationId: "op_pro_chk_1_0002",
        operationType: "DOCUMENT_ANALYSIS",
        text: "SAYFA 51\nBölüm 2 uzun belge metni ".repeat(200),
        documentGroupId: groupFp,
        chunkIndex: 1,
        totalChunks: 2,
        isFinalSynthesis: false,
        pageCount: 100
      }
    );
    const synthRes = await service.analyzeDocument(
      { uid: uidPro, appCheckVerified: true },
      {
        operationId: "op_pro_syn_2_0003",
        operationType: "DOCUMENT_ANALYSIS",
        text: "Bölüm 1 ve Bölüm 2 ara analiz özetleri",
        documentGroupId: groupFp,
        chunkIndex: 2,
        totalChunks: 2,
        isFinalSynthesis: true,
        pageCount: 100
      }
    );
    assert.equal(synthRes.status, "COMPLETED");
    const dayUsage = store.dailyUsage.get(dayKey)!;
    assert.equal(dayUsage.totalRequests, 3);
    assert.equal(dayUsage.activeReservedCostUsd, 0);
    assert.ok((dayUsage.totalEstimatedCostUsd ?? 0) > 0);
    assert.equal(store.operations.get("op_pro_chk_0_0001")?.reservedOutputTokens, 8_192);
    assert.equal(store.operations.get("op_pro_syn_2_0003")?.reservedOutputTokens, 8_192);
  });

  it("10-11. Timeout, iptal, MAX_TOKENS ve eksik usageMetadata durumlarında başlatılan Gemini çağrısı ücretsiz sayılmaz; retry maliyeti tavanı aşamaz", async () => {
    const now = Date.UTC(2026, 11, 31, 10, 40, 0);
    const dayKey = utcDayKey(now);
    const { cfg, store } = createProdConfigWithControl(now);
    const uidPro = "uid_retry_pro_1";
    store.entitlements.set(uidPro, makeActiveEntitlement(uidPro, "PRO", now));

    // A) Timeout retry döngüsü: her timeout başlatılan Gemini çağrısının muhafazakâr maliyetini yazar,
    // kullanıcı belge hakkı düşmez ama global 0.15 USD tavanına gelince yeni retry'lar engellenir!
    const timeoutCfg = { ...cfg, providerTimeoutMs: 20 };
    const slowProvider = new MockGeminiProvider("SUCCESS", 80);
    const timeoutSvc = new AnalysisGatewayService(store, slowProvider, timeoutCfg, () => now);

    let hitGlobalLimitOnRetry = false;
    let timeoutAttempts = 0;
    for (let i = 1; i <= 10; i++) {
      try {
        await timeoutSvc.analyzeDocument(
          { uid: uidPro, appCheckVerified: true },
          {
            operationId: `op_retry_to_000_${i}`,
            operationType: "DOCUMENT_ANALYSIS",
            text: "Timeout retry testi belgesi"
          }
        );
      } catch (err) {
        assert.ok(err instanceof GatewayError);
        if (err.code === "PROVIDER_TIMEOUT") {
          timeoutAttempts += 1;
        } else if (err.code === "GLOBAL_LIMIT_EXCEEDED") {
          hitGlobalLimitOnRetry = true;
          break;
        } else {
          assert.fail(`Beklenmeyen hata kodu: ${err.code}`);
        }
      }
    }
    assert.equal(hitGlobalLimitOnRetry, true, "Ardışık timeout retry'ları 0.15 USD sınırında durdurulmalı!");
    assert.equal(timeoutAttempts, 7);
    const dayAfterRetries = store.dailyUsage.get(dayKey)!;
    assert.equal(dayAfterRetries.uncertainCostOperations, 7);
    assert.ok((dayAfterRetries.uncertainCostUsd ?? 0) > 0.14);
    assert.ok((dayAfterRetries.totalEstimatedCostUsd ?? 0) <= 0.15 + 1e-6);
    assert.equal(dayAfterRetries.activeReservedCostUsd, 0);
    // Kullanıcı hakları korunmuştur
    assert.equal(store.quotas.get(uidPro)?.consumedUniqueDocuments ?? 0, 0);

    // B) LiveGeminiProvider MAX_TOKENS + HTTP 200 eksik usageMetadata: sıfır maliyet varsayımı YAPILMAZ
    const { cfg: cfg2, store: store2 } = createProdConfigWithControl(now);
    const uidPlus = "uid_maxtok_plus_1";
    store2.entitlements.set(uidPlus, makeActiveEntitlement(uidPlus, "PLUS", now));
    const maxTokProvider = new LiveGeminiProvider(
      cfg2,
      () => "fake_key_not_real",
      async () => ({
        ok: true,
        status: 200,
        json: async () => ({
          candidates: [{ finishReason: "MAX_TOKENS", content: { parts: [{ text: "{\"summary\":\"yarım" }] } }]
        })
      })
    );
    const maxTokSvc = new AnalysisGatewayService(store2, maxTokProvider, cfg2, () => now);
    await assert.rejects(
      () =>
        maxTokSvc.analyzeDocument(
          { uid: uidPlus, appCheckVerified: true },
          { operationId: "op_max_tokens_001", operationType: "DOCUMENT_ANALYSIS", text: "MAX_TOKENS testi" }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "PROVIDER_UNAVAILABLE" && err.maybeIncurredCost
    );
    const maxTokDay = store2.dailyUsage.get(dayKey)!;
    assert.equal(maxTokDay.uncertainCostOperations, 1);
    assert.ok((maxTokDay.totalEstimatedCostUsd ?? 0) > 0.01);

    // C) Başarılı yanıtta usageMetadata eksik gelirse (null) -> konservatif input+output+thinking yazılır
    const missingUsageSvc = new AnalysisGatewayService(
      store2,
      new MockGeminiProvider("MISSING_USAGE_METADATA"),
      cfg2,
      () => now
    );
    const missingRes = await missingUsageSvc.analyzeDocument(
      { uid: uidPlus, appCheckVerified: true },
      { operationId: "op_missing_um_002", operationType: "DOCUMENT_ANALYSIS", text: "Eksik usageMetadata belgesi" }
    );
    assert.ok(missingRes.usage.promptTokenCount >= estimateInputTokens("DOCUMENT_ANALYSIS", 27));
    assert.ok(missingRes.usage.candidatesTokenCount >= 512);
    assert.equal(missingRes.usage.thoughtsTokenCount, GEMINI3_MINIMAL_THINKING_RESERVE_TOKENS);
  });

  it("12-15. Cache hit 0 maliyet, FREE kullanıcıya Gemini engeli, aktif PLUS/PRO izinli, süresi dolmuş entitlement reddedilir", async () => {
    const now = Date.UTC(2026, 11, 31, 11, 0, 0);
    const dayKey = utcDayKey(now);
    const { cfg, store } = createProdConfigWithControl(now);
    const provider = new MockGeminiProvider("SUCCESS");
    const service = new AnalysisGatewayService(store, provider, cfg, () => now);

    const uidFree = "uid_policy_free_1";
    const uidPlus = "uid_policy_plus_1";
    const uidPro = "uid_policy_pro_1";
    const uidExpired = "uid_policy_exp_1";

    store.entitlements.set(uidPlus, makeActiveEntitlement(uidPlus, "PLUS", now));
    store.entitlements.set(uidPro, makeActiveEntitlement(uidPro, "PRO", now));
    store.entitlements.set(uidExpired, makeActiveEntitlement(uidExpired, "PRO", now, now - 1_000));

    // FREE kullanıcı: freeAnalysisEnabled=false -> KILL_SWITCH_ACTIVE, 0 provider çağrısı, 0 maliyet
    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: uidFree, appCheckVerified: true },
          { operationId: "op_free_blocked_1", operationType: "DOCUMENT_ANALYSIS", text: "Ücretsiz belge" }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "KILL_SWITCH_ACTIVE"
    );
    assert.equal(provider.callCount, 0);

    // Süresi dolmuş PRO -> FREE düşer -> KILL_SWITCH_ACTIVE, 0 provider çağrısı
    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: uidExpired, appCheckVerified: true },
          { operationId: "op_exp_blocked_02", operationType: "DOCUMENT_ANALYSIS", text: "Süresi dolmuş PRO" }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "KILL_SWITCH_ACTIVE"
    );
    assert.equal(provider.callCount, 0);

    // Aktif PLUS ve PRO -> başarılı
    const plusOk = await service.analyzeDocument(
      { uid: uidPlus, appCheckVerified: true },
      { operationId: "op_plus_active_03", operationType: "DOCUMENT_ANALYSIS", text: "Aktif PLUS belgesi" }
    );
    assert.equal(plusOk.status, "COMPLETED");
    const proOk = await service.analyzeDocument(
      { uid: uidPro, appCheckVerified: true },
      { operationId: "op_pro_active_004", operationType: "DOCUMENT_ANALYSIS", text: "Aktif PRO belgesi" }
    );
    assert.equal(proOk.status, "COMPLETED");
    assert.equal(provider.callCount, 2);

    // Cache hit / idempotent replay -> 0 ek provider çağrısı, 0 ek maliyet ve 0 ek token
    const costBeforeCache = store.dailyUsage.get(dayKey)!.totalEstimatedCostUsd!;
    const tokensBeforeCache = store.dailyUsage.get(dayKey)!.totalTokens;
    const cacheHit = await service.analyzeDocument(
      { uid: uidPro, appCheckVerified: true },
      { operationId: "op_pro_active_004", operationType: "DOCUMENT_ANALYSIS", text: "Aktif PRO belgesi" }
    );
    assert.equal(cacheHit.reusedExistingResult, true);
    assert.equal(provider.callCount, 2);
    assert.equal(store.dailyUsage.get(dayKey)!.totalEstimatedCostUsd, costBeforeCache);
    assert.equal(store.dailyUsage.get(dayKey)!.totalTokens, tokensBeforeCache);
  });

  it("16. Firestore transaction hatasında fail-closed davranır ve 0 Gemini çağrısı yapar", async () => {
    const now = Date.UTC(2026, 11, 31, 11, 15, 0);
    const { cfg } = createProdConfigWithControl(now);
    const provider = new MockGeminiProvider("SUCCESS");

    const failingTxStore: ReservationStore = {
      async reserveAtomically() {
        throw new Error("FIRESTORE_ABORTED_TRANSACTION_CONTENTION");
      },
      async commitCompleted() {
        throw new Error("Not reached");
      },
      async releaseFailedOrCancelled() {
        return;
      },
      async registerDocumentScanAtomically() {
        throw new Error("Not reached");
      },
      async consumeDocumentFeatureAtomically() {
        throw new Error("Not reached");
      },
      async getQuotaSnapshot() {
        throw new Error("Not reached");
      },
      async recoverExpiredReservations() {
        return 0;
      }
    };

    const service = new AnalysisGatewayService(failingTxStore, provider, cfg, () => now);
    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: "uid_tx_fail_1", appCheckVerified: true },
          { operationId: "op_tx_fail_000001", operationType: "DOCUMENT_ANALYSIS", text: "Transaction hatası testi" }
        ),
      /FIRESTORE_ABORTED_TRANSACTION_CONTENTION/
    );
    assert.equal(provider.callCount, 0);
  });
});
