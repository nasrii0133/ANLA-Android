import { CostGuardConfig } from "../config/costGuardConfig";
import {
  IDENTITY_FINGERPRINT_VERSION,
  ResolvedIdentityKeys
} from "../security/identityFingerprint";
import {
  DeletedAccountTombstoneDoc,
  QuotaIdentityLedgerDoc,
  UserQuotaDoc
} from "../shared/types";

const DAY_MS = 24 * 60 * 60 * 1000;

export interface IdentityLedgerLookupEntry {
  readonly id: string;
  readonly identityType: "VERIFIED_EMAIL" | "GOOGLE_SUB";
  readonly isActiveKey: boolean;
}

export function computeLedgerRetentionExpiryMs(
  nowMs: number,
  config: CostGuardConfig
): number {
  const days = Math.max(30, config.quotaIdentityRetentionDays);
  return nowMs + days * DAY_MS;
}

export function computeTombstoneRetentionExpiryMs(
  nowMs: number,
  config: CostGuardConfig
): number {
  const days = Math.max(1, config.deletedAccountTombstoneDays);
  return nowMs + days * DAY_MS;
}

/**
 * Hem aktif HMAC anahtarı hem de anahtar rotasyonu sırasında önceki anahtar için
 * okunması gereken tekilleştirilmiş kimlik defteri belgelerini listeler.
 */
export function collectLookupLedgerEntries(
  identityKeys: ResolvedIdentityKeys | undefined
): IdentityLedgerLookupEntry[] {
  if (!identityKeys || !identityKeys.canAccessPersistentLedger) {
    return [];
  }
  const seen = new Set<string>();
  const entries: IdentityLedgerLookupEntry[] = [];
  const push = (
    id: string | null,
    identityType: "VERIFIED_EMAIL" | "GOOGLE_SUB",
    isActiveKey: boolean
  ) => {
    if (!id || seen.has(id)) return;
    seen.add(id);
    entries.push({ id, identityType, isActiveKey });
  };

  push(identityKeys.primaryEmailFingerprint, "VERIFIED_EMAIL", true);
  push(identityKeys.googleSubFingerprint, "GOOGLE_SUB", true);
  push(identityKeys.previousEmailFingerprint, "VERIFIED_EMAIL", false);
  push(identityKeys.previousGoogleSubFingerprint, "GOOGLE_SUB", false);
  return entries;
}

/**
 * Yalnızca aktif anahtar sürümüyle yazılacak kalıcı kimlik defteri belgelerini döndürür.
 */
export function collectActiveWriteLedgerEntries(
  identityKeys: ResolvedIdentityKeys | undefined
): IdentityLedgerLookupEntry[] {
  return collectLookupLedgerEntries(identityKeys).filter((e) => e.isActiveKey);
}

export interface ReconciledQuotaCounters {
  readonly effectiveConsumed: number;
  readonly effectiveRemaining: number;
  readonly maxActiveFreeReservations: number;
  readonly earliestGrantIssuedAtMs: number | null;
  /** Eşleşen tüm defterlerin birleşiminden (set union) gelen gizlilik-minimal belge belirteçleri */
  readonly mergedDocKeyedHashes: string[];
}

export function mergeBoundedDocKeyedHashes(
  lists: ReadonlyArray<readonly string[] | undefined>,
  maxEntries: number,
  additionalToken?: string | null
): string[] {
  const limit = Math.max(1, maxEntries);
  const seen = new Set<string>();
  const merged: string[] = [];
  const push = (token: string | null | undefined) => {
    if (!token || typeof token !== "string") return;
    const clean = token.trim();
    if (!clean || seen.has(clean) || merged.length >= limit) return;
    seen.add(clean);
    merged.push(clean);
  };
  for (const list of lists) {
    if (!Array.isArray(list)) continue;
    for (const item of list) push(item);
  }
  push(additionalToken);
  return merged;
}

export function isDocumentAlreadyInLedgers(params: {
  readonly ledgers: readonly QuotaIdentityLedgerDoc[];
  readonly identityKeys?: ResolvedIdentityKeys;
  readonly documentFingerprint: string;
}): boolean {
  const { ledgers, identityKeys, documentFingerprint } = params;
  if (!identityKeys?.deriveDocumentTokens || !documentFingerprint.trim()) {
    return false;
  }
  const { activeToken, previousToken } = identityKeys.deriveDocumentTokens(documentFingerprint);
  for (const ledger of ledgers) {
    const hashes = ledger.consumedDocKeyedHashes;
    if (!Array.isArray(hashes) || hashes.length === 0) continue;
    if (hashes.includes(activeToken) || (previousToken && hashes.includes(previousToken))) {
      return true;
    }
  }
  return false;
}

/**
 * Mevcut `userQuotas/{uid}` ile tüm eşleşen `quotaIdentityLedger/{fp}` kayıtlarını
 * monotonik maksimum + benzersiz anahtarlı belge küme birleşimi kuralıyla birleştirir:
 * - Mevcut kullanıcıların haklarını asla sıfırlamaz (`3/5` -> `3/5`, `0/5` -> `0/5`).
 * - Yeniden kayıt olan hesapların eski harcanmış kredilerini eksiksiz devralır.
 * - E-posta + Google SUB kimlik birleştirmelerinde ayrı belgelerin toplamı eksik sayılmaz
 *   ve aynı belge iki kez sayılmaz.
 * - Kota hiçbir koşulda negatif olmaz ve üst sınırı aşmaz.
 */
