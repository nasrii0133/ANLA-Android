import type { Firestore } from "firebase-admin/firestore";
import {
  CostGuardConfig,
  createDefaultAiControlDoc,
  isServerVerifiedTestUid,
  parseSystemAiControlSafely
} from "../config/costGuardConfig";
import { utcDayKey } from "../cost/tokenBudget";
import { GatewayError } from "../errors/gatewayErrors";
import {
  createDefaultFreeEntitlementDoc,
  createInitialUserQuotaDoc,
  evaluateServerQuotaPolicy,
  normalizeQuotaWindows
} from "../quota/quotaPolicyEngine";
import {
  AnalysisOperationType,
  DocumentFingerprintDoc,
  GatewayErrorCode,
  QuotaSnapshotResponse,
  SystemAiControlDoc,
  SystemUsageDailyDoc,
  TokenUsageMetadata,
  UserEntitlementDoc,
  UserOperationDoc,
  UserQuotaDoc
} from "../shared/types";

export interface ReserveOperationInput {
  readonly uid: string;
  readonly operationId: string;
  readonly operationType: AnalysisOperationType;
  readonly requestFingerprint: string;
  readonly documentFingerprint: string;
  readonly clientReportedHash: string | null;
  readonly isIntermediateChunk?: boolean;
  readonly estimatedInputTokens: number;
  readonly providerName: string;
  readonly modelName: string;
  readonly nowMs: number;
}

export type ReserveOperationResult =
  | {
      readonly kind: "RESERVED";
      readonly operation: UserOperationDoc;
    }
  | {
      readonly kind: "ALREADY_COMPLETED";
      readonly operation: UserOperationDoc;
      readonly quotaSnapshot: QuotaSnapshotResponse;
    };

export interface ReservationStore {
  reserveAtomically(input: ReserveOperationInput): Promise<ReserveOperationResult>;
  commitCompleted(params: {
    uid: string;
    operationId: string;
    usage: TokenUsageMetadata;
    provider: string;
    model: string;
    nowMs: number;
  }): Promise<QuotaSnapshotResponse>;
  releaseFailedOrCancelled(params: {
    uid: string;
    operationId: string;
    status: "FAILED" | "CANCELLED" | "EXPIRED";
    errorCategory: GatewayErrorCode | null;
    nowMs: number;
  }): Promise<void>;
  getQuotaSnapshot(uid: string, nowMs: number): Promise<QuotaSnapshotResponse>;
  recoverExpiredReservations(uid: string, nowMs: number): Promise<number>;
}

function buildQuotaSnapshot(
  quota: UserQuotaDoc,
  entitlement: UserEntitlementDoc,
  aiControl: SystemAiControlDoc,
  config: CostGuardConfig,
  nowMs: number
): QuotaSnapshotResponse {
  const normalized = normalizeQuotaWindows(quota, nowMs);
  const aiAvailableForUser =
    aiControl.aiEnabled &&
    !aiControl.maintenanceMode &&
    (aiControl.internalTestOnly === true
      ? isServerVerifiedTestUid(normalized.uid, aiControl)
      : true);

  return {
    uid: normalized.uid,
    planTier: entitlement.tier,
    subscriptionStatus: entitlement.status,
    entitlementSource: entitlement.source,
    freeUniqueDocumentLimit: normalized.freeUniqueDocumentLimit,
    consumedUniqueDocuments: normalized.consumedUniqueDocuments,
    remainingUniqueDocuments: Math.max(
      0,
      normalized.freeUniqueDocumentLimit - normalized.consumedUniqueDocuments
    ),
    dailyRequestCount: normalized.dailyRequestCount,
    dailyRequestLimit:
      aiControl.internalTestOnly === true
        ? Math.min(aiControl.maxTestDailyRequests ?? 1, config.maxDailyRequestsPerUser)
        : config.maxDailyRequestsPerUser,
    dailyTokenCount: normalized.dailyTokenCount,
    dailyTokenLimit: config.maxDailyInputTokensPerUser,
    aiEnabled: aiAvailableForUser,
    verifiedAtMs: nowMs
  };
}

/**
 * Saf TypeScript birim testleri için atomik bellek içi işlem deposu.
 * Firestore transaction semantiğini (idempotency, eşzamanlılık kilidi,
 * stale reservation kurtarma, geç gelen cevap koruması, benzersiz belge deduplication) uygular.
 */
