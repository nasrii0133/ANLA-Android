import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { CLOSED_TEST_PRODUCTION_CONFIG, DEFAULT_COST_GUARD_CONFIG } from "../src/config/costGuardConfig";
import { GatewayError } from "../src/errors/gatewayErrors";
import { AnalysisGatewayService } from "../src/gateway/analysisGatewayService";
import { InMemoryReservationStore } from "../src/operations/reservationService";
import { ProviderGenerationRequest, ServerAiProvider } from "../src/providers/aiProvider";
import { FetchLike, LiveGeminiProvider } from "../src/providers/liveGeminiProvider";
import { sanitizeTextForAiProvider } from "../src/security/privacyShield";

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
});
