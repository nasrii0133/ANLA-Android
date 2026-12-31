import { createHash } from "crypto";
import { CostGuardConfig, estimateOperationCostUsd } from "../config/costGuardConfig";
import { optimizeTextForAiProvider } from "../cost/ocrTextOptimizer";
import { estimateInputTokens } from "../cost/tokenBudget";
import { GatewayError } from "../errors/gatewayErrors";
import { ReservationStore } from "../operations/reservationService";
import { ProviderGenerationResult, ServerAiProvider } from "../providers/aiProvider";
import { ResolvedIdentityKeys } from "../security/identityFingerprint";
import { sanitizeTextForAiProvider } from "../security/privacyShield";
import { emitSafeTelemetryEvent } from "../telemetry/structuredTelemetry";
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

const DEFAULT_CACHE_TTL_MS = 15 * 60 * 1000;
const MAX_CACHE_ENTRIES = 200;

interface CachedAnalysisEntry {
  readonly uid: string;
  readonly structuredJson: string;
  readonly provider: string;
  readonly model: string;
  readonly usage: TokenUsageMetadata;
  readonly expiresAtMs: number;
}

export class AnalysisGatewayService {
  /**
   * Kullanıcıya özel, TTL sınırlı bellek içi idempotent sonuç önbelleği.
   * - Önbellek anahtarı HER ZAMAN `uid` içerir; farklı kullanıcılar arasında ASLA paylaşılmaz.
   * - `operationType`, `effectivePlan`, `documentFingerprint`, `question` ve `chunk` bilgisi
   *   anahtara dahildir; farklı soru veya analiz türünde yanlış önbellek sonucu dönmez.
   * - Ham belge metni Firestore'a veya loglara ASLA yazılmaz.
   */
  private readonly perUserResultCache = new Map<string, CachedAnalysisEntry>();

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
      pageCount: validated.pageCount,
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
    // Not: Kesin plan bazlı karakter sınırı (FREE 20K / PLUS 120K / PRO 220K)
    // SERVER_VERIFIED entitlement çözüldükten sonra evaluateServerQuotaPolicy içinde uygulanır.
    const validated = validateAnalysisRequest(auth.uid, payload, this.config, {
      allowPlanScopedInputCeiling: true
    });
    const estimatedInputTokens = estimateInputTokens(
      validated.operationType,
      validated.totalInputChars
    );

    // 2. Süresi dolmuş eski rezervasyonları kurtar ve atomik rezervasyon oluştur
    await this.store.recoverExpiredReservations(auth.uid, nowMs, auth.identityKeys);
    let reservation: Awaited<ReturnType<ReservationStore["reserveAtomically"]>>;
    try {
      reservation = await this.store.reserveAtomically({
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
        documentGroupId: validated.documentGroupId,
        chunkIndex: validated.chunkIndex,
        totalChunks: validated.totalChunks,
        isFinalSynthesis: validated.isFinalSynthesis,
        reportedPageCount: validated.reportedPageCount,
        estimatedInputTokens,
        totalInputChars: validated.totalInputChars,
        pageCount: validated.pageCount,
        providerName: this.provider.providerName,
        modelName: this.config.economicModel,
        nowMs
      });
    } catch (reserveErr) {
      if (reserveErr instanceof GatewayError) {
        emitSafeTelemetryEvent(
          reserveErr.code === "QUOTA_EXHAUSTED" ? "quota_exhausted" : "ai_analysis_rejected",
          {
            operationType: validated.operationType,
            errorCode: reserveErr.code,
            pageCount: validated.pageCount ?? undefined
          }
        );
      }
      throw reserveErr;
    }

    const cacheKey = this.buildScopedCacheKey({
      uid: auth.uid,
      effectivePlan: reservation.effectivePlan,
      operationType: validated.operationType,
      documentFingerprint: validated.serverDocumentFingerprint,
      secondaryDocumentFingerprint: validated.secondaryServerDocumentFingerprint,
      question: validated.normalizedQuestion,
      chunkIndex: validated.chunkIndex,
      totalChunks: validated.totalChunks,
      isFinalSynthesis: validated.isFinalSynthesis
    });