export class InMemoryReservationStore implements ReservationStore {
  public readonly quotas = new Map<string, UserQuotaDoc>();
  public readonly entitlements = new Map<string, UserEntitlementDoc>();
  public readonly operations = new Map<string, UserOperationDoc>();
  public readonly fingerprints = new Map<string, DocumentFingerprintDoc>();
  public readonly dailyUsage = new Map<string, SystemUsageDailyDoc>();
  public aiControl: unknown;
  public simulateConfigReadError = false;

  constructor(private readonly config: CostGuardConfig, initialNowMs = Date.now()) {
    this.aiControl = createDefaultAiControlDoc(initialNowMs);
  }

  private readSafeAiControl(nowMs: number): SystemAiControlDoc {
    if (this.simulateConfigReadError) {
      return parseSystemAiControlSafely(null, nowMs, true);
    }
    return parseSystemAiControlSafely(
      this.aiControl,
      nowMs,
      this.config.failClosedOnMissingConfig
    );
  }

  private fpKey(uid: string, fingerprint: string): string {
    return `${uid}:${fingerprint}`;
  }

  private getOrCreateGlobalUsage(nowMs: number): SystemUsageDailyDoc {
    const dayKey = utcDayKey(nowMs);
    const existing = this.dailyUsage.get(dayKey);
    if (existing) return existing;
    const created: SystemUsageDailyDoc = {
      dayKeyUtc: dayKey,
      totalRequests: 0,
      activeReservedRequests: 0,
      totalInputTokens: 0,
      totalOutputTokens: 0,
      totalThinkingTokens: 0,
      totalTokens: 0,
      updatedAtMs: nowMs
    };
    this.dailyUsage.set(dayKey, created);
    return created;
  }

  async recoverExpiredReservations(uid: string, nowMs: number): Promise<number> {
    let recovered = 0;
    for (const [opId, op] of this.operations.entries()) {
      if (
        op.uid === uid &&
        (op.status === "RESERVED" || op.status === "PROCESSING") &&
        nowMs >= op.expirationAtMs
      ) {
        this.operations.set(opId, {
          ...op,
          status: "EXPIRED",
          completedAtMs: nowMs,
          errorCategory: "PROVIDER_TIMEOUT"
        });
        const q = this.quotas.get(uid);
        if (q) {
          this.quotas.set(uid, {
            ...q,
            activeOperationsCount: Math.max(0, q.activeOperationsCount - 1),
            lastUpdatedAtMs: nowMs
          });
        }
        const reservedDayKey = utcDayKey(op.reservedAtMs);
        const dayUsage = this.dailyUsage.get(reservedDayKey);
        if (dayUsage) {
          this.dailyUsage.set(reservedDayKey, {
            ...dayUsage,
            activeReservedRequests: Math.max(0, (dayUsage.activeReservedRequests ?? 0) - 1),
            updatedAtMs: nowMs
          });
        }
        recovered += 1;
      }
    }
    return recovered;
  }

