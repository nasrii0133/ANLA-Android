import { createHash } from "node:crypto";
import type { Firestore } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import { CostGuardConfig, parseSystemAiControlSafely } from "../config/costGuardConfig";
import { GatewayError } from "../errors/gatewayErrors";
import { buildQuotaSnapshot } from "../operations/reservationService";
import {
  createDefaultFreeEntitlementDoc,
  createInitialUserQuotaDoc
} from "../quota/quotaPolicyEngine";
import { computeCanonicalRequestFingerprint } from "../security/fingerprintPolicy";
import { ResolvedIdentityKeys } from "../security/identityFingerprint";
import {
  DeletedAccountTombstoneDoc,
  DocumentFingerprintDoc,
  PlanTier,
  PurchaseTokenOwnershipDoc,
  QuotaSnapshotResponse,
  SubscriptionStatus,
  UserEntitlementDoc,
  UserOperationDoc,
  UserQuotaDoc,
  VerifyGooglePlayPurchasePayload,
  VerifyGooglePlayPurchaseResponse
} from "../shared/types";
import {
  GooglePlaySubscriptionV2Result,
  PlaySubscriptionsApiClient
} from "./googlePlayDeveloperApiClient";
import {
  ALLOWED_SUBSCRIPTION_PRODUCT_IDS,
  ANLA_ANDROID_PACKAGE_NAME,
  MappedPlaySubscriptionEntitlement,
  mapPlaySubscriptionV2ToEntitlement
} from "./playSubscriptionMapper";

const OPERATION_ID_REGEX = /^[A-Za-z0-9_-]{12,128}$/;
const FORBIDDEN_BILLING_KEYS = new Set([
  "uid",
  "planTier",
  "tier",
  "isPremium",
  "premium",
  "entitlement",
  "subscriptionStatus",
  "status",
  "validUntilMs",
  "expiryTimeMs",
  "source",
  "entitlementSource",
  "role",
  "isAdmin",
  "bypassVerification",
  "forceAcknowledge"
]);

export function sha256BillingHash(raw: string): string {
  return createHash("sha256").update(raw.trim(), "utf8").digest("hex");
}

export interface ValidatedVerifyPurchaseRequest {
  readonly uid: string;
  readonly operationId: string;
  readonly packageName: string;
  readonly productId: string;
  readonly purchaseToken: string;
  readonly tokenHash: string;
  readonly basePlanId: string | null;
  readonly orderIdHash: string | null;
  readonly requestFingerprint: string;
}

export function validateVerifyGooglePlayPurchaseRequest(
  uid: string,
  payload: VerifyGooglePlayPurchasePayload
): ValidatedVerifyPurchaseRequest {
  const cleanUid = uid.trim();
  if (!cleanUid) {
    throw new GatewayError({
      code: "UNAUTHENTICATED",
      userMessage: "Satın alma doğrulaması için aktif bir kullanıcı oturumu gereklidir."
    });
  }

  if (!payload || typeof payload !== "object") {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Geçersiz satın alma doğrulama isteği."
    });
  }

  const rawRecord = payload as unknown as Record<string, unknown>;
  for (const key of FORBIDDEN_BILLING_KEYS) {
    if (key in rawRecord && rawRecord[key] !== undefined) {
      throw new GatewayError({
        code: "INVALID_REQUEST",
        userMessage: "Satın alma isteği güvenlik kurallarına aykırı alan içeriyor."
      });
    }
  }

  const operationId = typeof payload.operationId === "string" ? payload.operationId.trim() : "";
  if (!OPERATION_ID_REGEX.test(operationId)) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Geçersiz işlem kimliği (operationId) gönderildi."
    });
  }

  const packageName = typeof payload.packageName === "string" ? payload.packageName.trim() : "";
  if (packageName !== ANLA_ANDROID_PACKAGE_NAME) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Paket adı bu uygulama ile eşleşmiyor."
    });
  }

  const productId =
    typeof payload.productId === "string" ? payload.productId.trim().toLowerCase() : "";
  if (!ALLOWED_SUBSCRIPTION_PRODUCT_IDS.has(productId)) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Desteklenmeyen abonelik ürün kimliği gönderildi."
    });
  }

  const purchaseToken =
    typeof payload.purchaseToken === "string" ? payload.purchaseToken.trim() : "";
  if (
    purchaseToken.length < 16 ||
    purchaseToken.length > 2048 ||
    /\s/.test(purchaseToken)
  ) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Geçersiz Google Play satın alma belirteci biçimi."
    });
  }

  const basePlanId =
    typeof payload.basePlanId === "string" && payload.basePlanId.trim()
      ? payload.basePlanId.trim().slice(0, 128)
      : null;

  const orderIdHash =
    typeof payload.orderId === "string" && payload.orderId.trim()
      ? sha256BillingHash(payload.orderId)
      : null;

  const tokenHash = sha256BillingHash(purchaseToken);
  const requestFingerprint = computeCanonicalRequestFingerprint({
    uid: cleanUid,
    operationType: `BILLING_PURCHASE_VERIFY:${productId}`,
    documentFingerprint: tokenHash
  });

  return {
    uid: cleanUid,
    operationId,
    packageName,
    productId,
    purchaseToken,
    tokenHash,
    basePlanId,
    orderIdHash,
    requestFingerprint
  };
}

