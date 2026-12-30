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
  normalizeQuotaWindows,
  resolveEffectivePlan
} from "../quota/quotaPolicyEngine";
import {
  AiDocumentFeatureKey,
  AnalysisOperationType,
  ConsumeDocumentFeatureResponse,
  DocumentComparisonPairDoc,
  DocumentFeatureKey,
  DocumentFeatureRightDoc,
  DocumentFeatureRightsMap,
  DocumentFingerprintDoc,
  GatewayErrorCode,
  LocalDocumentFeatureKey,
  QuotaSnapshotResponse,
  RegisterDocumentScanResponse,
  SystemAiControlDoc,
  SystemUsageDailyDoc,
  TokenUsageMetadata,
  UserEntitlementDoc,
  UserOperationDoc,
  UserQuotaDoc
} from "../shared/types";

const MAX_SOURCE_FILE_HASH_ALIASES = 8;
const DEFAULT_FEATURE_LIMIT = 1;

export function aiFeatureKeyForOperation(
  operationType: AnalysisOperationType
): AiDocumentFeatureKey {
  switch (operationType) {
    case "DOCUMENT_ANALYSIS":
      return "aiAnalysis";
    case "DOCUMENT_RAG":
      return "documentQa";
    case "DOCUMENT_COMPARE":
      return "comparison";
  }
}

function buildFeatureRight(used: number, nowMs: number | null): DocumentFeatureRightDoc {
  const clampedUsed = Math.max(0, Math.min(DEFAULT_FEATURE_LIMIT, used));
  return {
    limit: DEFAULT_FEATURE_LIMIT,
    used: clampedUsed,
    lastUsedAtMs: clampedUsed > 0 ? nowMs : null
  };
}

function isFeatureRightExhausted(
  fpDoc: DocumentFingerprintDoc | undefined,
  featureKey: DocumentFeatureKey
): boolean {
  const current = fpDoc?.features?.[featureKey];
  if (!current) return false;
  const limit = current.limit > 0 ? current.limit : DEFAULT_FEATURE_LIMIT;
  return current.used >= limit;
}

function mergeSourceFileHashes(
  existing: readonly string[] | undefined,
  candidate: string | null
): string[] {
  const set = new Set<string>(existing ?? []);
  if (candidate) {
    set.add(candidate.trim().toLowerCase());
  }
  return Array.from(set).slice(0, MAX_SOURCE_FILE_HASH_ALIASES);
}

function withFeatureConsumed(
  existing: DocumentFeatureRightsMap | undefined,
  featureKey: DocumentFeatureKey,
  nowMs: number
): DocumentFeatureRightsMap {
  return {
    ...(existing ?? {}),
    [featureKey]: buildFeatureRight(1, nowMs)
  };
}

export interface ReserveOperationInput {
  readonly uid: string;
  readonly operationId: string;
  readonly operationType: AnalysisOperationType;
  readonly requestFingerprint: string;
  readonly documentFingerprint: string;
  readonly secondaryDocumentFingerprint?: string;
  readonly comparisonPairFingerprint?: string;
  readonly clientReportedHash: string | null;
  readonly secondaryClientReportedHash?: string | null;
  readonly isIntermediateChunk?: boolean;
  readonly estimatedInputTokens: number;
  readonly providerName: string;
  readonly modelName: string;
  readonly nowMs: number;
}

export interface RegisterDocumentScanInput {
  readonly uid: string;
  readonly operationId: string;
  readonly requestFingerprint: string;
  readonly documentFingerprint: string;
  readonly sourceFileHash: string | null;
  readonly extractionFeature: LocalDocumentFeatureKey;
  readonly nowMs: number;
}

export interface ConsumeDocumentFeatureInput {
  readonly uid: string;
  readonly operationId: string;
  readonly requestFingerprint: string;
  readonly documentFingerprint: string;
  readonly featureKey: LocalDocumentFeatureKey;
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
  registerDocumentScanAtomically(
    input: RegisterDocumentScanInput
  ): Promise<RegisterDocumentScanResponse>;
  consumeDocumentFeatureAtomically(
    input: ConsumeDocumentFeatureInput
  ): Promise<ConsumeDocumentFeatureResponse>;
  getQuotaSnapshot(uid: string, nowMs: number): Promise<QuotaSnapshotResponse>;
  recoverExpiredReservations(uid: string, nowMs: number): Promise<number>;
}

export function buildQuotaSnapshot(
  quota: UserQuotaDoc,
  entitlement: UserEntitlementDoc,
  aiControl: SystemAiControlDoc,
  config: CostGuardConfig,
  nowMs: number,
  knownDocuments?: readonly DocumentFingerprintDoc[]
): QuotaSnapshotResponse {
  const normalized = normalizeQuotaWindows(quota, nowMs);
  const effectivePlan = resolveEffectivePlan(entitlement, normalized.uid, nowMs);
  const isExpiredPaid =
    entitlement.tier !== "FREE" && effectivePlan === "FREE";
  const effectiveStatus = isExpiredPaid
    ? (entitlement.status === "REVOKED" ||
        entitlement.status === "ON_HOLD" ||
        entitlement.status === "PAUSED"
        ? entitlement.status
        : "EXPIRED")
    : effectivePlan === "FREE"
      ? "NONE"
      : entitlement.status;

  const aiAvailableForUser =
    aiControl.aiEnabled &&
    !aiControl.maintenanceMode &&
    (aiControl.internalTestOnly === true
      ? isServerVerifiedTestUid(normalized.uid, aiControl)
      : true);

  const knownDocumentFingerprints = knownDocuments
    ? knownDocuments.map((d) => d.fingerprint)
    : undefined;
  const documentFeatureRights = knownDocuments
    ? Object.fromEntries(
        knownDocuments.map((d) => [d.fingerprint, d.features ?? {}])
      )
    : undefined;

  const plusLimit = normalized.plusMonthlyDocumentLimit ?? config.plusMonthlyDocumentLimit;
  const samePlusCycle =
    effectivePlan === "PLUS" &&
    Boolean(entitlement.currentCycleId) &&
    normalized.plusCycleId === entitlement.currentCycleId;
  const plusUsed = samePlusCycle ? (normalized.plusCycleUsedDocuments ?? 0) : 0;

  return {
    uid: normalized.uid,
    planTier: effectivePlan,
    subscriptionStatus: effectiveStatus,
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
        : effectivePlan === "PRO"
          ? Math.max(config.maxDailyRequestsPerUser, 150)
          : config.maxDailyRequestsPerUser,
    dailyTokenCount: normalized.dailyTokenCount,
    dailyTokenLimit: config.maxDailyInputTokensPerUser,
    aiEnabled: aiAvailableForUser,
    verifiedAtMs: nowMs,
    policyVersion: 2,
    validUntilMs: entitlement.validUntilMs ?? null,
    autoRenewing: effectivePlan !== "FREE" && entitlement.autoRenewing === true,
    productId: effectivePlan !== "FREE" ? (entitlement.productId ?? null) : null,
    plusMonthlyDocumentLimit: plusLimit,
    plusCycleUsedDocuments: plusUsed,
    currentCycleId: effectivePlan === "PLUS" ? (entitlement.currentCycleId ?? normalized.plusCycleId ?? null) : null,
    entitlementRevision: entitlement.revision ?? 1,
    ...(knownDocumentFingerprints ? { knownDocumentFingerprints } : {}),
    ...(documentFeatureRights ? { documentFeatureRights } : {})
  };
}