  async reserveAtomically(input: ReserveOperationInput): Promise<ReserveOperationResult> {
    const { uid, operationId, nowMs } = input;

    await this.recoverExpiredReservations(uid, nowMs);

    const safeAiControl = this.readSafeAiControl(nowMs);
    const existingOp = this.operations.get(operationId);
    const currentQuota =
      this.quotas.get(uid) ?? createInitialUserQuotaDoc(uid, nowMs, this.config);
    const entitlement =
      this.entitlements.get(uid) ?? createDefaultFreeEntitlementDoc(uid);

    if (existingOp) {
      if (
        existingOp.uid !== uid ||
        existingOp.requestFingerprint !== input.requestFingerprint
      ) {
        throw new GatewayError({
          code: "IDEMPOTENCY_CONFLICT",
          userMessage: "Aynı işlem kimliği farklı içerik ile tekrar kullanılamaz."
        });
      }

      if (existingOp.status === "COMPLETED") {
        return {
          kind: "ALREADY_COMPLETED",
          operation: existingOp,
          quotaSnapshot: buildQuotaSnapshot(
            currentQuota,
            entitlement,
            safeAiControl,
            this.config,
            nowMs
          )
        };
      }

      if (existingOp.status === "RESERVED" || existingOp.status === "PROCESSING") {
        throw new GatewayError({
          code: "OPERATION_IN_PROGRESS",
          userMessage: "Bu analiz isteği zaten işleniyor. Lütfen tamamlanmasını bekleyin.",
          retryable: true,
          retryAfterSeconds: 3
        });
      }

      throw new GatewayError({
        code: "IDEMPOTENCY_CONFLICT",
        userMessage: "Bu işlem kimliği daha önce sonuçlandı. Yeni bir işlem kimliğiyle tekrar deneyin."
      });
    }

    const normalizedQuota = normalizeQuotaWindows(currentQuota, nowMs);
    const globalUsage = this.getOrCreateGlobalUsage(nowMs);
    const isKnownDocument = this.fingerprints.has(
      this.fpKey(uid, input.documentFingerprint)
    );

    const evaluation = evaluateServerQuotaPolicy({
      uid,
      nowMs,
      config: this.config,
      aiControl: safeAiControl,
      globalUsage,
      userQuota: normalizedQuota,
      entitlement,
      isKnownDocumentFingerprint: isKnownDocument,
      isIntermediateChunk: input.isIntermediateChunk,
      estimatedInputTokens: input.estimatedInputTokens
    });

    const operation: UserOperationDoc = {
      operationId,
      uid,
      requestFingerprint: input.requestFingerprint,
      documentFingerprint: input.documentFingerprint,
      operationType: input.operationType,
      status: "RESERVED",
      consumesUniqueDocumentSlot: evaluation.willConsumeUniqueDocumentSlot,
      reservedAtMs: nowMs,
      completedAtMs: null,
      expirationAtMs: nowMs + this.config.reservationTtlMs,
      inputTokenEstimate: input.estimatedInputTokens,
      actualInputTokens: null,
      actualOutputTokens: null,
      thinkingTokens: null,
      provider: input.providerName,
      model: input.modelName,
      errorCategory: null
    };

    this.operations.set(operationId, operation);
    this.quotas.set(uid, {
      ...normalizedQuota,
      planTier: evaluation.effectivePlan,
      activeOperationsCount: normalizedQuota.activeOperationsCount + 1,
      minuteRequestCount: normalizedQuota.minuteRequestCount + 1,
      lastUpdatedAtMs: nowMs
    });
    this.entitlements.set(uid, entitlement);
    this.dailyUsage.set(globalUsage.dayKeyUtc, {
      ...globalUsage,
      activeReservedRequests: (globalUsage.activeReservedRequests ?? 0) + 1,
      updatedAtMs: nowMs
    });

    return { kind: "RESERVED", operation };
  }

