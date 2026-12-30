import type { Auth } from "firebase-admin/auth";
import { Timestamp, type Firestore } from "firebase-admin/firestore";
import { CostGuardConfig } from "../config/costGuardConfig";
import { utcDayKey } from "../cost/tokenBudget";
import { GatewayError } from "../errors/gatewayErrors";
import {
  buildUpdatedLedgerDoc,
  collectActiveWriteLedgerEntries,
  collectLookupLedgerEntries,
  computeTombstoneRetentionExpiryMs,
  reconcileQuotaWithLedgers
} from "../quota/quotaLedgerHelper";
import {
  createDefaultFreeEntitlementDoc,
  createInitialUserQuotaDoc
} from "../quota/quotaPolicyEngine";
import { ResolvedIdentityKeys } from "../security/identityFingerprint";
import {
  DeleteAccountResponse,
  DeletedAccountTombstoneDoc,
  QuotaIdentityLedgerDoc,
  SystemUsageDailyDoc,
  UserEntitlementDoc,
  UserOperationDoc,
  UserQuotaDoc
} from "../shared/types";

export interface DeleteAccountAuthContext {
  readonly uid: string;
  readonly appCheckVerified: boolean;
  readonly identityKeys?: ResolvedIdentityKeys;
  readonly authTimeSeconds?: number | null;
}

export interface AuthAdminDeleter {
  revokeRefreshTokens(uid: string): Promise<void>;
  deleteUser(uid: string): Promise<void>;
}

export class FirebaseAdminAuthDeleter implements AuthAdminDeleter {
  constructor(private readonly auth: Auth) {}

  async revokeRefreshTokens(uid: string): Promise<void> {
    try {
      await this.auth.revokeRefreshTokens(uid);
    } catch (err) {
      if (isAuthUserNotFoundError(err)) return;
      throw err;
    }
  }

  async deleteUser(uid: string): Promise<void> {
    try {
      await this.auth.deleteUser(uid);
    } catch (err) {
      if (isAuthUserNotFoundError(err)) return;
      throw err;
    }
  }
}

function isAuthUserNotFoundError(err: unknown): boolean {
  if (!err || typeof err !== "object") return false;
  const code = (err as { code?: unknown }).code;
  return code === "auth/user-not-found";
}

function hasActivePaidSubscription(
  entitlement: UserEntitlementDoc | undefined,
  nowMs: number
): boolean {
  if (!entitlement || entitlement.tier === "FREE") return false;
  if (entitlement.source !== "SERVER_VERIFIED") return false;
  const activeStatuses = new Set(["ACTIVE", "GRACE_PERIOD", "PAUSED", "ON_HOLD"]);
  if (!activeStatuses.has(entitlement.status)) return false;
  if (entitlement.validUntilMs !== null && nowMs >= entitlement.validUntilMs) return false;
  return true;
}

export interface AccountDeletionStore {
  /**
   * Adım 1 (Atomik Transaction):
   * - `deletedAccounts/{uid}` kaydını `DELETING` durumuna alarak tüm paralel tarama/analiz
   *   isteklerini anında kilitler.
   * - `quotaIdentityLedger/{fp}` defterine harcanmış ücretsiz kredi sayısını koruyarak yazar.
   * - Kullanıcının aktif Google Play aboneliği olup olmadığını (iptal etmeden) tespit eder.
   */
  fenceAccountAndPreserveLedger(params: {
    uid: string;
    identityKeys?: ResolvedIdentityKeys;
    nowMs: number;
  }): Promise<{ hadActiveGooglePlaySubscription: boolean }>;

  /**
   * Adım 2 (İdempotent Kişisel Veri Temizliği):
   * - Kullanıcının kişisel Firestore belgelerini (`users`, `userQuotas`, `userEntitlements`,
   *   `userDocumentFingerprints`, `userDocumentComparisons`, `userOperations`) temizler.
   * - Devam eden rezervasyonları `CANCELLED` yapıp `systemUsage.activeReservedRequests` kilidini çözer.
   * - `quotaIdentityLedger` ve `purchaseTokens` suistimal/replay koruma kayıtlarını KORUR.
   */
  purgeUserPersonalData(params: { uid: string; nowMs: number }): Promise<void>;

  /**
   * Adım 4: Hesap silme durumunu `DELETED` olarak tamamlar.
   */
  markDeletionCompleted(params: { uid: string; nowMs: number }): Promise<void>;
}