export interface ApplyVerifiedSubscriptionInput {
  readonly uid: string;
  readonly identityKeys?: ResolvedIdentityKeys;
  readonly operationId: string | null;
  readonly requestFingerprint: string | null;
  readonly packageName: string;
  readonly productId: string;
  readonly tokenHash: string;
  readonly linkedTokenHash?: string | null;
  readonly basePlanId: string | null;
  readonly latestOrderIdHash: string | null;
  readonly mapped: MappedPlaySubscriptionEntitlement;
  readonly eventTimeMs: number | null;
  readonly nowMs: number;
  readonly source: "CALLABLE" | "RTDN";
}

/**
 * Ücretli PLUS/PRO müşterisinin ANLA hesabını silip AYNI doğrulanmış kimlikle
 * yeniden oluşturması durumunda aboneliğini güvenle geri yükleyebilmesini sağlar;
 * farklı kullanıcıların başkasının satın alma tokenını ele geçirmesini kesin engeller.
 */
export function isEligibleForSameIdentityDeletedOwnerRestore(params: {
  readonly existingOwner: PurchaseTokenOwnershipDoc;
  readonly previousOwnerTombstone?: DeletedAccountTombstoneDoc | null;
  readonly callerIdentityKeys?: ResolvedIdentityKeys;
}): boolean {
  const { existingOwner, previousOwnerTombstone, callerIdentityKeys } = params;
  const previousOwnerDeleted =
    typeof existingOwner.ownerAccountDeletedAtMs === "number" ||
    previousOwnerTombstone?.status === "DELETED" ||
    previousOwnerTombstone?.status === "DELETING";

  if (!previousOwnerDeleted) {
    return false;
  }
  if (!callerIdentityKeys || !callerIdentityKeys.canAccessPersistentLedger) {
    return false;
  }

  const emailMatches =
    Boolean(existingOwner.ownerEmailFingerprint) &&
    (existingOwner.ownerEmailFingerprint === callerIdentityKeys.primaryEmailFingerprint ||
      (Boolean(callerIdentityKeys.previousEmailFingerprint) &&
        existingOwner.ownerEmailFingerprint === callerIdentityKeys.previousEmailFingerprint));

  const googleMatches =
    Boolean(existingOwner.ownerGoogleSubFingerprint) &&
    (existingOwner.ownerGoogleSubFingerprint === callerIdentityKeys.googleSubFingerprint ||
      (Boolean(callerIdentityKeys.previousGoogleSubFingerprint) &&
        existingOwner.ownerGoogleSubFingerprint === callerIdentityKeys.previousGoogleSubFingerprint));

  return emailMatches || googleMatches;
}

export interface ApplyVerifiedSubscriptionResult {
  readonly reusedExisting: boolean;
  readonly alreadyAcknowledgedByServer: boolean;
  readonly effectivePlan: PlanTier;
  readonly persistedStatus: SubscriptionStatus;
  readonly quotaSnapshot: QuotaSnapshotResponse;
}

export interface BillingVerificationStore {
  getPurchaseTokenOwnership(tokenHash: string): Promise<PurchaseTokenOwnershipDoc | null>;
  applyVerifiedSubscriptionAtomically(
    input: ApplyVerifiedSubscriptionInput
  ): Promise<ApplyVerifiedSubscriptionResult>;
  markTokenAcknowledged(params: {
    uid: string;
    tokenHash: string;
    nowMs: number;
  }): Promise<void>;
}

/**
 * Mevcut FREE kullanıcı verilerini (`consumedUniqueDocuments`, `freeUniqueDocumentLimit`)
 * ASLA sıfırlamadan PLUS/PRO kota kaydını günceller.
 */
function buildUpdatedQuotaPreservingFreeUsage(params: {
  readonly existingQuota: UserQuotaDoc;
  readonly effectivePlan: PlanTier;
  readonly currentCycleId: string | null;
  readonly validUntilMs: number | null;
  readonly config: CostGuardConfig;
  readonly nowMs: number;
}): UserQuotaDoc {
  const { existingQuota, effectivePlan, currentCycleId, validUntilMs, config, nowMs } = params;
  const previousCycleId = existingQuota.plusCycleId ?? null;
  const previousPlusUsed = existingQuota.plusCycleUsedDocuments ?? 0;

  // Aynı PLUS fatura dönemi içindeyse kullanım korunur; yeni dönemde 0'dan başlar.
  const nextPlusUsed =
    effectivePlan === "PLUS"
      ? previousCycleId && currentCycleId && previousCycleId === currentCycleId
        ? previousPlusUsed
        : 0
      : previousPlusUsed;

  return {
    ...existingQuota,
    planTier: effectivePlan,
    quotaVersion: 2,
    // KRİTİK GERİYE DÖNÜK UYUMLULUK: FREE kullanım sayacı ve limiti ASLA değiştirilmez/sıfırlanmaz.
    freeUniqueDocumentLimit: existingQuota.freeUniqueDocumentLimit,
    consumedUniqueDocuments: existingQuota.consumedUniqueDocuments,
    remainingUniqueDocuments: Math.max(
      0,
      existingQuota.freeUniqueDocumentLimit - existingQuota.consumedUniqueDocuments
    ),
    plusMonthlyDocumentLimit: config.plusMonthlyDocumentLimit,
    plusCycleId: effectivePlan === "PLUS" ? currentCycleId : previousCycleId,
    plusCycleUsedDocuments: nextPlusUsed,
    quotaPeriodEndMs: validUntilMs ?? existingQuota.quotaPeriodEndMs,
    lastUpdatedAtMs: nowMs
  };
}