  async commitCompleted(params: {
    uid: string;
    operationId: string;
    usage: TokenUsageMetadata;
    provider: string;
    model: string;
    nowMs: number;
  }): Promise<QuotaSnapshotResponse> {
    const op = this.operations.get(params.operationId);
    if (!op || op.uid !== params.uid) {
      throw new GatewayError({
        code: "INTERNAL_ERROR",
        userMessage: "İşlem kaydı bulunamadı."
      });
    }

    // Geç gelen cevap / yarış koruması: rezervasyon süresi dolduysa veya iptal/hata
    // durumuna geçtiyse kilit ikinci kez azaltılmaz ve benzersiz belge hakkı tüketilmez.
    if (op.status !== "RESERVED" && op.status !== "PROCESSING") {
      throw new GatewayError({
        code: "PROVIDER_TIMEOUT",
        userMessage: "İşlem süresi dolduğu veya iptal edildiği için geç gelen yanıt uygulanmadı."
      });
    }
    if (params.nowMs >= op.expirationAtMs) {
      await this.releaseFailedOrCancelled({
        uid: params.uid,
        operationId: params.operationId,
        status: "EXPIRED",
        errorCategory: "PROVIDER_TIMEOUT",
        nowMs: params.nowMs
      });
      throw new GatewayError({
        code: "PROVIDER_TIMEOUT",
        userMessage: "Rezervasyon süresi dolduğu için geç gelen yanıt iptal edildi."
      });
    }

    const safeAiControl = this.readSafeAiControl(params.nowMs);
    const quota =
      this.quotas.get(params.uid) ??
      createInitialUserQuotaDoc(params.uid, params.nowMs, this.config);
    const normalizedQuota = normalizeQuotaWindows(quota, params.nowMs);
    const entitlement =
      this.entitlements.get(params.uid) ?? createDefaultFreeEntitlementDoc(params.uid);

    const fpLookupKey = this.fpKey(params.uid, op.documentFingerprint);
    const existingFp = this.fingerprints.get(fpLookupKey);
    let consumedUniqueDocuments = normalizedQuota.consumedUniqueDocuments;

    if (!existingFp && op.consumesUniqueDocumentSlot) {
      this.fingerprints.set(fpLookupKey, {
        uid: params.uid,
        fingerprint: op.documentFingerprint,
        clientReportedHash: null,
        firstConsumedAtMs: params.nowMs,
        lastAnalyzedAtMs: params.nowMs,
        analysisCount: 1
      });
      consumedUniqueDocuments = Math.min(
        normalizedQuota.freeUniqueDocumentLimit,
        consumedUniqueDocuments + 1
      );
    } else if (existingFp) {
      this.fingerprints.set(fpLookupKey, {
        ...existingFp,
        lastAnalyzedAtMs: params.nowMs,
        analysisCount: existingFp.analysisCount + 1
      });
    }

    const updatedQuota: UserQuotaDoc = {
      ...normalizedQuota,
      consumedUniqueDocuments,
      remainingUniqueDocuments: Math.max(
        0,
        normalizedQuota.freeUniqueDocumentLimit - consumedUniqueDocuments
      ),
      activeOperationsCount: Math.max(0, normalizedQuota.activeOperationsCount - 1),
      dailyRequestCount: normalizedQuota.dailyRequestCount + 1,
      dailyTokenCount: normalizedQuota.dailyTokenCount + params.usage.totalTokenCount,
      monthlyRequestCount: normalizedQuota.monthlyRequestCount + 1,
      monthlyTokenCount: normalizedQuota.monthlyTokenCount + params.usage.totalTokenCount,
      lastUpdatedAtMs: params.nowMs
    };

    this.quotas.set(params.uid, updatedQuota);
    this.operations.set(params.operationId, {
      ...op,
      status: "COMPLETED",
      completedAtMs: params.nowMs,
      actualInputTokens: params.usage.promptTokenCount,
      actualOutputTokens: params.usage.candidatesTokenCount,
      thinkingTokens: params.usage.thoughtsTokenCount,
      provider: params.provider,
      model: params.model,
      errorCategory: null
    });

    const globalUsage = this.getOrCreateGlobalUsage(params.nowMs);
    const reservedDayKey = utcDayKey(op.reservedAtMs);
    if (reservedDayKey !== globalUsage.dayKeyUtc) {
      const prevDayUsage = this.dailyUsage.get(reservedDayKey);
      if (prevDayUsage) {
        this.dailyUsage.set(reservedDayKey, {
          ...prevDayUsage,
          activeReservedRequests: Math.max(0, (prevDayUsage.activeReservedRequests ?? 0) - 1),
          updatedAtMs: params.nowMs
        });
      }
    }
    this.dailyUsage.set(globalUsage.dayKeyUtc, {
      ...globalUsage,
      totalRequests: globalUsage.totalRequests + 1,
      activeReservedRequests:
        reservedDayKey === globalUsage.dayKeyUtc
          ? Math.max(0, (globalUsage.activeReservedRequests ?? 0) - 1)
          : Math.max(0, globalUsage.activeReservedRequests ?? 0),
      totalInputTokens: globalUsage.totalInputTokens + params.usage.promptTokenCount,
      totalOutputTokens: globalUsage.totalOutputTokens + params.usage.candidatesTokenCount,
      totalThinkingTokens: globalUsage.totalThinkingTokens + params.usage.thoughtsTokenCount,
      totalTokens: globalUsage.totalTokens + params.usage.totalTokenCount,
      updatedAtMs: params.nowMs
    });

    return buildQuotaSnapshot(
      updatedQuota,
      entitlement,
      safeAiControl,
      this.config,
      params.nowMs
    );
  }

  async releaseFailedOrCancelled(params: {
    uid: string;
    operationId: string;
    status: "FAILED" | "CANCELLED" | "EXPIRED";
    errorCategory: GatewayErrorCode | null;
    nowMs: number;
  }): Promise<void> {
    const op = this.operations.get(params.operationId);
    if (!op || op.uid !== params.uid) return;
    if (op.status !== "RESERVED" && op.status !== "PROCESSING") return;

    this.operations.set(params.operationId, {
      ...op,
      status: params.status,
      completedAtMs: params.nowMs,
      errorCategory: params.errorCategory
    });

    const quota = this.quotas.get(params.uid);
    if (quota) {
      this.quotas.set(params.uid, {
        ...quota,
        activeOperationsCount: Math.max(0, quota.activeOperationsCount - 1),
        lastUpdatedAtMs: params.nowMs
      });
    }

    const reservedDayKey = utcDayKey(op.reservedAtMs);
    const dayUsage = this.dailyUsage.get(reservedDayKey);
    if (dayUsage) {
      this.dailyUsage.set(reservedDayKey, {
        ...dayUsage,
        activeReservedRequests: Math.max(0, (dayUsage.activeReservedRequests ?? 0) - 1),
        updatedAtMs: params.nowMs
      });
    }
  }

