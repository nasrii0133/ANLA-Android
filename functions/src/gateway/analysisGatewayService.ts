import { CostGuardConfig } from "../config/costGuardConfig";
import { estimateInputTokens } from "../cost/tokenBudget";
import { GatewayError } from "../errors/gatewayErrors";
import { ReservationStore } from "../operations/reservationService";
import { ProviderGenerationResult, ServerAiProvider } from "../providers/aiProvider";
import { ResolvedIdentityKeys } from "../security/identityFingerprint";
import { sanitizeTextForAiProvider } from "../security/privacyShield";
import {
  AnalysisOperationType,
  AnalysisRequestPayload,
  AnalysisResponsePayload,
  ConsumeDocumentFeaturePayload,
  ConsumeDocumentFeatureResponse,
  QuotaSnapshotResponse,
  RegisterDocumentScanPayload,
  RegisterDocumentScanResponse,
  TokenUsageMetadata
} from "../shared/types";
import {
  validateAnalysisRequest,
  validateConsumeDocumentFeatureRequest,
  validateRegisterDocumentScanRequest
} from "../validation/requestValidator";

export interface GatewayAuthContext {
  readonly uid: string;
  readonly appCheckVerified: boolean;
  readonly identityKeys?: ResolvedIdentityKeys;
}

export interface AnalyzeExecutionOptions {
  readonly signal?: AbortSignal;
}

const REQUIRED_JSON_KEYS: Record<AnalysisOperationType, readonly string[]> = {
  DOCUMENT_ANALYSIS: ["summary"],
  DOCUMENT_RAG: ["answer"],
  DOCUMENT_COMPARE: ["generalSummary"]
};

export class AnalysisGatewayService {
  constructor(
    private readonly store: ReservationStore,
    private readonly provider: ServerAiProvider,
    private readonly config: CostGuardConfig,
    private readonly clock: () => number = () => Date.now()
  ) {}

  async getQuotaStatus(auth: GatewayAuthContext): Promise<QuotaSnapshotResponse> {
    this.assertSecurityContext(auth);
    const nowMs = this.clock();
    await this.store.recoverExpiredReservations(auth.uid, nowMs, auth.identityKeys);
    return this.store.getQuotaSnapshot(auth.uid, nowMs, auth.identityKeys);
  }

  async registerDocumentScan(
    auth: GatewayAuthContext,
    payload: RegisterDocumentScanPayload
  ): Promise<RegisterDocumentScanResponse> {
    this.assertSecurityContext(auth);
    const nowMs = this.clock();
    const validated = validateRegisterDocumentScanRequest(auth.uid, payload);
    return this.store.registerDocumentScanAtomically({
      uid: auth.uid,
      identityKeys: auth.identityKeys,
      operationId: validated.operationId,
      requestFingerprint: validated.requestFingerprint,
      documentFingerprint: validated.documentFingerprint,
      sourceFileHash: validated.sourceFileHash,
      extractionFeature: validated.extractionFeature,
      nowMs
    });
  }

  async consumeDocumentFeature(
    auth: GatewayAuthContext,
    payload: ConsumeDocumentFeaturePayload
  ): Promise<ConsumeDocumentFeatureResponse> {
    this.assertSecurityContext(auth);
    const nowMs = this.clock();
    const validated = validateConsumeDocumentFeatureRequest(auth.uid, payload);
    return this.store.consumeDocumentFeatureAtomically({
      uid: auth.uid,
      identityKeys: auth.identityKeys,
      operationId: validated.operationId,
      requestFingerprint: validated.requestFingerprint,
      documentFingerprint: validated.documentFingerprint,
      featureKey: validated.featureKey,
      nowMs
    });
  }

