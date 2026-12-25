import { CostGuardConfig } from "../config/costGuardConfig";
import { estimateInputTokens } from "../cost/tokenBudget";
import { GatewayError } from "../errors/gatewayErrors";
import { ReservationStore } from "../operations/reservationService";
import { ServerAiProvider } from "../providers/aiProvider";
import {
  AnalysisRequestPayload,
  AnalysisResponsePayload,
  QuotaSnapshotResponse
} from "../shared/types";
import { validateAnalysisRequest } from "../validation/requestValidator";

export interface GatewayAuthContext {
  readonly uid: string;
  readonly appCheckVerified: boolean;
}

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
    await this.store.recoverExpiredReservations(auth.uid, nowMs);
    return this.store.getQuotaSnapshot(auth.uid, nowMs);
  }

  async analyzeDocument(
    auth: GatewayAuthContext,
    payload: AnalysisRequestPayload
  ): Promise<AnalysisResponsePayload> {
    this.assertSecurityContext(auth);
    const nowMs = this.clock();

    // 1. İstek doğrulama + sunucu tarafı SHA-256 parmak izi hesaplama
    const validated = validateAnalysisRequest(auth.uid, payload, this.config);
    const estimatedInputTokens = estimateInputTokens(
      validated.operationType,
      validated.totalInputChars
    );

    // 2. Atomik Firestore/Store rezervasyonu (kill switch, rate limit, idempotency, kota)
    const reservation = await this.store.reserveAtomically({
      uid: auth.uid,
      operationId: validated.operationId,
      operationType: validated.operationType,
      requestFingerprint: validated.requestFingerprint,
      documentFingerprint: validated.serverDocumentFingerprint,
      clientReportedHash: validated.clientReportedHash,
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

    // 3. Transaction DIŞINDA AI sağlayıcı çağrısı
    try {
      const aiResult = await this.provider.generateStructured({
        operationId: validated.operationId,
        operationType: validated.operationType,
        text: validated.normalizedText,
        secondaryText: validated.normalizedSecondaryText,
        question: validated.normalizedQuestion,
        model: this.config.economicModel,
        maxOutputTokens: this.config.maxOutputTokens,
        thinkingBudgetTokens: this.config.thinkingBudgetTokens
      });

      // 4. Atomik commit: benzersiz belge hakkı (gerekirse) + token/istek sayaçları güncellenir
      const updatedQuota = await this.store.commitCompleted({
        uid: auth.uid,
        operationId: validated.operationId,
        usage: aiResult.usage,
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
        usage: aiResult.usage,
        quotaSnapshot: updatedQuota
      };
    } catch (err) {
      const gatewayErr =
        err instanceof GatewayError
          ? err
          : new GatewayError({
              code: "INTERNAL_ERROR",
              userMessage: "Belge analizi sırasında beklenmeyen bir sunucu hatası oluştu."
            });

      // Başarısız işlemde benzersiz belge hakkı tüketilmez ve eşzamanlılık kilidi serbest bırakılır
      await this.store.releaseFailedOrCancelled({
        uid: auth.uid,
        operationId: validated.operationId,
        status: "FAILED",
        errorCategory: gatewayErr.code,
        nowMs: this.clock()
      });

      throw gatewayErr;
    }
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