  async getQuotaSnapshot(uid: string, nowMs: number): Promise<QuotaSnapshotResponse> {
    const safeAiControl = this.readSafeAiControl(nowMs);
    const quota =
      this.quotas.get(uid) ?? createInitialUserQuotaDoc(uid, nowMs, this.config);
    const entitlement =
      this.entitlements.get(uid) ?? createDefaultFreeEntitlementDoc(uid);
    return buildQuotaSnapshot(quota, entitlement, safeAiControl, this.config, nowMs);
  }
}

/**
 * Cloud Firestore atomik transaction uygulaması (Emulator ve gelecekteki Blaze fazı için).
 * NOT: Gemini API çağrısı ASLA Firestore transaction bloğu içinde çalıştırılmaz.
 */
export class FirestoreReservationStore implements ReservationStore {
  constructor(
    private readonly db: Firestore,
    private readonly config: CostGuardConfig
  ) {}

  async recoverExpiredReservations(uid: string, nowMs: number): Promise<number> {
    const snapshot = await this.db
      .collection("userOperations")
      .where("uid", "==", uid)
      .where("status", "in", ["RESERVED", "PROCESSING"])
      .get();

    let recovered = 0;
    for (const docSnap of snapshot.docs) {
      const data = docSnap.data() as UserOperationDoc;
      if (nowMs >= data.expirationAtMs) {
        await this.releaseFailedOrCancelled({
          uid,
          operationId: data.operationId,
          status: "EXPIRED",
          errorCategory: "PROVIDER_TIMEOUT",
          nowMs
        });
        recovered += 1;
      }
    }
    return recovered;
  }

  async reserveAtomically(input: ReserveOperationInput): Promise<ReserveOperationResult> {
    const { uid, operationId, nowMs } = input;
    const dayKey = utcDayKey(nowMs);

    const quotaRef = this.db.collection("userQuotas").doc(uid);
    const entitlementRef = this.db.collection("userEntitlements").doc(uid);
    const operationRef = this.db.collection("userOperations").doc(operationId);
    const fpRef = this.db
      .collection("userDocumentFingerprints")
      .doc(uid)
      .collection("items")
      .doc(input.documentFingerprint);
    const controlRef = this.db.collection("systemConfig").doc("aiControl");
    const globalUsageRef = this.db.collection("systemUsage").doc(dayKey);

    return this.db.runTransaction(async (tx) => {
      const [quotaSnap, entitlementSnap, opSnap, fpSnap, controlSnap, globalSnap] =
        await Promise.all([
          tx.get(quotaRef),
          tx.get(entitlementRef),
          tx.get(operationRef),
          tx.get(fpRef),
          tx.get(controlRef),
          tx.get(globalUsageRef)
        ]);

      const aiControl = parseSystemAiControlSafely(
        controlSnap.exists ? controlSnap.data() : null,
        nowMs,
        this.config.failClosedOnMissingConfig
      );

      const globalUsage: SystemUsageDailyDoc = globalSnap.exists
        ? (globalSnap.data() as SystemUsageDailyDoc)
        : {
            dayKeyUtc: dayKey,
            totalRequests: 0,
            activeReservedRequests: 0,
            totalInputTokens: 0,
            totalOutputTokens: 0,
            totalThinkingTokens: 0,
            totalTokens: 0,
            updatedAtMs: nowMs
          };

      const quota: UserQuotaDoc = quotaSnap.exists
        ? (quotaSnap.data() as UserQuotaDoc)
        : createInitialUserQuotaDoc(uid, nowMs, this.config);

      const entitlement: UserEntitlementDoc = entitlementSnap.exists
        ? (entitlementSnap.data() as UserEntitlementDoc)
        : createDefaultFreeEntitlementDoc(uid);

      if (opSnap.exists) {
        const existingOp = opSnap.data() as UserOperationDoc;
        if (
          existingOp.uid !== uid ||
          existingOp.requestFingerprint !== input.requestFingerprint
        ) {
          throw new GatewayError({
            code: "IDEMPOTENCY_CONFLICT",
            userMessage: "Aynı işlem kimliği farklı içerik ile tekrar kullanılamaz."
          });
        }
        if (existingOp.status === "COMPLETED") {
          return {
            kind: "ALREADY_COMPLETED" as const,
            operation: existingOp,
            quotaSnapshot: buildQuotaSnapshot(
              quota,
              entitlement,
              aiControl,
              this.config,
              nowMs
            )
          };
        }
        if (existingOp.status === "RESERVED" || existingOp.status === "PROCESSING") {
          throw new GatewayError({
            code: "OPERATION_IN_PROGRESS",
            userMessage: "Bu analiz isteği zaten işleniyor.",
            retryable: true,
            retryAfterSeconds: 3
          });
        }
        throw new GatewayError({
          code: "IDEMPOTENCY_CONFLICT",
          userMessage: "Bu işlem kimliği daha önce sonuçlandı."
        });
      }

      const normalizedQuota = normalizeQuotaWindows(quota, nowMs);
      const evaluation = evaluateServerQuotaPolicy({
        uid,
        nowMs,
        config: this.config,
        aiControl,
        globalUsage,
        userQuota: normalizedQuota,
        entitlement,
        isKnownDocumentFingerprint: fpSnap.exists,
        isIntermediateChunk: input.isIntermediateChunk,
        estimatedInputTokens: input.estimatedInputTokens
      });

      const operation: UserOperationDoc = {
        operationId,
        uid,
        requestFingerprint: input.requestFingerprint,
        documentFingerprint: input.documentFingerprint,
        operationType: input.operationType,
        status: "RESERVED",
        consumesUniqueDocumentSlot: evaluation.willConsumeUniqueDocumentSlot,
        reservedAtMs: nowMs,
        completedAtMs: null,
        expirationAtMs: nowMs + this.config.reservationTtlMs,
        inputTokenEstimate: input.estimatedInputTokens,
        actualInputTokens: null,
        actualOutputTokens: null,
        thinkingTokens: null,
        provider: input.providerName,
        model: input.modelName,
        errorCategory: null
      };

      tx.set(operationRef, operation);
      tx.set(quotaRef, {
        ...normalizedQuota,
        planTier: evaluation.effectivePlan,
        activeOperationsCount: normalizedQuota.activeOperationsCount + 1,
        minuteRequestCount: normalizedQuota.minuteRequestCount + 1,
        lastUpdatedAtMs: nowMs
      });
      if (!entitlementSnap.exists) {
        tx.set(entitlementRef, entitlement);
      }
      tx.set(globalUsageRef, {
        ...globalUsage,
        activeReservedRequests: (globalUsage.activeReservedRequests ?? 0) + 1,
        updatedAtMs: nowMs
      });

      return { kind: "RESERVED" as const, operation };
    });
  }