/**
 * Saf TypeScript birim testleri için atomik bellek içi işlem deposu.
 * Firestore transaction semantiğini (idempotency, eşzamanlılık kilidi,
 * stale reservation kurtarma, geç gelen cevap koruması, benzersiz belge tarama ve
 * belge başına bağımsız özellik hakları) uygular.
 */
export class InMemoryReservationStore implements ReservationStore {
  public readonly quotas = new Map<string, UserQuotaDoc>();
  public readonly entitlements = new Map<string, UserEntitlementDoc>();
  public readonly operations = new Map<string, UserOperationDoc>();
  public readonly fingerprints = new Map<string, DocumentFingerprintDoc>();
  public readonly comparisonPairs = new Map<string, DocumentComparisonPairDoc>();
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

  private pairKey(uid: string, pairId: string): string {
    return `${uid}:${pairId}`;
  }

  private listUserFingerprints(uid: string): DocumentFingerprintDoc[] {
    const docs: DocumentFingerprintDoc[] = [];
    for (const doc of this.fingerprints.values()) {
      if (doc.uid === uid) docs.push(doc);
    }
    return docs;
  }

  private findFingerprintByContentOrFileAlias(
    uid: string,
    documentFingerprint: string,
    sourceFileHash: string | null
  ): DocumentFingerprintDoc | undefined {
    const exact = this.fingerprints.get(this.fpKey(uid, documentFingerprint));
    if (exact) return exact;
    if (!sourceFileHash) return undefined;
    for (const doc of this.fingerprints.values()) {
      if (doc.uid === uid && doc.sourceFileHashes?.includes(sourceFileHash)) {
        return doc;
      }
    }
    return undefined;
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

  async registerDocumentScanAtomically(
    input: RegisterDocumentScanInput
  ): Promise<RegisterDocumentScanResponse> {
    const { uid, operationId, nowMs } = input;
    const safeAiControl = this.readSafeAiControl(nowMs);
    const currentQuota =
      this.quotas.get(uid) ?? createInitialUserQuotaDoc(uid, nowMs, this.config);
    const entitlement =
      this.entitlements.get(uid) ?? createDefaultFreeEntitlementDoc(uid);

    const existingOp = this.operations.get(operationId);
    if (existingOp) {
      if (
        existingOp.uid !== uid ||
        existingOp.requestFingerprint !== input.requestFingerprint
      ) {
        throw new GatewayError({
          code: "IDEMPOTENCY_CONFLICT",
          userMessage: "Aynı tarama işlem kimliği farklı belge ile tekrar kullanılamaz."
        });
      }
      const existingFp = this.fingerprints.get(
        this.fpKey(uid, existingOp.documentFingerprint)
      );
      return {
        operationId,
        status: existingOp.consumesUniqueDocumentSlot ? "CONSUMED" : "ALREADY_COUNTED",
        consumedScanSlot: false,
        documentFingerprint: existingOp.documentFingerprint,
        featureRights: existingFp?.features ?? {},
        quotaSnapshot: buildQuotaSnapshot(
          currentQuota,
          entitlement,
          safeAiControl,
          this.config,
          nowMs,
          this.listUserFingerprints(uid)
        )
      };
    }

    const existingFp = this.findFingerprintByContentOrFileAlias(
      uid,
      input.documentFingerprint,
      input.sourceFileHash
    );
    const normalizedQuota = normalizeQuotaWindows(currentQuota, nowMs);
    const effectivePlan = resolveEffectivePlan(entitlement, uid, nowMs);

    if (existingFp) {
      const mergedAliases = mergeSourceFileHashes(
        existingFp.sourceFileHashes,
        input.sourceFileHash
      );
      const updatedFp: DocumentFingerprintDoc = {
        ...existingFp,
        lastAnalyzedAtMs: nowMs,
        scanConsumed: true,
        sourceFileHashes: mergedAliases
      };
      this.fingerprints.set(this.fpKey(uid, existingFp.fingerprint), updatedFp);
      this.operations.set(operationId, {
        operationId,
        uid,
        requestFingerprint: input.requestFingerprint,
        documentFingerprint: existingFp.fingerprint,
        operationType: "DOCUMENT_SCAN",
        featureKey: input.extractionFeature,
        status: "COMPLETED",
        consumesUniqueDocumentSlot: false,
        reservedAtMs: nowMs,
        completedAtMs: nowMs,
        expirationAtMs: nowMs,
        inputTokenEstimate: 0,
        actualInputTokens: 0,
        actualOutputTokens: 0,
        thinkingTokens: 0,
        provider: "DOCUMENT_SCAN",
        model: "local",
        errorCategory: null
      });
      return {
        operationId,
        status: "ALREADY_COUNTED",
        consumedScanSlot: false,
        documentFingerprint: existingFp.fingerprint,
        featureRights: updatedFp.features ?? {},
        quotaSnapshot: buildQuotaSnapshot(
          normalizedQuota,
          entitlement,
          safeAiControl,
          this.config,
          nowMs,
          this.listUserFingerprints(uid)
        )
      };
    }

    if (
      effectivePlan === "FREE" &&
      normalizedQuota.consumedUniqueDocuments >= normalizedQuota.freeUniqueDocumentLimit
    ) {
      throw new GatewayError({
        code: "QUOTA_EXHAUSTED",
        userMessage:
          `Ücretsiz plandaki ${normalizedQuota.freeUniqueDocumentLimit} benzersiz belge tarama hakkınız doldu. ` +
          "Mevcut belgelerinizin kullanılmamış özelliklerini kullanmaya devam edebilirsiniz."
      });
    }

    const plusLimit =
      normalizedQuota.plusMonthlyDocumentLimit ?? this.config.plusMonthlyDocumentLimit;
    const activeCycleId = entitlement.currentCycleId ?? normalizedQuota.plusCycleId ?? normalizedQuota.monthKeyUtc;
    const currentPlusUsed =
      normalizedQuota.plusCycleId === activeCycleId
        ? (normalizedQuota.plusCycleUsedDocuments ?? 0)
        : 0;

    if (effectivePlan === "PLUS" && currentPlusUsed >= plusLimit) {
      throw new GatewayError({
        code: "QUOTA_EXHAUSTED",
        userMessage:
          `ANLA Plus aylık ${plusLimit} benzersiz belge tarama hakkınız doldu. ` +
          "Mevcut belgelerinizin kullanılmamış özelliklerini kullanmaya devam edebilirsiniz."
      });
    }

    const nextConsumed =
      effectivePlan === "FREE"
        ? Math.min(
            normalizedQuota.freeUniqueDocumentLimit,
            normalizedQuota.consumedUniqueDocuments + 1
          )
        : normalizedQuota.consumedUniqueDocuments;
    const nextPlusUsed =
      effectivePlan === "PLUS" ? Math.min(plusLimit, currentPlusUsed + 1) : (normalizedQuota.plusCycleUsedDocuments ?? 0);
    const updatedQuota: UserQuotaDoc = {
      ...normalizedQuota,
      planTier: effectivePlan,
      quotaVersion: 2,
      consumedUniqueDocuments: nextConsumed,
      remainingUniqueDocuments: Math.max(
        0,
        normalizedQuota.freeUniqueDocumentLimit - nextConsumed
      ),
      plusMonthlyDocumentLimit: plusLimit,
      plusCycleId: effectivePlan === "PLUS" ? activeCycleId : (normalizedQuota.plusCycleId ?? null),
      plusCycleUsedDocuments: nextPlusUsed,
      lastUpdatedAtMs: nowMs
    };

    const initialFeatures = withFeatureConsumed(
      undefined,
      input.extractionFeature,
      nowMs
    );
    const newFpDoc: DocumentFingerprintDoc = {
      uid,
      fingerprint: input.documentFingerprint,
      clientReportedHash: input.sourceFileHash,
      firstConsumedAtMs: nowMs,
      lastAnalyzedAtMs: nowMs,
      analysisCount: 0,
      scanConsumed: true,
      sourceFileHashes: mergeSourceFileHashes(undefined, input.sourceFileHash),
      features: initialFeatures
    };

    this.quotas.set(uid, updatedQuota);
    this.entitlements.set(uid, entitlement);
    this.fingerprints.set(this.fpKey(uid, input.documentFingerprint), newFpDoc);
    this.operations.set(operationId, {
      operationId,
      uid,
      requestFingerprint: input.requestFingerprint,
      documentFingerprint: input.documentFingerprint,
      operationType: "DOCUMENT_SCAN",
      featureKey: input.extractionFeature,
      status: "COMPLETED",
      consumesUniqueDocumentSlot: effectivePlan === "FREE",
      reservedAtMs: nowMs,
      completedAtMs: nowMs,
      expirationAtMs: nowMs,
      inputTokenEstimate: 0,
      actualInputTokens: 0,
      actualOutputTokens: 0,
      thinkingTokens: 0,
      provider: "DOCUMENT_SCAN",
      model: "local",
      errorCategory: null
    });

    return {
      operationId,
      status: "CONSUMED",
      consumedScanSlot: effectivePlan === "FREE",
      documentFingerprint: input.documentFingerprint,
      featureRights: initialFeatures,
      quotaSnapshot: buildQuotaSnapshot(
        updatedQuota,
        entitlement,
        safeAiControl,
        this.config,
        nowMs,
        this.listUserFingerprints(uid)
      )
    };
  }

  async consumeDocumentFeatureAtomically(
    input: ConsumeDocumentFeatureInput
  ): Promise<ConsumeDocumentFeatureResponse> {
    const { uid, operationId, nowMs } = input;
    const safeAiControl = this.readSafeAiControl(nowMs);
    const quota =
      this.quotas.get(uid) ?? createInitialUserQuotaDoc(uid, nowMs, this.config);
    const entitlement =
      this.entitlements.get(uid) ?? createDefaultFreeEntitlementDoc(uid);

    const existingOp = this.operations.get(operationId);
    if (existingOp) {
      if (
        existingOp.uid !== uid ||
        existingOp.requestFingerprint !== input.requestFingerprint
      ) {
        throw new GatewayError({
          code: "IDEMPOTENCY_CONFLICT",
          userMessage: "Aynı özellik işlem kimliği farklı içerik ile tekrar kullanılamaz."
        });
      }
      const fpDoc = this.fingerprints.get(this.fpKey(uid, input.documentFingerprint));
      return {
        operationId,
        status: "ALREADY_USED",
        consumedFeatureRight: false,
        documentFingerprint: input.documentFingerprint,
        featureKey: input.featureKey,
        featureRights: fpDoc?.features ?? {},
        quotaSnapshot: buildQuotaSnapshot(
          quota,
          entitlement,
          safeAiControl,
          this.config,
          nowMs,
          this.listUserFingerprints(uid)
        )
      };
    }

    const fpKey = this.fpKey(uid, input.documentFingerprint);
    const fpDoc = this.fingerprints.get(fpKey);
    if (!fpDoc) {
      throw new GatewayError({
        code: "INVALID_REQUEST",
        userMessage: "Bu belge henüz hesabınızda kayıtlı değil. Önce belgeyi tarayın veya seçin."
      });
    }

    if (isFeatureRightExhausted(fpDoc, input.featureKey)) {
      return {
        operationId,
        status: "ALREADY_USED",
        consumedFeatureRight: false,
        documentFingerprint: input.documentFingerprint,
        featureKey: input.featureKey,
        featureRights: fpDoc.features ?? {},
        quotaSnapshot: buildQuotaSnapshot(
          quota,
          entitlement,
          safeAiControl,
          this.config,
          nowMs,
          this.listUserFingerprints(uid)
        )
      };
    }

    const updatedFeatures = withFeatureConsumed(fpDoc.features, input.featureKey, nowMs);
    const updatedFp: DocumentFingerprintDoc = {
      ...fpDoc,
      lastAnalyzedAtMs: nowMs,
      features: updatedFeatures
    };
    this.fingerprints.set(fpKey, updatedFp);
    this.operations.set(operationId, {
      operationId,
      uid,
      requestFingerprint: input.requestFingerprint,
      documentFingerprint: input.documentFingerprint,
      operationType: "DOCUMENT_FEATURE_CONSUME",
      featureKey: input.featureKey,
      status: "COMPLETED",
      consumesUniqueDocumentSlot: false,
      reservedAtMs: nowMs,
      completedAtMs: nowMs,
      expirationAtMs: nowMs,
      inputTokenEstimate: 0,
      actualInputTokens: 0,
      actualOutputTokens: 0,
      thinkingTokens: 0,
      provider: "LOCAL_FEATURE",
      model: "local",
      errorCategory: null
    });

    return {
      operationId,
      status: "CONSUMED",
      consumedFeatureRight: true,
      documentFingerprint: input.documentFingerprint,
      featureKey: input.featureKey,
      featureRights: updatedFeatures,
      quotaSnapshot: buildQuotaSnapshot(
        quota,
        entitlement,
        safeAiControl,
        this.config,
        nowMs,
        this.listUserFingerprints(uid)
      )
    };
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
            nowMs,
            this.listUserFingerprints(uid)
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
    const aiFeatureKey = aiFeatureKeyForOperation(input.operationType);

    // Kayıtlı belgeyi sunucu parmak izi (veya yalnızca bu kullanıcıda kayıtlı istemci eşleşmesi) üzerinden çöz
    const resolvedPrimaryFp =
      this.fingerprints.get(this.fpKey(uid, input.documentFingerprint)) ??
      (input.clientReportedHash
        ? this.fingerprints.get(this.fpKey(uid, input.clientReportedHash))
        : undefined);
    const effectivePrimaryDocId = resolvedPrimaryFp?.fingerprint ?? input.documentFingerprint;

    const resolvedSecondaryFp =
      (input.secondaryDocumentFingerprint
        ? this.fingerprints.get(this.fpKey(uid, input.secondaryDocumentFingerprint))
        : undefined) ??
      (input.secondaryClientReportedHash
        ? this.fingerprints.get(this.fpKey(uid, input.secondaryClientReportedHash))
        : undefined);

    const isKnownDocument =
      input.operationType === "DOCUMENT_COMPARE"
        ? Boolean(resolvedPrimaryFp && resolvedSecondaryFp)
        : Boolean(resolvedPrimaryFp);

    // Önce güvenlik, bakım/kill-switch, global/rate limit ve FREE kota politikasını değerlendir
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

    // Belge başına bağımsız AI özellik hakkı (limit = 1) kontrolü (ara parçalar hariç)
    if (!input.isIntermediateChunk) {
      if (input.operationType === "DOCUMENT_COMPARE") {
        const pairAlreadyCompared = input.comparisonPairFingerprint
          ? this.comparisonPairs.has(this.pairKey(uid, input.comparisonPairFingerprint))
          : false;
        if (
          pairAlreadyCompared ||
          isFeatureRightExhausted(resolvedPrimaryFp, "comparison") ||
          isFeatureRightExhausted(resolvedSecondaryFp, "comparison")
        ) {
          throw new GatewayError({
            code: "FEATURE_RIGHT_EXHAUSTED",
            userMessage:
              "Bu belgelerden en az biri için karşılaştırma özelliği hakkı (1/1) daha önce kullanıldı."
          });
        }
      } else if (isFeatureRightExhausted(resolvedPrimaryFp, aiFeatureKey)) {
        const featureLabel =
          aiFeatureKey === "documentQa"
            ? "belgeye soru sorma"
            : "yapay zekâ analizi";
        throw new GatewayError({
          code: "FEATURE_RIGHT_EXHAUSTED",
          userMessage: `Bu belge için ${featureLabel} hakkı (1/1) daha önce kullanıldı. Kayıtlı sonucunuzu görüntüleyebilirsiniz.`
        });
      }
    }

    const operation: UserOperationDoc = {
      operationId,
      uid,
      requestFingerprint: input.requestFingerprint,
      documentFingerprint: effectivePrimaryDocId,
      secondaryDocumentFingerprint: resolvedSecondaryFp?.fingerprint ?? input.secondaryDocumentFingerprint ?? null,
      comparisonPairFingerprint: input.comparisonPairFingerprint ?? null,
      operationType: input.operationType,
      featureKey: aiFeatureKey,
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
    const featureKeyToCommit = op.featureKey ?? undefined;
    let consumedUniqueDocuments = normalizedQuota.consumedUniqueDocuments;

    // Uzun belge ara parçalarında (isIntermediateChunk -> consumesUniqueDocumentSlot=false ve !existingFp)
    // özellik hakkı yalnızca final sentezde tüketilir; kayıtlı veya tek parça belgede commit anında 1→0 işaretlenir.
    const shouldMarkFeatureUsed =
      Boolean(featureKeyToCommit) &&
      (Boolean(existingFp) || op.consumesUniqueDocumentSlot || op.operationType !== "DOCUMENT_ANALYSIS");

    if (!existingFp && op.consumesUniqueDocumentSlot) {
      this.fingerprints.set(fpLookupKey, {
        uid: params.uid,
        fingerprint: op.documentFingerprint,
        clientReportedHash: null,
        firstConsumedAtMs: params.nowMs,
        lastAnalyzedAtMs: params.nowMs,
        analysisCount: 1,
        scanConsumed: true,
        features: shouldMarkFeatureUsed && featureKeyToCommit
          ? withFeatureConsumed(undefined, featureKeyToCommit, params.nowMs)
          : undefined
      });
      consumedUniqueDocuments = Math.min(
        normalizedQuota.freeUniqueDocumentLimit,
        consumedUniqueDocuments + 1
      );
    } else if (existingFp) {
      this.fingerprints.set(fpLookupKey, {
        ...existingFp,
        lastAnalyzedAtMs: params.nowMs,
        analysisCount: existingFp.analysisCount + 1,
        features:
          shouldMarkFeatureUsed && featureKeyToCommit
            ? withFeatureConsumed(existingFp.features, featureKeyToCommit, params.nowMs)
            : existingFp.features
      });
    }

    if (op.operationType === "DOCUMENT_COMPARE") {
      if (op.secondaryDocumentFingerprint) {
        const secKey = this.fpKey(params.uid, op.secondaryDocumentFingerprint);
        const existingSec = this.fingerprints.get(secKey);
        if (existingSec) {
          this.fingerprints.set(secKey, {
            ...existingSec,
            lastAnalyzedAtMs: params.nowMs,
            analysisCount: existingSec.analysisCount + 1,
            features: withFeatureConsumed(existingSec.features, "comparison", params.nowMs)
          });
        }
      }
      if (op.comparisonPairFingerprint) {
        this.comparisonPairs.set(
          this.pairKey(params.uid, op.comparisonPairFingerprint),
          {
            uid: params.uid,
            pairId: op.comparisonPairFingerprint,
            documentFingerprints: [
              op.documentFingerprint,
              op.secondaryDocumentFingerprint ?? op.documentFingerprint
            ],
            completedAtMs: params.nowMs,
            lastAccessedAtMs: params.nowMs
          }
        );
      }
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
      params.nowMs,
      this.listUserFingerprints(params.uid)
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
    return buildQuotaSnapshot(
      quota,
      entitlement,
      safeAiControl,
      this.config,
      nowMs,
      this.listUserFingerprints(uid)
    );
  }
}

/**
 * Cloud Firestore atomik transaction uygulaması (Emulator ve Production).
 * NOT: Gemini API çağrısı ASLA Firestore transaction bloğu içinde çalıştırılmaz.
 */
export class FirestoreReservationStore implements ReservationStore {
  constructor(
    private readonly db: Firestore,
    private readonly config: CostGuardConfig
  ) {}

  private async listUserFingerprintsOutsideTx(uid: string): Promise<DocumentFingerprintDoc[]> {
    const snap = await this.db
      .collection("userDocumentFingerprints")
      .doc(uid)
      .collection("items")
      .limit(200)
      .get();
    return snap.docs.map((d) => d.data() as DocumentFingerprintDoc);
  }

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

  async registerDocumentScanAtomically(
    input: RegisterDocumentScanInput
  ): Promise<RegisterDocumentScanResponse> {
    const { uid, operationId, nowMs } = input;
    const quotaRef = this.db.collection("userQuotas").doc(uid);
    const entitlementRef = this.db.collection("userEntitlements").doc(uid);
    const operationRef = this.db.collection("userOperations").doc(operationId);
    const controlRef = this.db.collection("systemConfig").doc("aiControl");
    const itemsCol = this.db
      .collection("userDocumentFingerprints")
      .doc(uid)
      .collection("items");
    const fpRef = itemsCol.doc(input.documentFingerprint);

    const txResult = await this.db.runTransaction(async (tx) => {
      const [quotaSnap, entitlementSnap, opSnap, fpSnap, controlSnap, aliasSnap] =
        await Promise.all([
          tx.get(quotaRef),
          tx.get(entitlementRef),
          tx.get(operationRef),
          tx.get(fpRef),
          tx.get(controlRef),
          input.sourceFileHash
            ? tx.get(
                itemsCol
                  .where("sourceFileHashes", "array-contains", input.sourceFileHash)
                  .limit(1)
              )
            : Promise.resolve(null)
        ]);

      const aiControl = parseSystemAiControlSafely(
        controlSnap.exists ? controlSnap.data() : null,
        nowMs,
        this.config.failClosedOnMissingConfig
      );
      const quota: UserQuotaDoc = quotaSnap.exists
        ? (quotaSnap.data() as UserQuotaDoc)
        : createInitialUserQuotaDoc(uid, nowMs, this.config);
      const entitlement: UserEntitlementDoc = entitlementSnap.exists
        ? (entitlementSnap.data() as UserEntitlementDoc)
        : createDefaultFreeEntitlementDoc(uid);
      const normalizedQuota = normalizeQuotaWindows(quota, nowMs);

      if (opSnap.exists) {
        const existingOp = opSnap.data() as UserOperationDoc;
        if (
          existingOp.uid !== uid ||
          existingOp.requestFingerprint !== input.requestFingerprint
        ) {
          throw new GatewayError({
            code: "IDEMPOTENCY_CONFLICT",
            userMessage: "Aynı tarama işlem kimliği farklı belge ile tekrar kullanılamaz."
          });
        }
        const existingData = fpSnap.exists
          ? (fpSnap.data() as DocumentFingerprintDoc)
          : undefined;
        return {
          status: existingOp.consumesUniqueDocumentSlot
            ? ("CONSUMED" as const)
            : ("ALREADY_COUNTED" as const),
          consumedScanSlot: false,
          documentFingerprint: existingOp.documentFingerprint,
          featureRights: existingData?.features ?? {},
          quota: normalizedQuota,
          entitlement,
          aiControl
        };
      }

      const matchedSnap = fpSnap.exists
        ? fpSnap
        : aliasSnap && !aliasSnap.empty
          ? aliasSnap.docs[0]
          : null;

      if (matchedSnap && matchedSnap.exists) {
        const existingFp = matchedSnap.data() as DocumentFingerprintDoc;
        const mergedAliases = mergeSourceFileHashes(
          existingFp.sourceFileHashes,
          input.sourceFileHash
        );
        tx.update(matchedSnap.ref, {
          lastAnalyzedAtMs: nowMs,
          scanConsumed: true,
          sourceFileHashes: mergedAliases
        });
        tx.set(operationRef, {
          operationId,
          uid,
          requestFingerprint: input.requestFingerprint,
          documentFingerprint: existingFp.fingerprint,
          operationType: "DOCUMENT_SCAN",
          featureKey: input.extractionFeature,
          status: "COMPLETED",
          consumesUniqueDocumentSlot: false,
          reservedAtMs: nowMs,
          completedAtMs: nowMs,
          expirationAtMs: nowMs,
          inputTokenEstimate: 0,
          actualInputTokens: 0,
          actualOutputTokens: 0,
          thinkingTokens: 0,
          provider: "DOCUMENT_SCAN",
          model: "local",
          errorCategory: null
        } satisfies UserOperationDoc);
        return {
          status: "ALREADY_COUNTED" as const,
          consumedScanSlot: false,
          documentFingerprint: existingFp.fingerprint,
          featureRights: existingFp.features ?? {},
          quota: normalizedQuota,
          entitlement,
          aiControl
        };
      }

      const effectivePlan = resolveEffectivePlan(entitlement, uid, nowMs);
      if (
        effectivePlan === "FREE" &&
        normalizedQuota.consumedUniqueDocuments >= normalizedQuota.freeUniqueDocumentLimit
      ) {
        throw new GatewayError({
          code: "QUOTA_EXHAUSTED",
          userMessage:
            `Ücretsiz plandaki ${normalizedQuota.freeUniqueDocumentLimit} benzersiz belge tarama hakkınız doldu. ` +
            "Mevcut belgelerinizin kullanılmamış özelliklerini kullanmaya devam edebilirsiniz."
        });
      }

      const plusLimit =
        normalizedQuota.plusMonthlyDocumentLimit ?? this.config.plusMonthlyDocumentLimit;
      const activeCycleId =
        entitlement.currentCycleId ?? normalizedQuota.plusCycleId ?? normalizedQuota.monthKeyUtc;
      const currentPlusUsed =
        normalizedQuota.plusCycleId === activeCycleId
          ? (normalizedQuota.plusCycleUsedDocuments ?? 0)
          : 0;

      if (effectivePlan === "PLUS" && currentPlusUsed >= plusLimit) {
        throw new GatewayError({
          code: "QUOTA_EXHAUSTED",
          userMessage:
            `ANLA Plus aylık ${plusLimit} benzersiz belge tarama hakkınız doldu. ` +
            "Mevcut belgelerinizin kullanılmamış özelliklerini kullanmaya devam edebilirsiniz."
        });
      }

      const nextConsumed =
        effectivePlan === "FREE"
          ? Math.min(
              normalizedQuota.freeUniqueDocumentLimit,
              normalizedQuota.consumedUniqueDocuments + 1
            )
          : normalizedQuota.consumedUniqueDocuments;
      const nextPlusUsed =
        effectivePlan === "PLUS"
          ? Math.min(plusLimit, currentPlusUsed + 1)
          : (normalizedQuota.plusCycleUsedDocuments ?? 0);
      const updatedQuota: UserQuotaDoc = {
        ...normalizedQuota,
        planTier: effectivePlan,
        quotaVersion: 2,
        consumedUniqueDocuments: nextConsumed,
        remainingUniqueDocuments: Math.max(
          0,
          normalizedQuota.freeUniqueDocumentLimit - nextConsumed
        ),
        plusMonthlyDocumentLimit: plusLimit,
        plusCycleId: effectivePlan === "PLUS" ? activeCycleId : (normalizedQuota.plusCycleId ?? null),
        plusCycleUsedDocuments: nextPlusUsed,
        lastUpdatedAtMs: nowMs
      };
      const initialFeatures = withFeatureConsumed(
        undefined,
        input.extractionFeature,
        nowMs
      );
      const newFpDoc: DocumentFingerprintDoc = {
        uid,
        fingerprint: input.documentFingerprint,
        clientReportedHash: input.sourceFileHash,
        firstConsumedAtMs: nowMs,
        lastAnalyzedAtMs: nowMs,
        analysisCount: 0,
        scanConsumed: true,
        sourceFileHashes: mergeSourceFileHashes(undefined, input.sourceFileHash),
        features: initialFeatures
      };

      tx.set(quotaRef, updatedQuota);
      if (!entitlementSnap.exists) {
        tx.set(entitlementRef, entitlement);
      }
      tx.set(fpRef, newFpDoc);
      tx.set(operationRef, {
        operationId,
        uid,
        requestFingerprint: input.requestFingerprint,
        documentFingerprint: input.documentFingerprint,
        operationType: "DOCUMENT_SCAN",
        featureKey: input.extractionFeature,
        status: "COMPLETED",
        consumesUniqueDocumentSlot: effectivePlan === "FREE",
        reservedAtMs: nowMs,
        completedAtMs: nowMs,
        expirationAtMs: nowMs,
        inputTokenEstimate: 0,
        actualInputTokens: 0,
        actualOutputTokens: 0,
        thinkingTokens: 0,
        provider: "DOCUMENT_SCAN",
        model: "local",
        errorCategory: null
      } satisfies UserOperationDoc);

      return {
        status: "CONSUMED" as const,
        consumedScanSlot: effectivePlan === "FREE",
        documentFingerprint: input.documentFingerprint,
        featureRights: initialFeatures,
        quota: updatedQuota,
        entitlement,
        aiControl
      };
    });

    const knownDocs = await this.listUserFingerprintsOutsideTx(uid);
    return {
      operationId,
      status: txResult.status,
      consumedScanSlot: txResult.consumedScanSlot,
      documentFingerprint: txResult.documentFingerprint,
      featureRights: txResult.featureRights,
      quotaSnapshot: buildQuotaSnapshot(
        txResult.quota,
        txResult.entitlement,
        txResult.aiControl,
        this.config,
        nowMs,
        knownDocs
      )
    };
  }

  async consumeDocumentFeatureAtomically(
    input: ConsumeDocumentFeatureInput
  ): Promise<ConsumeDocumentFeatureResponse> {
    const { uid, operationId, nowMs } = input;
    const quotaRef = this.db.collection("userQuotas").doc(uid);
    const entitlementRef = this.db.collection("userEntitlements").doc(uid);
    const operationRef = this.db.collection("userOperations").doc(operationId);
    const controlRef = this.db.collection("systemConfig").doc("aiControl");
    const fpRef = this.db
      .collection("userDocumentFingerprints")
      .doc(uid)
      .collection("items")
      .doc(input.documentFingerprint);

    const txResult = await this.db.runTransaction(async (tx) => {
      const [quotaSnap, entitlementSnap, opSnap, fpSnap, controlSnap] =
        await Promise.all([
          tx.get(quotaRef),
          tx.get(entitlementRef),
          tx.get(operationRef),
          tx.get(fpRef),
          tx.get(controlRef)
        ]);

      const aiControl = parseSystemAiControlSafely(
        controlSnap.exists ? controlSnap.data() : null,
        nowMs,
        this.config.failClosedOnMissingConfig
      );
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
            userMessage: "Aynı özellik işlem kimliği farklı içerik ile tekrar kullanılamaz."
          });
        }
        const fpData = fpSnap.exists
          ? (fpSnap.data() as DocumentFingerprintDoc)
          : undefined;
        return {
          status: "ALREADY_USED" as const,
          consumedFeatureRight: false,
          featureRights: fpData?.features ?? {},
          quota,
          entitlement,
          aiControl
        };
      }

      if (!fpSnap.exists) {
        throw new GatewayError({
          code: "INVALID_REQUEST",
          userMessage: "Bu belge henüz hesabınızda kayıtlı değil. Önce belgeyi tarayın veya seçin."
        });
      }

      const fpDoc = fpSnap.data() as DocumentFingerprintDoc;
      if (isFeatureRightExhausted(fpDoc, input.featureKey)) {
        return {
          status: "ALREADY_USED" as const,
          consumedFeatureRight: false,
          featureRights: fpDoc.features ?? {},
          quota,
          entitlement,
          aiControl
        };
      }

      const updatedFeatures = withFeatureConsumed(fpDoc.features, input.featureKey, nowMs);
      tx.update(fpRef, {
        lastAnalyzedAtMs: nowMs,
        features: updatedFeatures
      });
      tx.set(operationRef, {
        operationId,
        uid,
        requestFingerprint: input.requestFingerprint,
        documentFingerprint: input.documentFingerprint,
        operationType: "DOCUMENT_FEATURE_CONSUME",
        featureKey: input.featureKey,
        status: "COMPLETED",
        consumesUniqueDocumentSlot: false,
        reservedAtMs: nowMs,
        completedAtMs: nowMs,
        expirationAtMs: nowMs,
        inputTokenEstimate: 0,
        actualInputTokens: 0,
        actualOutputTokens: 0,
        thinkingTokens: 0,
        provider: "LOCAL_FEATURE",
        model: "local",
        errorCategory: null
      } satisfies UserOperationDoc);

      return {
        status: "CONSUMED" as const,
        consumedFeatureRight: true,
        featureRights: updatedFeatures,
        quota,
        entitlement,
        aiControl
      };
    });

