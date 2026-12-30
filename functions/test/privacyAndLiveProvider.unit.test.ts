import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { CLOSED_TEST_PRODUCTION_CONFIG, DEFAULT_COST_GUARD_CONFIG } from "../src/config/costGuardConfig";
import { GatewayError } from "../src/errors/gatewayErrors";
import { AnalysisGatewayService } from "../src/gateway/analysisGatewayService";
import { InMemoryReservationStore } from "../src/operations/reservationService";
import { ProviderGenerationRequest, ServerAiProvider } from "../src/providers/aiProvider";
import {
  FetchLike,
  LiveGeminiProvider,
  ProviderDiagnosticEvent
} from "../src/providers/liveGeminiProvider";
import { sanitizeTextForAiProvider } from "../src/security/privacyShield";

import { AnalysisRequestPayload } from "../src/shared/types";
import { validateAnalysisRequest } from "../src/validation/requestValidator";
import { MockGeminiProvider } from "../src/providers/aiProvider";

const SYNTHETIC_TCKN = "10000000146";
const SYNTHETIC_CARD = "4111 1111 1111 1111";
const SYNTHETIC_IBAN = "TR33 0006 1005 1978 6457 8413 26";
const SYNTHETIC_API_KEY = "AIza" + "0123456789abcdefghij0123456789abcde";

describe("7. Sunucu Privacy Shield (Derinlemesine Savunma) Testleri", () => {
  it("Tüm 10 hassas veri kategorisini deterministik maskeler ve normal sözleşmede yanlış pozitif üretmez", () => {
    const raw = [
      `T.C. Kimlik No: ${SYNTHETIC_TCKN}`,
      "Telefon: +90 555 123 45 67",
      "E-posta: test.user@example.invalid",
      `IBAN: ${SYNTHETIC_IBAN}`,
      `Kart: ${SYNTHETIC_CARD}`,
      "Adres: Ataturk Mahallesi Cumhuriyet Caddesi No: 14 Daire: 5",
      "Pasaport No: U12345678",
      "Vergi No: 1234567890",
      "Epikriz ve ICD-10 tanı kodu",
      `Key: ${SYNTHETIC_API_KEY}`
    ].join("\n");

    const res = sanitizeTextForAiProvider(raw);
    assert.ok(res.redactionCount >= 9);
    assert.equal(res.containsHealthSensitivity, true);
    assert.equal(res.sanitizedText.includes(SYNTHETIC_TCKN), false);
    assert.equal(res.sanitizedText.includes("555 123 45 67"), false);
    assert.equal(res.sanitizedText.includes("test.user@example.invalid"), false);
    assert.equal(res.sanitizedText.includes("TR33"), false);
    assert.equal(res.sanitizedText.includes("4111"), false);
    assert.equal(res.sanitizedText.includes("U12345678"), false);
    assert.equal(res.sanitizedText.includes("1234567890"), false);
    assert.equal(res.sanitizedText.includes(SYNTHETIC_API_KEY), false);

    const normal = "Kira bedeli 18.500 TL'dir. Tarih 15.05.2026. Fatura no 12345678900.";
    const normalRes = sanitizeTextForAiProvider(normal);
    assert.equal(normalRes.redactionCount, 0);
    assert.equal(normalRes.containsHealthSensitivity, false);
    assert.equal(normalRes.sanitizedText, normal);
  });

  it("AnalysisGatewayService AI sağlayıcısına çıkmadan önce sunucu tarafında maskeleme uygular", async () => {
    const now = 1_766_700_000_000;
    const cfg = { ...DEFAULT_COST_GUARD_CONFIG, failClosedOnMissingConfig: false };
    const store = new InMemoryReservationStore(cfg, now);
    const captured: ProviderGenerationRequest[] = [];
    const spyProvider: ServerAiProvider = {
      providerName: "SPY_MOCK_PROVIDER",
      async generateStructured(req) {
        captured.push(req);
        return {
          provider: "SPY_MOCK_PROVIDER",
          model: req.model,
          structuredJson: JSON.stringify({ summary: "Maskelenmiş belge analiz edildi." }),
          usage: { promptTokenCount: 200, candidatesTokenCount: 60, thoughtsTokenCount: 0, totalTokenCount: 260 }
        };
      }
    };

    const service = new AnalysisGatewayService(store, spyProvider, cfg, () => now);
    const outcome = await service.analyzeDocument(
      { uid: "uid_privacy_1", appCheckVerified: true },
      {
        operationId: "op_privacy_guard_01",
        operationType: "DOCUMENT_ANALYSIS",
        text: `TCKN ${SYNTHETIC_TCKN}, e-posta ali@example.invalid, IBAN ${SYNTHETIC_IBAN}`
      }
    );

    assert.equal(outcome.status, "COMPLETED");
    assert.equal(captured.length, 1);
    assert.equal(captured[0].text.includes(SYNTHETIC_TCKN), false);
    assert.equal(captured[0].text.includes("ali@example.invalid"), false);
    assert.equal(captured[0].text.includes("TR33"), false);
    assert.equal(captured[0].text.includes("[MASKED_TCKN]"), true);
    assert.equal(captured[0].text.includes("[MASKED_EMAIL]"), true);
    assert.equal(captured[0].text.includes("[MASKED_IBAN]"), true);
  });
});