/**
 * Saf TypeScript birim testleri için bellek içi hesap silme deposu.
 * `InMemoryReservationStore` ve `InMemoryBillingVerificationStore` haritalarıyla doğrudan çalışabilir.
 */
export class InMemoryAccountDeletionStore implements AccountDeletionStore {
  public readonly users = new Map<string, Record<string, unknown>>();
  public readonly deletedAccounts = new Map<string, DeletedAccountTombstoneDoc>();
  public failAtPurgeStep = false;

  constructor(
    private readonly state: {
      quotas: Map<string, UserQuotaDoc>;
      entitlements: Map<string, UserEntitlementDoc>;
      operations: Map<string, UserOperationDoc>;
      fingerprints: Map<string, { uid: string }>;
      comparisonPairs: Map<string, { uid: string }>;
      dailyUsage: Map<string, SystemUsageDailyDoc>;
      ledgers: Map<string, QuotaIdentityLedgerDoc>;
      deletedAccounts?: Map<string, DeletedAccountTombstoneDoc>;
      purchaseTokens?: Map<string, { uid: string; ownerAccountDeletedAtMs?: number | null }>;
    },
    private readonly config: CostGuardConfig
  ) {
    if (state.deletedAccounts) {
      this.deletedAccounts = state.deletedAccounts;
    } else {
      state.deletedAccounts = this.deletedAccounts;
    }
  }

  async fenceAccountAndPreserveLedger(params: {
    uid: string;
    identityKeys?: ResolvedIdentityKeys;
    nowMs: number;
  }): Promise<{ hadActiveGooglePlaySubscription: boolean }> {
    const { uid, identityKeys, nowMs } = params;
    const existingTombstone = this.deletedAccounts.get(uid);
    const quota =
      this.state.quotas.get(uid) ?? createInitialUserQuotaDoc(uid, nowMs, this.config);
    const entitlement =
      this.state.entitlements.get(uid) ?? createDefaultFreeEntitlementDoc(uid);

    const hadActive =
      existingTombstone?.hadActiveGooglePlaySubscription === true ||
      hasActivePaidSubscription(entitlement, nowMs);

    const lookupEntries = collectLookupLedgerEntries(identityKeys);
    const existingLedgers: QuotaIdentityLedgerDoc[] = [];
    for (const entry of lookupEntries) {
      const doc = this.state.ledgers.get(entry.id);
      if (doc) existingLedgers.push(doc);
    }

    const reconciled = reconcileQuotaWithLedgers({
      quota,
      ledgers: existingLedgers
    });

    // Kısmi silme tekrarında deletionCount iki kez artmasın
    const isFirstFence = !existingTombstone;
    const writeEntries = collectActiveWriteLedgerEntries(identityKeys);
    for (const entry of writeEntries) {
      const existing = this.state.ledgers.get(entry.id);
      const updated = buildUpdatedLedgerDoc({
        existing,
        identityType: entry.identityType,
        keyVersion: identityKeys?.keyVersion ?? "v1",
        freeUniqueDocumentLimit: quota.freeUniqueDocumentLimit,
        consumedUniqueDocuments: reconciled.effectiveConsumed,
        activeFreeSlotReservations: 0,
        uid: null,
        nowMs,
        config: this.config,
        earliestGrantIssuedAtMs: reconciled.earliestGrantIssuedAtMs,
        mergedDocKeyedHashes: reconciled.mergedDocKeyedHashes,
        markDeleted: isFirstFence
      });
      this.state.ledgers.set(entry.id, {
        ...updated,
        currentBoundUid: null,
        activeFreeSlotReservations: 0,
        lastDeletedAtMs: existing?.lastDeletedAtMs ?? nowMs
      });
    }

    this.deletedAccounts.set(uid, {
      uid,
      status: existingTombstone?.status === "DELETED" ? "DELETED" : "DELETING",
      startedAtMs: existingTombstone?.startedAtMs ?? nowMs,
      completedAtMs: existingTombstone?.completedAtMs ?? null,
      hadActiveGooglePlaySubscription: hadActive,
      retentionExpiresAtMs: computeTombstoneRetentionExpiryMs(nowMs, this.config)
    });

    return { hadActiveGooglePlaySubscription: hadActive };
  }

