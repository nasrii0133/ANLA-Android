import type { Firestore } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import { GatewayError } from "../errors/gatewayErrors";
import { SubscriptionEventAuditDoc } from "../shared/types";
import { PlaySubscriptionsApiClient } from "./googlePlayDeveloperApiClient";
import {
  ALLOWED_SUBSCRIPTION_PRODUCT_IDS,
  ANLA_ANDROID_PACKAGE_NAME,
  mapPlaySubscriptionV2ToEntitlement
} from "./playSubscriptionMapper";
import {
  BillingVerificationStore,
  sha256BillingHash
} from "./purchaseVerificationService";

/**
 * Google Play Real-Time Developer Notifications (RTDN) abonelik bildirim kodları.
 * Kaynak: https://developer.android.com/google/play/billing/rtdn-reference
 */
export const PLAY_RTDN_SUBSCRIPTION_TYPES = {
  RECOVERED: 1,
  RENEWED: 2,
  CANCELED: 3,
  PURCHASED: 4,
  ON_HOLD: 5,
  IN_GRACE_PERIOD: 6,
  RESTARTED: 7,
  PRICE_CHANGE_CONFIRMED: 8,
  DEFERRED: 9,
  PAUSED: 10,
  PAUSE_SCHEDULE_CHANGED: 11,
  REVOKED: 12,
  EXPIRED: 13
} as const;

export interface PlayRtdnSubscriptionNotification {
  readonly version: string;
  readonly notificationType: number;
  readonly purchaseToken: string;
  readonly subscriptionId: string;
}

export interface PlayDeveloperNotification {
  readonly version: string;
  readonly packageName: string;
  readonly eventTimeMillis: number;
  readonly subscriptionNotification?: PlayRtdnSubscriptionNotification;
  readonly testNotification?: { readonly version: string };
}

export interface PlayRtdnPubSubMessage {
  readonly messageId: string;
  readonly dataBase64: string;
  readonly publishTimeMs?: number;
}

export type PlayRtdnOutcome =
  | "PROCESSED"
  | "DUPLICATE_IGNORED"
  | "OUT_OF_ORDER_IGNORED"
  | "SUPERSEDED_TOKEN_IGNORED"
  | "IGNORED_TEST_NOTIFICATION"
  | "UNLINKED_TOKEN_DEFERRED"
  | "REJECTED_INVALID_PAYLOAD";

export interface PlayRtdnProcessingResult {
  readonly messageId: string;
  readonly outcome: PlayRtdnOutcome;
  readonly notificationType: number | null;
  readonly tokenHashPrefix: string | null;
  readonly effectivePlan?: string;
}

export interface RtdnEventStore {
  hasProcessedEvent(eventId: string): Promise<boolean>;
  recordEventAudit(doc: SubscriptionEventAuditDoc): Promise<void>;
}

export class InMemoryRtdnEventStore implements RtdnEventStore {
  public readonly events = new Map<string, SubscriptionEventAuditDoc>();

  async hasProcessedEvent(eventId: string): Promise<boolean> {
    return this.events.has(eventId);
  }

  async recordEventAudit(doc: SubscriptionEventAuditDoc): Promise<void> {
    this.events.set(doc.eventId, doc);
  }
}

export class FirestoreRtdnEventStore implements RtdnEventStore {
  constructor(private readonly db: Firestore) {}

  async hasProcessedEvent(eventId: string): Promise<boolean> {
    const snap = await this.db.collection("subscriptionEvents").doc(eventId).get();
    return snap.exists;
  }

  async recordEventAudit(doc: SubscriptionEventAuditDoc): Promise<void> {
    await this.db.collection("subscriptionEvents").doc(doc.eventId).set(doc);
  }
}

export function parsePlayDeveloperNotification(
  dataBase64: string
): PlayDeveloperNotification {
  if (!dataBase64 || typeof dataBase64 !== "string") {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "RTDN Pub/Sub mesaj gövdesi boş."
    });
  }

  let decodedJson: string;
  try {
    decodedJson = Buffer.from(dataBase64.trim(), "base64").toString("utf8");
  } catch {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "RTDN Pub/Sub base64 içeriği çözümlenemedi."
    });
  }

  let raw: unknown;
  try {
    raw = JSON.parse(decodedJson);
  } catch {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "RTDN bildirim içeriği geçerli JSON değil."
    });
  }

  if (!raw || typeof raw !== "object" || Array.isArray(raw)) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "RTDN bildirim nesnesi geçersiz."
    });
  }

  const rec = raw as Record<string, unknown>;
  const packageName = typeof rec.packageName === "string" ? rec.packageName.trim() : "";
  const version = typeof rec.version === "string" ? rec.version.trim() : "1.0";
  const eventTimeRaw =
    typeof rec.eventTimeMillis === "string"
      ? Number(rec.eventTimeMillis)
      : typeof rec.eventTimeMillis === "number"
        ? rec.eventTimeMillis
        : NaN;

  if (!packageName || !Number.isFinite(eventTimeRaw) || eventTimeRaw <= 0) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "RTDN paket adı veya zaman damgası geçersiz."
    });
  }

  let subscriptionNotification: PlayRtdnSubscriptionNotification | undefined;
  if (rec.subscriptionNotification && typeof rec.subscriptionNotification === "object") {
    const sub = rec.subscriptionNotification as Record<string, unknown>;
    const notificationType = Number(sub.notificationType);
    const purchaseToken =
      typeof sub.purchaseToken === "string" ? sub.purchaseToken.trim() : "";
    const subscriptionId =
      typeof sub.subscriptionId === "string" ? sub.subscriptionId.trim().toLowerCase() : "";
    if (
      !Number.isInteger(notificationType) ||
      notificationType < 1 ||
      notificationType > 20 ||
      purchaseToken.length < 16 ||
      !subscriptionId
    ) {
      throw new GatewayError({
        code: "INVALID_REQUEST",
        userMessage: "RTDN abonelik bildirim alanları geçersiz."
      });
    }
    subscriptionNotification = {
      version: typeof sub.version === "string" ? sub.version : "1.0",
      notificationType,
      purchaseToken,
      subscriptionId
    };
  }

  const testNotification =
    rec.testNotification && typeof rec.testNotification === "object"
      ? { version: String((rec.testNotification as Record<string, unknown>).version ?? "1.0") }
      : undefined;

  return {
    version,
    packageName,
    eventTimeMillis: Math.floor(eventTimeRaw),
    subscriptionNotification,
    testNotification
  };
}