describe("8. LiveGeminiProvider Hazırlık ve Fail-Closed Güvenlik Testleri (Sıfır Canlı Çağrı)", () => {
  it("API anahtarı boşsa ağ çağrısı yapmadan KILL_SWITCH_ACTIVE ile fail-closed reddeder", async () => {
    let fetchCalls = 0;
    const mockFetch: FetchLike = async () => {
      fetchCalls += 1;
      return { ok: true, status: 200, json: async () => ({}) };
    };

    const provider = new LiveGeminiProvider(CLOSED_TEST_PRODUCTION_CONFIG, () => undefined, mockFetch);
    await assert.rejects(
      () =>
        provider.generateStructured({
          operationId: "op_live_nokey_001",
          operationType: "DOCUMENT_ANALYSIS",
          text: "Sentetik test metni",
          model: "gemini-3.5-flash-lite",
          maxOutputTokens: 1024,
          thinkingBudgetTokens: 0
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "KILL_SWITCH_ACTIVE"
    );
    assert.equal(fetchCalls, 0);
  });

  it("Anahtarı yalnızca x-goog-api-key başlığında gönderir, Gemini 3.5 thinkingLevel=minimal kullanır ve usageMetadata ayrıştırır", async () => {
    let capturedUrl = "";
    let capturedHeaders: Record<string, string> = {};
    let capturedBody = "";

    const mockFetch: FetchLike = async (url, init) => {
      capturedUrl = url;
      capturedHeaders = init?.headers ?? {};
      capturedBody = init?.body ?? "";
      return {
        ok: true,
        status: 200,
        json: async () => ({
          candidates: [
            {
              finishReason: "STOP",
              content: {
                parts: [{ text: JSON.stringify({ summary: "Sade Türkçe sentetik analiz." }) }]
              }
            }
          ],
          usageMetadata: {
            promptTokenCount: 310,
            candidatesTokenCount: 90,
            thoughtsTokenCount: 0,
            totalTokenCount: 400
          }
        })
      };
    };

    const provider = new LiveGeminiProvider(
      CLOSED_TEST_PRODUCTION_CONFIG,
      () => "fake_test_secret_not_real",
      mockFetch
    );
    const result = await provider.generateStructured({
      operationId: "op_live_mock_ok_01",
      operationType: "DOCUMENT_ANALYSIS",
      text: "Sentetik sözleşme metni [MASKED_TCKN]",
      model: "gemini-3.5-flash-lite",
      maxOutputTokens: 1024,
      thinkingBudgetTokens: 0
    });

    assert.equal(capturedUrl.includes("fake_test_secret_not_real"), false);
    assert.equal(capturedUrl.includes("gemini-3.5-flash-lite:generateContent"), true);
    assert.equal(capturedHeaders["x-goog-api-key"], "fake_test_secret_not_real");
    assert.equal(capturedBody.includes("<BELGE_METNI>"), true);
    const parsedBody = JSON.parse(capturedBody) as {
      generationConfig?: { thinkingConfig?: { thinkingLevel?: string }; temperature?: number };
    };
    assert.equal(parsedBody.generationConfig?.thinkingConfig?.thinkingLevel, "minimal");
    assert.equal(parsedBody.generationConfig?.temperature, undefined);
    assert.equal(result.provider, "LIVE_GEMINI_DEVELOPER_API");
    assert.equal(result.usage?.totalTokenCount, 400);
  });

  it("HTTP 429, 503, SAFETY engeli ve AbortSignal durumlarını güvenli GatewayError kodlarına eşler", async () => {
    const makeProvider = (fn: FetchLike) =>
      new LiveGeminiProvider(CLOSED_TEST_PRODUCTION_CONFIG, () => "fake_secret_for_unit_test", fn);

    const req = {
      operationId: "op_live_err_00001",
      operationType: "DOCUMENT_ANALYSIS" as const,
      text: "Sentetik metin",
      model: "gemini-3.5-flash-lite",
      maxOutputTokens: 1024,
      thinkingBudgetTokens: 0
    };

    await assert.rejects(
      () => makeProvider(async () => ({ ok: false, status: 429, json: async () => ({}) })).generateStructured(req),
      (err: unknown) => err instanceof GatewayError && err.code === "RATE_LIMITED"
    );

    await assert.rejects(
      () => makeProvider(async () => ({ ok: false, status: 503, json: async () => ({}) })).generateStructured(req),
      (err: unknown) => err instanceof GatewayError && err.code === "PROVIDER_UNAVAILABLE"
    );

    await assert.rejects(
      () =>
        makeProvider(async () => ({
          ok: true,
          status: 200,
          json: async () => ({ promptFeedback: { blockReason: "SAFETY" } })
        })).generateStructured(req),
      (err: unknown) => err instanceof GatewayError && err.code === "SAFETY_BLOCKED"
    );

    const ac = new AbortController();
    ac.abort();
    await assert.rejects(
      () =>
        makeProvider(async () => ({ ok: true, status: 200, json: async () => ({}) })).generateStructured({
          ...req,
          signal: ac.signal
        }),
      (err: unknown) => err instanceof GatewayError && err.code === "INTERNAL_ERROR"
    );
  });

  it("400, 401, 403, 404, 429, 5xx, timeout, network ve bozuk JSON durumlarında güvenli redacted tanılama üretir ve gizli veri sızdırmaz", async () => {
    const secretMarker = "AIza" + "SyntheticSecretMarker99999999999999";
    const docMarker = "GIZLI_BELGE_ICERIGI_ORNEK_98765";
    const events: ProviderDiagnosticEvent[] = [];
    let tick = 1_766_800_000_000;
    const advancingClock = () => {
      tick += 45;
      return tick;
    };

    const makeDiagProvider = (fn: FetchLike) =>
      new LiveGeminiProvider(
        CLOSED_TEST_PRODUCTION_CONFIG,
        () => secretMarker,
        fn,
        (ev) => events.push(ev),
        advancingClock
      );

    const baseReq = {
      operationId: "op_diag_probe_0001",
      operationType: "DOCUMENT_ANALYSIS" as const,
      text: docMarker,
      model: "gemini-3.5-flash-lite",
      maxOutputTokens: 1024,
      thinkingBudgetTokens: 0
    };

    // 1) HTTP 400 INVALID_ARGUMENT + API_KEY_INVALID (ham mesajda secret/URL olsa bile sızmamalı)
    let fetchCalls = 0;
    await assert.rejects(
      () =>
        makeDiagProvider(async () => {
          fetchCalls += 1;
          return {
            ok: false,
            status: 400,
            json: async () => ({
              error: {
                code: 400,
                message: `API key not valid https://generativelanguage.googleapis.com ${secretMarker} ${docMarker}`,
                status: "INVALID_ARGUMENT",
                details: [{ reason: "API_KEY_INVALID" }]
              }
            })
          };
        }).generateStructured(baseReq),
      (err: unknown) =>
        err instanceof GatewayError &&
        err.code === "INTERNAL_ERROR" &&
        err.retryable === false &&
        !err.userMessage.includes("API_KEY_INVALID") &&
        !err.userMessage.includes(secretMarker)
    );
    assert.equal(fetchCalls, 1); // Otomatik retry yok
    assert.equal(events[0].httpStatus, 400);
    assert.equal(events[0].upstreamStatus, "INVALID_ARGUMENT");
    assert.equal(events[0].upstreamReason, "API_KEY_INVALID");
    assert.equal(events[0].providerErrorCategory, "UPSTREAM_4XX_CONFIGURATION");
    assert.equal(events[0].model, "gemini-3.5-flash-lite");
    assert.equal(events[0].operationId, "op_diag_probe_0001");
    assert.ok(events[0].durationMs > 0);

    // 2) HTTP 401 UNAUTHENTICATED
    await assert.rejects(
      () =>
        makeDiagProvider(async () => ({
          ok: false,
          status: 401,
          json: async () => ({
            error: { code: 401, status: "UNAUTHENTICATED", message: "raw unauth" }
          })
        })).generateStructured(baseReq),
      (err: unknown) => err instanceof GatewayError && err.code === "INTERNAL_ERROR"
    );
    assert.equal(events[1].httpStatus, 401);
    assert.equal(events[1].upstreamStatus, "UNAUTHENTICATED");
    assert.equal(events[1].upstreamReason, "UNKNOWN");

    // 3) HTTP 403 PERMISSION_DENIED + SERVICE_DISABLED
    await assert.rejects(
      () =>
        makeDiagProvider(async () => ({
          ok: false,
          status: 403,
          json: async () => ({
            error: {
              code: 403,
              status: "PERMISSION_DENIED",
              message: "Generative Language API has not been used",
              details: [{ reason: "SERVICE_DISABLED" }]
            }
          })
        })).generateStructured(baseReq),
      (err: unknown) => err instanceof GatewayError && err.code === "INTERNAL_ERROR"
    );
    assert.equal(events[2].httpStatus, 403);
    assert.equal(events[2].upstreamStatus, "PERMISSION_DENIED");
    assert.equal(events[2].upstreamReason, "SERVICE_DISABLED");

    // 4) HTTP 404 NOT_FOUND + allowlist dışı reason güvenli UNKNOWN fallback
    await assert.rejects(
      () =>
        makeDiagProvider(async () => ({
          ok: false,
          status: 404,
          json: async () => ({
            error: {
              code: 404,
              status: "NOT_FOUND",
              message: "models/gemini-3.5-flash-lite is not found",
              details: [{ reason: `UNTRUSTED_REASON_${secretMarker}` }]
            }
          })
        })).generateStructured(baseReq),
      (err: unknown) => err instanceof GatewayError && err.code === "INTERNAL_ERROR"
    );
    assert.equal(events[3].httpStatus, 404);
    assert.equal(events[3].upstreamStatus, "NOT_FOUND");
    assert.equal(events[3].upstreamReason, "UNKNOWN");

    // 5) HTTP 429 mevcut RATE_LIMITED davranışını korur
    await assert.rejects(
      () =>
        makeDiagProvider(async () => ({
          ok: false,
          status: 429,
          json: async () => ({
            error: {
              code: 429,
              status: "RESOURCE_EXHAUSTED",
              details: [{ reason: "RATE_LIMIT_EXCEEDED" }]
            }
          })
        })).generateStructured(baseReq),
      (err: unknown) =>
        err instanceof GatewayError &&
        err.code === "RATE_LIMITED" &&
        err.retryable === true &&
        err.retryAfterSeconds === 30
    );
    assert.equal(events[4].httpStatus, 429);
    assert.equal(events[4].upstreamStatus, "RESOURCE_EXHAUSTED");
    assert.equal(events[4].upstreamReason, "RATE_LIMIT_EXCEEDED");
    assert.equal(events[4].providerErrorCategory, "RATE_LIMITED");

    // 6) HTTP 500 + eksik upstream status
    await assert.rejects(
      () =>
        makeDiagProvider(async () => ({
          ok: false,
          status: 500,
          json: async () => ({ error: { code: 500 } })
        })).generateStructured(baseReq),
      (err: unknown) =>
        err instanceof GatewayError &&
        err.code === "PROVIDER_UNAVAILABLE" &&
        err.retryable === true
    );
    assert.equal(events[5].httpStatus, 500);
    assert.equal(events[5].upstreamStatus, "UNKNOWN");
    assert.equal(events[5].upstreamReason, "UNKNOWN");
    assert.equal(events[5].providerErrorCategory, "PROVIDER_UNAVAILABLE");

    // 7) Malformed JSON hata gövdesi (HTTP 403) -> güvenli fallback, çökme yok
    await assert.rejects(
      () =>
        makeDiagProvider(async () => ({
          ok: false,
          status: 403,
          json: async () => {
            throw new SyntaxError("Unexpected token < in JSON");
          }
        })).generateStructured(baseReq),
      (err: unknown) => err instanceof GatewayError && err.code === "INTERNAL_ERROR"
    );
    assert.equal(events[6].httpStatus, 403);
    assert.equal(events[6].upstreamStatus, "UNKNOWN");
    assert.equal(events[6].upstreamReason, "MALFORMED_ERROR_BODY");

    // 8) Ağ hatası ve fetch sırası timeout (AbortSignal)
    await assert.rejects(
      () =>
        makeDiagProvider(async () => {
          throw new Error(`connect ECONNREFUSED https://generativelanguage.googleapis.com ${secretMarker}`);
        }).generateStructured(baseReq),
      (err: unknown) => err instanceof GatewayError && err.code === "PROVIDER_UNAVAILABLE"
    );
    assert.equal(events[7].httpStatus, null);
    assert.equal(events[7].providerErrorCategory, "NETWORK_ERROR");

    const timeoutAc = new AbortController();
    await assert.rejects(
      () =>
        makeDiagProvider(async () => {
          timeoutAc.abort();
          throw new Error("aborted");
        }).generateStructured({ ...baseReq, signal: timeoutAc.signal }),
      (err: unknown) =>
        err instanceof GatewayError &&
        err.code === "PROVIDER_TIMEOUT" &&
        err.retryable === false
    );
    assert.equal(events[8].httpStatus, null);
    assert.equal(events[8].providerErrorCategory, "PROVIDER_TIMEOUT");

    // 9) HTTP 200 ancak bozuk JSON yanıt gövdesi
    await assert.rejects(
      () =>
        makeDiagProvider(async () => ({
          ok: true,
          status: 200,
          json: async () => {
            throw new SyntaxError("bad 200 json");
          }
        })).generateStructured(baseReq),
      (err: unknown) => err instanceof GatewayError && err.code === "PROVIDER_UNAVAILABLE"
    );
    assert.equal(events[9].httpStatus, 200);
    assert.equal(events[9].upstreamReason, "MALFORMED_RESPONSE_BODY");
    assert.equal(events[9].providerErrorCategory, "MALFORMED_RESPONSE");

    // Gizlilik / sızıntı doğrulaması: hiçbir tanılama kaydında API key, URL, prompt veya belge metni yok
    const serializedAllEvents = JSON.stringify(events);
    assert.equal(serializedAllEvents.includes(secretMarker), false);
    assert.equal(serializedAllEvents.includes(docMarker), false);
    assert.equal(serializedAllEvents.includes("https://"), false);
    assert.equal(serializedAllEvents.includes("generativelanguage"), false);
    assert.equal(serializedAllEvents.includes("x-goog-api-key"), false);
    assert.equal(serializedAllEvents.includes("BELGE_METNI"), false);
  });

  it("LiveGeminiProvider 404/403 başarısızlığında AnalysisGatewayService kotayı rollback eder ve App Check zorunluluğunu korur", async () => {
    const now = 1_766_850_000_000;
    const cfg = { ...CLOSED_TEST_PRODUCTION_CONFIG };
    const store = new InMemoryReservationStore(cfg, now);
    store.aiControl = {
      aiEnabled: true,
      freeAnalysisEnabled: false,
      premiumAnalysisEnabled: false,
      maintenanceMode: false,
      maxGlobalDailyRequests: 1,
      maxGlobalDailyTokens: 20_000,
      updatedAtMs: now,
      internalTestOnly: true,
      allowedTestUids: ["uid_diag_rollback_1"],
      maxTestDailyRequests: 1
    };

    const diagEvents: ProviderDiagnosticEvent[] = [];
    let fetchCount = 0;
    const liveProvider = new LiveGeminiProvider(
      cfg,
      () => "fake_key_rollback_test",
      async () => {
        fetchCount += 1;
        return {
          ok: false,
          status: 404,
          json: async () => ({
            error: { code: 404, status: "NOT_FOUND", message: "model not found" }
          })
        };
      },
      (ev) => diagEvents.push(ev),
      () => now + 120
    );

    const service = new AnalysisGatewayService(store, liveProvider, cfg, () => now);

    // App Check olmadan çağrı provider'a ulaşmadan reddedilir
    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: "uid_diag_rollback_1", appCheckVerified: false },
          {
            operationId: "op_diag_no_appcheck_1",
            operationType: "DOCUMENT_ANALYSIS",
            text: "Sentetik test metni"
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "APP_CHECK_FAILED"
    );
    assert.equal(fetchCount, 0);

    // App Check geçerli iken 1 provider çağrısı başarısız olur -> rollback & 0 kota tüketimi
    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: "uid_diag_rollback_1", appCheckVerified: true },
          {
            operationId: "op_diag_rb_404_001",
            operationType: "DOCUMENT_ANALYSIS",
            text: "Sentetik test metni"
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "INTERNAL_ERROR"
    );
    assert.equal(fetchCount, 1);
    assert.equal(diagEvents.length, 1);
    assert.equal(diagEvents[0].httpStatus, 404);
    assert.equal(diagEvents[0].upstreamStatus, "NOT_FOUND");
    assert.equal(diagEvents[0].operationId, "op_diag_rb_404_001");

    const opDoc = store.operations.get("op_diag_rb_404_001");
    assert.equal(opDoc?.status, "FAILED");
    assert.equal(opDoc?.errorCategory, "INTERNAL_ERROR");

    const quota = await service.getQuotaStatus({ uid: "uid_diag_rollback_1", appCheckVerified: true });
    assert.equal(quota.consumedUniqueDocuments, 0);
    assert.equal(quota.remainingUniqueDocuments, 5);
    assert.equal(quota.dailyRequestCount, 0);

    const dayUsage = store.dailyUsage.get("2025-12-25") ?? Array.from(store.dailyUsage.values())[0];
    assert.equal(dayUsage?.totalRequests, 0);
    assert.equal(dayUsage?.activeReservedRequests, 0);

    // Aynı operationId tekrar gönderilirse IDEMPOTENCY_CONFLICT -> 2. provider çağrısı yok
    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: "uid_diag_rollback_1", appCheckVerified: true },
          {
            operationId: "op_diag_rb_404_001",
            operationType: "DOCUMENT_ANALYSIS",
            text: "Sentetik test metni"
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "IDEMPOTENCY_CONFLICT"
    );
    assert.equal(fetchCount, 1);
  });
});