export function reconcileQuotaWithLedgers(params: {
  readonly quota: UserQuotaDoc;
  readonly ledgers: readonly QuotaIdentityLedgerDoc[];
}): ReconciledQuotaCounters {
  const freeLimit = Math.max(1, params.quota.freeUniqueDocumentLimit);
  let maxConsumed = Math.max(0, params.quota.consumedUniqueDocuments);
  let maxActiveFreeReservations = 0;
  let earliestGrantIssuedAtMs: number | null = null;

  for (const ledger of params.ledgers) {
    if (ledger.consumedUniqueDocuments > maxConsumed) {
      maxConsumed = ledger.consumedUniqueDocuments;
    }
    const activeRes = Math.max(0, ledger.activeFreeSlotReservations ?? 0);
    if (activeRes > maxActiveFreeReservations) {
      maxActiveFreeReservations = activeRes;
    }
    if (
      typeof ledger.initialGrantIssuedAtMs === "number" &&
      ledger.initialGrantIssuedAtMs > 0
    ) {
      earliestGrantIssuedAtMs =
        earliestGrantIssuedAtMs === null
          ? ledger.initialGrantIssuedAtMs
          : Math.min(earliestGrantIssuedAtMs, ledger.initialGrantIssuedAtMs);
    }
  }

  const mergedDocKeyedHashes = mergeBoundedDocKeyedHashes(
    params.ledgers.map((l) => l.consumedDocKeyedHashes),
    freeLimit
  );
  const combinedConsumed = Math.max(maxConsumed, mergedDocKeyedHashes.length);
  const effectiveConsumed = Math.min(freeLimit, Math.max(0, combinedConsumed));
  const effectiveRemaining = Math.max(0, freeLimit - effectiveConsumed);

  return {
    effectiveConsumed,
    effectiveRemaining,
    maxActiveFreeReservations,
    earliestGrantIssuedAtMs,
    mergedDocKeyedHashes
  };
}

/**
 * Gizlilik-minimal `quotaIdentityLedger/{fp}` belgesini oluşturur veya günceller.
 * Ham e-posta, ad, belge, token veya donanım kimliği ASLA içermez.
 */
export function buildUpdatedLedgerDoc(params: {
  readonly existing: QuotaIdentityLedgerDoc | undefined;
  readonly identityType: "VERIFIED_EMAIL" | "GOOGLE_SUB";
  readonly keyVersion: string;
  readonly freeUniqueDocumentLimit: number;
  readonly consumedUniqueDocuments: number;
  readonly activeFreeSlotReservations: number;
  readonly uid: string | null;
  readonly nowMs: number;
  readonly config: CostGuardConfig;
  readonly earliestGrantIssuedAtMs?: number | null;
  readonly markDeleted?: boolean;
  readonly mergedDocKeyedHashes?: readonly string[];
  readonly addedDocKeyedHash?: string | null;
}): QuotaIdentityLedgerDoc {
  const {
    existing,
    identityType,
    keyVersion,
    freeUniqueDocumentLimit,
    nowMs,
    config
  } = params;

  const clampedLimit = Math.max(1, freeUniqueDocumentLimit);
  const nextDocHashes = mergeBoundedDocKeyedHashes(
    [existing?.consumedDocKeyedHashes, params.mergedDocKeyedHashes],
    clampedLimit,
    params.addedDocKeyedHash
  );
  const monotonicConsumed = Math.min(
    clampedLimit,
    Math.max(
      existing?.consumedUniqueDocuments ?? 0,
      Math.max(0, params.consumedUniqueDocuments),
      nextDocHashes.length
    )
  );
  const clampedActiveReservations = Math.max(0, params.activeFreeSlotReservations);

  const prevBoundUid = existing?.currentBoundUid ?? null;
  const nextBoundUid = params.markDeleted ? null : params.uid;
  const isNewUidBinding =
    !params.markDeleted &&
    Boolean(nextBoundUid) &&
    nextBoundUid !== prevBoundUid;

  const baseBoundCount = existing?.boundUidCount ?? 0;
  const nextBoundUidCount = isNewUidBinding ? baseBoundCount + 1 : baseBoundCount;

  const nextDeletionCount = params.markDeleted
    ? (existing?.deletionCount ?? 0) + 1
    : (existing?.deletionCount ?? 0);

  const initialGrantIssuedAtMs =
    params.earliestGrantIssuedAtMs ??
    existing?.initialGrantIssuedAtMs ??
    nowMs;

  return {
    fingerprintVersion: IDENTITY_FINGERPRINT_VERSION,
    keyVersion,
    identityType,
    freeUniqueDocumentLimit: clampedLimit,
    consumedUniqueDocuments: monotonicConsumed,
    consumedDocKeyedHashes: nextDocHashes,
    activeFreeSlotReservations: clampedActiveReservations,
    initialGrantIssuedAtMs,
    currentBoundUid: nextBoundUid,
    boundUidCount: nextBoundUidCount,
    deletionCount: nextDeletionCount,
    lastDeletedAtMs: params.markDeleted ? nowMs : (existing?.lastDeletedAtMs ?? null),
    lastActivityAtMs: nowMs,
    retentionExpiresAtMs: computeLedgerRetentionExpiryMs(nowMs, config),
    updatedAtMs: nowMs
  };
}

export function isAccountTombstoned(
  tombstone: DeletedAccountTombstoneDoc | undefined | null
): boolean {
  if (!tombstone) return false;
  return tombstone.status === "DELETING" || tombstone.status === "DELETED";
}