function buildUpdatedEntitlementDoc(params: {
  readonly existing: UserEntitlementDoc;
  readonly uid: string;
  readonly tokenHash: string;
  readonly basePlanId: string | null;
  readonly latestOrderIdHash: string | null;
  readonly mapped: MappedPlaySubscriptionEntitlement;
  readonly acknowledgedByServer: boolean;
  readonly eventTimeMs: number | null;
  readonly nowMs: number;
}): UserEntitlementDoc {
  const {
    existing,
    uid,
    tokenHash,
    basePlanId,
    latestOrderIdHash,
    mapped,
    acknowledgedByServer,
    eventTimeMs,
    nowMs
  } = params;

  return {
    uid,
    tier: mapped.effectivePlan,
    status: mapped.persistedStatus,
    source: "SERVER_VERIFIED",
    verifiedAtMs: nowMs,
    validUntilMs: mapped.validUntilMs,
    provider: "GOOGLE_PLAY",
    revision: (existing.revision ?? 0) + 1,
    productId: mapped.productId,
    basePlanId: mapped.basePlanId ?? basePlanId ?? existing.basePlanId ?? null,
    autoRenewing: mapped.autoRenewing,
    purchaseTokenHash: tokenHash,
    latestOrderIdHash: latestOrderIdHash ?? existing.latestOrderIdHash ?? null,
    acknowledgementState: acknowledgedByServer
      ? "ACKNOWLEDGED"
      : mapped.needsServerAcknowledgement
        ? "PENDING"
        : "NOT_REQUIRED",
    currentCycleId: mapped.currentCycleId,
    lastRtdnEventTimeMs: eventTimeMs ?? existing.lastRtdnEventTimeMs ?? null,
    updatedAtMs: nowMs
  };
}

/**
 * Saf TypeScript birim testleri için atomik bellek içi satın alma & üyelik deposu.
 */
export class InMemoryBillingVerificationStore implements BillingVerificationStore {
  public readonly purchaseTokens = new Map<string, PurchaseTokenOwnershipDoc>();
  public readonly entitlements = new Map<string, UserEntitlementDoc>();
  public readonly quotas = new Map<string, UserQuotaDoc>();
  public readonly operations = new Map<string, UserOperationDoc>();
  public readonly deletedAccounts = new Map<string, DeletedAccountTombstoneDoc>();
  public aiControl: unknown = null;
  public failNextTransaction = false;

  constructor(private readonly config: CostGuardConfig) {}

  async getPurchaseTokenOwnership(tokenHash: string): Promise<PurchaseTokenOwnershipDoc | null> {
    return this.purchaseTokens.get(tokenHash) ?? null;
  }