  async purgeUserPersonalData(params: { uid: string; nowMs: number }): Promise<void> {
    if (this.failAtPurgeStep) {
      this.failAtPurgeStep = false;
      throw new GatewayError({
        code: "INTERNAL_ERROR",
        userMessage: "Kişisel veri temizliği geçici bir hata nedeniyle tamamlanamadı. Güvenle tekrar deneyebilirsiniz."
      });
    }

    const { uid, nowMs } = params;

    // Aktif rezervasyonların global kilitlerini serbest bırak ve operasyonları sil
    for (const [opId, op] of Array.from(this.state.operations.entries())) {
      if (op.uid !== uid) continue;
      if (op.status === "RESERVED" || op.status === "PROCESSING") {
        const dayKey = utcDayKey(op.reservedAtMs);
        const dayUsage = this.state.dailyUsage.get(dayKey);
        if (dayUsage) {
          this.state.dailyUsage.set(dayKey, {
            ...dayUsage,
            activeReservedRequests: Math.max(0, (dayUsage.activeReservedRequests ?? 0) - 1),
            updatedAtMs: nowMs
          });
        }
      }
      this.state.operations.delete(opId);
    }

    for (const [key, doc] of Array.from(this.state.fingerprints.entries())) {
      if (doc.uid === uid) this.state.fingerprints.delete(key);
    }
    for (const [key, doc] of Array.from(this.state.comparisonPairs.entries())) {
      if (doc.uid === uid) this.state.comparisonPairs.delete(key);
    }

    this.users.delete(uid);
    this.state.quotas.delete(uid);
    this.state.entitlements.delete(uid);

    // Satın alma token sahipliği replay koruması için KORUNUR; yalnızca silinme zamanı işaretlenir
    if (this.state.purchaseTokens) {
      for (const [hash, tokenDoc] of this.state.purchaseTokens.entries()) {
        if (tokenDoc.uid === uid) {
          this.state.purchaseTokens.set(hash, {
            ...tokenDoc,
            ownerAccountDeletedAtMs: nowMs
          });
        }
      }
    }
  }

  async markDeletionCompleted(params: { uid: string; nowMs: number }): Promise<void> {
    const prev = this.deletedAccounts.get(params.uid);
    this.deletedAccounts.set(params.uid, {
      uid: params.uid,
      status: "DELETED",
      startedAtMs: prev?.startedAtMs ?? params.nowMs,
      completedAtMs: params.nowMs,
      hadActiveGooglePlaySubscription: prev?.hadActiveGooglePlaySubscription ?? false,
      retentionExpiresAtMs: computeTombstoneRetentionExpiryMs(params.nowMs, this.config)
    });
  }
}

export class FirestoreAccountDeletionStore implements AccountDeletionStore {
  constructor(
    private readonly db: Firestore,
    private readonly config: CostGuardConfig
  ) {}