    // Idempotent tekrar: daha önce tamamlanmış işlem için ikinci Gemini çağrısı yapılmaz;
    // aynı kullanıcıya ait bellek önbelleği varsa gerçek yapılandırılmış JSON döner (kullanıcılar arası paylaşılmaz).
    if (reservation.kind === "ALREADY_COMPLETED") {
      const cached = this.getValidPerUserCache(cacheKey, auth.uid, nowMs);
      return {
        operationId: reservation.operation.operationId,
        status: "COMPLETED",
        provider: cached?.provider ?? reservation.operation.provider,
        model: cached?.model ?? reservation.operation.model,
        documentFingerprint: reservation.operation.documentFingerprint,
        reusedExistingResult: true,
        structuredJson:
          cached?.structuredJson ??
          JSON.stringify({
            notice: "Bu işlem kimliği daha önce tamamlandığı için ikinci yapay zekâ çağrısı oluşturulmadı."
          }),
        usage: cached?.usage ?? {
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

    // 3. Transaction DIŞINDA Privacy Shield + anlam-korumalı OCR girdi optimizasyonu
    const primaryOptimized = optimizeTextForAiProvider(
      sanitizeTextForAiProvider(validated.normalizedText).sanitizedText
    );
    const sanitizedText = primaryOptimized.optimizedText;
    const secondaryOptimized = validated.normalizedSecondaryText
      ? optimizeTextForAiProvider(
          sanitizeTextForAiProvider(validated.normalizedSecondaryText).sanitizedText
        )
      : undefined;
    const sanitizedSecondaryText = secondaryOptimized?.optimizedText;
    const sanitizedQuestion = validated.normalizedQuestion
      ? sanitizeTextForAiProvider(validated.normalizedQuestion).sanitizedText
      : undefined;
    const totalCharsSavedByOptimizer =
      primaryOptimized.charsSaved + (secondaryOptimized?.charsSaved ?? 0);

    emitSafeTelemetryEvent("ai_analysis_started", {
      operationType: validated.operationType,
      effectivePlan: reservation.effectivePlan,
      model: this.config.economicModel,
      pageCount: validated.pageCount ?? undefined,
      charsSavedByOptimizer: totalCharsSavedByOptimizer
    });

    let providerDispatched = false;
    let receivedProviderResult: ProviderGenerationResult | null = null;
    try {
      providerDispatched = true;
      const aiResult = await this.runProviderWithTimeout(
        {
          operationId: validated.operationId,
          operationType: validated.operationType,
          text: sanitizedText,
          secondaryText: sanitizedSecondaryText,
          question: sanitizedQuestion,
          model: this.config.economicModel,
          maxOutputTokens: reservation.maxOutputTokens,
          thinkingBudgetTokens: this.config.thinkingBudgetTokens,
          effectivePlan: reservation.effectivePlan,
          pageCount: validated.pageCount,
          chunkIndex: validated.chunkIndex,
          totalChunks: validated.totalChunks,
          isFinalSynthesis: validated.isFinalSynthesis,
          signal: options?.signal
        },
        this.config.providerTimeoutMs
      );
      receivedProviderResult = aiResult;

      // Sağlayıcı çıktısı boş veya bozuk JSON ise belge hakkı tüketilmez;
      // ancak başlatılmış Gemini yanıtı ücretsizmiş gibi sıfırlanmaz.
      this.validateStructuredJsonOutput(validated.operationType, aiResult.structuredJson);

      // usageMetadata eksik veya eksik alanlıysa muhafazakâr tahminle başlatılan çağrı ücretsiz sayılmaz
      const effectiveUsage = this.reconcileUsageMetadata(
        aiResult.usage,
        estimatedInputTokens,
        aiResult.structuredJson.length,
        reservation.reservedOutputTokens,
        reservation.reservedThinkingTokens
      );

      // 4. Atomik commit: benzersiz belge hakkı (gerekirse) + token/istek sayaçları güncellenir
      const completedAtMs = this.clock();
      const updatedQuota = await this.store.commitCompleted({
        uid: auth.uid,
        identityKeys: auth.identityKeys,
        operationId: validated.operationId,
        usage: effectiveUsage,
        provider: aiResult.provider,
        model: aiResult.model,
        nowMs: completedAtMs
      });

      emitSafeTelemetryEvent("ai_analysis_completed", {
        operationType: validated.operationType,
        effectivePlan: reservation.effectivePlan,
        provider: aiResult.provider,
        model: aiResult.model,
        durationMs: Math.max(0, completedAtMs - nowMs),
        promptTokens: effectiveUsage.promptTokenCount,
        outputTokens: effectiveUsage.candidatesTokenCount,
        thinkingTokens: effectiveUsage.thoughtsTokenCount,
        totalTokens: effectiveUsage.totalTokenCount,
        estimatedCostUsd: estimateOperationCostUsd({
          model: aiResult.model,
          inputTokens: effectiveUsage.promptTokenCount,
          outputTokens: effectiveUsage.candidatesTokenCount,
          thinkingTokens: effectiveUsage.thoughtsTokenCount
        }),
        charsSavedByOptimizer: totalCharsSavedByOptimizer,
        reusedExistingResult: false
      });

      this.putPerUserCache(cacheKey, {
        uid: auth.uid,
        structuredJson: aiResult.structuredJson,
        provider: aiResult.provider,
        model: aiResult.model,
        usage: effectiveUsage,
        expiresAtMs: completedAtMs + DEFAULT_CACHE_TTL_MS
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

      // Başlatılan Gemini çağrısı timeout, iptal, MAX_TOKENS, SAFETY_BLOCKED veya HTTP 200 bozuk JSON
      // ile sonuçlandıysa kullanıcı belge hakkı korunur ancak global maliyet/token koruması
      // kanıtsız sıfır maliyet varsayımı yapmaz (muhafazakâr maliyet kaydedilir).
      const incurredUncertainProviderCost =
        providerDispatched &&
        (isCancelled ||
          gatewayErr.maybeIncurredCost ||
          gatewayErr.code === "PROVIDER_TIMEOUT" ||
          gatewayErr.code === "SAFETY_BLOCKED" ||
          receivedProviderResult !== null);

      const conservativeUsage =
        receivedProviderResult !== null
          ? this.reconcileUsageMetadata(
              receivedProviderResult.usage,
              estimatedInputTokens,
              receivedProviderResult.structuredJson.length,
              reservation.reservedOutputTokens,
              reservation.reservedThinkingTokens
            )
          : null;

      // Başarısız veya iptal edilen işlemde benzersiz belge hakkı tüketilmez ve kilit serbest bırakılır
      const failedAtMs = this.clock();
      await this.store.releaseFailedOrCancelled({
        uid: auth.uid,
        identityKeys: auth.identityKeys,
        operationId: validated.operationId,
        status: isCancelled ? "CANCELLED" : "FAILED",
        errorCategory: gatewayErr.code,
        nowMs: failedAtMs,
        incurredUncertainProviderCost,
        conservativeUsage
      });

      emitSafeTelemetryEvent("ai_analysis_failed", {
        operationType: validated.operationType,
        effectivePlan: reservation.effectivePlan,
        model: this.config.economicModel,
        durationMs: Math.max(0, failedAtMs - nowMs),
        errorCode: gatewayErr.code
      });

      throw gatewayErr;
    }
  }

  private async runProviderWithTimeout(
    req: Parameters<ServerAiProvider["generateStructured"]>[0],
    timeoutMs: number
  ): Promise<ProviderGenerationResult> {
    const controller = new AbortController();
    const externalSignal = req.signal;
    const forwardAbort = () => controller.abort();
    if (externalSignal) {
      if (externalSignal.aborted) {
        controller.abort();
      } else {
        externalSignal.addEventListener("abort", forwardAbort, { once: true });
      }
    }

    let timer: ReturnType<typeof setTimeout> | undefined;
    const timeoutPromise = new Promise<never>((_, reject) => {
      timer = setTimeout(() => {
        controller.abort();
        reject(
          new GatewayError({
            code: "PROVIDER_TIMEOUT",
            userMessage: "Yapay zekâ yanıt süresi aşıldı. Lütfen tekrar deneyin.",
            retryable: false,
            maybeIncurredCost: true
          })
        );
      }, timeoutMs);
    });

    try {
      return await Promise.race([
        this.provider.generateStructured({ ...req, signal: controller.signal }),
        timeoutPromise
      ]);
    } finally {
      if (timer !== undefined) clearTimeout(timer);
      if (externalSignal) {
        externalSignal.removeEventListener("abort", forwardAbort);
      }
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
        retryable: true,
        maybeIncurredCost: true
      });
    }

    let parsed: unknown;
    try {
      parsed = JSON.parse(trimmed);
    } catch {
      throw new GatewayError({
        code: "PROVIDER_UNAVAILABLE",
        userMessage: "Yapay zekâ yanıtı geçerli JSON biçiminde değil. Lütfen tekrar deneyin.",
        retryable: false,
        maybeIncurredCost: true
      });
    }

    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
      throw new GatewayError({
        code: "PROVIDER_UNAVAILABLE",
        userMessage: "Yapay zekâ yanıt şeması beklenen biçimde değil.",
        retryable: false,
        maybeIncurredCost: true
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
          retryable: false,
          maybeIncurredCost: true
        });
      }
    }
  }