describe("9. Kontrollü Sunucu Test Hesabı İzolasyonu ve Atomik Günlük Limit Testleri (GATE 10)", () => {
  it("internalTestOnly=true iken yalnızca sunucu doğrulamalı test UID geçer, genel kullanıcılar 0 AI çağrısıyla engellenir ve test hesabı FREE kalır", async () => {
    const now = 1_766_750_000_000;
    const cfg = { ...CLOSED_TEST_PRODUCTION_CONFIG };
    const store = new InMemoryReservationStore(cfg, now);
    store.aiControl = {
      aiEnabled: true,
      freeAnalysisEnabled: false,
      premiumAnalysisEnabled: false,
      maintenanceMode: false,
      maxGlobalDailyRequests: 1,
      maxGlobalDailyTokens: 10_000,
      updatedAtMs: now,
      internalTestOnly: true,
      allowedTestUids: ["uid_internal_tester_1"],
      maxTestDailyRequests: 1
    };

    const provider = new MockGeminiProvider("SUCCESS");
    const service = new AnalysisGatewayService(store, provider, cfg, () => now);

    // 1. Genel kullanıcı kota durumunda aiEnabled=false görür ve analiz isteği KILL_SWITCH_ACTIVE ile reddedilir
    const regularQuota = await service.getQuotaStatus({ uid: "uid_real_user_1", appCheckVerified: true });
    assert.equal(regularQuota.aiEnabled, false);
    assert.equal(regularQuota.planTier, "FREE");

    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: "uid_real_user_1", appCheckVerified: true },
          {
            operationId: "op_iso_regular_01",
            operationType: "DOCUMENT_ANALYSIS",
            text: "Genel kullanıcı belgesi"
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "KILL_SWITCH_ACTIVE"
    );
    assert.equal(provider.callCount, 0);

    // 2. freeAnalysisEnabled yanlışlıkla true olsa bile internalTestOnly=true iken genel kullanıcı hâlâ engellenir
    store.aiControl = { ...(store.aiControl as Record<string, unknown>), freeAnalysisEnabled: true };
    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: "uid_real_user_2", appCheckVerified: true },
          {
            operationId: "op_iso_regular_02",
            operationType: "DOCUMENT_ANALYSIS",
            text: "Genel kullanıcı belgesi 2"
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "KILL_SWITCH_ACTIVE"
    );
    assert.equal(provider.callCount, 0);

    // 3. Sunucu doğrulamalı test UID aiEnabled=true görür, tek analizi FREE planla tamamlar
    store.aiControl = { ...(store.aiControl as Record<string, unknown>), freeAnalysisEnabled: false };
    const testerQuota = await service.getQuotaStatus({ uid: "uid_internal_tester_1", appCheckVerified: true });
    assert.equal(testerQuota.aiEnabled, true);
    assert.equal(testerQuota.planTier, "FREE");
    assert.equal(testerQuota.dailyRequestLimit, 1);

    const okRes = await service.analyzeDocument(
      { uid: "uid_internal_tester_1", appCheckVerified: true },
      {
        operationId: "op_iso_tester_001",
        operationType: "DOCUMENT_ANALYSIS",
        text: "Sentetik test belgesi içeriği"
      }
    );
    assert.equal(okRes.status, "COMPLETED");
    assert.equal(okRes.quotaSnapshot.planTier, "FREE");
    assert.equal(provider.callCount, 1);

    // 4. Aynı operationId tekrarı idempotent olarak döner (2. AI çağrısı yok!)
    const idempRes = await service.analyzeDocument(
      { uid: "uid_internal_tester_1", appCheckVerified: true },
      {
        operationId: "op_iso_tester_001",
        operationType: "DOCUMENT_ANALYSIS",
        text: "Sentetik test belgesi içeriği"
      }
    );
    assert.equal(idempRes.reusedExistingResult, true);
    assert.equal(provider.callCount, 1);

    // 5. Yeni operationId ile 2. analiz maxTestDailyRequests=1 sınırıyla reddedilir (0 ekstra AI çağrısı)
    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: "uid_internal_tester_1", appCheckVerified: true },
          {
            operationId: "op_iso_tester_002",
            operationType: "DOCUMENT_ANALYSIS",
            text: "İkinci sentetik test belgesi"
          }
        ),
      (err: unknown) => err instanceof GatewayError && err.code === "GLOBAL_LIMIT_EXCEEDED"
    );
    assert.equal(provider.callCount, 1);
  });

  it("İstemcinin gönderdiği test kimliği / spoofing alanları reddedilir ve bozuk test konfigürasyonu fail-closed davranır", async () => {
    const cfg = CLOSED_TEST_PRODUCTION_CONFIG;
    for (const spoofKey of [
      "uid",
      "testAccount",
      "isTestUser",
      "isTestAccount",
      "internalTest",
      "internalTestOnly",
      "allowedTestUids",
      "bypassKillSwitch"
    ]) {
      const payload: Record<string, unknown> = {
        operationId: "op_spoof_test_1234",
        operationType: "DOCUMENT_ANALYSIS",
        text: "Test metni",
        [spoofKey]: true
      };
      assert.throws(
        () => validateAnalysisRequest("uid_attacker", payload as unknown as AnalysisRequestPayload, cfg),
        (err: unknown) => err instanceof GatewayError && err.code === "INVALID_REQUEST"
      );
    }

    // Bozuk allowedTestUids veya geçersiz internalTestOnly tipleri -> fail-closed (0 AI çağrısı)
    const now = 1_766_750_000_000;
    const store = new InMemoryReservationStore(cfg, now);
    const provider = new MockGeminiProvider("SUCCESS");
    const service = new AnalysisGatewayService(store, provider, cfg, () => now);

    const badConfigs = [
      {
        aiEnabled: true,
        freeAnalysisEnabled: true,
        premiumAnalysisEnabled: false,
        maintenanceMode: false,
        maxGlobalDailyRequests: 10,
        maxGlobalDailyTokens: 50_000,
        internalTestOnly: "true",
        allowedTestUids: ["uid_internal_tester_1"]
      },
      {
        aiEnabled: true,
        freeAnalysisEnabled: false,
        premiumAnalysisEnabled: false,
        maintenanceMode: false,
        maxGlobalDailyRequests: 10,
        maxGlobalDailyTokens: 50_000,
        internalTestOnly: true,
        allowedTestUids: [12345]
      },
      {
        aiEnabled: true,
        freeAnalysisEnabled: false,
        premiumAnalysisEnabled: false,
        maintenanceMode: false,
        maxGlobalDailyRequests: 10,
        maxGlobalDailyTokens: 50_000,
        internalTestOnly: true,
        allowedTestUids: ["uid_internal_tester_1"],
        maxTestDailyRequests: -1
      },
      {
        aiEnabled: true,
        freeAnalysisEnabled: false,
        premiumAnalysisEnabled: false,
        maintenanceMode: false,
        maxGlobalDailyRequests: 10,
        maxGlobalDailyTokens: 50_000,
        internalTestOnly: true,
        allowedTestUids: []
      }
    ];

    for (let i = 0; i < badConfigs.length; i++) {
      store.aiControl = badConfigs[i];
      await assert.rejects(
        () =>
          service.analyzeDocument(
            { uid: "uid_internal_tester_1", appCheckVerified: true },
            {
              operationId: `op_bad_iso_cfg_0${i}`,
              operationType: "DOCUMENT_ANALYSIS",
              text: "Fail closed doğrulama metni"
            }
          ),
        (err: unknown) => err instanceof GatewayError && err.code === "KILL_SWITCH_ACTIVE"
      );
    }
    assert.equal(provider.callCount, 0);
  });

  it("İki farklı test UID eşzamanlı yarıştığında maxTestDailyRequests=1 sınırı atomik rezervasyonla aşılmaz", async () => {
    const now = 1_766_750_000_000;
    const cfg = { ...CLOSED_TEST_PRODUCTION_CONFIG };
    const store = new InMemoryReservationStore(cfg, now);
    store.aiControl = {
      aiEnabled: true,
      freeAnalysisEnabled: false,
      premiumAnalysisEnabled: false,
      maintenanceMode: false,
      maxGlobalDailyRequests: 1,
      maxGlobalDailyTokens: 10_000,
      updatedAtMs: now,
      internalTestOnly: true,
      allowedTestUids: ["uid_tester_a", "uid_tester_b"],
      maxTestDailyRequests: 1
    };

    const slowProvider = new MockGeminiProvider("SUCCESS", 40);
    const service = new AnalysisGatewayService(store, slowProvider, cfg, () => now);

    const [r1, r2] = await Promise.allSettled([
      service.analyzeDocument(
        { uid: "uid_tester_a", appCheckVerified: true },
        {
          operationId: "op_race_iso_a0001",
          operationType: "DOCUMENT_ANALYSIS",
          text: "Eşzamanlı test belgesi A"
        }
      ),
      service.analyzeDocument(
        { uid: "uid_tester_b", appCheckVerified: true },
        {
          operationId: "op_race_iso_b0001",
          operationType: "DOCUMENT_ANALYSIS",
          text: "Eşzamanlı test belgesi B"
        }
      )
    ]);

    const fulfilled = [r1, r2].filter((r) => r.status === "fulfilled");
    const rejected = [r1, r2].filter((r) => r.status === "rejected");
    assert.equal(fulfilled.length, 1);
    assert.equal(rejected.length, 1);
    assert.equal(slowProvider.callCount, 1);
  });
});

