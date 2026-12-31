import { Timestamp, type Firestore } from "firebase-admin/firestore";
import {
  CostGuardConfig,
  createDefaultAiControlDoc,
  estimateOperationCostUsd,
  isServerVerifiedTestUid,
  maxPagesForPlan,
  parseSystemAiControlSafely
} from "../config/costGuardConfig";
import { utcDayKey } from "../cost/tokenBudget";
import { GatewayError } from "../errors/gatewayErrors";
import {
  buildUpdatedLedgerDoc,
  collectActiveWriteLedgerEntries,
  collectLookupLedgerEntries,
  isAccountTombstoned,
  isDocumentAlreadyInLedgers,
  reconcileQuotaWithLedgers
} from "../quota/quotaLedgerHelper";
import {
  assertChunkGroupPolicy,
  assertPlanPageLimit,
  createDefaultFreeEntitlementDoc,
  createInitialUserQuotaDoc,
  evaluateServerQuotaPolicy,
  normalizeQuotaWindows,
  resolveEffectivePlan
} from "../quota/quotaPolicyEngine";
import { ResolvedIdentityKeys } from "../security/identityFingerprint";
import {
  AiDocumentFeatureKey,
  AnalysisOperationType,
  ConsumeDocumentFeatureResponse,
  DeletedAccountTombstoneDoc,
  DocumentComparisonPairDoc,
  DocumentFeatureKey,
  DocumentFeatureRightDoc,
  DocumentFeatureRightsMap,
  DocumentFingerprintDoc,
  DocumentGroupManifestDoc,
  GatewayErrorCode,
  LocalDocumentFeatureKey,
  PlanTier,
  QuotaIdentityLedgerDoc,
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

interface UncertainCostAccounting {
  readonly inputTokens: number;
  readonly outputTokens: number;
  readonly thinkingTokens: number;
  readonly totalTokens: number;
  readonly costUsd: number;
}

/**
 * Başlatılmış ancak timeout, iptal, TTL aşımı, MAX_TOKENS veya HTTP 200 bozuk JSON
 * nedeniyle başarısız olan Gemini çağrıları için muhafazakâr maliyet ve token muhasebesi.
 * Kullanıcı belge hakkı tüketilmez; ancak global maliyet/token koruması kanıtsız sıfır
 * maliyet varsayımı yapmaz.
 */
function resolveUncertainCostAccounting(
  op: UserOperationDoc,
  conservativeUsage?: TokenUsageMetadata | null
): UncertainCostAccounting {
  if (conservativeUsage && conservativeUsage.totalTokenCount > 0) {
    const inputTokens = Math.max(0, Math.floor(conservativeUsage.promptTokenCount));
    const outputTokens = Math.max(0, Math.floor(conservativeUsage.candidatesTokenCount));
    const thinkingTokens = Math.max(0, Math.floor(conservativeUsage.thoughtsTokenCount));
    const totalTokens = Math.max(
      conservativeUsage.totalTokenCount,
      inputTokens + outputTokens + thinkingTokens
    );
    const costUsd = estimateOperationCostUsd({
      model: op.model,
      inputTokens,
      outputTokens,
      thinkingTokens
    });
    return { inputTokens, outputTokens, thinkingTokens, totalTokens, costUsd };
  }

  const inputTokens = Math.max(0, Math.floor(op.inputTokenEstimate ?? 0));
  const outputTokens = Math.max(0, Math.floor(op.reservedOutputTokens ?? 0));
  const thinkingTokens = Math.max(0, Math.floor(op.reservedThinkingTokens ?? 0));
  const computedTotal = inputTokens + outputTokens + thinkingTokens;
  const totalTokens = Math.max(op.reservedTokenBudget ?? 0, computedTotal);
  const costUsd =
    typeof op.reservedCostUsd === "number" && op.reservedCostUsd > 0
      ? op.reservedCostUsd
      : estimateOperationCostUsd({
          model: op.model,
          inputTokens,
          outputTokens,
          thinkingTokens
        });

  return { inputTokens, outputTokens, thinkingTokens, totalTokens, costUsd };
}

export interface ReserveOperationInput {
  readonly uid: string;
  readonly identityKeys?: ResolvedIdentityKeys;
  readonly operationId: string;
  readonly operationType: AnalysisOperationType;
  readonly requestFingerprint: string;
  readonly documentFingerprint: string;
  readonly secondaryDocumentFingerprint?: string;
  readonly comparisonPairFingerprint?: string;
  readonly clientReportedHash: string | null;
  readonly secondaryClientReportedHash?: string | null;
  readonly isIntermediateChunk?: boolean;
  readonly documentGroupId?: string | null;
  readonly chunkIndex?: number;
  readonly totalChunks?: number;
  readonly isFinalSynthesis?: boolean;
  readonly reportedPageCount?: number | null;
  readonly estimatedInputTokens: number;
  readonly totalInputChars?: number;
  readonly pageCount?: number | null;
  readonly providerName: string;
  readonly modelName: string;
  readonly nowMs: number;
}

export interface RegisterDocumentScanInput {
  readonly uid: string;
  readonly identityKeys?: ResolvedIdentityKeys;
  readonly operationId: string;
  readonly requestFingerprint: string;
  readonly documentFingerprint: string;
  readonly sourceFileHash: string | null;
  readonly extractionFeature: LocalDocumentFeatureKey;
  readonly pageCount?: number | null;
  readonly nowMs: number;
}

export interface ConsumeDocumentFeatureInput {
  readonly uid: string;
  readonly identityKeys?: ResolvedIdentityKeys;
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
      readonly effectivePlan: PlanTier;
      readonly maxPagesPerDocument: number;
      readonly maxOutputTokens: number;
      readonly reservedOutputTokens: number;
      readonly reservedThinkingTokens: number;
      readonly reservedTokenBudget: number;
      readonly reservedCostUsd: number;
    }
  | {
      readonly kind: "ALREADY_COMPLETED";
      readonly operation: UserOperationDoc;
      readonly effectivePlan: PlanTier;
      readonly quotaSnapshot: QuotaSnapshotResponse;
    };

export interface ReservationStore {
  reserveAtomically(input: ReserveOperationInput): Promise<ReserveOperationResult>;
  commitCompleted(params: {
    uid: string;
    identityKeys?: ResolvedIdentityKeys;
    operationId: string;
    usage: TokenUsageMetadata;
    provider: string;
    model: string;
    nowMs: number;
  }): Promise<QuotaSnapshotResponse>;
  releaseFailedOrCancelled(params: {
    uid: string;
    identityKeys?: ResolvedIdentityKeys;
    operationId: string;
    status: "FAILED" | "CANCELLED" | "EXPIRED";
    errorCategory: GatewayErrorCode | null;
    nowMs: number;
    incurredUncertainProviderCost?: boolean;
    conservativeUsage?: TokenUsageMetadata | null;
  }): Promise<void>;
  registerDocumentScanAtomically(
    input: RegisterDocumentScanInput
  ): Promise<RegisterDocumentScanResponse>;
  consumeDocumentFeatureAtomically(
    input: ConsumeDocumentFeatureInput
  ): Promise<ConsumeDocumentFeatureResponse>;
  getQuotaSnapshot(
    uid: string,
    nowMs: number,
    identityKeys?: ResolvedIdentityKeys
  ): Promise<QuotaSnapshotResponse>;
  recoverExpiredReservations(
    uid: string,
    nowMs: number,
    identityKeys?: ResolvedIdentityKeys
  ): Promise<number>;
}

function withLedgerExpireAt(doc: QuotaIdentityLedgerDoc): QuotaIdentityLedgerDoc {
  return {
    ...doc,
    expireAt: Timestamp.fromMillis(doc.retentionExpiresAtMs)
  };
}

function assertAccountNotDeleted(tombstone: DeletedAccountTombstoneDoc | undefined | null): void {
  if (isAccountTombstoned(tombstone)) {
    throw new GatewayError({
      code: "ACCOUNT_DELETED",
      userMessage: "Bu hesap silindiği için işlem gerçekleştirilemez."
    });
  }
}

function assertVerifiedEmailForFreeQuotaIfRequired(
  identityKeys: ResolvedIdentityKeys | undefined,
  effectivePlan: "FREE" | "PLUS" | "PRO",
  config: CostGuardConfig
): void {
  if (
    effectivePlan === "FREE" &&
    config.requireVerifiedEmailForFreeQuota &&
    identityKeys?.emailVerificationRequired === true
  ) {
    throw new GatewayError({
      code: "EMAIL_VERIFICATION_REQUIRED",
      userMessage:
        "Ücretsiz tarama hakkınızı kullanmak için önce e-posta adresinizi doğrulamanız gerekir."
    });
  }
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

  const planAllowedByControl =
    aiControl.internalTestOnly === true
      ? isServerVerifiedTestUid(normalized.uid, aiControl) &&
        (effectivePlan === "FREE" || aiControl.premiumAnalysisEnabled)
      : effectivePlan === "FREE"
        ? aiControl.freeAnalysisEnabled
        : aiControl.premiumAnalysisEnabled;

  const aiAvailableForUser =
    aiControl.aiEnabled &&
    !aiControl.maintenanceMode &&
    planAllowedByControl;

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
    dailyTokenLimit:
      effectivePlan === "PRO"
        ? Math.max(config.maxDailyInputTokensPerUser, 500_000)
        : config.maxDailyInputTokensPerUser,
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
    maxPagesPerDocument: maxPagesForPlan(effectivePlan, config),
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
  public readonly documentGroups = new Map<string, DocumentGroupManifestDoc>();
  public readonly dailyUsage = new Map<string, SystemUsageDailyDoc>();
  public readonly ledgers = new Map<string, QuotaIdentityLedgerDoc>();
  public readonly deletedAccounts = new Map<string, DeletedAccountTombstoneDoc>();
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

  private readMatchingLedgers(
    identityKeys: ResolvedIdentityKeys | undefined
  ): QuotaIdentityLedgerDoc[] {
    const entries = collectLookupLedgerEntries(identityKeys);
    const docs: QuotaIdentityLedgerDoc[] = [];
    for (const entry of entries) {
      const doc = this.ledgers.get(entry.id);
      if (doc) docs.push(doc);
    }
    return docs;
  }

  private writeActiveLedgers(params: {
    identityKeys: ResolvedIdentityKeys | undefined;
    uid: string;
    freeLimit: number;
    consumedUniqueDocuments: number;
    activeFreeSlotDelta: number;
    earliestGrantIssuedAtMs: number | null;
    mergedDocKeyedHashes?: readonly string[];
    addedDocKeyedHash?: string | null;
    nowMs: number;
  }): void {
    const writeEntries = collectActiveWriteLedgerEntries(params.identityKeys);
    for (const entry of writeEntries) {
      const existing = this.ledgers.get(entry.id);
      const nextActiveRes = Math.max(
        0,
        (existing?.activeFreeSlotReservations ?? 0) + params.activeFreeSlotDelta
      );
      this.ledgers.set(
        entry.id,
        buildUpdatedLedgerDoc({
          existing,
          identityType: entry.identityType,
          keyVersion: params.identityKeys?.keyVersion ?? "v1",
          freeUniqueDocumentLimit: params.freeLimit,
          consumedUniqueDocuments: params.consumedUniqueDocuments,
          activeFreeSlotReservations: nextActiveRes,
          uid: params.uid,
          nowMs: params.nowMs,
          config: this.config,
          earliestGrantIssuedAtMs: params.earliestGrantIssuedAtMs,
          mergedDocKeyedHashes: params.mergedDocKeyedHashes,
          addedDocKeyedHash: params.addedDocKeyedHash
        })
      );
    }
  }

  async recoverExpiredReservations(
    uid: string,
    nowMs: number,
    identityKeys?: ResolvedIdentityKeys
  ): Promise<number> {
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
          const isFreeOp = (op.effectivePlan ?? "FREE") === "FREE";
          this.dailyUsage.set(reservedDayKey, {
            ...dayUsage,
            activeReservedRequests: Math.max(0, (dayUsage.activeReservedRequests ?? 0) - 1),
            activeReservedTokens: Math.max(0, (dayUsage.activeReservedTokens ?? 0) - (op.reservedTokenBudget ?? 0)),
            activeReservedCostUsd: Number(
              Math.max(0, (dayUsage.activeReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)).toFixed(6)
            ),
            ...(isFreeOp
              ? {
                  freeActiveReservedRequests: Math.max(0, (dayUsage.freeActiveReservedRequests ?? 0) - 1),
                  freeActiveReservedCostUsd: Number(
                    Math.max(0, (dayUsage.freeActiveReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)).toFixed(6)
                  )
                }
              : {}),
            updatedAtMs: nowMs
          });
        }
        if (op.consumesUniqueDocumentSlot && identityKeys?.canAccessPersistentLedger) {
          const matching = this.readMatchingLedgers(identityKeys);
          const rec = reconcileQuotaWithLedgers({
            quota: q ?? createInitialUserQuotaDoc(uid, nowMs, this.config),
            ledgers: matching
          });
          this.writeActiveLedgers({
            identityKeys,
            uid,
            freeLimit: (q ?? createInitialUserQuotaDoc(uid, nowMs, this.config)).freeUniqueDocumentLimit,
            consumedUniqueDocuments: rec.effectiveConsumed,
            activeFreeSlotDelta: -1,
            earliestGrantIssuedAtMs: rec.earliestGrantIssuedAtMs,
            nowMs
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
    const { uid, operationId, nowMs, identityKeys } = input;
    assertAccountNotDeleted(this.deletedAccounts.get(uid));

    const safeAiControl = this.readSafeAiControl(nowMs);
    const rawQuota =
      this.quotas.get(uid) ?? createInitialUserQuotaDoc(uid, nowMs, this.config);
    const entitlement =
      this.entitlements.get(uid) ?? createDefaultFreeEntitlementDoc(uid);
    const effectivePlan = resolveEffectivePlan(entitlement, uid, nowMs);
    assertVerifiedEmailForFreeQuotaIfRequired(identityKeys, effectivePlan, this.config);
    assertPlanPageLimit(effectivePlan, input.pageCount, this.config);

    const matchingLedgers = this.readMatchingLedgers(identityKeys);
    const reconciled = reconcileQuotaWithLedgers({
      quota: rawQuota,
      ledgers: matchingLedgers
    });
    const currentQuota: UserQuotaDoc = {
      ...rawQuota,
      consumedUniqueDocuments: reconciled.effectiveConsumed,
      remainingUniqueDocuments: reconciled.effectiveRemaining
    };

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

    const alreadyConsumedInLedger =
      !existingFp &&
      effectivePlan === "FREE" &&
      isDocumentAlreadyInLedgers({
        ledgers: matchingLedgers,
        identityKeys,
        documentFingerprint: input.documentFingerprint
      });

    if (existingFp || alreadyConsumedInLedger) {
      const effectiveFpId = existingFp?.fingerprint ?? input.documentFingerprint;
      const mergedAliases = mergeSourceFileHashes(
        existingFp?.sourceFileHashes,
        input.sourceFileHash
      );
      const updatedFp: DocumentFingerprintDoc = existingFp
        ? {
            ...existingFp,
            lastAnalyzedAtMs: nowMs,
            scanConsumed: true,
            sourceFileHashes: mergedAliases
          }
        : {
            uid,
            fingerprint: input.documentFingerprint,
            clientReportedHash: input.sourceFileHash,
            firstConsumedAtMs: nowMs,
            lastAnalyzedAtMs: nowMs,
            analysisCount: 0,
            scanConsumed: true,
            sourceFileHashes: mergedAliases,
            features: withFeatureConsumed(undefined, input.extractionFeature, nowMs)
          };
      this.fingerprints.set(this.fpKey(uid, effectiveFpId), updatedFp);
      if (alreadyConsumedInLedger && identityKeys?.canAccessPersistentLedger) {
        const activeDocToken =
          identityKeys.deriveDocumentTokens?.(input.documentFingerprint)?.activeToken ?? null;
        this.writeActiveLedgers({
          identityKeys,
          uid,
          freeLimit: normalizedQuota.freeUniqueDocumentLimit,
          consumedUniqueDocuments: reconciled.effectiveConsumed,
          activeFreeSlotDelta: 0,
          earliestGrantIssuedAtMs: reconciled.earliestGrantIssuedAtMs,
          mergedDocKeyedHashes: reconciled.mergedDocKeyedHashes,
          addedDocKeyedHash: activeDocToken,
          nowMs
        });
      }
      this.operations.set(operationId, {
        operationId,
        uid,
        requestFingerprint: input.requestFingerprint,
        documentFingerprint: effectiveFpId,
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
        documentFingerprint: effectiveFpId,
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
      normalizedQuota.consumedUniqueDocuments + reconciled.maxActiveFreeReservations >=
        normalizedQuota.freeUniqueDocumentLimit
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
    const addedDocToken =
      effectivePlan === "FREE"
        ? (identityKeys?.deriveDocumentTokens?.(input.documentFingerprint)?.activeToken ?? null)
        : null;
    this.writeActiveLedgers({
      identityKeys,
      uid,
      freeLimit: updatedQuota.freeUniqueDocumentLimit,
      consumedUniqueDocuments: updatedQuota.consumedUniqueDocuments,
      activeFreeSlotDelta: 0,
      earliestGrantIssuedAtMs: reconciled.earliestGrantIssuedAtMs,
      mergedDocKeyedHashes: reconciled.mergedDocKeyedHashes,
      addedDocKeyedHash: addedDocToken,
      nowMs
    });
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
    const { uid, operationId, nowMs, identityKeys } = input;
    assertAccountNotDeleted(this.deletedAccounts.get(uid));
    const safeAiControl = this.readSafeAiControl(nowMs);
    const rawQuota =
      this.quotas.get(uid) ?? createInitialUserQuotaDoc(uid, nowMs, this.config);
    const matchingLedgers = this.readMatchingLedgers(identityKeys);
    const reconciled = reconcileQuotaWithLedgers({
      quota: rawQuota,
      ledgers: matchingLedgers
    });
    const quota: UserQuotaDoc = {
      ...rawQuota,
      consumedUniqueDocuments: reconciled.effectiveConsumed,
      remainingUniqueDocuments: reconciled.effectiveRemaining
    };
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
    const { uid, operationId, nowMs, identityKeys } = input;
    assertAccountNotDeleted(this.deletedAccounts.get(uid));

    await this.recoverExpiredReservations(uid, nowMs, identityKeys);

    const safeAiControl = this.readSafeAiControl(nowMs);
    const existingOp = this.operations.get(operationId);
    const rawQuota =
      this.quotas.get(uid) ?? createInitialUserQuotaDoc(uid, nowMs, this.config);
    const entitlement =
      this.entitlements.get(uid) ?? createDefaultFreeEntitlementDoc(uid);
    const effectivePlanForVerify = resolveEffectivePlan(entitlement, uid, nowMs);
    assertVerifiedEmailForFreeQuotaIfRequired(identityKeys, effectivePlanForVerify, this.config);

    const matchingLedgers = this.readMatchingLedgers(identityKeys);
    const reconciled = reconcileQuotaWithLedgers({
      quota: rawQuota,
      ledgers: matchingLedgers
    });
    const currentQuota: UserQuotaDoc = {
      ...rawQuota,
      consumedUniqueDocuments: reconciled.effectiveConsumed,
      remainingUniqueDocuments: reconciled.effectiveRemaining
    };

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
          effectivePlan: effectivePlanForVerify,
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

    const primaryKnownInLedger =
      !resolvedPrimaryFp &&
      isDocumentAlreadyInLedgers({
        ledgers: matchingLedgers,
        identityKeys,
        documentFingerprint: input.documentFingerprint
      });
    const isKnownDocument =
      input.operationType === "DOCUMENT_COMPARE"
        ? Boolean((resolvedPrimaryFp || primaryKnownInLedger) && resolvedSecondaryFp)
        : Boolean(resolvedPrimaryFp || primaryKnownInLedger);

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
      estimatedInputTokens: input.estimatedInputTokens,
      totalInputChars: input.totalInputChars,
      pageCount: input.pageCount
    });

    const groupKey = input.documentGroupId ? `${uid}:${input.documentGroupId}` : null;
    const existingGroup = groupKey ? this.documentGroups.get(groupKey) : undefined;
    const groupCheck = groupKey
      ? assertChunkGroupPolicy({
          effectivePlan: evaluation.effectivePlan,
          config: this.config,
          existingGroup,
          reportedPageCount: input.reportedPageCount ?? null,
          totalChunks: input.totalChunks,
          chunkIndex: input.chunkIndex,
          isFinalSynthesis: input.isFinalSynthesis,
          inputChars: input.totalInputChars ?? 0
        })
      : null;

    if (
      evaluation.effectivePlan === "FREE" &&
      evaluation.willConsumeUniqueDocumentSlot &&
      reconciled.effectiveConsumed + reconciled.maxActiveFreeReservations >=
        normalizedQuota.freeUniqueDocumentLimit
    ) {
      throw new GatewayError({
        code: "QUOTA_EXHAUSTED",
        userMessage: `Ücretsiz plandaki ${normalizedQuota.freeUniqueDocumentLimit} benzersiz belge hakkınız doldu.`
      });
    }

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
      reservedTokenBudget: evaluation.reservedTokenBudget,
      reservedOutputTokens: evaluation.reservedOutputTokens,
      reservedThinkingTokens: evaluation.reservedThinkingTokens,
      reservedCostUsd: evaluation.reservedCostUsd,
      effectivePlan: evaluation.effectivePlan,
      documentGroupId: input.documentGroupId ?? null,
      chunkIndex: input.chunkIndex ?? null,
      totalChunks: input.totalChunks ?? null,
      isIntermediateChunk: input.isIntermediateChunk === true,
      inputChars: input.totalInputChars ?? 0,
      provider: input.providerName,
      model: input.modelName,
      errorCategory: null
    };

    this.operations.set(operationId, operation);
    if (groupKey && groupCheck && input.documentGroupId) {
      this.documentGroups.set(groupKey, {
        uid,
        groupId: input.documentGroupId,
        effectivePlan: evaluation.effectivePlan,
        reportedPageCount: existingGroup?.reportedPageCount ?? input.reportedPageCount ?? null,
        expectedTotalChunks: existingGroup?.expectedTotalChunks ?? (input.totalChunks ?? 1),
        cumulativeContentChars: groupCheck.nextCumulativeChars,
        seenChunkIndices: groupCheck.nextSeenIndices,
        createdAtMs: existingGroup?.createdAtMs ?? nowMs,
        updatedAtMs: nowMs
      });
    }
    this.quotas.set(uid, {
      ...normalizedQuota,
      planTier: evaluation.effectivePlan,
      activeOperationsCount: normalizedQuota.activeOperationsCount + 1,
      minuteRequestCount: normalizedQuota.minuteRequestCount + 1,
      lastUpdatedAtMs: nowMs
    });
    this.entitlements.set(uid, entitlement);
    const isFreeReservation = evaluation.effectivePlan === "FREE";
    this.dailyUsage.set(globalUsage.dayKeyUtc, {
      ...globalUsage,
      activeReservedRequests: (globalUsage.activeReservedRequests ?? 0) + 1,
      activeReservedTokens: (globalUsage.activeReservedTokens ?? 0) + evaluation.reservedTokenBudget,
      activeReservedCostUsd: Number(
        ((globalUsage.activeReservedCostUsd ?? 0) + evaluation.reservedCostUsd).toFixed(6)
      ),
      ...(isFreeReservation
        ? {
            freeActiveReservedRequests: (globalUsage.freeActiveReservedRequests ?? 0) + 1,
            freeActiveReservedCostUsd: Number(
              ((globalUsage.freeActiveReservedCostUsd ?? 0) + evaluation.reservedCostUsd).toFixed(6)
            )
          }
        : {}),
      updatedAtMs: nowMs
    });
    if (evaluation.effectivePlan === "FREE" && evaluation.willConsumeUniqueDocumentSlot) {
      this.writeActiveLedgers({
        identityKeys,
        uid,
        freeLimit: normalizedQuota.freeUniqueDocumentLimit,
        consumedUniqueDocuments: reconciled.effectiveConsumed,
        activeFreeSlotDelta: 1,
        earliestGrantIssuedAtMs: reconciled.earliestGrantIssuedAtMs,
        nowMs
      });
    }

    return {
      kind: "RESERVED",
      operation,
      effectivePlan: evaluation.effectivePlan,
      maxPagesPerDocument: evaluation.maxPagesPerDocument,
      maxOutputTokens: evaluation.maxOutputTokens,
      reservedOutputTokens: evaluation.reservedOutputTokens,
      reservedThinkingTokens: evaluation.reservedThinkingTokens,
      reservedTokenBudget: evaluation.reservedTokenBudget,
      reservedCostUsd: evaluation.reservedCostUsd
    };
  }

  async commitCompleted(params: {
    uid: string;
    identityKeys?: ResolvedIdentityKeys;
    operationId: string;
    usage: TokenUsageMetadata;
    provider: string;
    model: string;
    nowMs: number;
  }): Promise<QuotaSnapshotResponse> {
    assertAccountNotDeleted(this.deletedAccounts.get(params.uid));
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
        nowMs: params.nowMs,
        incurredUncertainProviderCost: true,
        conservativeUsage: params.usage
      });
      throw new GatewayError({
        code: "PROVIDER_TIMEOUT",
        userMessage: "Rezervasyon süresi dolduğu için geç gelen yanıt iptal edildi.",
        maybeIncurredCost: true
      });
    }

    const safeAiControl = this.readSafeAiControl(params.nowMs);
    const rawQuota =
      this.quotas.get(params.uid) ??
      createInitialUserQuotaDoc(params.uid, params.nowMs, this.config);
    const matchingLedgers = this.readMatchingLedgers(params.identityKeys);
    const reconciled = reconcileQuotaWithLedgers({
      quota: rawQuota,
      ledgers: matchingLedgers
    });
    const quota: UserQuotaDoc = {
      ...rawQuota,
      consumedUniqueDocuments: reconciled.effectiveConsumed,
      remainingUniqueDocuments: reconciled.effectiveRemaining
    };
    const normalizedQuota = normalizeQuotaWindows(quota, params.nowMs);
    const entitlement =
      this.entitlements.get(params.uid) ?? createDefaultFreeEntitlementDoc(params.uid);
    const effectivePlan = resolveEffectivePlan(entitlement, params.uid, params.nowMs);
    const plusLimit =
      normalizedQuota.plusMonthlyDocumentLimit ?? this.config.plusMonthlyDocumentLimit;
    const activeCycleId = entitlement.currentCycleId ?? normalizedQuota.plusCycleId ?? null;
    const currentPlusUsed =
      effectivePlan === "PLUS" && activeCycleId && normalizedQuota.plusCycleId === activeCycleId
        ? (normalizedQuota.plusCycleUsedDocuments ?? 0)
        : 0;

    const fpLookupKey = this.fpKey(params.uid, op.documentFingerprint);
    const existingFp = this.fingerprints.get(fpLookupKey);
    const featureKeyToCommit = op.featureKey ?? undefined;
    let consumedUniqueDocuments = normalizedQuota.consumedUniqueDocuments;
    let nextPlusUsed =
      effectivePlan === "PLUS" ? currentPlusUsed : (normalizedQuota.plusCycleUsedDocuments ?? 0);
    const consumesFreeSlot = effectivePlan === "FREE" && op.consumesUniqueDocumentSlot;
    const consumesPlusSlot = effectivePlan === "PLUS" && op.consumesUniqueDocumentSlot;

    // Uzun belge ara parçalarında (isIntermediateChunk=true) özellik hakkı asla erken
    // tüketilmez; yalnızca tek parça analizde veya final sentez tamamlandığında 1→0 işaretlenir.
    const shouldMarkFeatureUsed =
      Boolean(featureKeyToCommit) &&
      op.isIntermediateChunk !== true &&
      (Boolean(existingFp) ||
        op.consumesUniqueDocumentSlot ||
        effectivePlan === "PRO" ||
        op.operationType !== "DOCUMENT_ANALYSIS");

    if (!existingFp && (op.consumesUniqueDocumentSlot || effectivePlan === "PRO")) {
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
      if (consumesFreeSlot) {
        consumedUniqueDocuments = Math.min(
          normalizedQuota.freeUniqueDocumentLimit,
          consumedUniqueDocuments + 1
        );
      } else if (consumesPlusSlot) {
        nextPlusUsed = Math.min(plusLimit, currentPlusUsed + 1);
      }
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
      planTier: effectivePlan,
      consumedUniqueDocuments,
      remainingUniqueDocuments: Math.max(
        0,
        normalizedQuota.freeUniqueDocumentLimit - consumedUniqueDocuments
      ),
      plusMonthlyDocumentLimit: plusLimit,
      plusCycleId: effectivePlan === "PLUS" ? activeCycleId : (normalizedQuota.plusCycleId ?? null),
      plusCycleUsedDocuments: nextPlusUsed,
      activeOperationsCount: Math.max(0, normalizedQuota.activeOperationsCount - 1),
      dailyRequestCount: normalizedQuota.dailyRequestCount + 1,
      dailyTokenCount: normalizedQuota.dailyTokenCount + params.usage.totalTokenCount,
      monthlyRequestCount: normalizedQuota.monthlyRequestCount + 1,
      monthlyTokenCount: normalizedQuota.monthlyTokenCount + params.usage.totalTokenCount,
      lastUpdatedAtMs: params.nowMs
    };

    this.quotas.set(params.uid, updatedQuota);
    if (consumesFreeSlot && params.identityKeys?.canAccessPersistentLedger) {
      const committedDocToken =
        params.identityKeys.deriveDocumentTokens?.(op.documentFingerprint)?.activeToken ?? null;
      this.writeActiveLedgers({
        identityKeys: params.identityKeys,
        uid: params.uid,
        freeLimit: updatedQuota.freeUniqueDocumentLimit,
        consumedUniqueDocuments: updatedQuota.consumedUniqueDocuments,
        activeFreeSlotDelta: -1,
        earliestGrantIssuedAtMs: reconciled.earliestGrantIssuedAtMs,
        mergedDocKeyedHashes: reconciled.mergedDocKeyedHashes,
        addedDocKeyedHash: committedDocToken,
        nowMs: params.nowMs
      });
    }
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
    const actualCostUsd = estimateOperationCostUsd({
      model: params.model,
      inputTokens: params.usage.promptTokenCount,
      outputTokens: params.usage.candidatesTokenCount,
      thinkingTokens: params.usage.thoughtsTokenCount
    });
    const isFreeOp = (op.effectivePlan ?? "FREE") === "FREE";
    const reservedDayKey = utcDayKey(op.reservedAtMs);
    if (reservedDayKey !== globalUsage.dayKeyUtc) {
      const prevDayUsage = this.dailyUsage.get(reservedDayKey);
      if (prevDayUsage) {
        this.dailyUsage.set(reservedDayKey, {
          ...prevDayUsage,
          activeReservedRequests: Math.max(0, (prevDayUsage.activeReservedRequests ?? 0) - 1),
          activeReservedTokens: Math.max(0, (prevDayUsage.activeReservedTokens ?? 0) - (op.reservedTokenBudget ?? 0)),
          activeReservedCostUsd: Number(
            Math.max(0, (prevDayUsage.activeReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)).toFixed(6)
          ),
          ...(isFreeOp
            ? {
                freeActiveReservedRequests: Math.max(0, (prevDayUsage.freeActiveReservedRequests ?? 0) - 1),
                freeActiveReservedCostUsd: Number(
                  Math.max(0, (prevDayUsage.freeActiveReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)).toFixed(6)
                )
              }
            : {}),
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
      activeReservedTokens:
        reservedDayKey === globalUsage.dayKeyUtc
          ? Math.max(0, (globalUsage.activeReservedTokens ?? 0) - (op.reservedTokenBudget ?? 0))
          : Math.max(0, globalUsage.activeReservedTokens ?? 0),
      activeReservedCostUsd:
        reservedDayKey === globalUsage.dayKeyUtc
          ? Number(
              Math.max(0, (globalUsage.activeReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)).toFixed(6)
            )
          : Number(Math.max(0, globalUsage.activeReservedCostUsd ?? 0).toFixed(6)),
      totalEstimatedCostUsd: Number(
        ((globalUsage.totalEstimatedCostUsd ?? 0) + actualCostUsd).toFixed(6)
      ),
      ...(isFreeOp
        ? {
            freeRequests: (globalUsage.freeRequests ?? 0) + 1,
            freeActiveReservedRequests:
              reservedDayKey === globalUsage.dayKeyUtc
                ? Math.max(0, (globalUsage.freeActiveReservedRequests ?? 0) - 1)
                : Math.max(0, globalUsage.freeActiveReservedRequests ?? 0),
            freeActiveReservedCostUsd:
              reservedDayKey === globalUsage.dayKeyUtc
                ? Number(
                    Math.max(0, (globalUsage.freeActiveReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)).toFixed(6)
                  )
                : Number(Math.max(0, globalUsage.freeActiveReservedCostUsd ?? 0).toFixed(6)),
            freeEstimatedCostUsd: Number(
              ((globalUsage.freeEstimatedCostUsd ?? 0) + actualCostUsd).toFixed(6)
            )
          }
        : {
            premiumRequests: (globalUsage.premiumRequests ?? 0) + 1,
            premiumEstimatedCostUsd: Number(
              ((globalUsage.premiumEstimatedCostUsd ?? 0) + actualCostUsd).toFixed(6)
            )
          }),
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
    identityKeys?: ResolvedIdentityKeys;
    operationId: string;
    status: "FAILED" | "CANCELLED" | "EXPIRED";
    errorCategory: GatewayErrorCode | null;
    nowMs: number;
    incurredUncertainProviderCost?: boolean;
    conservativeUsage?: TokenUsageMetadata | null;
  }): Promise<void> {
    const op = this.operations.get(params.operationId);
    if (!op || op.uid !== params.uid) return;
    if (op.status !== "RESERVED" && op.status !== "PROCESSING") return;

    const shouldAccountUncertainCost =
      params.incurredUncertainProviderCost === true || params.status === "EXPIRED";
    const uncertainAccounting = shouldAccountUncertainCost
      ? resolveUncertainCostAccounting(op, params.conservativeUsage)
      : null;

    this.operations.set(params.operationId, {
      ...op,
      status: params.status,
      completedAtMs: params.nowMs,
      errorCategory: params.errorCategory,
      ...(uncertainAccounting
        ? {
            actualInputTokens: uncertainAccounting.inputTokens,
            actualOutputTokens: uncertainAccounting.outputTokens,
            thinkingTokens: uncertainAccounting.thinkingTokens,
            incurredUncertainCostUsd: uncertainAccounting.costUsd
          }
        : {})
    });

    const quota = this.quotas.get(params.uid);
    if (quota) {
      this.quotas.set(params.uid, {
        ...quota,
        activeOperationsCount: Math.max(0, quota.activeOperationsCount - 1),
        lastUpdatedAtMs: params.nowMs
      });
    }

    if (op.consumesUniqueDocumentSlot && params.identityKeys?.canAccessPersistentLedger) {
      const matching = this.readMatchingLedgers(params.identityKeys);
      const baseQuota = quota ?? createInitialUserQuotaDoc(params.uid, params.nowMs, this.config);
      const rec = reconcileQuotaWithLedgers({ quota: baseQuota, ledgers: matching });
      this.writeActiveLedgers({
        identityKeys: params.identityKeys,
        uid: params.uid,
        freeLimit: baseQuota.freeUniqueDocumentLimit,
        consumedUniqueDocuments: rec.effectiveConsumed,
        activeFreeSlotDelta: -1,
        earliestGrantIssuedAtMs: rec.earliestGrantIssuedAtMs,
        nowMs: params.nowMs
      });
    }

    const reservedDayKey = utcDayKey(op.reservedAtMs);
    const dayUsage = this.dailyUsage.get(reservedDayKey);
    if (dayUsage) {
      const isFreeOp = (op.effectivePlan ?? "FREE") === "FREE";
      this.dailyUsage.set(reservedDayKey, {
        ...dayUsage,
        totalRequests: dayUsage.totalRequests + (uncertainAccounting ? 1 : 0),
        activeReservedRequests: Math.max(0, (dayUsage.activeReservedRequests ?? 0) - 1),
        activeReservedTokens: Math.max(0, (dayUsage.activeReservedTokens ?? 0) - (op.reservedTokenBudget ?? 0)),
        activeReservedCostUsd: Number(
          Math.max(0, (dayUsage.activeReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)).toFixed(6)
        ),
        ...(isFreeOp
          ? {
              freeRequests: (dayUsage.freeRequests ?? 0) + (uncertainAccounting ? 1 : 0),
              freeActiveReservedRequests: Math.max(0, (dayUsage.freeActiveReservedRequests ?? 0) - 1),
              freeActiveReservedCostUsd: Number(
                Math.max(0, (dayUsage.freeActiveReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)).toFixed(6)
              ),
              freeEstimatedCostUsd: Number(
                ((dayUsage.freeEstimatedCostUsd ?? 0) + (uncertainAccounting?.costUsd ?? 0)).toFixed(6)
              )
            }
          : {
              premiumRequests: (dayUsage.premiumRequests ?? 0) + (uncertainAccounting ? 1 : 0),
              premiumEstimatedCostUsd: Number(
                ((dayUsage.premiumEstimatedCostUsd ?? 0) + (uncertainAccounting?.costUsd ?? 0)).toFixed(6)
              )
            }),
        totalInputTokens: dayUsage.totalInputTokens + (uncertainAccounting?.inputTokens ?? 0),
        totalOutputTokens: dayUsage.totalOutputTokens + (uncertainAccounting?.outputTokens ?? 0),
        totalThinkingTokens: dayUsage.totalThinkingTokens + (uncertainAccounting?.thinkingTokens ?? 0),
        totalTokens: dayUsage.totalTokens + (uncertainAccounting?.totalTokens ?? 0),
        totalEstimatedCostUsd: Number(
          ((dayUsage.totalEstimatedCostUsd ?? 0) + (uncertainAccounting?.costUsd ?? 0)).toFixed(6)
        ),
        uncertainCostUsd: Number(
          ((dayUsage.uncertainCostUsd ?? 0) + (uncertainAccounting?.costUsd ?? 0)).toFixed(6)
        ),
        uncertainCostOperations:
          (dayUsage.uncertainCostOperations ?? 0) + (uncertainAccounting ? 1 : 0),
        updatedAtMs: params.nowMs
      });
    }
  }

  async getQuotaSnapshot(
    uid: string,
    nowMs: number,
    identityKeys?: ResolvedIdentityKeys
  ): Promise<QuotaSnapshotResponse> {
    assertAccountNotDeleted(this.deletedAccounts.get(uid));
    const safeAiControl = this.readSafeAiControl(nowMs);
    const rawQuota =
      this.quotas.get(uid) ?? createInitialUserQuotaDoc(uid, nowMs, this.config);
    const entitlement =
      this.entitlements.get(uid) ?? createDefaultFreeEntitlementDoc(uid);
    const effectivePlan = resolveEffectivePlan(entitlement, uid, nowMs);

    // Doğrulanmamış normal e-posta hesabı: başka kullanıcının kimlik defterini ASLA okumaz veya ifşa etmez.
    if (
      effectivePlan === "FREE" &&
      this.config.requireVerifiedEmailForFreeQuota &&
      identityKeys?.emailVerificationRequired === true
    ) {
      const unverifiedSnapshot = buildQuotaSnapshot(
        {
          ...rawQuota,
          consumedUniqueDocuments: 0,
          remainingUniqueDocuments: 0
        },
        entitlement,
        safeAiControl,
        this.config,
        nowMs,
        this.listUserFingerprints(uid)
      );
      return {
        ...unverifiedSnapshot,
        consumedUniqueDocuments: 0,
        remainingUniqueDocuments: 0,
        emailVerificationRequired: true
      };
    }

    const matchingLedgers = this.readMatchingLedgers(identityKeys);
    const reconciled = reconcileQuotaWithLedgers({
      quota: rawQuota,
      ledgers: matchingLedgers
    });
    const reconciledQuota: UserQuotaDoc = {
      ...rawQuota,
      consumedUniqueDocuments: reconciled.effectiveConsumed,
      remainingUniqueDocuments: reconciled.effectiveRemaining,
      lastUpdatedAtMs: nowMs
    };
    if (identityKeys?.canAccessPersistentLedger) {
      this.quotas.set(uid, reconciledQuota);
      this.writeActiveLedgers({
        identityKeys,
        uid,
        freeLimit: reconciledQuota.freeUniqueDocumentLimit,
        consumedUniqueDocuments: reconciled.effectiveConsumed,
        activeFreeSlotDelta: 0,
        earliestGrantIssuedAtMs: reconciled.earliestGrantIssuedAtMs,
        mergedDocKeyedHashes: reconciled.mergedDocKeyedHashes,
        nowMs
      });
    }

    return buildQuotaSnapshot(
      reconciledQuota,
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

  async recoverExpiredReservations(
    uid: string,
    nowMs: number,
    identityKeys?: ResolvedIdentityKeys
  ): Promise<number> {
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
          identityKeys,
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
    const { uid, operationId, nowMs, identityKeys } = input;
    const tombstoneRef = this.db.collection("deletedAccounts").doc(uid);
    const quotaRef = this.db.collection("userQuotas").doc(uid);
    const entitlementRef = this.db.collection("userEntitlements").doc(uid);
    const operationRef = this.db.collection("userOperations").doc(operationId);
    const controlRef = this.db.collection("systemConfig").doc("aiControl");
    const itemsCol = this.db
      .collection("userDocumentFingerprints")
      .doc(uid)
      .collection("items");
    const fpRef = itemsCol.doc(input.documentFingerprint);
    const lookupEntries = collectLookupLedgerEntries(identityKeys);
    const writeEntries = collectActiveWriteLedgerEntries(identityKeys);
    const ledgerRefs = lookupEntries.map((entry) => ({
      entry,
      ref: this.db.collection("quotaIdentityLedger").doc(entry.id)
    }));

    const txResult = await this.db.runTransaction(async (tx) => {
      const [
        tombstoneSnap,
        quotaSnap,
        entitlementSnap,
        opSnap,
        fpSnap,
        controlSnap,
        aliasSnap,
        ...ledgerSnaps
      ] = await Promise.all([
        tx.get(tombstoneRef),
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
          : Promise.resolve(null),
        ...ledgerRefs.map((l) => tx.get(l.ref))
      ]);

      assertAccountNotDeleted(
        tombstoneSnap.exists ? (tombstoneSnap.data() as DeletedAccountTombstoneDoc) : null
      );

      const aiControl = parseSystemAiControlSafely(
        controlSnap.exists ? controlSnap.data() : null,
        nowMs,
        this.config.failClosedOnMissingConfig
      );
      const rawQuota: UserQuotaDoc = quotaSnap.exists
        ? (quotaSnap.data() as UserQuotaDoc)
        : createInitialUserQuotaDoc(uid, nowMs, this.config);
      const entitlement: UserEntitlementDoc = entitlementSnap.exists
        ? (entitlementSnap.data() as UserEntitlementDoc)
        : createDefaultFreeEntitlementDoc(uid);
      const effectivePlan = resolveEffectivePlan(entitlement, uid, nowMs);
      assertVerifiedEmailForFreeQuotaIfRequired(identityKeys, effectivePlan, this.config);
      assertPlanPageLimit(effectivePlan, input.pageCount, this.config);

      const existingLedgersById = new Map<string, QuotaIdentityLedgerDoc>();
      const allLedgers: QuotaIdentityLedgerDoc[] = [];
      ledgerSnaps.forEach((snap, idx) => {
        if (snap.exists) {
          const docData = snap.data() as QuotaIdentityLedgerDoc;
          existingLedgersById.set(ledgerRefs[idx].entry.id, docData);
          allLedgers.push(docData);
        }
      });

      const reconciled = reconcileQuotaWithLedgers({
        quota: rawQuota,
        ledgers: allLedgers
      });
      const quota: UserQuotaDoc = {
        ...rawQuota,
        consumedUniqueDocuments: reconciled.effectiveConsumed,
        remainingUniqueDocuments: reconciled.effectiveRemaining
      };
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

      const alreadyConsumedInLedger =
        !(matchedSnap && matchedSnap.exists) &&
        effectivePlan === "FREE" &&
        isDocumentAlreadyInLedgers({
          ledgers: allLedgers,
          identityKeys,
          documentFingerprint: input.documentFingerprint
        });

      if ((matchedSnap && matchedSnap.exists) || alreadyConsumedInLedger) {
        const existingFp =
          matchedSnap && matchedSnap.exists
            ? (matchedSnap.data() as DocumentFingerprintDoc)
            : null;
        const effectiveFpId = existingFp?.fingerprint ?? input.documentFingerprint;
        const mergedAliases = mergeSourceFileHashes(
          existingFp?.sourceFileHashes,
          input.sourceFileHash
        );
        let featureRights = existingFp?.features ?? {};
        if (matchedSnap && matchedSnap.exists) {
          tx.update(matchedSnap.ref, {
            lastAnalyzedAtMs: nowMs,
            scanConsumed: true,
            sourceFileHashes: mergedAliases
          });
        } else {
          featureRights = withFeatureConsumed(undefined, input.extractionFeature, nowMs);
          tx.set(fpRef, {
            uid,
            fingerprint: input.documentFingerprint,
            clientReportedHash: input.sourceFileHash,
            firstConsumedAtMs: nowMs,
            lastAnalyzedAtMs: nowMs,
            analysisCount: 0,
            scanConsumed: true,
            sourceFileHashes: mergedAliases,
            features: featureRights
          } satisfies DocumentFingerprintDoc);
          const activeDocToken =
            identityKeys?.deriveDocumentTokens?.(input.documentFingerprint)?.activeToken ?? null;
          for (const entry of writeEntries) {
            const existing = existingLedgersById.get(entry.id);
            tx.set(
              this.db.collection("quotaIdentityLedger").doc(entry.id),
              withLedgerExpireAt(
                buildUpdatedLedgerDoc({
                  existing,
                  identityType: entry.identityType,
                  keyVersion: identityKeys?.keyVersion ?? "v1",
                  freeUniqueDocumentLimit: normalizedQuota.freeUniqueDocumentLimit,
                  consumedUniqueDocuments: reconciled.effectiveConsumed,
                  activeFreeSlotReservations: existing?.activeFreeSlotReservations ?? 0,
                  uid,
                  nowMs,
                  config: this.config,
                  earliestGrantIssuedAtMs: reconciled.earliestGrantIssuedAtMs,
                  mergedDocKeyedHashes: reconciled.mergedDocKeyedHashes,
                  addedDocKeyedHash: activeDocToken
                })
              )
            );
          }
        }
        tx.set(operationRef, {
          operationId,
          uid,
          requestFingerprint: input.requestFingerprint,
          documentFingerprint: effectiveFpId,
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
          documentFingerprint: effectiveFpId,
          featureRights,
          quota: normalizedQuota,
          entitlement,
          aiControl
        };
      }

      if (
        effectivePlan === "FREE" &&
        normalizedQuota.consumedUniqueDocuments + reconciled.maxActiveFreeReservations >=
          normalizedQuota.freeUniqueDocumentLimit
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
      const addedDocToken =
        effectivePlan === "FREE"
          ? (identityKeys?.deriveDocumentTokens?.(input.documentFingerprint)?.activeToken ?? null)
          : null;
      for (const entry of writeEntries) {
        const existing = existingLedgersById.get(entry.id);
        tx.set(
          this.db.collection("quotaIdentityLedger").doc(entry.id),
          withLedgerExpireAt(
            buildUpdatedLedgerDoc({
              existing,
              identityType: entry.identityType,
              keyVersion: identityKeys?.keyVersion ?? "v1",
              freeUniqueDocumentLimit: updatedQuota.freeUniqueDocumentLimit,
              consumedUniqueDocuments: updatedQuota.consumedUniqueDocuments,
              activeFreeSlotReservations: existing?.activeFreeSlotReservations ?? 0,
              uid,
              nowMs,
              config: this.config,
              earliestGrantIssuedAtMs: reconciled.earliestGrantIssuedAtMs,
              mergedDocKeyedHashes: reconciled.mergedDocKeyedHashes,
              addedDocKeyedHash: addedDocToken
            })
          )
        );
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
    const { uid, operationId, nowMs, identityKeys } = input;
    const tombstoneRef = this.db.collection("deletedAccounts").doc(uid);
    const quotaRef = this.db.collection("userQuotas").doc(uid);
    const entitlementRef = this.db.collection("userEntitlements").doc(uid);
    const operationRef = this.db.collection("userOperations").doc(operationId);
    const controlRef = this.db.collection("systemConfig").doc("aiControl");
    const fpRef = this.db
      .collection("userDocumentFingerprints")
      .doc(uid)
      .collection("items")
      .doc(input.documentFingerprint);
    const lookupEntries = collectLookupLedgerEntries(identityKeys);
    const ledgerRefs = lookupEntries.map((entry) =>
      this.db.collection("quotaIdentityLedger").doc(entry.id)
    );

    const txResult = await this.db.runTransaction(async (tx) => {
      const [tombstoneSnap, quotaSnap, entitlementSnap, opSnap, fpSnap, controlSnap, ...ledgerSnaps] =
        await Promise.all([
          tx.get(tombstoneRef),
          tx.get(quotaRef),
          tx.get(entitlementRef),
          tx.get(operationRef),
          tx.get(fpRef),
          tx.get(controlRef),
          ...ledgerRefs.map((r) => tx.get(r))
        ]);

      assertAccountNotDeleted(
        tombstoneSnap.exists ? (tombstoneSnap.data() as DeletedAccountTombstoneDoc) : null
      );

      const aiControl = parseSystemAiControlSafely(
        controlSnap.exists ? controlSnap.data() : null,
        nowMs,
        this.config.failClosedOnMissingConfig
      );
      const rawQuota: UserQuotaDoc = quotaSnap.exists
        ? (quotaSnap.data() as UserQuotaDoc)
        : createInitialUserQuotaDoc(uid, nowMs, this.config);
      const allLedgers = ledgerSnaps
        .filter((s) => s.exists)
        .map((s) => s.data() as QuotaIdentityLedgerDoc);
      const reconciled = reconcileQuotaWithLedgers({ quota: rawQuota, ledgers: allLedgers });
      const quota: UserQuotaDoc = {
        ...rawQuota,
        consumedUniqueDocuments: reconciled.effectiveConsumed,
        remainingUniqueDocuments: reconciled.effectiveRemaining
      };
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
    const { uid, operationId, nowMs, identityKeys } = input;
    const dayKey = utcDayKey(nowMs);

    const tombstoneRef = this.db.collection("deletedAccounts").doc(uid);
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
    const groupRef = input.documentGroupId
      ? this.db.collection("userDocumentGroups").doc(`${uid}_${input.documentGroupId}`)
      : null;
    const controlRef = this.db.collection("systemConfig").doc("aiControl");
    const globalUsageRef = this.db.collection("systemUsage").doc(dayKey);
    const lookupEntries = collectLookupLedgerEntries(identityKeys);
    const writeEntries = collectActiveWriteLedgerEntries(identityKeys);
    const ledgerRefs = lookupEntries.map((entry) => ({
      entry,
      ref: this.db.collection("quotaIdentityLedger").doc(entry.id)
    }));

    return this.db.runTransaction(async (tx) => {
      const [
        tombstoneSnap,
        quotaSnap,
        entitlementSnap,
        opSnap,
        fpSnap,
        clientFpSnap,
        secFpSnap,
        secClientFpSnap,
        pairSnap,
        groupSnap,
        controlSnap,
        globalSnap,
        ...ledgerSnaps
      ] = await Promise.all([
        tx.get(tombstoneRef),
        tx.get(quotaRef),
        tx.get(entitlementRef),
        tx.get(operationRef),
        tx.get(fpRef),
        clientFpRef ? tx.get(clientFpRef) : Promise.resolve(null),
        secFpRef ? tx.get(secFpRef) : Promise.resolve(null),
        secClientFpRef ? tx.get(secClientFpRef) : Promise.resolve(null),
        pairRef ? tx.get(pairRef) : Promise.resolve(null),
        groupRef ? tx.get(groupRef) : Promise.resolve(null),
        tx.get(controlRef),
        tx.get(globalUsageRef),
        ...ledgerRefs.map((l) => tx.get(l.ref))
      ]);

      assertAccountNotDeleted(
        tombstoneSnap.exists ? (tombstoneSnap.data() as DeletedAccountTombstoneDoc) : null
      );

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

      const rawQuota: UserQuotaDoc = quotaSnap.exists
        ? (quotaSnap.data() as UserQuotaDoc)
        : createInitialUserQuotaDoc(uid, nowMs, this.config);

      const entitlement: UserEntitlementDoc = entitlementSnap.exists
        ? (entitlementSnap.data() as UserEntitlementDoc)
        : createDefaultFreeEntitlementDoc(uid);

      const effectivePlanForVerify = resolveEffectivePlan(entitlement, uid, nowMs);
      assertVerifiedEmailForFreeQuotaIfRequired(identityKeys, effectivePlanForVerify, this.config);

      const existingLedgersById = new Map<string, QuotaIdentityLedgerDoc>();
      const allLedgers: QuotaIdentityLedgerDoc[] = [];
      ledgerSnaps.forEach((snap, idx) => {
        if (snap.exists) {
          const docData = snap.data() as QuotaIdentityLedgerDoc;
          existingLedgersById.set(ledgerRefs[idx].entry.id, docData);
          allLedgers.push(docData);
        }
      });

      const reconciled = reconcileQuotaWithLedgers({
        quota: rawQuota,
        ledgers: allLedgers
      });
      const quota: UserQuotaDoc = {
        ...rawQuota,
        consumedUniqueDocuments: reconciled.effectiveConsumed,
        remainingUniqueDocuments: reconciled.effectiveRemaining
      };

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
            effectivePlan: effectivePlanForVerify,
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

      const primaryKnownInLedger =
        !resolvedPrimaryFp &&
        isDocumentAlreadyInLedgers({
          ledgers: allLedgers,
          identityKeys,
          documentFingerprint: input.documentFingerprint
        });

      const isKnownDocument =
        input.operationType === "DOCUMENT_COMPARE"
          ? Boolean((resolvedPrimaryFp || primaryKnownInLedger) && resolvedSecondaryFp)
          : Boolean(resolvedPrimaryFp || primaryKnownInLedger);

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
        estimatedInputTokens: input.estimatedInputTokens,
        totalInputChars: input.totalInputChars,
        pageCount: input.pageCount
      });

      const existingGroup = groupSnap?.exists
        ? (groupSnap.data() as DocumentGroupManifestDoc)
        : undefined;
      const groupCheck = groupRef
        ? assertChunkGroupPolicy({
            effectivePlan: evaluation.effectivePlan,
            config: this.config,
            existingGroup,
            reportedPageCount: input.reportedPageCount ?? null,
            totalChunks: input.totalChunks,
            chunkIndex: input.chunkIndex,
            isFinalSynthesis: input.isFinalSynthesis,
            inputChars: input.totalInputChars ?? 0
          })
        : null;

      if (
        evaluation.effectivePlan === "FREE" &&
        evaluation.willConsumeUniqueDocumentSlot &&
        reconciled.effectiveConsumed + reconciled.maxActiveFreeReservations >=
          normalizedQuota.freeUniqueDocumentLimit
      ) {
        throw new GatewayError({
          code: "QUOTA_EXHAUSTED",
          userMessage: `Ücretsiz plandaki ${normalizedQuota.freeUniqueDocumentLimit} benzersiz belge hakkınız doldu.`
        });
      }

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
        reservedTokenBudget: evaluation.reservedTokenBudget,
        reservedOutputTokens: evaluation.reservedOutputTokens,
        reservedThinkingTokens: evaluation.reservedThinkingTokens,
        reservedCostUsd: evaluation.reservedCostUsd,
        effectivePlan: evaluation.effectivePlan,
        documentGroupId: input.documentGroupId ?? null,
        chunkIndex: input.chunkIndex ?? null,
        totalChunks: input.totalChunks ?? null,
        isIntermediateChunk: input.isIntermediateChunk === true,
        inputChars: input.totalInputChars ?? 0,
        provider: input.providerName,
        model: input.modelName,
        errorCategory: null
      };

      tx.set(operationRef, operation);
      if (groupRef && groupCheck && input.documentGroupId) {
        tx.set(groupRef, {
          uid,
          groupId: input.documentGroupId,
          effectivePlan: evaluation.effectivePlan,
          reportedPageCount: existingGroup?.reportedPageCount ?? input.reportedPageCount ?? null,
          expectedTotalChunks: existingGroup?.expectedTotalChunks ?? (input.totalChunks ?? 1),
          cumulativeContentChars: groupCheck.nextCumulativeChars,
          seenChunkIndices: groupCheck.nextSeenIndices,
          createdAtMs: existingGroup?.createdAtMs ?? nowMs,
          updatedAtMs: nowMs
        } satisfies DocumentGroupManifestDoc);
      }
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
      const isFreeReservation = evaluation.effectivePlan === "FREE";
      tx.set(globalUsageRef, {
        ...globalUsage,
        activeReservedRequests: (globalUsage.activeReservedRequests ?? 0) + 1,
        activeReservedTokens:
          (globalUsage.activeReservedTokens ?? 0) + evaluation.reservedTokenBudget,
        activeReservedCostUsd: Number(
          ((globalUsage.activeReservedCostUsd ?? 0) + evaluation.reservedCostUsd).toFixed(6)
        ),
        ...(isFreeReservation
          ? {
              freeActiveReservedRequests: (globalUsage.freeActiveReservedRequests ?? 0) + 1,
              freeActiveReservedCostUsd: Number(
                ((globalUsage.freeActiveReservedCostUsd ?? 0) + evaluation.reservedCostUsd).toFixed(6)
              )
            }
          : {}),
        updatedAtMs: nowMs
      });
      if (evaluation.effectivePlan === "FREE" && evaluation.willConsumeUniqueDocumentSlot) {
        for (const entry of writeEntries) {
          const existing = existingLedgersById.get(entry.id);
          tx.set(
            this.db.collection("quotaIdentityLedger").doc(entry.id),
            withLedgerExpireAt(
              buildUpdatedLedgerDoc({
                existing,
                identityType: entry.identityType,
                keyVersion: identityKeys?.keyVersion ?? "v1",
                freeUniqueDocumentLimit: normalizedQuota.freeUniqueDocumentLimit,
                consumedUniqueDocuments: reconciled.effectiveConsumed,
                activeFreeSlotReservations: (existing?.activeFreeSlotReservations ?? 0) + 1,
                uid,
                nowMs,
                config: this.config,
                earliestGrantIssuedAtMs: reconciled.earliestGrantIssuedAtMs,
                mergedDocKeyedHashes: reconciled.mergedDocKeyedHashes
              })
            )
          );
        }
      }

      return {
        kind: "RESERVED" as const,
        operation,
        effectivePlan: evaluation.effectivePlan,
        maxPagesPerDocument: evaluation.maxPagesPerDocument,
        maxOutputTokens: evaluation.maxOutputTokens,
        reservedOutputTokens: evaluation.reservedOutputTokens,
        reservedThinkingTokens: evaluation.reservedThinkingTokens,
        reservedTokenBudget: evaluation.reservedTokenBudget,
        reservedCostUsd: evaluation.reservedCostUsd
      };
    });
  }

  async commitCompleted(params: {
    uid: string;
    identityKeys?: ResolvedIdentityKeys;
    operationId: string;
    usage: TokenUsageMetadata;
    provider: string;
    model: string;
    nowMs: number;
  }): Promise<QuotaSnapshotResponse> {
    const dayKey = utcDayKey(params.nowMs);
    const tombstoneRef = this.db.collection("deletedAccounts").doc(params.uid);
    const quotaRef = this.db.collection("userQuotas").doc(params.uid);
    const entitlementRef = this.db.collection("userEntitlements").doc(params.uid);
    const operationRef = this.db.collection("userOperations").doc(params.operationId);
    const controlRef = this.db.collection("systemConfig").doc("aiControl");
    const globalUsageRef = this.db.collection("systemUsage").doc(dayKey);
    const lookupEntries = collectLookupLedgerEntries(params.identityKeys);
    const writeEntries = collectActiveWriteLedgerEntries(params.identityKeys);
    const ledgerRefs = lookupEntries.map((entry) => ({
      entry,
      ref: this.db.collection("quotaIdentityLedger").doc(entry.id)
    }));

    const committed = await this.db.runTransaction(async (tx) => {
      const [tombstoneSnap, quotaSnap, entitlementSnap, opSnap, controlSnap, globalSnap, ...ledgerSnaps] =
        await Promise.all([
          tx.get(tombstoneRef),
          tx.get(quotaRef),
          tx.get(entitlementRef),
          tx.get(operationRef),
          tx.get(controlRef),
          tx.get(globalUsageRef),
          ...ledgerRefs.map((l) => tx.get(l.ref))
        ]);

      assertAccountNotDeleted(
        tombstoneSnap.exists ? (tombstoneSnap.data() as DeletedAccountTombstoneDoc) : null
      );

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
        const expiredAccounting = resolveUncertainCostAccounting(op, params.usage);
        tx.update(operationRef, {
          status: "EXPIRED",
          completedAtMs: params.nowMs,
          errorCategory: "PROVIDER_TIMEOUT",
          actualInputTokens: expiredAccounting.inputTokens,
          actualOutputTokens: expiredAccounting.outputTokens,
          thinkingTokens: expiredAccounting.thinkingTokens,
          incurredUncertainCostUsd: expiredAccounting.costUsd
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
            totalRequests: u.totalRequests + 1,
            activeReservedRequests: Math.max(0, (u.activeReservedRequests ?? 0) - 1),
            activeReservedTokens: Math.max(0, (u.activeReservedTokens ?? 0) - (op.reservedTokenBudget ?? 0)),
            activeReservedCostUsd: Number(
              Math.max(0, (u.activeReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)).toFixed(6)
            ),
            totalInputTokens: u.totalInputTokens + expiredAccounting.inputTokens,
            totalOutputTokens: u.totalOutputTokens + expiredAccounting.outputTokens,
            totalThinkingTokens: u.totalThinkingTokens + expiredAccounting.thinkingTokens,
            totalTokens: u.totalTokens + expiredAccounting.totalTokens,
            totalEstimatedCostUsd: Number(
              ((u.totalEstimatedCostUsd ?? 0) + expiredAccounting.costUsd).toFixed(6)
            ),
            uncertainCostUsd: Number(
              ((u.uncertainCostUsd ?? 0) + expiredAccounting.costUsd).toFixed(6)
            ),
            uncertainCostOperations: (u.uncertainCostOperations ?? 0) + 1,
            updatedAtMs: params.nowMs
          });
        }
        throw new GatewayError({
          code: "PROVIDER_TIMEOUT",
          userMessage: "Rezervasyon süresi dolduğu için geç gelen yanıt iptal edildi.",
          maybeIncurredCost: true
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

      const rawQuota = quotaSnap.exists
        ? (quotaSnap.data() as UserQuotaDoc)
        : createInitialUserQuotaDoc(params.uid, params.nowMs, this.config);
      const existingLedgersById = new Map<string, QuotaIdentityLedgerDoc>();
      const allLedgers: QuotaIdentityLedgerDoc[] = [];
      ledgerSnaps.forEach((snap, idx) => {
        if (snap.exists) {
          const docData = snap.data() as QuotaIdentityLedgerDoc;
          existingLedgersById.set(ledgerRefs[idx].entry.id, docData);
          allLedgers.push(docData);
        }
      });
      const reconciled = reconcileQuotaWithLedgers({ quota: rawQuota, ledgers: allLedgers });
      const quota: UserQuotaDoc = {
        ...rawQuota,
        consumedUniqueDocuments: reconciled.effectiveConsumed,
        remainingUniqueDocuments: reconciled.effectiveRemaining
      };
      const normalizedQuota = normalizeQuotaWindows(quota, params.nowMs);
      const entitlement = entitlementSnap.exists
        ? (entitlementSnap.data() as UserEntitlementDoc)
        : createDefaultFreeEntitlementDoc(params.uid);
      const aiControl = parseSystemAiControlSafely(
        controlSnap.exists ? controlSnap.data() : null,
        params.nowMs,
        this.config.failClosedOnMissingConfig
      );

      const effectivePlan = resolveEffectivePlan(entitlement, params.uid, params.nowMs);
      const plusLimit =
        normalizedQuota.plusMonthlyDocumentLimit ?? this.config.plusMonthlyDocumentLimit;
      const activeCycleId = entitlement.currentCycleId ?? normalizedQuota.plusCycleId ?? null;
      const currentPlusUsed =
        effectivePlan === "PLUS" && activeCycleId && normalizedQuota.plusCycleId === activeCycleId
          ? (normalizedQuota.plusCycleUsedDocuments ?? 0)
          : 0;

      const featureKeyToCommit = op.featureKey ?? undefined;
      const shouldMarkFeatureUsed =
        Boolean(featureKeyToCommit) &&
        op.isIntermediateChunk !== true &&
        (fpSnap.exists ||
          op.consumesUniqueDocumentSlot ||
          effectivePlan === "PRO" ||
          op.operationType !== "DOCUMENT_ANALYSIS");

      let consumedUniqueDocuments = normalizedQuota.consumedUniqueDocuments;
      let nextPlusUsed =
        effectivePlan === "PLUS" ? currentPlusUsed : (normalizedQuota.plusCycleUsedDocuments ?? 0);
      const consumesFreeSlot = effectivePlan === "FREE" && op.consumesUniqueDocumentSlot;
      const consumesPlusSlot = effectivePlan === "PLUS" && op.consumesUniqueDocumentSlot;

      if (!fpSnap.exists && (op.consumesUniqueDocumentSlot || effectivePlan === "PRO")) {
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
        if (consumesFreeSlot) {
          consumedUniqueDocuments = Math.min(
            normalizedQuota.freeUniqueDocumentLimit,
            consumedUniqueDocuments + 1
          );
        } else if (consumesPlusSlot) {
          nextPlusUsed = Math.min(plusLimit, currentPlusUsed + 1);
        }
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
        planTier: effectivePlan,
        consumedUniqueDocuments,
        remainingUniqueDocuments: Math.max(
          0,
          normalizedQuota.freeUniqueDocumentLimit - consumedUniqueDocuments
        ),
        plusMonthlyDocumentLimit: plusLimit,
        plusCycleId: effectivePlan === "PLUS" ? activeCycleId : (normalizedQuota.plusCycleId ?? null),
        plusCycleUsedDocuments: nextPlusUsed,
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
      if (consumesFreeSlot) {
        const committedDocToken =
          params.identityKeys?.deriveDocumentTokens?.(op.documentFingerprint)?.activeToken ?? null;
        for (const entry of writeEntries) {
          const existing = existingLedgersById.get(entry.id);
          tx.set(
            this.db.collection("quotaIdentityLedger").doc(entry.id),
            withLedgerExpireAt(
              buildUpdatedLedgerDoc({
                existing,
                identityType: entry.identityType,
                keyVersion: params.identityKeys?.keyVersion ?? "v1",
                freeUniqueDocumentLimit: updatedQuota.freeUniqueDocumentLimit,
                consumedUniqueDocuments: updatedQuota.consumedUniqueDocuments,
                activeFreeSlotReservations: Math.max(
                  0,
                  (existing?.activeFreeSlotReservations ?? 0) - 1
                ),
                uid: params.uid,
                nowMs: params.nowMs,
                config: this.config,
                earliestGrantIssuedAtMs: reconciled.earliestGrantIssuedAtMs,
                mergedDocKeyedHashes: reconciled.mergedDocKeyedHashes,
                addedDocKeyedHash: committedDocToken
              })
            )
          );
        }
      }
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
      const actualCostUsd = estimateOperationCostUsd({
        model: params.model,
        inputTokens: params.usage.promptTokenCount,
        outputTokens: params.usage.candidatesTokenCount,
        thinkingTokens: params.usage.thoughtsTokenCount
      });
      const isFreeOp = (op.effectivePlan ?? "FREE") === "FREE";
      if (reservedUsageRef && prevDayUsageSnap?.exists) {
        const prevDayUsage = prevDayUsageSnap.data() as SystemUsageDailyDoc;
        tx.update(reservedUsageRef, {
          activeReservedRequests: Math.max(0, (prevDayUsage.activeReservedRequests ?? 0) - 1),
          activeReservedTokens: Math.max(
            0,
            (prevDayUsage.activeReservedTokens ?? 0) - (op.reservedTokenBudget ?? 0)
          ),
          activeReservedCostUsd: Number(
            Math.max(
              0,
              (prevDayUsage.activeReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)
            ).toFixed(6)
          ),
          ...(isFreeOp
            ? {
                freeActiveReservedRequests: Math.max(0, (prevDayUsage.freeActiveReservedRequests ?? 0) - 1),
                freeActiveReservedCostUsd: Number(
                  Math.max(
                    0,
                    (prevDayUsage.freeActiveReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)
                  ).toFixed(6)
                )
              }
            : {}),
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
        activeReservedTokens:
          reservedDayKey === dayKey
            ? Math.max(0, (prevGlobal.activeReservedTokens ?? 0) - (op.reservedTokenBudget ?? 0))
            : Math.max(0, prevGlobal.activeReservedTokens ?? 0),
        activeReservedCostUsd:
          reservedDayKey === dayKey
            ? Number(
                Math.max(
                  0,
                  (prevGlobal.activeReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)
                ).toFixed(6)
              )
            : Number(Math.max(0, prevGlobal.activeReservedCostUsd ?? 0).toFixed(6)),
        totalEstimatedCostUsd: Number(
          ((prevGlobal.totalEstimatedCostUsd ?? 0) + actualCostUsd).toFixed(6)
        ),
        ...(isFreeOp
          ? {
              freeRequests: (prevGlobal.freeRequests ?? 0) + 1,
              freeActiveReservedRequests:
                reservedDayKey === dayKey
                  ? Math.max(0, (prevGlobal.freeActiveReservedRequests ?? 0) - 1)
                  : Math.max(0, prevGlobal.freeActiveReservedRequests ?? 0),
              freeActiveReservedCostUsd:
                reservedDayKey === dayKey
                  ? Number(
                      Math.max(
                        0,
                        (prevGlobal.freeActiveReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)
                      ).toFixed(6)
                    )
                  : Number(Math.max(0, prevGlobal.freeActiveReservedCostUsd ?? 0).toFixed(6)),
              freeEstimatedCostUsd: Number(
                ((prevGlobal.freeEstimatedCostUsd ?? 0) + actualCostUsd).toFixed(6)
              )
            }
          : {
              premiumRequests: (prevGlobal.premiumRequests ?? 0) + 1,
              premiumEstimatedCostUsd: Number(
                ((prevGlobal.premiumEstimatedCostUsd ?? 0) + actualCostUsd).toFixed(6)
              )
            }),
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
    identityKeys?: ResolvedIdentityKeys;
    operationId: string;
    status: "FAILED" | "CANCELLED" | "EXPIRED";
    errorCategory: GatewayErrorCode | null;
    nowMs: number;
    incurredUncertainProviderCost?: boolean;
    conservativeUsage?: TokenUsageMetadata | null;
  }): Promise<void> {
    const quotaRef = this.db.collection("userQuotas").doc(params.uid);
    const operationRef = this.db.collection("userOperations").doc(params.operationId);
    const writeEntries = collectActiveWriteLedgerEntries(params.identityKeys);

    await this.db.runTransaction(async (tx) => {
      const [quotaSnap, opSnap, ...ledgerSnaps] = await Promise.all([
        tx.get(quotaRef),
        tx.get(operationRef),
        ...writeEntries.map((e) => tx.get(this.db.collection("quotaIdentityLedger").doc(e.id)))
      ]);
      if (!opSnap.exists) return;
      const op = opSnap.data() as UserOperationDoc;
      if (op.uid !== params.uid) return;
      if (op.status !== "RESERVED" && op.status !== "PROCESSING") return;

      const reservedDayKey = utcDayKey(op.reservedAtMs);
      const reservedUsageRef = this.db.collection("systemUsage").doc(reservedDayKey);
      const reservedUsageSnap = await tx.get(reservedUsageRef);
      const shouldAccountUncertainCost =
        params.incurredUncertainProviderCost === true || params.status === "EXPIRED";
      const uncertainAccounting = shouldAccountUncertainCost
        ? resolveUncertainCostAccounting(op, params.conservativeUsage)
        : null;

      tx.update(operationRef, {
        status: params.status,
        completedAtMs: params.nowMs,
        errorCategory: params.errorCategory,
        ...(uncertainAccounting
          ? {
              actualInputTokens: uncertainAccounting.inputTokens,
              actualOutputTokens: uncertainAccounting.outputTokens,
              thinkingTokens: uncertainAccounting.thinkingTokens,
              incurredUncertainCostUsd: uncertainAccounting.costUsd
            }
          : {})
      });

      if (quotaSnap.exists) {
        const quota = quotaSnap.data() as UserQuotaDoc;
        tx.update(quotaRef, {
          activeOperationsCount: Math.max(0, quota.activeOperationsCount - 1),
          lastUpdatedAtMs: params.nowMs
        });
      }

      if (op.consumesUniqueDocumentSlot) {
        ledgerSnaps.forEach((snap, idx) => {
          if (!snap.exists) return;
          const existing = snap.data() as QuotaIdentityLedgerDoc;
          tx.update(this.db.collection("quotaIdentityLedger").doc(writeEntries[idx].id), {
            activeFreeSlotReservations: Math.max(
              0,
              (existing.activeFreeSlotReservations ?? 0) - 1
            ),
            updatedAtMs: params.nowMs
          });
        });
      }

      if (reservedUsageSnap.exists) {
        const u = reservedUsageSnap.data() as SystemUsageDailyDoc;
        const isFreeOp = (op.effectivePlan ?? "FREE") === "FREE";
        tx.update(reservedUsageRef, {
          totalRequests: u.totalRequests + (uncertainAccounting ? 1 : 0),
          activeReservedRequests: Math.max(0, (u.activeReservedRequests ?? 0) - 1),
          activeReservedTokens: Math.max(0, (u.activeReservedTokens ?? 0) - (op.reservedTokenBudget ?? 0)),
          activeReservedCostUsd: Number(
            Math.max(0, (u.activeReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)).toFixed(6)
          ),
          ...(isFreeOp
            ? {
                freeRequests: (u.freeRequests ?? 0) + (uncertainAccounting ? 1 : 0),
                freeActiveReservedRequests: Math.max(0, (u.freeActiveReservedRequests ?? 0) - 1),
                freeActiveReservedCostUsd: Number(
                  Math.max(0, (u.freeActiveReservedCostUsd ?? 0) - (op.reservedCostUsd ?? 0)).toFixed(6)
                ),
                freeEstimatedCostUsd: Number(
                  ((u.freeEstimatedCostUsd ?? 0) + (uncertainAccounting?.costUsd ?? 0)).toFixed(6)
                )
              }
            : {
                premiumRequests: (u.premiumRequests ?? 0) + (uncertainAccounting ? 1 : 0),
                premiumEstimatedCostUsd: Number(
                  ((u.premiumEstimatedCostUsd ?? 0) + (uncertainAccounting?.costUsd ?? 0)).toFixed(6)
                )
              }),
          totalInputTokens: u.totalInputTokens + (uncertainAccounting?.inputTokens ?? 0),
          totalOutputTokens: u.totalOutputTokens + (uncertainAccounting?.outputTokens ?? 0),
          totalThinkingTokens: u.totalThinkingTokens + (uncertainAccounting?.thinkingTokens ?? 0),
          totalTokens: u.totalTokens + (uncertainAccounting?.totalTokens ?? 0),
          totalEstimatedCostUsd: Number(
            ((u.totalEstimatedCostUsd ?? 0) + (uncertainAccounting?.costUsd ?? 0)).toFixed(6)
          ),
          uncertainCostUsd: Number(
            ((u.uncertainCostUsd ?? 0) + (uncertainAccounting?.costUsd ?? 0)).toFixed(6)
          ),
          uncertainCostOperations:
            (u.uncertainCostOperations ?? 0) + (uncertainAccounting ? 1 : 0),
          updatedAtMs: params.nowMs
        });
      }
    });
  }

  async getQuotaSnapshot(
    uid: string,
    nowMs: number,
    identityKeys?: ResolvedIdentityKeys
  ): Promise<QuotaSnapshotResponse> {
    const tombstoneRef = this.db.collection("deletedAccounts").doc(uid);
    const quotaRef = this.db.collection("userQuotas").doc(uid);
    const entitlementRef = this.db.collection("userEntitlements").doc(uid);
    const controlRef = this.db.collection("systemConfig").doc("aiControl");

    // Doğrulanmamış normal e-posta hesabı: başka kullanıcının kimlik defterine dokunmadan
    // nötr doğrulama-gerekli yanıtı döner (sıfır bilgi ifşası).
    if (
      this.config.requireVerifiedEmailForFreeQuota &&
      identityKeys?.emailVerificationRequired === true
    ) {
      const [tombstoneSnap, quotaSnap, entitlementSnap, controlSnap, knownDocs] =
        await Promise.all([
          tombstoneRef.get(),
          quotaRef.get(),
          entitlementRef.get(),
          controlRef.get(),
          this.listUserFingerprintsOutsideTx(uid)
        ]);
      assertAccountNotDeleted(
        tombstoneSnap.exists ? (tombstoneSnap.data() as DeletedAccountTombstoneDoc) : null
      );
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
      const effectivePlan = resolveEffectivePlan(entitlement, uid, nowMs);
      const snap = buildQuotaSnapshot(quota, entitlement, aiControl, this.config, nowMs, knownDocs);
      if (effectivePlan === "FREE") {
        return {
          ...snap,
          consumedUniqueDocuments: 0,
          remainingUniqueDocuments: 0,
          emailVerificationRequired: true
        };
      }
      return snap;
    }

    const lookupEntries = collectLookupLedgerEntries(identityKeys);
    const writeEntries = collectActiveWriteLedgerEntries(identityKeys);

    if (lookupEntries.length === 0) {
      const [tombstoneSnap, quotaSnap, entitlementSnap, controlSnap, knownDocs] =
        await Promise.all([
          tombstoneRef.get(),
          quotaRef.get(),
          entitlementRef.get(),
          controlRef.get(),
          this.listUserFingerprintsOutsideTx(uid)
        ]);
      assertAccountNotDeleted(
        tombstoneSnap.exists ? (tombstoneSnap.data() as DeletedAccountTombstoneDoc) : null
      );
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

    const ledgerRefs = lookupEntries.map((entry) => ({
      entry,
      ref: this.db.collection("quotaIdentityLedger").doc(entry.id)
    }));

    const txState = await this.db.runTransaction(async (tx) => {
      const [tombstoneSnap, quotaSnap, entitlementSnap, controlSnap, ...ledgerSnaps] =
        await Promise.all([
          tx.get(tombstoneRef),
          tx.get(quotaRef),
          tx.get(entitlementRef),
          tx.get(controlRef),
          ...ledgerRefs.map((l) => tx.get(l.ref))
        ]);

      assertAccountNotDeleted(
        tombstoneSnap.exists ? (tombstoneSnap.data() as DeletedAccountTombstoneDoc) : null
      );

      const rawQuota = quotaSnap.exists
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

      const existingById = new Map<string, QuotaIdentityLedgerDoc>();
      const allLedgers: QuotaIdentityLedgerDoc[] = [];
      ledgerSnaps.forEach((snap, idx) => {
        if (snap.exists) {
          const docData = snap.data() as QuotaIdentityLedgerDoc;
          existingById.set(ledgerRefs[idx].entry.id, docData);
          allLedgers.push(docData);
        }
      });

      const reconciled = reconcileQuotaWithLedgers({ quota: rawQuota, ledgers: allLedgers });
      const syncedQuota: UserQuotaDoc = {
        ...rawQuota,
        consumedUniqueDocuments: reconciled.effectiveConsumed,
        remainingUniqueDocuments: reconciled.effectiveRemaining,
        lastUpdatedAtMs: nowMs
      };

      // Mevcut kullanıcılar için sıfır-kayıplı tembel migrasyon + yeniden kayıt senkronizasyonu
      const needsQuotaWrite =
        !quotaSnap.exists ||
        rawQuota.consumedUniqueDocuments !== reconciled.effectiveConsumed ||
        rawQuota.remainingUniqueDocuments !== reconciled.effectiveRemaining;
      if (needsQuotaWrite) {
        tx.set(quotaRef, syncedQuota);
      }

      for (const entry of writeEntries) {
        const existing = existingById.get(entry.id);
        const needsLedgerWrite =
          !existing ||
          existing.consumedUniqueDocuments < reconciled.effectiveConsumed ||
          existing.currentBoundUid !== uid ||
          !existing.expireAt ||
          (existing.consumedDocKeyedHashes?.length ?? 0) < reconciled.mergedDocKeyedHashes.length;
        if (needsLedgerWrite) {
          tx.set(
            this.db.collection("quotaIdentityLedger").doc(entry.id),
            withLedgerExpireAt(
              buildUpdatedLedgerDoc({
                existing,
                identityType: entry.identityType,
                keyVersion: identityKeys?.keyVersion ?? "v1",
                freeUniqueDocumentLimit: syncedQuota.freeUniqueDocumentLimit,
                consumedUniqueDocuments: reconciled.effectiveConsumed,
                activeFreeSlotReservations: existing?.activeFreeSlotReservations ?? 0,
                uid,
                nowMs,
                config: this.config,
                earliestGrantIssuedAtMs: reconciled.earliestGrantIssuedAtMs,
                mergedDocKeyedHashes: reconciled.mergedDocKeyedHashes
              })
            )
          );
        }
      }

      return { quota: syncedQuota, entitlement, aiControl };
    });

    const knownDocs = await this.listUserFingerprintsOutsideTx(uid);
    return buildQuotaSnapshot(
      txState.quota,
      txState.entitlement,
      txState.aiControl,
      this.config,
      nowMs,
      knownDocs
    );
  }
}