  private reconcileUsageMetadata(
    usage: TokenUsageMetadata | null,
    estimatedInputTokens: number,
    outputCharLength: number,
    reservedMaxOutputTokens: number,
    reservedThinkingTokens: number
  ): TokenUsageMetadata {
    const safeEstInput = Math.max(1, Math.ceil(estimatedInputTokens));
    if (usage && usage.totalTokenCount > 0) {
      const promptTokens =
        usage.promptTokenCount > 0 ? usage.promptTokenCount : safeEstInput;
      const outputTokens = Math.max(0, usage.candidatesTokenCount);
      const thinkingTokens = Math.max(0, usage.thoughtsTokenCount);
      const sum = promptTokens + outputTokens + thinkingTokens;
      return {
        promptTokenCount: promptTokens,
        candidatesTokenCount: outputTokens,
        thoughtsTokenCount: thinkingTokens,
        totalTokenCount: Math.max(usage.totalTokenCount, sum)
      };
    }
    // usageMetadata eksikse başlatılan Gemini çağrısı ücretsiz sayılmaz:
    // muhafazakâr input + çıktı tahmini (en az 512 / plan sınırı) + düşünme tamponu yazılır.
    const fallbackOutput = Math.max(
      Math.ceil(outputCharLength / 3.3),
      Math.min(reservedMaxOutputTokens, 512)
    );
    const fallbackThinking = Math.max(0, reservedThinkingTokens);
    return {
      promptTokenCount: safeEstInput,
      candidatesTokenCount: fallbackOutput,
      thoughtsTokenCount: fallbackThinking,
      totalTokenCount: safeEstInput + fallbackOutput + fallbackThinking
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

  private buildScopedCacheKey(params: {
    uid: string;
    effectivePlan: string;
    operationType: AnalysisOperationType;
    documentFingerprint: string;
    secondaryDocumentFingerprint?: string;
    question?: string;
    chunkIndex?: number;
    totalChunks?: number;
    isFinalSynthesis?: boolean;
  }): string {
    const raw = [
      params.uid,
      params.effectivePlan,
      params.operationType,
      params.documentFingerprint,
      params.secondaryDocumentFingerprint ?? "",
      params.question ?? "",
      String(params.chunkIndex ?? -1),
      String(params.totalChunks ?? 1),
      params.isFinalSynthesis ? "1" : "0"
    ].join("|");
    return createHash("sha256").update(raw).digest("hex");
  }

  private getValidPerUserCache(
    key: string,
    expectedUid: string,
    nowMs: number
  ): CachedAnalysisEntry | null {
    const entry = this.perUserResultCache.get(key);
    if (!entry) return null;
    if (entry.uid !== expectedUid || nowMs >= entry.expiresAtMs) {
      this.perUserResultCache.delete(key);
      return null;
    }
    return entry;
  }

  private putPerUserCache(key: string, entry: CachedAnalysisEntry): void {
    if (this.perUserResultCache.size >= MAX_CACHE_ENTRIES) {
      const oldestKey = this.perUserResultCache.keys().next().value;
      if (oldestKey !== undefined) {
        this.perUserResultCache.delete(oldestKey);
      }
    }
    this.perUserResultCache.set(key, entry);
  }
}