  async fenceAccountAndPreserveLedger(params: {
    uid: string;
    identityKeys?: ResolvedIdentityKeys;
    nowMs: number;
  }): Promise<{ hadActiveGooglePlaySubscription: boolean }> {
    const { uid, identityKeys, nowMs } = params;
    const tombstoneRef = this.db.collection("deletedAccounts").doc(uid);
    const quotaRef = this.db.collection("userQuotas").doc(uid);
    const entitlementRef = this.db.collection("userEntitlements").doc(uid);
    const lookupEntries = collectLookupLedgerEntries(identityKeys);
    const writeEntries = collectActiveWriteLedgerEntries(identityKeys);
    const ledgerRefs = lookupEntries.map((e) => ({
      entry: e,
      ref: this.db.collection("quotaIdentityLedger").doc(e.id)
    }));

    return this.db.runTransaction(async (tx) => {
      const [tombstoneSnap, quotaSnap, entitlementSnap, ...ledgerSnaps] =
        await Promise.all([
          tx.get(tombstoneRef),
          tx.get(quotaRef),
          tx.get(entitlementRef),
          ...ledgerRefs.map((l) => tx.get(l.ref))
        ]);

      const existingTombstone = tombstoneSnap.exists
        ? (tombstoneSnap.data() as DeletedAccountTombstoneDoc)
        : undefined;
      const quota = quotaSnap.exists
        ? (quotaSnap.data() as UserQuotaDoc)
        : createInitialUserQuotaDoc(uid, nowMs, this.config);
      const entitlement = entitlementSnap.exists
        ? (entitlementSnap.data() as UserEntitlementDoc)
        : createDefaultFreeEntitlementDoc(uid);

      const hadActive =
        existingTombstone?.hadActiveGooglePlaySubscription === true ||
        hasActivePaidSubscription(entitlement, nowMs);

      const existingById = new Map<string, QuotaIdentityLedgerDoc>();
      const allLedgers: QuotaIdentityLedgerDoc[] = [];
      ledgerSnaps.forEach((snap, idx) => {
        if (snap.exists) {
          const data = snap.data() as QuotaIdentityLedgerDoc;
          existingById.set(ledgerRefs[idx].entry.id, data);
          allLedgers.push(data);
        }
      });

      const reconciled = reconcileQuotaWithLedgers({
        quota,
        ledgers: allLedgers
      });

      const isFirstFence = !existingTombstone;
      for (const entry of writeEntries) {
        const existing = existingById.get(entry.id);
        const updated = buildUpdatedLedgerDoc({
          existing,
          identityType: entry.identityType,
          keyVersion: identityKeys?.keyVersion ?? "v1",
          freeUniqueDocumentLimit: quota.freeUniqueDocumentLimit,
          consumedUniqueDocuments: reconciled.effectiveConsumed,
          activeFreeSlotReservations: 0,
          uid: null,
          nowMs,
          config: this.config,
          earliestGrantIssuedAtMs: reconciled.earliestGrantIssuedAtMs,
          mergedDocKeyedHashes: reconciled.mergedDocKeyedHashes,
          markDeleted: isFirstFence
        });
        tx.set(this.db.collection("quotaIdentityLedger").doc(entry.id), {
          ...updated,
          currentBoundUid: null,
          activeFreeSlotReservations: 0,
          lastDeletedAtMs: existing?.lastDeletedAtMs ?? nowMs,
          expireAt: Timestamp.fromMillis(updated.retentionExpiresAtMs)
        } satisfies QuotaIdentityLedgerDoc);
      }

      const tombstoneRetentionMs = computeTombstoneRetentionExpiryMs(nowMs, this.config);
      const nextTombstone: DeletedAccountTombstoneDoc = {
        uid,
        status: existingTombstone?.status === "DELETED" ? "DELETED" : "DELETING",
        startedAtMs: existingTombstone?.startedAtMs ?? nowMs,
        completedAtMs: existingTombstone?.completedAtMs ?? null,
        hadActiveGooglePlaySubscription: hadActive,
        retentionExpiresAtMs: tombstoneRetentionMs,
        expireAt: Timestamp.fromMillis(tombstoneRetentionMs)
      };
      tx.set(tombstoneRef, nextTombstone);

      return { hadActiveGooglePlaySubscription: hadActive };
    });
  }