  async applyVerifiedSubscriptionAtomically(
    input: ApplyVerifiedSubscriptionInput
  ): Promise<ApplyVerifiedSubscriptionResult> {
    if (this.failNextTransaction) {
      this.failNextTransaction = false;
      throw new GatewayError({
        code: "INTERNAL_ERROR",
        userMessage: "Abonelik güncelleme işlemi atomik olarak geri alındı."
      });
    }

    const { uid, operationId, tokenHash, mapped, nowMs } = input;
    const tombstone = this.deletedAccounts.get(uid);
    if (
      input.source === "CALLABLE" &&
      tombstone &&
      (tombstone.status === "DELETING" || tombstone.status === "DELETED")
    ) {
      throw new GatewayError({
        code: "ACCOUNT_DELETED",
        userMessage: "Bu hesap silindiği için satın alma doğrulaması gerçekleştirilemez."
      });
    }
    const safeAiControl = parseSystemAiControlSafely(
      this.aiControl,
      nowMs,
      this.config.failClosedOnMissingConfig
    );
    const existingQuota =
      this.quotas.get(uid) ?? createInitialUserQuotaDoc(uid, nowMs, this.config);
    const existingEnt =
      this.entitlements.get(uid) ?? createDefaultFreeEntitlementDoc(uid);

    // 1. Çapraz hesap token sahipliği koruması
    // Yalnızca eski hesap silinmiş VE çağıranın sunucu doğrulamalı HMAC kimliği eski sahiple
    // birebir eşleşiyorsa güvenli geri yüklemeye (Identity-Bound Safe Restore) izin verilir.
    const existingOwner = this.purchaseTokens.get(tokenHash);
    let restoredFromDeletedUid: string | null = existingOwner?.restoredFromDeletedUid ?? null;
    let restoredAtMs: number | null = existingOwner?.restoredAtMs ?? null;
    if (existingOwner && existingOwner.uid !== uid) {
      const prevOwnerTombstone = this.deletedAccounts.get(existingOwner.uid) ?? null;
      const canSafeRestore =
        input.source === "CALLABLE" &&
        isEligibleForSameIdentityDeletedOwnerRestore({
          existingOwner,
          previousOwnerTombstone: prevOwnerTombstone,
          callerIdentityKeys: input.identityKeys
        });
      if (!canSafeRestore) {
        throw new GatewayError({
          code: "PURCHASE_TOKEN_OWNERSHIP_CONFLICT",
          userMessage:
            "Bu satın alma başka bir ANLA hesabıyla ilişkilendirilmiş olabilir."
        });
      }
      restoredFromDeletedUid = existingOwner.uid;
      restoredAtMs = nowMs;
    }

    // 1b. Yükseltme/düşürme (linkedPurchaseToken) çapraz hesap koruması ve eski token işaretleme
    const linkedOwner = input.linkedTokenHash
      ? this.purchaseTokens.get(input.linkedTokenHash)
      : undefined;
    if (linkedOwner && linkedOwner.uid !== uid) {
      const prevLinkedTombstone = this.deletedAccounts.get(linkedOwner.uid) ?? null;
      const canSafeRestoreLinked =
        input.source === "CALLABLE" &&
        isEligibleForSameIdentityDeletedOwnerRestore({
          existingOwner: linkedOwner,
          previousOwnerTombstone: prevLinkedTombstone,
          callerIdentityKeys: input.identityKeys
        });
      if (!canSafeRestoreLinked) {
        throw new GatewayError({
          code: "PURCHASE_TOKEN_OWNERSHIP_CONFLICT",
          userMessage:
            "Bu satın alma başka bir ANLA hesabıyla ilişkilendirilmiş olabilir."
        });
      }
    }

    // 2. OperationId idempotency kontrolü
    if (operationId) {
      const existingOp = this.operations.get(operationId);
      if (existingOp) {
        if (
          existingOp.uid !== uid ||
          (input.requestFingerprint && existingOp.requestFingerprint !== input.requestFingerprint)
        ) {
          throw new GatewayError({
            code: "IDEMPOTENCY_CONFLICT",
            userMessage: "Aynı satın alma doğrulama kimliği farklı içerik ile tekrar kullanılamaz."
          });
        }
        return {
          reusedExisting: true,
          alreadyAcknowledgedByServer: existingOwner?.acknowledgedByServer === true,
          effectivePlan: existingEnt.tier,
          persistedStatus: existingEnt.status,
          quotaSnapshot: buildQuotaSnapshot(
            existingQuota,
            existingEnt,
            safeAiControl,
            this.config,
            nowMs
          )
        };
      }
    }

    // 3. Aynı token + aynı durum + aynı son geçerlilik tarihi için çift grant önleme
    const isDuplicateUnchangedState =
      Boolean(existingOwner) &&
      existingOwner?.uid === uid &&
      existingOwner?.status === mapped.persistedStatus &&
      existingOwner?.tier === mapped.effectivePlan &&
      existingOwner?.validUntilMs === mapped.validUntilMs &&
      existingOwner?.latestOrderIdHash === input.latestOrderIdHash &&
      existingOwner?.acknowledgedByServer === !mapped.needsServerAcknowledgement;

    const alreadyAcked =
      existingOwner?.acknowledgedByServer === true || !mapped.needsServerAcknowledgement;

    if (mapped.verificationStatus === "PENDING") {
      // PENDING ödeme: mevcut FREE veya aktif haklar değiştirilmez, sahte premium yazılmaz.
      return {
        reusedExisting: false,
        alreadyAcknowledgedByServer: false,
        effectivePlan: existingEnt.tier,
        persistedStatus: existingEnt.status,
        quotaSnapshot: buildQuotaSnapshot(
          existingQuota,
          existingEnt,
          safeAiControl,
          this.config,
          nowMs
        )
      };
    }

    const updatedEnt = isDuplicateUnchangedState
      ? existingEnt
      : buildUpdatedEntitlementDoc({
          existing: existingEnt,
          uid,
          tokenHash,
          basePlanId: input.basePlanId,
          latestOrderIdHash: input.latestOrderIdHash,
          mapped,
          acknowledgedByServer: alreadyAcked,
          eventTimeMs: input.eventTimeMs,
          nowMs
        });

    const updatedQuota = isDuplicateUnchangedState
      ? existingQuota
      : buildUpdatedQuotaPreservingFreeUsage({
          existingQuota,
          effectivePlan: mapped.effectivePlan,
          currentCycleId: mapped.currentCycleId,
          validUntilMs: mapped.validUntilMs,
          config: this.config,
          nowMs
        });

    const ownershipDoc: PurchaseTokenOwnershipDoc = {
      tokenHash,
      uid,
      packageName: input.packageName,
      productId: input.productId,
      tier: mapped.effectivePlan,
      status: mapped.persistedStatus,
      firstVerifiedAtMs: existingOwner?.firstVerifiedAtMs ?? nowMs,
      lastVerifiedAtMs: nowMs,
      validUntilMs: mapped.validUntilMs,
      autoRenewing: mapped.autoRenewing,
      acknowledgedByServer: alreadyAcked,
      latestOrderIdHash: input.latestOrderIdHash ?? existingOwner?.latestOrderIdHash ?? null,
      lastEventTimeMs: input.eventTimeMs ?? existingOwner?.lastEventTimeMs ?? null,
      currentCycleId: mapped.currentCycleId,
      ownerAccountDeletedAtMs: null,
      ownerEmailFingerprint:
        input.identityKeys?.primaryEmailFingerprint ?? existingOwner?.ownerEmailFingerprint ?? null,
      ownerGoogleSubFingerprint:
        input.identityKeys?.googleSubFingerprint ?? existingOwner?.ownerGoogleSubFingerprint ?? null,
      restoredFromDeletedUid,
      restoredAtMs
    };

    this.purchaseTokens.set(tokenHash, ownershipDoc);
    if (input.linkedTokenHash && linkedOwner && linkedOwner.uid === uid && input.linkedTokenHash !== tokenHash) {
      this.purchaseTokens.set(input.linkedTokenHash, {
        ...linkedOwner,
        status: "EXPIRED",
        autoRenewing: false,
        replacedByTokenHash: tokenHash,
        lastVerifiedAtMs: nowMs
      });
    }
    this.entitlements.set(uid, updatedEnt);
    this.quotas.set(uid, updatedQuota);

    if (operationId && input.requestFingerprint) {
      this.operations.set(operationId, {
        operationId,
        uid,
        requestFingerprint: input.requestFingerprint,
        documentFingerprint: tokenHash,
        operationType: "BILLING_PURCHASE_VERIFY",
        status: "COMPLETED",
        consumesUniqueDocumentSlot: false,
        reservedAtMs: nowMs,
        completedAtMs: nowMs,
        expirationAtMs: nowMs,
        inputTokenEstimate: 0,
        actualInputTokens: 0,
        actualOutputTokens: 0,
        thinkingTokens: 0,
        provider: "GOOGLE_PLAY_BILLING",
        model: input.productId,
        errorCategory: null
      });
    }

    return {
      reusedExisting: isDuplicateUnchangedState,
      alreadyAcknowledgedByServer: existingOwner?.acknowledgedByServer === true,
      effectivePlan: updatedEnt.tier,
      persistedStatus: updatedEnt.status,
      quotaSnapshot: buildQuotaSnapshot(
        updatedQuota,
        updatedEnt,
        safeAiControl,
        this.config,
        nowMs
      )
    };
  }

