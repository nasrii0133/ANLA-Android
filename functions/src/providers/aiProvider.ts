import { CostGuardConfig } from "../config/costGuardConfig";
import { GatewayError } from "../errors/gatewayErrors";
import {
  AnalysisOperationType,
  GatewayErrorCode,
  PlanTier,
  TokenUsageMetadata
} from "../shared/types";

export interface ProviderGenerationRequest {
  readonly operationId: string;
  readonly operationType: AnalysisOperationType;
  readonly text: string;
  readonly secondaryText?: string;
  readonly question?: string;
  readonly model: string;
  readonly maxOutputTokens: number;
  readonly thinkingBudgetTokens: number;
  readonly effectivePlan?: PlanTier;
  readonly pageCount?: number | null;
  readonly chunkIndex?: number;
  readonly totalChunks?: number;
  readonly isFinalSynthesis?: boolean;
  readonly signal?: AbortSignal;
}

export interface ProviderGenerationResult {
  readonly provider: string;
  readonly model: string;
  readonly structuredJson: string;
  readonly usage: TokenUsageMetadata | null;
}

export interface ServerAiProvider {
  readonly providerName: string;
  generateStructured(request: ProviderGenerationRequest): Promise<ProviderGenerationResult>;
}

export type MockProviderBehavior =
  | "SUCCESS"
  | "SUCCESS_LONG"
  | "EMPTY_RESPONSE"
  | "INVALID_JSON"
  | "MISSING_SCHEMA"
  | "TIMEOUT"
  | "UNAVAILABLE"
  | "RATE_LIMITED"
  | "INTERNAL_ERROR"
  | "SAFETY_BLOCKED"
  | "MISSING_USAGE_METADATA"
  | "HIGHER_ACTUAL_USAGE";

/**
 * Sıfır maliyetli, ağ çağrısı yapmayan deterministik yerel sahte sağlayıcı.
 * Birim testleri, yük/yarış testleri ve yerel Firebase Emulator akışları için tasarlanmıştır.
 */
export class MockGeminiProvider implements ServerAiProvider {
  public readonly providerName = "MOCK_GEMINI_EMULATOR";
  public callCount = 0;
  public readonly calledOperationIds: string[] = [];
  private behaviorQueue: MockProviderBehavior[] = [];
  private delayQueue: number[] = [];

  constructor(
    public simulatedBehavior: MockProviderBehavior = "SUCCESS",
    public simulatedDelayMs = 0,
    private readonly onBeforeResolve?: () => void
  ) {}

  enqueueBehavior(behavior: MockProviderBehavior, delayMs = 0): void {
    this.behaviorQueue.push(behavior);
    this.delayQueue.push(delayMs);
  }