  async purgeUserPersonalData(params: { uid: string; nowMs: number }): Promise<void> {
    const { uid, nowMs } = params;
    const BATCH_LIMIT = 400;
    const MAX_PAGINATION_ROUNDS = 50;

    // 1. Kullanıcının tüm operasyonlarını sayfalı olarak sil; aktif rezervasyon kilitlerini çöz
    const reservedDayDecrements = new Map<string, number>();
    for (let round = 0; round < MAX_PAGINATION_ROUNDS; round++) {
      const opsSnap = await this.db
        .collection("userOperations")
        .where("uid", "==", uid)
        .limit(BATCH_LIMIT)
        .get();
      if (opsSnap.empty) break;

      const batch = this.db.batch();
      for (const docSnap of opsSnap.docs) {
        const op = docSnap.data() as UserOperationDoc;
        if (op.status === "RESERVED" || op.status === "PROCESSING") {
          const dk = utcDayKey(op.reservedAtMs);
          reservedDayDecrements.set(dk, (reservedDayDecrements.get(dk) ?? 0) + 1);
        }
        batch.delete(docSnap.ref);
      }
      await batch.commit();
      if (opsSnap.size < BATCH_LIMIT) break;
    }

    for (const [dayKey, count] of reservedDayDecrements.entries()) {
      const usageRef = this.db.collection("systemUsage").doc(dayKey);
      await this.db.runTransaction(async (tx) => {
        const snap = await tx.get(usageRef);
        if (!snap.exists) return;
        const u = snap.data() as SystemUsageDailyDoc;
        tx.update(usageRef, {
          activeReservedRequests: Math.max(0, (u.activeReservedRequests ?? 0) - count),
          updatedAtMs: nowMs
        });
      });
    }

    // 2. Alt koleksiyonları (parmak izleri, karşılaştırmalar) sayfalı batch ile sil
    const purgeSubcollection = async (
      parentCollection: "userDocumentFingerprints" | "userDocumentComparisons",
      subcollection: "items" | "pairs"
    ) => {
      for (let round = 0; round < MAX_PAGINATION_ROUNDS; round++) {
        const snap = await this.db
          .collection(parentCollection)
          .doc(uid)
          .collection(subcollection)
          .limit(BATCH_LIMIT)
          .get();
        if (snap.empty) break;
        const batch = this.db.batch();
        for (const docSnap of snap.docs) {
          batch.delete(docSnap.ref);
        }
        await batch.commit();
        if (snap.size < BATCH_LIMIT) break;
      }
    };

    await purgeSubcollection("userDocumentFingerprints", "items");
    await purgeSubcollection("userDocumentComparisons", "pairs");

    // 3. Kök kişisel belgeleri tek batch ile temizle
    const rootBatch = this.db.batch();
    rootBatch.delete(this.db.collection("userDocumentFingerprints").doc(uid));
    rootBatch.delete(this.db.collection("userDocumentComparisons").doc(uid));
    rootBatch.delete(this.db.collection("users").doc(uid));
    rootBatch.delete(this.db.collection("userQuotas").doc(uid));
    rootBatch.delete(this.db.collection("userEntitlements").doc(uid));
    await rootBatch.commit();

    // 4. Satın alma belirteci sahiplik kayıtlarını SİLMEDEN hesap silinme zamanını işaretle
    // (Cross-account replay koruması kalıcı olarak korunur; aynı kimlikli güvenli restore için işaretlenir).
    const tokensSnap = await this.db
      .collection("purchaseTokens")
      .where("uid", "==", uid)
      .limit(BATCH_LIMIT)
      .get();
    if (!tokensSnap.empty) {
      const batch = this.db.batch();
      for (const tokenDoc of tokensSnap.docs) {
        batch.update(tokenDoc.ref, {
          ownerAccountDeletedAtMs: nowMs
        });
      }
      await batch.commit();
    }
  }

  async markDeletionCompleted(params: { uid: string; nowMs: number }): Promise<void> {
    const tombstoneRef = this.db.collection("deletedAccounts").doc(params.uid);
    await this.db.runTransaction(async (tx) => {
      const snap = await tx.get(tombstoneRef);
      const prev = snap.exists ? (snap.data() as DeletedAccountTombstoneDoc) : undefined;
      const retentionMs = computeTombstoneRetentionExpiryMs(params.nowMs, this.config);
      tx.set(tombstoneRef, {
        uid: params.uid,
        status: "DELETED",
        startedAtMs: prev?.startedAtMs ?? params.nowMs,
        completedAtMs: params.nowMs,
        hadActiveGooglePlaySubscription: prev?.hadActiveGooglePlaySubscription ?? false,
        retentionExpiresAtMs: retentionMs,
        expireAt: Timestamp.fromMillis(retentionMs)
      } satisfies DeletedAccountTombstoneDoc);
    });
  }
}

/**
 * ANLA Güvenli, Atomik ve İdempotent Sunucu Hesap Silme Servisi.
 *
 * Sıra garantisi:
 * 1. Güvenlik bağlamı (Auth + App Check + Recent Login tazeliği) doğrulanır.
 * 2. Hesap silinme çiti (`deletedAccounts/{uid}=DELETING`) ve kalıcı kota kimlik defteri
 *    (`quotaIdentityLedger/{fp}`) atomik transaction ile mühürlenir.
 * 3. Kişisel Firestore verileri temizlenir (`quotaIdentityLedger` ve `purchaseTokens` korunur).
 * 4. Firebase Auth oturum yenileme belirteçleri iptal edilir ve Auth hesabı silinir.
 * 5. `deletedAccounts/{uid}` kaydı `DELETED` olarak mühürlenir.
 *
 * Herhangi bir ara adımda hata oluşursa:
 * - Hesap çiti (`DELETING`) aktif kalır (hiçbir paralel istek kredi çalamaz).
 * - İstemciye asla sahte başarı dönülmez; tekrar deneme tam idempotent olarak kaldığı yerden tamamlar.
 */
export class AccountDeletionService {
  constructor(
    private readonly store: AccountDeletionStore,
    private readonly authDeleter: AuthAdminDeleter,
    private readonly config: CostGuardConfig,
    private readonly clock: () => number = () => Date.now()
  ) {}