  async analyzeDocument(
    auth: GatewayAuthContext,
    payload: AnalysisRequestPayload,
    options?: AnalyzeExecutionOptions
  ): Promise<AnalysisResponsePayload> {
    this.assertSecurityContext(auth);
    const nowMs = this.clock();

    // 1. İstek doğrulama + sunucu tarafı SHA-256 parmak izi hesaplama
    const validated = validateAnalysisRequest(auth.uid, payload, this.config);
    const estimatedInputTokens = estimateInputTokens(
      validated.operationType,
      validated.totalInputChars
    );

    // 2. Süresi dolmuş eski rezervasyonları kurtar ve atomik rezervasyon oluştur
    await this.store.recoverExpiredReservations(auth.uid, nowMs, auth.identityKeys);
    const reservation = await this.store.reserveAtomically({
      uid: auth.uid,
      identityKeys: auth.identityKeys,
      operationId: validated.operationId,
      operationType: validated.operationType,
      requestFingerprint: validated.requestFingerprint,
      documentFingerprint: validated.serverDocumentFingerprint,
      secondaryDocumentFingerprint: validated.secondaryServerDocumentFingerprint,
      comparisonPairFingerprint: validated.comparisonPairFingerprint,
      clientReportedHash: validated.clientReportedHash,
      secondaryClientReportedHash: validated.secondaryClientReportedHash,
      isIntermediateChunk: validated.isIntermediateChunk,
      estimatedInputTokens,
      providerName: this.provider.providerName,
      modelName: this.config.economicModel,
      nowMs
    });

    // Idempotent tekrar: daha önce tamamlanmış işlem için ikinci Gemini çağrısı yapılmaz
    if (reservation.kind === "ALREADY_COMPLETED") {
      return {
        operationId: reservation.operation.operationId,
        status: "COMPLETED",
        provider: reservation.operation.provider,
        model: reservation.operation.model,
        documentFingerprint: reservation.operation.documentFingerprint,
        reusedExistingResult: true,
        structuredJson: JSON.stringify({
          notice: "Bu işlem kimliği daha önce tamamlandığı için ikinci yapay zekâ çağrısı oluşturulmadı."
        }),
        usage: {
          promptTokenCount: reservation.operation.actualInputTokens ?? 0,
          candidatesTokenCount: reservation.operation.actualOutputTokens ?? 0,
          thoughtsTokenCount: reservation.operation.thinkingTokens ?? 0,
          totalTokenCount:
            (reservation.operation.actualInputTokens ?? 0) +
            (reservation.operation.actualOutputTokens ?? 0) +
            (reservation.operation.thinkingTokens ?? 0)
        },
        quotaSnapshot: reservation.quotaSnapshot
      };
    }

    // 3. Transaction DIŞINDA Privacy Shield savunma katmanı + AI sağlayıcı çağrısı (timeout + iptal destekli)
    const sanitizedText = sanitizeTextForAiProvider(validated.normalizedText).sanitizedText;
    const sanitizedSecondaryText = validated.normalizedSecondaryText
      ? sanitizeTextForAiProvider(validated.normalizedSecondaryText).sanitizedText
      : undefined;
    const sanitizedQuestion = validated.normalizedQuestion
      ? sanitizeTextForAiProvider(validated.normalizedQuestion).sanitizedText
      : undefined;

    try {
      const aiResult = await this.runProviderWithTimeout(
        {
          operationId: validated.operationId,
          operationType: validated.operationType,
          text: sanitizedText,
          secondaryText: sanitizedSecondaryText,
          question: sanitizedQuestion,
          model: this.config.economicModel,
          maxOutputTokens: this.config.maxOutputTokens,
          thinkingBudgetTokens: this.config.thinkingBudgetTokens,
          signal: options?.signal
        },
        this.config.providerTimeoutMs
      );

      // Sağlayıcı çıktısı boş veya bozuk JSON ise belge hakkı tüketilmez
      this.validateStructuredJsonOutput(validated.operationType, aiResult.structuredJson);

      // usageMetadata eksikse muhafazakâr tahmin kullanılarak token takibi korunur
      const effectiveUsage = this.reconcileUsageMetadata(
        aiResult.usage,
        estimatedInputTokens,
        aiResult.structuredJson.length
      );

      // 4. Atomik commit: benzersiz belge hakkı (gerekirse) + token/istek sayaçları güncellenir
      const updatedQuota = await this.store.commitCompleted({
        uid: auth.uid,
        identityKeys: auth.identityKeys,
        operationId: validated.operationId,
        usage: effectiveUsage,
        provider: aiResult.provider,
        model: aiResult.model,
        nowMs: this.clock()
      });

      return {
        operationId: validated.operationId,
        status: "COMPLETED",
        provider: aiResult.provider,
        model: aiResult.model,
        documentFingerprint: validated.serverDocumentFingerprint,
        reusedExistingResult: false,
        structuredJson: aiResult.structuredJson,
        usage: effectiveUsage,
        quotaSnapshot: updatedQuota
      };
    } catch (err) {
      const isCancelled = Boolean(options?.signal?.aborted);
      const gatewayErr =
        err instanceof GatewayError
          ? err
          : new GatewayError({
              code: "INTERNAL_ERROR",
              userMessage: "Belge analizi sırasında beklenmeyen bir sunucu hatası oluştu."
            });

      // Başarısız veya iptal edilen işlemde benzersiz belge hakkı tüketilmez ve kilit serbest bırakılır
      await this.store.releaseFailedOrCancelled({
        uid: auth.uid,
        identityKeys: auth.identityKeys,
        operationId: validated.operationId,
        status: isCancelled ? "CANCELLED" : "FAILED",
        errorCategory: gatewayErr.code,
        nowMs: this.clock()
      });

      throw gatewayErr;
    }
  }