  async markTokenAcknowledged(params: {
    uid: string;
    tokenHash: string;
    nowMs: number;
  }): Promise<void> {
    const owner = this.purchaseTokens.get(params.tokenHash);
    if (owner && owner.uid === params.uid) {
      this.purchaseTokens.set(params.tokenHash, {
        ...owner,
        acknowledgedByServer: true,
        lastVerifiedAtMs: params.nowMs
      });
    }
    const ent = this.entitlements.get(params.uid);
    if (ent && ent.purchaseTokenHash === params.tokenHash) {
      this.entitlements.set(params.uid, {
        ...ent,
        acknowledgementState: "ACKNOWLEDGED",
        updatedAtMs: params.nowMs
      });
    }
  }
}

/**
 * Cloud Firestore atomik satın alma ve abonelik deposu (Emulator & Production).
 * Google Play Developer API çağrısı KESİNLİKLE Firestore transaction dışında yapılır.
 */
export class FirestoreBillingVerificationStore implements BillingVerificationStore {
  constructor(
    private readonly db: Firestore,
    private readonly config: CostGuardConfig
  ) {}

  async getPurchaseTokenOwnership(tokenHash: string): Promise<PurchaseTokenOwnershipDoc | null> {
    const snap = await this.db.collection("purchaseTokens").doc(tokenHash).get();
    if (!snap.exists) return null;
    return snap.data() as PurchaseTokenOwnershipDoc;
  }