  async deleteAccount(auth: DeleteAccountAuthContext): Promise<DeleteAccountResponse> {
    const cleanUid = auth.uid?.trim() ?? "";
    if (!cleanUid) {
      throw new GatewayError({
        code: "UNAUTHENTICATED",
        userMessage: "Hesap silme işlemi için aktif bir oturum gereklidir."
      });
    }
    if (this.config.enforceAppCheck && !auth.appCheckVerified) {
      throw new GatewayError({
        code: "APP_CHECK_FAILED",
        userMessage: "Uygulama doğrulaması (App Check) başarısız oldu."
      });
    }

    const nowMs = this.clock();

    // Sunucu tarafı yakın giriş (recent login) tazeliği kontrolü
    if (
      this.config.accountDeletionRecentAuthMaxAgeSeconds > 0 &&
      typeof auth.authTimeSeconds === "number" &&
      Number.isFinite(auth.authTimeSeconds)
    ) {
      const ageSeconds = Math.floor(nowMs / 1000) - auth.authTimeSeconds;
      if (ageSeconds > this.config.accountDeletionRecentAuthMaxAgeSeconds) {
        throw new GatewayError({
          code: "REQUIRES_RECENT_LOGIN",
          userMessage:
            "Güvenliğiniz için hesabınızı silmeden önce kimliğinizi yeniden doğrulamanız gerekir."
        });
      }
    }

    // Adım 1: Atomik çit + kalıcı kota defteri koruma
    const { hadActiveGooglePlaySubscription } =
      await this.store.fenceAccountAndPreserveLedger({
        uid: cleanUid,
        identityKeys: auth.identityKeys,
        nowMs
      });

    // Adım 2: Kişisel Firestore verilerini idempotent olarak sil
    await this.store.purgeUserPersonalData({
      uid: cleanUid,
      nowMs
    });

    // Adım 3: Refresh token iptali ve Firebase Auth kullanıcı silme (idempotent)
    await this.authDeleter.revokeRefreshTokens(cleanUid);
    await this.authDeleter.deleteUser(cleanUid);

    // Adım 4: Mezar taşı kaydını tamamlandı olarak işaretle
    const completedAtMs = this.clock();
    await this.store.markDeletionCompleted({
      uid: cleanUid,
      nowMs: completedAtMs
    });

    return {
      status: "DELETED",
      deletedPersonalData: true,
      quotaHistoryPreservedForAntiAbuse: Boolean(auth.identityKeys?.canAccessPersistentLedger),
      hadActiveGooglePlaySubscription,
      deletedAtMs: completedAtMs
    };
  }

  /**
   * V11 Eski İstemci Doğrudan `firebaseUser.delete()` Bypass Koruması:
   * - Eski V11 istemcisi `deleteAccountGateway` çağırmadan doğrudan Firebase Auth SDK'sı ile
   *   hesabı silerse `onAuthUserDeletedCleanup` (Auth onDelete tetikleyicisi) bu metodu çalıştırır.
   * - `deleteAccountGateway` ile zaten silinmiş hesaplarda tam idempotent çalışır
   *   (`deletionCount` iki kez artmaz, mühürlenen kota defteri bozulmaz).
   */
  async handleDirectAuthUserDeleted(params: {
    readonly uid: string;
    readonly identityKeys?: ResolvedIdentityKeys;
  }): Promise<DeleteAccountResponse> {
    const cleanUid = params.uid?.trim() ?? "";
    if (!cleanUid) {
      throw new GatewayError({
        code: "INVALID_REQUEST",
        userMessage: "Geçersiz silinen kullanıcı kimliği."
      });
    }

    const nowMs = this.clock();
    const { hadActiveGooglePlaySubscription } =
      await this.store.fenceAccountAndPreserveLedger({
        uid: cleanUid,
        identityKeys: params.identityKeys,
        nowMs
      });

    await this.store.purgeUserPersonalData({
      uid: cleanUid,
      nowMs
    });

    const completedAtMs = this.clock();
    await this.store.markDeletionCompleted({
      uid: cleanUid,
      nowMs: completedAtMs
    });

    return {
      status: "DELETED",
      deletedPersonalData: true,
      quotaHistoryPreservedForAntiAbuse: Boolean(params.identityKeys?.canAccessPersistentLedger),
      hadActiveGooglePlaySubscription,
      deletedAtMs: completedAtMs
    };
  }
}