  async commitCompleted(params: {
    uid: string;
    operationId: string;
    usage: TokenUsageMetadata;
    provider: string;
    model: string;
    nowMs: number;
  }): Promise<QuotaSnapshotResponse> {
    const dayKey = utcDayKey(params.nowMs);
    const quotaRef = this.db.collection("userQuotas").doc(params.uid);
    const entitlementRef = this.db.collection("userEntitlements").doc(params.uid);
    const operationRef = this.db.collection("userOperations").doc(params.operationId);
    const controlRef = this.db.collection("systemConfig").doc("aiControl");
    const globalUsageRef = this.db.collection("systemUsage").doc(dayKey);

    return this.db.runTransaction(async (tx) => {
      const [quotaSnap, entitlementSnap, opSnap, controlSnap, globalSnap] =
        await Promise.all([
          tx.get(quotaRef),
          tx.get(entitlementRef),
          tx.get(operationRef),
          tx.get(controlRef),
          tx.get(globalUsageRef)
        ]);

      if (!opSnap.exists) {
        throw new GatewayError({
          code: "INTERNAL_ERROR",
          userMessage: "İşlem kaydı bulunamadı."
        });
      }

      const op = opSnap.data() as UserOperationDoc;
      if (op.uid !== params.uid) {
        throw new GatewayError({
          code: "INTERNAL_ERROR",
          userMessage: "İşlem sahipliği doğrulanamadı."
        });
      }

      // Geç gelen cevap / TTL yarış koruması
      if (op.status !== "RESERVED" && op.status !== "PROCESSING") {
        throw new GatewayError({
          code: "PROVIDER_TIMEOUT",
          userMessage: "İşlem süresi dolduğu veya iptal edildiği için geç gelen yanıt uygulanmadı."
        });
      }
      if (params.nowMs >= op.expirationAtMs) {
        const reservedDayKey = utcDayKey(op.reservedAtMs);
        const reservedUsageRef =
          reservedDayKey === dayKey
            ? globalUsageRef
            : this.db.collection("systemUsage").doc(reservedDayKey);
        const reservedUsageSnap =
          reservedDayKey === dayKey ? globalSnap : await tx.get(reservedUsageRef);
        tx.update(operationRef, {
          status: "EXPIRED",
          completedAtMs: params.nowMs,
          errorCategory: "PROVIDER_TIMEOUT"
        });
        if (quotaSnap.exists) {
          const q = quotaSnap.data() as UserQuotaDoc;
          tx.update(quotaRef, {
            activeOperationsCount: Math.max(0, q.activeOperationsCount - 1),
            lastUpdatedAtMs: params.nowMs
          });
        }
        if (reservedUsageSnap.exists) {
          const u = reservedUsageSnap.data() as SystemUsageDailyDoc;
          tx.update(reservedUsageRef, {
            activeReservedRequests: Math.max(0, (u.activeReservedRequests ?? 0) - 1),
            updatedAtMs: params.nowMs
          });
        }
        throw new GatewayError({
          code: "PROVIDER_TIMEOUT",
          userMessage: "Rezervasyon süresi dolduğu için geç gelen yanıt iptal edildi."
        });
      }

      const fpRef = this.db
        .collection("userDocumentFingerprints")
        .doc(params.uid)
        .collection("items")
        .doc(op.documentFingerprint);
      const reservedDayKey = utcDayKey(op.reservedAtMs);
      const reservedUsageRef =
        reservedDayKey === dayKey
          ? null
          : this.db.collection("systemUsage").doc(reservedDayKey);
      const [fpSnap, prevDayUsageSnap] = await Promise.all([
        tx.get(fpRef),
        reservedUsageRef ? tx.get(reservedUsageRef) : Promise.resolve(null)
      ]);

      const quota = quotaSnap.exists
        ? (quotaSnap.data() as UserQuotaDoc)
        : createInitialUserQuotaDoc(params.uid, params.nowMs, this.config);
      const normalizedQuota = normalizeQuotaWindows(quota, params.nowMs);
      const entitlement = entitlementSnap.exists
        ? (entitlementSnap.data() as UserEntitlementDoc)
        : createDefaultFreeEntitlementDoc(params.uid);
      const aiControl = parseSystemAiControlSafely(
        controlSnap.exists ? controlSnap.data() : null,
        params.nowMs,
        this.config.failClosedOnMissingConfig
      );

      let consumedUniqueDocuments = normalizedQuota.consumedUniqueDocuments;
      if (!fpSnap.exists && op.consumesUniqueDocumentSlot) {
        const fpDoc: DocumentFingerprintDoc = {
          uid: params.uid,
          fingerprint: op.documentFingerprint,
          clientReportedHash: null,
          firstConsumedAtMs: params.nowMs,
          lastAnalyzedAtMs: params.nowMs,
          analysisCount: 1
        };
        tx.set(fpRef, fpDoc);
        consumedUniqueDocuments = Math.min(
          normalizedQuota.freeUniqueDocumentLimit,
          consumedUniqueDocuments + 1
        );
      } else if (fpSnap.exists) {
        const existingFp = fpSnap.data() as DocumentFingerprintDoc;
        tx.update(fpRef, {
          lastAnalyzedAtMs: params.nowMs,
          analysisCount: existingFp.analysisCount + 1
        });
      }

      const updatedQuota: UserQuotaDoc = {
        ...normalizedQuota,
        consumedUniqueDocuments,
        remainingUniqueDocuments: Math.max(
          0,
          normalizedQuota.freeUniqueDocumentLimit - consumedUniqueDocuments
        ),
        activeOperationsCount: Math.max(0, normalizedQuota.activeOperationsCount - 1),
        dailyRequestCount: normalizedQuota.dailyRequestCount + 1,
        dailyTokenCount: normalizedQuota.dailyTokenCount + params.usage.totalTokenCount,
        monthlyRequestCount: normalizedQuota.monthlyRequestCount + 1,
        monthlyTokenCount: normalizedQuota.monthlyTokenCount + params.usage.totalTokenCount,
        lastUpdatedAtMs: params.nowMs
      };

      const prevGlobal: SystemUsageDailyDoc = globalSnap.exists
        ? (globalSnap.data() as SystemUsageDailyDoc)
        : {
            dayKeyUtc: dayKey,
            totalRequests: 0,
            activeReservedRequests: 0,
            totalInputTokens: 0,
            totalOutputTokens: 0,
            totalThinkingTokens: 0,
            totalTokens: 0,
            updatedAtMs: params.nowMs
          };

      tx.set(quotaRef, updatedQuota);
      tx.update(operationRef, {
        status: "COMPLETED",
        completedAtMs: params.nowMs,
        actualInputTokens: params.usage.promptTokenCount,
        actualOutputTokens: params.usage.candidatesTokenCount,
        thinkingTokens: params.usage.thoughtsTokenCount,
        provider: params.provider,
        model: params.model,
        errorCategory: null
      });
      if (reservedUsageRef && prevDayUsageSnap?.exists) {
        const prevDayUsage = prevDayUsageSnap.data() as SystemUsageDailyDoc;
        tx.update(reservedUsageRef, {
          activeReservedRequests: Math.max(0, (prevDayUsage.activeReservedRequests ?? 0) - 1),
          updatedAtMs: params.nowMs
        });
      }
      tx.set(globalUsageRef, {
        ...prevGlobal,
        totalRequests: prevGlobal.totalRequests + 1,
        activeReservedRequests:
          reservedDayKey === dayKey
            ? Math.max(0, (prevGlobal.activeReservedRequests ?? 0) - 1)
            : Math.max(0, prevGlobal.activeReservedRequests ?? 0),
        totalInputTokens: prevGlobal.totalInputTokens + params.usage.promptTokenCount,
        totalOutputTokens: prevGlobal.totalOutputTokens + params.usage.candidatesTokenCount,
        totalThinkingTokens:
          prevGlobal.totalThinkingTokens + params.usage.thoughtsTokenCount,
        totalTokens: prevGlobal.totalTokens + params.usage.totalTokenCount,
        updatedAtMs: params.nowMs
      });

      return buildQuotaSnapshot(
        updatedQuota,
        entitlement,
        aiControl,
        this.config,
        params.nowMs
      );
    });
  }

