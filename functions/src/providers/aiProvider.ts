import { CostGuardConfig } from "../config/costGuardConfig";
import { GatewayError } from "../errors/gatewayErrors";
import {
  AnalysisOperationType,
  GatewayErrorCode,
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
}

export interface ProviderGenerationResult {
  readonly provider: string;
  readonly model: string;
  readonly structuredJson: string;
  readonly usage: TokenUsageMetadata;
}

export interface ServerAiProvider {
  readonly providerName: string;
  generateStructured(request: ProviderGenerationRequest): Promise<ProviderGenerationResult>;
}

/**
 * Sıfır maliyetli, ağ çağrısı yapmayan deterministik yerel sahte sağlayıcı.
 * Birim testleri ve yerel Firebase Emulator akışları için tasarlanmıştır.
 */
export class MockGeminiProvider implements ServerAiProvider {
  public readonly providerName = "MOCK_GEMINI_EMULATOR";
  public callCount = 0;

  constructor(
    private readonly simulatedBehavior:
      | "SUCCESS"
      | "TIMEOUT"
      | "UNAVAILABLE"
      | "SAFETY_BLOCKED" = "SUCCESS",
    private readonly simulatedDelayMs = 0
  ) {}

  async generateStructured(
    request: ProviderGenerationRequest
  ): Promise<ProviderGenerationResult> {
    this.callCount += 1;

    if (this.simulatedDelayMs > 0) {
      await new Promise((resolve) => setTimeout(resolve, this.simulatedDelayMs));
    }

    if (this.simulatedBehavior === "TIMEOUT") {
      throw new GatewayError({
        code: "PROVIDER_TIMEOUT",
        userMessage: "Yapay zekâ servisi zaman aşımına uğradı. Lütfen tekrar deneyin.",
        retryable: false
      });
    }

    if (this.simulatedBehavior === "UNAVAILABLE") {
      throw new GatewayError({
        code: "PROVIDER_UNAVAILABLE",
        userMessage: "Yapay zekâ servisi geçici olarak yanıt veremiyor.",
        retryable: true
      });
    }

    if (this.simulatedBehavior === "SAFETY_BLOCKED") {
      throw new GatewayError({
        code: "SAFETY_BLOCKED",
        userMessage: "Belge içeriği güvenlik politikaları nedeniyle analiz edilemedi.",
        retryable: false
      });
    }

    const promptTokens = Math.max(120, Math.ceil(request.text.length / 3.3) + 450);
    const outputTokens = 240;
    const thinkingTokens = 0;

    let payload: Record<string, unknown>;
    switch (request.operationType) {
      case "DOCUMENT_ANALYSIS":
        payload = {
          documentType: "Yerel Test Belgesi",
          detectedLanguage: "Türkçe",
          summary: "Bu sonuç yerel emülatör/mock sağlayıcı tarafından sıfır maliyetle üretildi.",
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

    return {
      provider: this.providerName,
      model: request.model,
      structuredJson: JSON.stringify(payload),
      usage: {
        promptTokenCount: promptTokens,
        candidatesTokenCount: outputTokens,
        thoughtsTokenCount: thinkingTokens,
        totalTokenCount: promptTokens + outputTokens + thinkingTokens
      }
    };
  }
}

/**
 * Faz 5.4+ canlı @google/genai entegrasyonu için korumalı yer tutucu.
 * Faz 5.3 kapsamında kullanıcı onayı olmadan canlı ücretli Gemini çağrısını kesinlikle engeller.
 */
export class DisabledLiveGeminiProvider implements ServerAiProvider {
  public readonly providerName = "LIVE_GEMINI_DISABLED_PHASE_5_3";

  constructor(private readonly config: CostGuardConfig) {}

  async generateStructured(): Promise<ProviderGenerationResult> {
    const code: GatewayErrorCode = "KILL_SWITCH_ACTIVE";
    throw new GatewayError({
      code,
      userMessage: `Canlı sunucu Gemini sağlayıcısı (${this.config.economicModel}) Faz 5.3'te devre dışıdır; Blaze ve maliyet onayı sonrası etkinleştirilecektir.`
    });
  }
}