  private async runProviderWithTimeout(
    req: Parameters<ServerAiProvider["generateStructured"]>[0],
    timeoutMs: number
  ): Promise<ProviderGenerationResult> {
    let timer: ReturnType<typeof setTimeout> | undefined;
    const timeoutPromise = new Promise<never>((_, reject) => {
      timer = setTimeout(() => {
        reject(
          new GatewayError({
            code: "PROVIDER_TIMEOUT",
            userMessage: "Yapay zekâ yanıt süresi aşıldı. Lütfen tekrar deneyin.",
            retryable: false
          })
        );
      }, timeoutMs);
    });

    try {
      return await Promise.race([this.provider.generateStructured(req), timeoutPromise]);
    } finally {
      if (timer !== undefined) clearTimeout(timer);
    }
  }

  private validateStructuredJsonOutput(
    operationType: AnalysisOperationType,
    rawJson: string
  ): void {
    const trimmed = (rawJson ?? "").trim();
    if (!trimmed) {
      throw new GatewayError({
        code: "PROVIDER_UNAVAILABLE",
        userMessage: "Yapay zekâ servisinden boş yanıt alındı. Lütfen tekrar deneyin.",
        retryable: true
      });
    }

    let parsed: unknown;
    try {
      parsed = JSON.parse(trimmed);
    } catch {
      throw new GatewayError({
        code: "PROVIDER_UNAVAILABLE",
        userMessage: "Yapay zekâ yanıtı geçerli JSON biçiminde değil. Lütfen tekrar deneyin.",
        retryable: false
      });
    }

    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
      throw new GatewayError({
        code: "PROVIDER_UNAVAILABLE",
        userMessage: "Yapay zekâ yanıt şeması beklenen biçimde değil.",
        retryable: false
      });
    }

    const record = parsed as Record<string, unknown>;
    const requiredKeys = REQUIRED_JSON_KEYS[operationType];
    for (const key of requiredKeys) {
      const value = record[key];
      if (typeof value !== "string" || !value.trim()) {
        throw new GatewayError({
          code: "PROVIDER_UNAVAILABLE",
          userMessage: "Yapay zekâ yanıtında zorunlu analiz alanı eksik.",
          retryable: false
        });
      }
    }
  }

  private reconcileUsageMetadata(
    usage: TokenUsageMetadata | null,
    estimatedInputTokens: number,
    outputCharLength: number
  ): TokenUsageMetadata {
    if (usage && usage.totalTokenCount > 0) {
      return usage;
    }
    const fallbackOutput = Math.max(50, Math.ceil(outputCharLength / 3.3));
    return {
      promptTokenCount: estimatedInputTokens,
      candidatesTokenCount: fallbackOutput,
      thoughtsTokenCount: 0,
      totalTokenCount: estimatedInputTokens + fallbackOutput
    };
  }

  private assertSecurityContext(auth: GatewayAuthContext): void {
    if (!auth.uid || !auth.uid.trim()) {
      throw new GatewayError({
        code: "UNAUTHENTICATED",
        userMessage: "Bu işlem için kimlik doğrulaması gereklidir."
      });
    }
    if (this.config.enforceAppCheck && !auth.appCheckVerified) {
      throw new GatewayError({
        code: "APP_CHECK_FAILED",
        userMessage: "Uygulama doğrulaması (App Check) başarısız oldu."
      });
    }
  }
}