  async releaseFailedOrCancelled(params: {
    uid: string;
    operationId: string;
    status: "FAILED" | "CANCELLED" | "EXPIRED";
    errorCategory: GatewayErrorCode | null;
    nowMs: number;
  }): Promise<void> {
    const quotaRef = this.db.collection("userQuotas").doc(params.uid);
    const operationRef = this.db.collection("userOperations").doc(params.operationId);

    await this.db.runTransaction(async (tx) => {
      const [quotaSnap, opSnap] = await Promise.all([
        tx.get(quotaRef),
        tx.get(operationRef)
      ]);
      if (!opSnap.exists) return;
      const op = opSnap.data() as UserOperationDoc;
      if (op.uid !== params.uid) return;
      if (op.status !== "RESERVED" && op.status !== "PROCESSING") return;

      const reservedDayKey = utcDayKey(op.reservedAtMs);
      const reservedUsageRef = this.db.collection("systemUsage").doc(reservedDayKey);
      const reservedUsageSnap = await tx.get(reservedUsageRef);

      tx.update(operationRef, {
        status: params.status,
        completedAtMs: params.nowMs,
        errorCategory: params.errorCategory
      });

      if (quotaSnap.exists) {
        const quota = quotaSnap.data() as UserQuotaDoc;
        tx.update(quotaRef, {
          activeOperationsCount: Math.max(0, quota.activeOperationsCount - 1),
          lastUpdatedAtMs: params.nowMs
        });
      }

      if (reservedUsageSnap.exists) {
        const u = reservedUsageSnap.data() as SystemUsageDailyDoc;
        tx.update(reservedUsageRef, {
          activeReservedRequests: Math.max(0, (u.activeReservedRequests ?? 0) - 1),
          updatedAtMs: params.nowMs
        });
      }
    });
  }

  async getQuotaSnapshot(uid: string, nowMs: number): Promise<QuotaSnapshotResponse> {
    const [quotaSnap, entitlementSnap, controlSnap] = await Promise.all([
      this.db.collection("userQuotas").doc(uid).get(),
      this.db.collection("userEntitlements").doc(uid).get(),
      this.db.collection("systemConfig").doc("aiControl").get()
    ]);

    const quota = quotaSnap.exists
      ? (quotaSnap.data() as UserQuotaDoc)
      : createInitialUserQuotaDoc(uid, nowMs, this.config);
    const entitlement = entitlementSnap.exists
      ? (entitlementSnap.data() as UserEntitlementDoc)
      : createDefaultFreeEntitlementDoc(uid);
    const aiControl = parseSystemAiControlSafely(
      controlSnap.exists ? controlSnap.data() : null,
      nowMs,
      this.config.failClosedOnMissingConfig
    );

    return buildQuotaSnapshot(quota, entitlement, aiControl, this.config, nowMs);
  }
}