describe("10. Server-Only Gateway Tek Yetkili Yol ve Fallback Engeli Testleri (GATE 11)", () => {
  it("functions/src/index.ts yalnızca izinli gateway callable fonksiyonlarını dışa aktarır ve sırrı yalnız analyzeDocumentGateway'e bağlar", async () => {
    const fs = await import("node:fs");
    const path = await import("node:path");
    const indexSource = fs.readFileSync(
      path.resolve(process.cwd(), "src", "index.ts"),
      "utf8"
    );
    const exportedFunctions = Array.from(
      indexSource.matchAll(/export\s+const\s+([A-Za-z0-9_]+)\s*=\s*onCall\s*\(/g),
      (m) => m[1]
    ).sort();
    assert.deepEqual(exportedFunctions, [
      "analyzeDocumentGateway",
      "consumeDocumentFeatureGateway",
      "deleteAccountGateway",
      "getQuotaStatusGateway",
      "registerDocumentScanGateway",
      "verifyGooglePlayPurchaseGateway"
    ]);
    // En az yetki: yalnızca analyzeDocumentGateway ANALYZE_CALLABLE_OPTIONS (GEMINI_API_KEY secret) kullanır
    const secretBoundCalls = Array.from(
      indexSource.matchAll(/export\s+const\s+([A-Za-z0-9_]+)\s*=\s*onCall\s*\(\s*ANALYZE_CALLABLE_OPTIONS/g),
      (m) => m[1]
    );
    assert.deepEqual(secretBoundCalls, ["analyzeDocumentGateway"]);
    const pubSubExports = Array.from(
      indexSource.matchAll(/export\s+const\s+([A-Za-z0-9_]+)\s*=\s*onMessagePublished\s*\(/g),
      (m) => m[1]
    ).sort();
    assert.deepEqual(pubSubExports, ["handlePlayRtdnPubSub"]);
    const authDeleteExports = Array.from(
      indexSource.matchAll(/export\s+const\s+([A-Za-z0-9_]+)\s*=\s*functionsV1[\s\S]*?\.auth\.user\(\)\s*\.onDelete/g),
      (m) => m[1]
    ).sort();
    assert.deepEqual(authDeleteExports, ["onAuthUserDeletedCleanup"]);
    assert.equal(indexSource.includes("firebase-ai"), false);
    assert.equal(indexSource.includes("LEGACY_CLIENT"), false);
  });

  it("Üretimde sağlayıcı fabrikası secret eksikliğinde veya hata durumunda asla alternatif/mock sağlayıcıya geri düşmez", async () => {
    const { createSafeServerProvider, resolveServerProviderMode } = await import(
      "../src/providers/providerFactory"
    );
    const { DisabledLiveGeminiProvider } = await import("../src/providers/aiProvider");

    // Production projectId + emulator=false -> secret yoksa DISABLED (MockGeminiProvider ASLA dönmez)
    assert.equal(
      resolveServerProviderMode({
        config: CLOSED_TEST_PRODUCTION_CONFIG,
        projectId: "anla-f9e70",
        isEmulator: false,
        liveGeminiEnvFlag: "true",
        hasConfiguredSecret: false,
        apiKeyProvider: () => undefined
      }),
      "DISABLED"
    );

    // Production projectId + emulator=true sahte bayrağı -> demo-* olmadığı için yine DISABLED (MockGeminiProvider ASLA dönmez)
    assert.equal(
      resolveServerProviderMode({
        config: CLOSED_TEST_PRODUCTION_CONFIG,
        projectId: "anla-f9e70",
        isEmulator: true,
        liveGeminiEnvFlag: "false",
        hasConfiguredSecret: false,
        apiKeyProvider: () => undefined
      }),
      "DISABLED"
    );

    const provider = createSafeServerProvider({
      config: CLOSED_TEST_PRODUCTION_CONFIG,
      projectId: "anla-f9e70",
      isEmulator: true,
      liveGeminiEnvFlag: "false",
      hasConfiguredSecret: false,
      apiKeyProvider: () => undefined
    });
    assert.ok(provider instanceof DisabledLiveGeminiProvider);
    await assert.rejects(
      () => provider.generateStructured(),
      (err: unknown) => err instanceof GatewayError && err.code === "KILL_SWITCH_ACTIVE"
    );
  });
});