  async applyVerifiedSubscriptionAtomically(
    input: ApplyVerifiedSubscriptionInput
  ): Promise<ApplyVerifiedSubscriptionResult> {
    const { uid, operationId, tokenHash, mapped, nowMs } = input;
    const tokenRef = this.db.collection("purchaseTokens").doc(tokenHash);
    const linkedTokenRef =
      input.linkedTokenHash && input.linkedTokenHash !== tokenHash
        ? this.db.collection("purchaseTokens").doc(input.linkedTokenHash)
        : null;
    const entitlementRef = this.db.collection("userEntitlements").doc(uid);
    const quotaRef = this.db.collection("userQuotas").doc(uid);
    const controlRef = this.db.collection("systemConfig").doc("aiControl");
    const tombstoneRef = this.db.collection("deletedAccounts").doc(uid);
    const opRef = operationId ? this.db.collection("userOperations").doc(operationId) : null;

    const txResult = await this.db.runTransaction(async (tx) => {
      const [tokenSnap, linkedTokenSnap, entSnap, quotaSnap, controlSnap, tombstoneSnap, opSnap] = await Promise.all([
        tx.get(tokenRef),
        linkedTokenRef ? tx.get(linkedTokenRef) : Promise.resolve(null),
        tx.get(entitlementRef),
        tx.get(quotaRef),
        tx.get(controlRef),
        tx.get(tombstoneRef),
        opRef ? tx.get(opRef) : Promise.resolve(null)
      ]);

      if (input.source === "CALLABLE" && tombstoneSnap.exists) {
        const tomb = tombstoneSnap.data() as DeletedAccountTombstoneDoc;
        if (tomb.status === "DELETING" || tomb.status === "DELETED") {
          throw new GatewayError({
            code: "ACCOUNT_DELETED",
            userMessage: "Bu hesap silindiği için satın alma doğrulaması gerçekleştirilemez."
          });
        }
      }

      const aiControl = parseSystemAiControlSafely(
        controlSnap.exists ? controlSnap.data() : null,
        nowMs,
        this.config.failClosedOnMissingConfig
      );
      const existingQuota: UserQuotaDoc = quotaSnap.exists
        ? (quotaSnap.data() as UserQuotaDoc)
        : createInitialUserQuotaDoc(uid, nowMs, this.config);
      const existingEnt: UserEntitlementDoc = entSnap.exists
        ? (entSnap.data() as UserEntitlementDoc)
        : createDefaultFreeEntitlementDoc(uid);
      const existingOwner = tokenSnap.exists
        ? (tokenSnap.data() as PurchaseTokenOwnershipDoc)
        : null;

      let restoredFromDeletedUid: string | null = existingOwner?.restoredFromDeletedUid ?? null;
      let restoredAtMs: number | null = existingOwner?.restoredAtMs ?? null;
      if (existingOwner && existingOwner.uid !== uid) {
        const prevOwnerTombSnap = await tx.get(
          this.db.collection("deletedAccounts").doc(existingOwner.uid)
        );
        const prevOwnerTomb = prevOwnerTombSnap.exists
          ? (prevOwnerTombSnap.data() as DeletedAccountTombstoneDoc)
          : null;
        const canSafeRestore =
          input.source === "CALLABLE" &&
          isEligibleForSameIdentityDeletedOwnerRestore({
            existingOwner,
            previousOwnerTombstone: prevOwnerTomb,
            callerIdentityKeys: input.identityKeys
          });
        if (!canSafeRestore) {
          throw new GatewayError({
            code: "PURCHASE_TOKEN_OWNERSHIP_CONFLICT",
            userMessage:
              "Bu Google Play satın alma kaydı başka bir ANLA hesabına bağlıdır. Yetki aktarımı engellendi."
          });
        }
        restoredFromDeletedUid = existingOwner.uid;
        restoredAtMs = nowMs;
      }

      const linkedOwner =
        linkedTokenSnap && linkedTokenSnap.exists
          ? (linkedTokenSnap.data() as PurchaseTokenOwnershipDoc)
          : null;
      if (linkedOwner && linkedOwner.uid !== uid) {
        const prevLinkedTombSnap = await tx.get(
          this.db.collection("deletedAccounts").doc(linkedOwner.uid)
        );
        const prevLinkedTomb = prevLinkedTombSnap.exists
          ? (prevLinkedTombSnap.data() as DeletedAccountTombstoneDoc)
          : null;
        const canSafeRestoreLinked =
          input.source === "CALLABLE" &&
          isEligibleForSameIdentityDeletedOwnerRestore({
            existingOwner: linkedOwner,
            previousOwnerTombstone: prevLinkedTomb,
            callerIdentityKeys: input.identityKeys
          });
        if (!canSafeRestoreLinked) {
          throw new GatewayError({
            code: "PURCHASE_TOKEN_OWNERSHIP_CONFLICT",
            userMessage:
              "Değiştirilen önceki Google Play aboneliği başka bir ANLA hesabına bağlıdır."
          });
        }
      }

      if (opSnap && opSnap.exists) {
        const existingOp = opSnap.data() as UserOperationDoc;
        if (
          existingOp.uid !== uid ||
          (input.requestFingerprint && existingOp.requestFingerprint !== input.requestFingerprint)
        ) {
          throw new GatewayError({
            code: "IDEMPOTENCY_CONFLICT",
            userMessage: "Aynı satın alma doğrulama kimliği farklı içerik ile tekrar kullanılamaz."
          });
        }
        return {
          reusedExisting: true,
          alreadyAcknowledgedByServer: existingOwner?.acknowledgedByServer === true,
          quota: existingQuota,
          entitlement: existingEnt,
          aiControl
        };
      }

      if (mapped.verificationStatus === "PENDING") {
        return {
          reusedExisting: false,
          alreadyAcknowledgedByServer: false,
          quota: existingQuota,
          entitlement: existingEnt,
          aiControl
        };
      }

      const isDuplicateUnchangedState =
        Boolean(existingOwner) &&
        existingOwner?.uid === uid &&
        existingOwner?.status === mapped.persistedStatus &&
        existingOwner?.tier === mapped.effectivePlan &&
        existingOwner?.validUntilMs === mapped.validUntilMs &&
        existingOwner?.latestOrderIdHash === input.latestOrderIdHash &&
        existingOwner?.acknowledgedByServer === !mapped.needsServerAcknowledgement;

      const alreadyAcked =
        existingOwner?.acknowledgedByServer === true || !mapped.needsServerAcknowledgement;

      const updatedEnt = isDuplicateUnchangedState
        ? existingEnt
        : buildUpdatedEntitlementDoc({
            existing: existingEnt,
            uid,
            tokenHash,
            basePlanId: input.basePlanId,
            latestOrderIdHash: input.latestOrderIdHash,
            mapped,
            acknowledgedByServer: alreadyAcked,
            eventTimeMs: input.eventTimeMs,
            nowMs
          });

      const updatedQuota = isDuplicateUnchangedState
        ? existingQuota
        : buildUpdatedQuotaPreservingFreeUsage({
            existingQuota,
            effectivePlan: mapped.effectivePlan,
            currentCycleId: mapped.currentCycleId,
            validUntilMs: mapped.validUntilMs,
            config: this.config,
            nowMs
          });

      const ownershipDoc: PurchaseTokenOwnershipDoc = {
        tokenHash,
        uid,
        packageName: input.packageName,
        productId: input.productId,
        tier: mapped.effectivePlan,
        status: mapped.persistedStatus,
        firstVerifiedAtMs: existingOwner?.firstVerifiedAtMs ?? nowMs,
        lastVerifiedAtMs: nowMs,
        validUntilMs: mapped.validUntilMs,
        autoRenewing: mapped.autoRenewing,
        acknowledgedByServer: alreadyAcked,
        latestOrderIdHash: input.latestOrderIdHash ?? existingOwner?.latestOrderIdHash ?? null,
        lastEventTimeMs: input.eventTimeMs ?? existingOwner?.lastEventTimeMs ?? null,
        currentCycleId: mapped.currentCycleId,
        ownerAccountDeletedAtMs: null,
        ownerEmailFingerprint:
          input.identityKeys?.primaryEmailFingerprint ?? existingOwner?.ownerEmailFingerprint ?? null,
        ownerGoogleSubFingerprint:
          input.identityKeys?.googleSubFingerprint ?? existingOwner?.ownerGoogleSubFingerprint ?? null,
        restoredFromDeletedUid,
        restoredAtMs
      };

      tx.set(tokenRef, ownershipDoc);
      if (linkedTokenRef && linkedOwner && linkedOwner.uid === uid) {
        tx.update(linkedTokenRef, {
          status: "EXPIRED",
          autoRenewing: false,
          replacedByTokenHash: tokenHash,
          lastVerifiedAtMs: nowMs
        });
      }
      tx.set(entitlementRef, updatedEnt);
      tx.set(quotaRef, updatedQuota);

      if (opRef && operationId && input.requestFingerprint) {
        tx.set(opRef, {
          operationId,
          uid,
          requestFingerprint: input.requestFingerprint,
          documentFingerprint: tokenHash,
          operationType: "BILLING_PURCHASE_VERIFY",
          status: "COMPLETED",
          consumesUniqueDocumentSlot: false,
          reservedAtMs: nowMs,
          completedAtMs: nowMs,
          expirationAtMs: nowMs,
          inputTokenEstimate: 0,
          actualInputTokens: 0,
          actualOutputTokens: 0,
          thinkingTokens: 0,
          provider: "GOOGLE_PLAY_BILLING",
          model: input.productId,
          errorCategory: null
        } satisfies UserOperationDoc);
      }

      return {
        reusedExisting: isDuplicateUnchangedState,
        alreadyAcknowledgedByServer: existingOwner?.acknowledgedByServer === true,
        quota: updatedQuota,
        entitlement: updatedEnt,
        aiControl
      };
    });

    const fpSnap = await this.db
      .collection("userDocumentFingerprints")
      .doc(uid)
      .collection("items")
      .limit(200)
      .get();
    const knownDocs = fpSnap.docs.map((d) => d.data() as DocumentFingerprintDoc);

    return {
      reusedExisting: txResult.reusedExisting,
      alreadyAcknowledgedByServer: txResult.alreadyAcknowledgedByServer,
      effectivePlan: txResult.entitlement.tier,
      persistedStatus: txResult.entitlement.status,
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

  async markTokenAcknowledged(params: {
    uid: string;
    tokenHash: string;
    nowMs: number;
  }): Promise<void> {
    const tokenRef = this.db.collection("purchaseTokens").doc(params.tokenHash);
    const entRef = this.db.collection("userEntitlements").doc(params.uid);
    await this.db.runTransaction(async (tx) => {
      const [tokenSnap, entSnap] = await Promise.all([tx.get(tokenRef), tx.get(entRef)]);
      if (tokenSnap.exists) {
        const owner = tokenSnap.data() as PurchaseTokenOwnershipDoc;
        if (owner.uid === params.uid) {
          tx.update(tokenRef, {
            acknowledgedByServer: true,
            lastVerifiedAtMs: params.nowMs
          });
        }
      }
      if (entSnap.exists) {
        const ent = entSnap.data() as UserEntitlementDoc;
        if (ent.purchaseTokenHash === params.tokenHash) {
          tx.update(entRef, {
            acknowledgementState: "ACKNOWLEDGED",
            updatedAtMs: params.nowMs
          });
        }
      }
    });
  }
}

export class PurchaseVerificationService {
  private readonly playApiTimeoutMs: number;

  constructor(
    private readonly store: BillingVerificationStore,
    private readonly playApiClient: PlaySubscriptionsApiClient,
    private readonly config: CostGuardConfig,
    private readonly clock: () => number = () => Date.now(),
    playApiTimeoutMs = 15_000
  ) {
    this.playApiTimeoutMs = playApiTimeoutMs;
  }

  async verifyGooglePlayPurchase(
    auth: {
      readonly uid: string;
      readonly appCheckVerified: boolean;
      readonly identityKeys?: ResolvedIdentityKeys;
    },
    payload: VerifyGooglePlayPurchasePayload
  ): Promise<VerifyGooglePlayPurchaseResponse> {
    if (!auth.uid || !auth.uid.trim()) {
      throw new GatewayError({
        code: "UNAUTHENTICATED",
        userMessage: "Satın alma doğrulaması için kimlik doğrulaması gereklidir."
      });
    }
    if (this.config.enforceAppCheck && !auth.appCheckVerified) {
      throw new GatewayError({
        code: "APP_CHECK_FAILED",
        userMessage: "Uygulama doğrulaması (App Check) başarısız oldu."
      });
    }

    const validated = validateVerifyGooglePlayPurchaseRequest(auth.uid, payload);
    const nowMs = this.clock();

    // Erken çapraz-hesap sahiplik kontrolü:
    // Başka aktif kullanıcıya ait tokenı Google Play API çağrısından önce reddet.
    // Eski hesap silinmişse ve aynı doğrulanmış HMAC kimliği eşleşiyorsa atomik güvenli restore'a izin ver.
    const existingOwner = await this.store.getPurchaseTokenOwnership(validated.tokenHash);
    if (existingOwner && existingOwner.uid !== validated.uid) {
      const canProceedToSafeRestore = isEligibleForSameIdentityDeletedOwnerRestore({
        existingOwner,
        callerIdentityKeys: auth.identityKeys
      });
      if (!canProceedToSafeRestore) {
        logger.warn("Purchase token ownership conflict blocked", {
          diagnosticCategory: "ACCOUNT_MISMATCH",
          tokenHashPrefix: validated.tokenHash.slice(0, 12),
          productId: validated.productId
        });
        throw new GatewayError({
          code: "PURCHASE_TOKEN_OWNERSHIP_CONFLICT",
          userMessage:
            "Bu satın alma başka bir ANLA hesabıyla ilişkilendirilmiş olabilir."
        });
      }
    }

    // 1. Transaction DIŞINDA Google Play Developer API v3 doğrulaması
    let playResult: GooglePlaySubscriptionV2Result;
    try {
      playResult = await this.playApiClient.getSubscriptionV2({
        packageName: validated.packageName,
        purchaseToken: validated.purchaseToken,
        timeoutMs: this.playApiTimeoutMs
      });
    } catch (err) {
      logger.warn("Google Play subscription verification failed", {
        tokenHashPrefix: validated.tokenHash.slice(0, 12),
        productId: validated.productId,
        code: err instanceof GatewayError ? err.code : "UNKNOWN"
      });
      throw err;
    }

    // 2. Yanıttaki ürün kimliği istemcinin gönderdiği izinli ürünle birebir eşleşmelidir
    const matchingLineItem = playResult.lineItems.find(
      (item) => item.productId === validated.productId
    );
    if (!matchingLineItem) {
      logger.warn("Google Play subscription product mismatch", {
        diagnosticCategory: "PRODUCT_MISMATCH",
        tokenHashPrefix: validated.tokenHash.slice(0, 12),
        productId: validated.productId,
        returnedLineItemCount: playResult.lineItems.length
      });
      throw new GatewayError({
        code: "BILLING_VERIFICATION_FAILED",
        userMessage: "Google Play abonelik kaydı seçilen plan ile eşleşmiyor."
      });
    }

    const mapped = mapPlaySubscriptionV2ToEntitlement({
      playResult,
      expectedProductId: validated.productId,
      nowMs
    });

    if (
      mapped.verificationStatus === "PENDING" ||
      mapped.verificationStatus === "EXPIRED" ||
      mapped.verificationStatus === "REVOKED"
    ) {
      const statusCategory =
        mapped.verificationStatus === "PENDING"
          ? "PURCHASE_PENDING"
          : mapped.verificationStatus === "EXPIRED"
            ? "SUBSCRIPTION_EXPIRED"
            : "SUBSCRIPTION_REVOKED";
      logger.info("Google Play subscription non-active state mapped", {
        diagnosticCategory: statusCategory,
        tokenHashPrefix: validated.tokenHash.slice(0, 12),
        productId: validated.productId,
        verificationStatus: mapped.verificationStatus
      });
    }

    const latestOrderIdHash = playResult.latestOrderId
      ? sha256BillingHash(playResult.latestOrderId)
      : validated.orderIdHash;
    const linkedTokenHash = playResult.linkedPurchaseToken
      ? sha256BillingHash(playResult.linkedPurchaseToken)
      : null;

    // 3. Atomik Firestore güncellemesi (çapraz hesap kontrolü + aynı kimlikli güvenli restore + linkedPurchaseToken + idempotency + FREE kota koruması)
    const applied = await this.store.applyVerifiedSubscriptionAtomically({
      uid: validated.uid,
      identityKeys: auth.identityKeys,
      operationId: validated.operationId,
      requestFingerprint: validated.requestFingerprint,
      packageName: validated.packageName,
      productId: validated.productId,
      tokenHash: validated.tokenHash,
      linkedTokenHash,
      basePlanId: validated.basePlanId ?? matchingLineItem.basePlanId,
      latestOrderIdHash,
      mapped,
      eventTimeMs: null,
      nowMs,
      source: "CALLABLE"
    });

    // 4. Sunucu taraflı güvenli satın alma onayı (double-acknowledge engelli)
    let acknowledgedByServer = applied.alreadyAcknowledgedByServer;
    if (
      mapped.needsServerAcknowledgement &&
      !applied.alreadyAcknowledgedByServer &&
      mapped.effectivePlan !== "FREE"
    ) {
      try {
        const ackRes = await this.playApiClient.acknowledgeSubscription({
          packageName: validated.packageName,
          subscriptionId: validated.productId,
          purchaseToken: validated.purchaseToken,
          timeoutMs: this.playApiTimeoutMs
        });
        if (ackRes.acknowledged) {
          acknowledgedByServer = true;
          await this.store.markTokenAcknowledged({
            uid: validated.uid,
            tokenHash: validated.tokenHash,
            nowMs: this.clock()
          });
        } else {
          logger.warn("Google Play subscription acknowledge returned false", {
            diagnosticCategory: "PURCHASE_UNACKNOWLEDGED",
            tokenHashPrefix: validated.tokenHash.slice(0, 12),
            productId: validated.productId
          });
        }
      } catch (ackErr) {
        logger.warn("Google Play subscription acknowledge failed", {
          diagnosticCategory: "PURCHASE_UNACKNOWLEDGED",
          tokenHashPrefix: validated.tokenHash.slice(0, 12),
          productId: validated.productId,
          code: ackErr instanceof GatewayError ? ackErr.code : "UNKNOWN"
        });
        throw ackErr;
      }
    }

    logger.info("Google Play purchase verification completed", {
      tokenHashPrefix: validated.tokenHash.slice(0, 12),
      productId: validated.productId,
      verificationStatus: mapped.verificationStatus,
      effectivePlan: applied.effectivePlan,
      isTestPurchase: Boolean(playResult.isTestPurchase),
      acknowledgedByServer,
      reusedExisting: applied.reusedExisting
    });

    return {
      operationId: validated.operationId,
      verificationStatus: mapped.verificationStatus,
      effectivePlan: applied.effectivePlan,
      acknowledgedByServer,
      reusedExistingVerification: applied.reusedExisting,
      productId: mapped.productId,
      validUntilMs: mapped.validUntilMs,
      autoRenewing: mapped.autoRenewing,
      currentCycleId: mapped.currentCycleId,
      userMessage: mapped.userMessage,
      quotaSnapshot: applied.quotaSnapshot
    };
  }
}