  async generateStructured(
    request: ProviderGenerationRequest
  ): Promise<ProviderGenerationResult> {
    this.callCount += 1;
    this.calledOperationIds.push(request.operationId);

    const behavior = this.behaviorQueue.shift() ?? this.simulatedBehavior;
    const delayMs = this.delayQueue.shift() ?? this.simulatedDelayMs;

    if (request.signal?.aborted) {
      throw new GatewayError({
        code: "INTERNAL_ERROR",
        userMessage: "İşlem kullanıcı tarafından iptal edildi."
      });
    }

    if (delayMs > 0) {
      await waitWithAbort(delayMs, request.signal);
    }

    if (this.onBeforeResolve) {
      this.onBeforeResolve();
    }

    if (request.signal?.aborted) {
      throw new GatewayError({
        code: "INTERNAL_ERROR",
        userMessage: "İşlem kullanıcı tarafından iptal edildi."
      });
    }

    switch (behavior) {
      case "TIMEOUT":
        throw new GatewayError({
          code: "PROVIDER_TIMEOUT",
          userMessage: "Yapay zekâ servisi zaman aşımına uğradı. Lütfen tekrar deneyin.",
          retryable: false
        });
      case "UNAVAILABLE":
        throw new GatewayError({
          code: "PROVIDER_UNAVAILABLE",
          userMessage: "Yapay zekâ servisi geçici olarak yanıt veremiyor.",
          retryable: true
        });
      case "RATE_LIMITED":
        throw new GatewayError({
          code: "RATE_LIMITED",
          userMessage: "Yapay zekâ servisi yoğunluk sınırına ulaştı. Lütfen kısa süre sonra tekrar deneyin.",
          retryable: true,
          retryAfterSeconds: 30
        });
      case "INTERNAL_ERROR":
        throw new GatewayError({
          code: "INTERNAL_ERROR",
          userMessage: "Yapay zekâ sağlayıcısında iç hata oluştu.",
          retryable: false
        });
      case "SAFETY_BLOCKED":
        throw new GatewayError({
          code: "SAFETY_BLOCKED",
          userMessage: "Belge içeriği güvenlik politikaları nedeniyle analiz edilemedi.",
          retryable: false
        });
      case "EMPTY_RESPONSE":
        return {
          provider: this.providerName,
          model: request.model,
          structuredJson: "",
          usage: {
            promptTokenCount: 200,
            candidatesTokenCount: 0,
            thoughtsTokenCount: 0,
            totalTokenCount: 200
          }
        };
      case "INVALID_JSON":
        return {
          provider: this.providerName,
          model: request.model,
          structuredJson: "{bozuk_json_cevabi",
          usage: {
            promptTokenCount: 250,
            candidatesTokenCount: 20,
            thoughtsTokenCount: 0,
            totalTokenCount: 270
          }
        };
      case "MISSING_SCHEMA":
        return {
          provider: this.providerName,
          model: request.model,
          structuredJson: JSON.stringify({ unexpectedField: "eksik_sema" }),
          usage: {
            promptTokenCount: 250,
            candidatesTokenCount: 30,
            thoughtsTokenCount: 0,
            totalTokenCount: 280
          }
        };
      case "SUCCESS":
      case "SUCCESS_LONG":
      case "MISSING_USAGE_METADATA":
      case "HIGHER_ACTUAL_USAGE":
        break;
    }

    const basePromptTokens = Math.max(120, Math.ceil(request.text.length / 3.3) + 450);
    const promptTokens =
      behavior === "HIGHER_ACTUAL_USAGE" ? basePromptTokens * 2 : basePromptTokens;
    const outputTokens =
      behavior === "SUCCESS_LONG" ? 1400 : behavior === "HIGHER_ACTUAL_USAGE" ? 900 : 240;
    const thinkingTokens = 0;

    let payload: Record<string, unknown>;
    switch (request.operationType) {
      case "DOCUMENT_ANALYSIS":
        payload = {
          documentType: "Yerel Test Belgesi",
          detectedLanguage: "Türkçe",
          summary:
            behavior === "SUCCESS_LONG"
              ? "Uzun belge için yerel mock sağlayıcı tarafından üretilmiş kapsamlı sade Türkçe analiz özeti. ".repeat(
                  6
                ).trim()
              : "Bu sonuç yerel emülatör/mock sağlayıcı tarafından sıfır maliyetle üretildi.",
          keyPoints: [
            "Gerçek Gemini API çağrısı yapılmadı.",
            "Sunucu kota ve idempotency doğrulaması başarılı."
          ],
          difficultTerms: []
        };
        break;
      case "DOCUMENT_RAG":
        payload = {
          foundInDocument: true,
          answer: "Mock RAG yanıtı: Belge içeriği yerel test sağlayıcısı tarafından işlendi.",
          citedSections: ["Bölüm 1"],
          generalInfoNote: ""
        };
        break;
      case "DOCUMENT_COMPARE":
        payload = {
          generalSummary: "Mock karşılaştırma özeti: İki test belgesi yerel sağlayıcı ile karşılaştırıldı.",
          commonPoints: ["Her iki belge de Türkçe test metni içermektedir."],
          differences: ["İkinci belge ek test satırları içerir."],
          changedDates: [],
          changedAmounts: [],
          differentObligations: [],
          attentionPoints: []
        };
        break;
    }

    const usage: TokenUsageMetadata | null =
      behavior === "MISSING_USAGE_METADATA"
        ? null
        : {
            promptTokenCount: promptTokens,
            candidatesTokenCount: outputTokens,
            thoughtsTokenCount: thinkingTokens,
            totalTokenCount: promptTokens + outputTokens + thinkingTokens
          };

    return {
      provider: this.providerName,
      model: request.model,
      structuredJson: JSON.stringify(payload),
      usage
    };
  }
}

function waitWithAbort(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      if (signal) signal.removeEventListener("abort", onAbort);
      resolve();
    }, ms);

    const onAbort = (): void => {
      clearTimeout(timer);
      reject(
        new GatewayError({
          code: "INTERNAL_ERROR",
          userMessage: "İşlem kullanıcı tarafından iptal edildi."
        })
      );
    };

    if (signal) {
      if (signal.aborted) {
        onAbort();
      } else {
        signal.addEventListener("abort", onAbort, { once: true });
      }
    }
  });
}

/**
 * Faz 5.5+ canlı @google/genai entegrasyonu için korumalı yer tutucu.
 * Faz 5.4 kapsamında kullanıcı onayı olmadan canlı ücretli Gemini çağrısını kesinlikle engeller.
 */
export class DisabledLiveGeminiProvider implements ServerAiProvider {
  public readonly providerName = "LIVE_GEMINI_DISABLED_PHASE_5_4";

  constructor(private readonly config: CostGuardConfig) {}

  async generateStructured(): Promise<ProviderGenerationResult> {
    const code: GatewayErrorCode = "KILL_SWITCH_ACTIVE";
    throw new GatewayError({
      code,
      userMessage: `Canlı sunucu Gemini sağlayıcısı (${this.config.economicModel}) Faz 5.4'te devre dışıdır; Blaze ve maliyet onayı sonrası etkinleştirilecektir.`
    });
  }
}