/**
 * Google Play Real-Time Developer Notifications (RTDN) işlemcisi.
 *
 * Güvenlik ve tutarlılık kuralları:
 * - Bildirim tipine tek başına güvenmez; HER ZAMAN Google Play Developer API'den
 *   güncel abonelik durumunu yeniden sorgular (re-query).
 * - Aynı Pub/Sub `messageId` tekrarını idempotent olarak yoksayar.
 * - Sıra dışı (out-of-order) eski `eventTimeMillis` olaylarının yeni durumu ezmesini engeller
 *   (REVOKED=12 hariç; iptal/iade her zaman sunucudan yeniden doğrulanır).
 * - Ham `purchaseToken` hiçbir loga veya Firestore denetim kaydına yazılmaz.
 */
export class PlayRtdnProcessor {
  private readonly playApiTimeoutMs: number;

  constructor(
    private readonly billingStore: BillingVerificationStore,
    private readonly eventStore: RtdnEventStore,
    private readonly playApiClient: PlaySubscriptionsApiClient,
    private readonly clock: () => number = () => Date.now(),
    playApiTimeoutMs = 15_000
  ) {
    this.playApiTimeoutMs = playApiTimeoutMs;
  }

  async processPubSubMessage(
    message: PlayRtdnPubSubMessage
  ): Promise<PlayRtdnProcessingResult> {
    const cleanMessageId = message.messageId?.trim();
    if (!cleanMessageId) {
      return {
        messageId: "unknown",
        outcome: "REJECTED_INVALID_PAYLOAD",
        notificationType: null,
        tokenHashPrefix: null
      };
    }

    // 1. Mükerrer Pub/Sub teslimatını engelle (idempotency)
    if (await this.eventStore.hasProcessedEvent(cleanMessageId)) {
      return {
        messageId: cleanMessageId,
        outcome: "DUPLICATE_IGNORED",
        notificationType: null,
        tokenHashPrefix: null
      };
    }

    let notification: PlayDeveloperNotification;
    try {
      notification = parsePlayDeveloperNotification(message.dataBase64);
    } catch {
      logger.warn("RTDN invalid payload rejected", { messageId: cleanMessageId });
      return {
        messageId: cleanMessageId,
        outcome: "REJECTED_INVALID_PAYLOAD",
        notificationType: null,
        tokenHashPrefix: null
      };
    }

    if (notification.packageName !== ANLA_ANDROID_PACKAGE_NAME) {
      logger.warn("RTDN wrong packageName rejected", { messageId: cleanMessageId });
      return {
        messageId: cleanMessageId,
        outcome: "REJECTED_INVALID_PAYLOAD",
        notificationType: null,
        tokenHashPrefix: null
      };
    }

    const nowMs = this.clock();

    if (notification.testNotification && !notification.subscriptionNotification) {
      await this.eventStore.recordEventAudit({
        eventId: cleanMessageId,
        source: "RTDN",
        notificationType: null,
        tokenHashPrefix: "test_notif",
        uid: null,
        eventTimeMs: notification.eventTimeMillis,
        processedAtMs: nowMs,
        outcome: "IGNORED_TEST_NOTIFICATION"
      });
      return {
        messageId: cleanMessageId,
        outcome: "IGNORED_TEST_NOTIFICATION",
        notificationType: null,
        tokenHashPrefix: null
      };
    }

    const subNotif = notification.subscriptionNotification;
    if (!subNotif || !ALLOWED_SUBSCRIPTION_PRODUCT_IDS.has(subNotif.subscriptionId)) {
      return {
        messageId: cleanMessageId,
        outcome: "REJECTED_INVALID_PAYLOAD",
        notificationType: subNotif?.notificationType ?? null,
        tokenHashPrefix: null
      };
    }

    const tokenHash = sha256BillingHash(subNotif.purchaseToken);
    const tokenHashPrefix = tokenHash.slice(0, 12);

    // 2. Satın alma belirtecinin hangi Firebase hesabına bağlı olduğunu bul
    const owner = await this.billingStore.getPurchaseTokenOwnership(tokenHash);
    if (!owner) {
      // Kullanıcı henüz istemci doğrulamasını göndermeden RTDN erken gelmiş olabilir;
      // sahte hesap açmadan güvenli kayıt oluştur (istemci restore/verify ile bağlanacaktır).
      await this.eventStore.recordEventAudit({
        eventId: cleanMessageId,
        source: "RTDN",
        notificationType: subNotif.notificationType,
        tokenHashPrefix,
        uid: null,
        eventTimeMs: notification.eventTimeMillis,
        processedAtMs: nowMs,
        outcome: "UNLINKED_TOKEN_DEFERRED"
      });
      return {
        messageId: cleanMessageId,
        outcome: "UNLINKED_TOKEN_DEFERRED",
        notificationType: subNotif.notificationType,
        tokenHashPrefix
      };
    }

    // 2b. Yükseltme/düşürme sonucu yeni tokenla değiştirilmiş eski token olayları yeni planı EZEMEZ!
    if (owner.replacedByTokenHash && owner.replacedByTokenHash !== tokenHash) {
      await this.eventStore.recordEventAudit({
        eventId: cleanMessageId,
        source: "RTDN",
        notificationType: subNotif.notificationType,
        tokenHashPrefix,
        uid: owner.uid,
        eventTimeMs: notification.eventTimeMillis,
        processedAtMs: nowMs,
        outcome: "SUPERSEDED_TOKEN_IGNORED"
      });
      return {
        messageId: cleanMessageId,
        outcome: "SUPERSEDED_TOKEN_IGNORED",
        notificationType: subNotif.notificationType,
        tokenHashPrefix,
        effectivePlan: owner.tier
      };
    }

    // 3. Sıra dışı (out-of-order) eski olay koruması (REVOKED her zaman işlenir)
    const isRevokedNotification =
      subNotif.notificationType === PLAY_RTDN_SUBSCRIPTION_TYPES.REVOKED;
    if (
      !isRevokedNotification &&
      owner.lastEventTimeMs !== null &&
      notification.eventTimeMillis < owner.lastEventTimeMs
    ) {
      await this.eventStore.recordEventAudit({
        eventId: cleanMessageId,
        source: "RTDN",
        notificationType: subNotif.notificationType,
        tokenHashPrefix,
        uid: owner.uid,
        eventTimeMs: notification.eventTimeMillis,
        processedAtMs: nowMs,
        outcome: "OUT_OF_ORDER_IGNORED"
      });
      return {
        messageId: cleanMessageId,
        outcome: "OUT_OF_ORDER_IGNORED",
        notificationType: subNotif.notificationType,
        tokenHashPrefix,
        effectivePlan: owner.tier
      };
    }

    // 4. Bildirime tek başına güvenme: Google Play Developer API'den gerçek durumu yeniden sorgula
    const playResult = await this.playApiClient.getSubscriptionV2({
      packageName: ANLA_ANDROID_PACKAGE_NAME,
      purchaseToken: subNotif.purchaseToken,
      timeoutMs: this.playApiTimeoutMs
    });

    const mapped = mapPlaySubscriptionV2ToEntitlement({
      playResult,
      expectedProductId: subNotif.subscriptionId,
      forceRevoked: isRevokedNotification,
      nowMs
    });

    const latestOrderIdHash = playResult.latestOrderId
      ? sha256BillingHash(playResult.latestOrderId)
      : owner.latestOrderIdHash;

    // 5. Atomik üyelik ve kota güncellemesi (FREE kullanım korunur)
    const applied = await this.billingStore.applyVerifiedSubscriptionAtomically({
      uid: owner.uid,
      operationId: null,
      requestFingerprint: null,
      packageName: ANLA_ANDROID_PACKAGE_NAME,
      productId: subNotif.subscriptionId,
      tokenHash,
      basePlanId: mapped.basePlanId,
      latestOrderIdHash,
      mapped,
      eventTimeMs: notification.eventTimeMillis,
      nowMs,
      source: "RTDN"
    });

    await this.eventStore.recordEventAudit({
      eventId: cleanMessageId,
      source: "RTDN",
      notificationType: subNotif.notificationType,
      tokenHashPrefix,
      uid: owner.uid,
      eventTimeMs: notification.eventTimeMillis,
      processedAtMs: nowMs,
      outcome: `PROCESSED:${mapped.verificationStatus}:${applied.effectivePlan}`
    });

    logger.info("Play RTDN processed", {
      messageId: cleanMessageId,
      notificationType: subNotif.notificationType,
      tokenHashPrefix,
      effectivePlan: applied.effectivePlan,
      status: mapped.verificationStatus
    });

    return {
      messageId: cleanMessageId,
      outcome: "PROCESSED",
      notificationType: subNotif.notificationType,
      tokenHashPrefix,
      effectivePlan: applied.effectivePlan
    };
  }
}