    const knownDocs = await this.listUserFingerprintsOutsideTx(uid);
    return {
      operationId,
      status: txResult.status,
      consumedFeatureRight: txResult.consumedFeatureRight,
      documentFingerprint: input.documentFingerprint,
      featureKey: input.featureKey,
      featureRights: txResult.featureRights,
      quotaSnapshot: buildQuotaSnapshot(
        txResult.quota,
        txResult.entitlement,
        txResult.aiControl,
        this.config,
        nowMs,
        knownDocs
      )
    };
  }

  async reserveAtomically(input: ReserveOperationInput): Promise<ReserveOperationResult> {
    const { uid, operationId, nowMs } = input;
    const dayKey = utcDayKey(nowMs);

    const quotaRef = this.db.collection("userQuotas").doc(uid);
    const entitlementRef = this.db.collection("userEntitlements").doc(uid);
    const operationRef = this.db.collection("userOperations").doc(operationId);
    const itemsCol = this.db
      .collection("userDocumentFingerprints")
      .doc(uid)
      .collection("items");
    const fpRef = itemsCol.doc(input.documentFingerprint);
    const clientFpRef =
      input.clientReportedHash && input.clientReportedHash !== input.documentFingerprint
        ? itemsCol.doc(input.clientReportedHash)
        : null;
    const secFpRef = input.secondaryDocumentFingerprint
      ? itemsCol.doc(input.secondaryDocumentFingerprint)
      : null;
    const secClientFpRef =
      input.secondaryClientReportedHash &&
      input.secondaryClientReportedHash !== input.secondaryDocumentFingerprint
        ? itemsCol.doc(input.secondaryClientReportedHash)
        : null;
    const pairRef = input.comparisonPairFingerprint
      ? this.db
          .collection("userDocumentComparisons")
          .doc(uid)
          .collection("pairs")
          .doc(input.comparisonPairFingerprint)
      : null;
    const controlRef = this.db.collection("systemConfig").doc("aiControl");
    const globalUsageRef = this.db.collection("systemUsage").doc(dayKey);

    return this.db.runTransaction(async (tx) => {
      const [
        quotaSnap,
        entitlementSnap,
        opSnap,
        fpSnap,
        clientFpSnap,
        secFpSnap,
        secClientFpSnap,
        pairSnap,
        controlSnap,
        globalSnap
      ] = await Promise.all([
        tx.get(quotaRef),
        tx.get(entitlementRef),
        tx.get(operationRef),
        tx.get(fpRef),
        clientFpRef ? tx.get(clientFpRef) : Promise.resolve(null),
        secFpRef ? tx.get(secFpRef) : Promise.resolve(null),
        secClientFpRef ? tx.get(secClientFpRef) : Promise.resolve(null),
        pairRef ? tx.get(pairRef) : Promise.resolve(null),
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

      const resolvedPrimaryFp = fpSnap.exists
        ? (fpSnap.data() as DocumentFingerprintDoc)
        : clientFpSnap?.exists
          ? (clientFpSnap.data() as DocumentFingerprintDoc)
          : undefined;
      const effectivePrimaryDocId = resolvedPrimaryFp?.fingerprint ?? input.documentFingerprint;

      const resolvedSecondaryFp = secFpSnap?.exists
        ? (secFpSnap.data() as DocumentFingerprintDoc)
        : secClientFpSnap?.exists
          ? (secClientFpSnap.data() as DocumentFingerprintDoc)
          : undefined;

      const isKnownDocument =
        input.operationType === "DOCUMENT_COMPARE"
          ? Boolean(resolvedPrimaryFp && resolvedSecondaryFp)
          : Boolean(resolvedPrimaryFp);

      const aiFeatureKey = aiFeatureKeyForOperation(input.operationType);
      const normalizedQuota = normalizeQuotaWindows(quota, nowMs);
      const evaluation = evaluateServerQuotaPolicy({
        uid,
        nowMs,
        config: this.config,
        aiControl,
        globalUsage,
        userQuota: normalizedQuota,
        entitlement,
        isKnownDocumentFingerprint: isKnownDocument,
        isIntermediateChunk: input.isIntermediateChunk,
        estimatedInputTokens: input.estimatedInputTokens
      });

      if (!input.isIntermediateChunk) {
        if (input.operationType === "DOCUMENT_COMPARE") {
          if (
            pairSnap?.exists ||
            isFeatureRightExhausted(resolvedPrimaryFp, "comparison") ||
            isFeatureRightExhausted(resolvedSecondaryFp, "comparison")
          ) {
            throw new GatewayError({
              code: "FEATURE_RIGHT_EXHAUSTED",
              userMessage:
                "Bu belgelerden en az biri için karşılaştırma özelliği hakkı (1/1) daha önce kullanıldı."
            });
          }
        } else if (isFeatureRightExhausted(resolvedPrimaryFp, aiFeatureKey)) {
          const featureLabel =
            aiFeatureKey === "documentQa"
              ? "belgeye soru sorma"
              : "yapay zekâ analizi";
          throw new GatewayError({
            code: "FEATURE_RIGHT_EXHAUSTED",
            userMessage: `Bu belge için ${featureLabel} hakkı (1/1) daha önce kullanıldı. Kayıtlı sonucunuzu görüntüleyebilirsiniz.`
          });
        }
      }

      const operation: UserOperationDoc = {
        operationId,
        uid,
        requestFingerprint: input.requestFingerprint,
        documentFingerprint: effectivePrimaryDocId,
        secondaryDocumentFingerprint:
          resolvedSecondaryFp?.fingerprint ?? input.secondaryDocumentFingerprint ?? null,
        comparisonPairFingerprint: input.comparisonPairFingerprint ?? null,
        operationType: input.operationType,
        featureKey: aiFeatureKey,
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

    const committed = await this.db.runTransaction(async (tx) => {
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

      const itemsCol = this.db
        .collection("userDocumentFingerprints")
        .doc(params.uid)
        .collection("items");
      const fpRef = itemsCol.doc(op.documentFingerprint);
      const secFpRef =
        op.operationType === "DOCUMENT_COMPARE" && op.secondaryDocumentFingerprint
          ? itemsCol.doc(op.secondaryDocumentFingerprint)
          : null;
      const reservedDayKey = utcDayKey(op.reservedAtMs);
      const reservedUsageRef =
        reservedDayKey === dayKey
          ? null
          : this.db.collection("systemUsage").doc(reservedDayKey);

      const [fpSnap, secFpSnap, prevDayUsageSnap] = await Promise.all([
        tx.get(fpRef),
        secFpRef ? tx.get(secFpRef) : Promise.resolve(null),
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

      const featureKeyToCommit = op.featureKey ?? undefined;
      const shouldMarkFeatureUsed =
        Boolean(featureKeyToCommit) &&
        (fpSnap.exists || op.consumesUniqueDocumentSlot || op.operationType !== "DOCUMENT_ANALYSIS");

      let consumedUniqueDocuments = normalizedQuota.consumedUniqueDocuments;
      if (!fpSnap.exists && op.consumesUniqueDocumentSlot) {
        const fpDoc: DocumentFingerprintDoc = {
          uid: params.uid,
          fingerprint: op.documentFingerprint,
          clientReportedHash: null,
          firstConsumedAtMs: params.nowMs,
          lastAnalyzedAtMs: params.nowMs,
          analysisCount: 1,
          scanConsumed: true,
          ...(shouldMarkFeatureUsed && featureKeyToCommit
            ? { features: withFeatureConsumed(undefined, featureKeyToCommit, params.nowMs) }
            : {})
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
          analysisCount: existingFp.analysisCount + 1,
          ...(shouldMarkFeatureUsed && featureKeyToCommit
            ? {
                features: withFeatureConsumed(
                  existingFp.features,
                  featureKeyToCommit,
                  params.nowMs
                )
              }
            : {})
        });
      }

      if (op.operationType === "DOCUMENT_COMPARE") {
        if (secFpRef && secFpSnap?.exists) {
          const existingSec = secFpSnap.data() as DocumentFingerprintDoc;
          tx.update(secFpRef, {
            lastAnalyzedAtMs: params.nowMs,
            analysisCount: existingSec.analysisCount + 1,
            features: withFeatureConsumed(existingSec.features, "comparison", params.nowMs)
          });
        }
        if (op.comparisonPairFingerprint) {
          const pairRef = this.db
            .collection("userDocumentComparisons")
            .doc(params.uid)
            .collection("pairs")
            .doc(op.comparisonPairFingerprint);
          tx.set(pairRef, {
            uid: params.uid,
            pairId: op.comparisonPairFingerprint,
            documentFingerprints: [
              op.documentFingerprint,
              op.secondaryDocumentFingerprint ?? op.documentFingerprint
            ],
            completedAtMs: params.nowMs,
            lastAccessedAtMs: params.nowMs
          } satisfies DocumentComparisonPairDoc);
        }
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

      return { updatedQuota, entitlement, aiControl };
    });

    const knownDocs = await this.listUserFingerprintsOutsideTx(params.uid);
    return buildQuotaSnapshot(
      committed.updatedQuota,
      committed.entitlement,
      committed.aiControl,
      this.config,
      params.nowMs,
      knownDocs
    );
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
    const [quotaSnap, entitlementSnap, controlSnap, knownDocs] = await Promise.all([
      this.db.collection("userQuotas").doc(uid).get(),
      this.db.collection("userEntitlements").doc(uid).get(),
      this.db.collection("systemConfig").doc("aiControl").get(),
      this.listUserFingerprintsOutsideTx(uid)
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

    return buildQuotaSnapshot(quota, entitlement, aiControl, this.config, nowMs, knownDocs);
  }
}
