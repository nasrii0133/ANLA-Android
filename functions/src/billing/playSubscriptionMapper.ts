import { PlanTier, SubscriptionStatus } from "../shared/types";
import { GooglePlaySubscriptionV2Result } from "./googlePlayDeveloperApiClient";

export const ANLA_ANDROID_PACKAGE_NAME = "com.nasrii0133.anla";
export const ANLA_PRODUCT_ID_PLUS = "anla_plus";
export const ANLA_PRODUCT_ID_PRO = "anla_pro";

export const ALLOWED_SUBSCRIPTION_PRODUCT_IDS: ReadonlySet<string> = new Set([
  ANLA_PRODUCT_ID_PLUS,
  ANLA_PRODUCT_ID_PRO
]);

export function planTierForProductId(productId: string | null | undefined): PlanTier | null {
  const normalized = productId?.trim().toLowerCase();
  if (normalized === ANLA_PRODUCT_ID_PLUS) return "PLUS";
  if (normalized === ANLA_PRODUCT_ID_PRO) return "PRO";
  return null;
}

export interface MappedPlaySubscriptionEntitlement {
  readonly verificationStatus: SubscriptionStatus | "PENDING";
  readonly persistedStatus: SubscriptionStatus;
  readonly effectivePlan: PlanTier;
  readonly productId: string | null;
  readonly basePlanId: string | null;
  readonly validUntilMs: number | null;
  readonly autoRenewing: boolean;
  readonly needsServerAcknowledgement: boolean;
  readonly currentCycleId: string | null;
  readonly userMessage: string;
}

/**
 * Google Play SubscriptionPurchaseV2 yanıtını ANLA sunucu-yetkili abonelik durumuna
 * deterministik ve fail-closed biçimde dönüştürür.
 */
export function mapPlaySubscriptionV2ToEntitlement(params: {
  readonly playResult: GooglePlaySubscriptionV2Result;
  readonly expectedProductId?: string | null;
  readonly forceRevoked?: boolean;
  readonly nowMs: number;
}): MappedPlaySubscriptionEntitlement {
  const { playResult, expectedProductId, forceRevoked, nowMs } = params;
  const matchedLineItem =
    (expectedProductId
      ? playResult.lineItems.find(
          (item) => item.productId === expectedProductId.trim().toLowerCase()
        )
      : undefined) ?? playResult.lineItems[0];

  const productId = matchedLineItem?.productId ?? null;
  const productTier = planTierForProductId(productId);
  const expiryMs = matchedLineItem?.expiryTimeMs ?? null;
  const autoRenewing = matchedLineItem?.autoRenewing === true;
  const basePlanId = matchedLineItem?.basePlanId ?? null;
  const isUnexpired = expiryMs !== null && expiryMs > nowMs;
  const isAlreadyAcknowledged =
    playResult.acknowledgementState === "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED";

  if (!productTier || !productId) {
    return {
      verificationStatus: "EXPIRED",
      persistedStatus: "EXPIRED",
      effectivePlan: "FREE",
      productId: null,
      basePlanId: null,
      validUntilMs: expiryMs,
      autoRenewing: false,
      needsServerAcknowledgement: false,
      currentCycleId: null,
      userMessage: "Desteklenen bir ANLA abonelik ürünü bulunamadı."
    };
  }

  if (forceRevoked || playResult.isRevokedOrRefunded) {
    return {
      verificationStatus: "REVOKED",
      persistedStatus: "REVOKED",
      effectivePlan: "FREE",
      productId,
      basePlanId,
      validUntilMs: expiryMs,
      autoRenewing: false,
      needsServerAcknowledgement: false,
      currentCycleId: null,
      userMessage: "Aboneliğiniz iptal veya iade edildiği için hesabınız Ücretsiz plana döndürüldü."
    };
  }

  const cycleId = expiryMs !== null ? `${productId}_${expiryMs}` : null;
  const tierLabel = productTier === "PRO" ? "ANLA Pro" : "ANLA Plus";

  switch (playResult.subscriptionState) {
    case "SUBSCRIPTION_STATE_PENDING":
      return {
        verificationStatus: "PENDING",
        persistedStatus: "NONE",
        effectivePlan: "FREE",
        productId,
        basePlanId,
        validUntilMs: expiryMs,
        autoRenewing,
        needsServerAcknowledgement: false,
        currentCycleId: null,
        userMessage:
          "Ödemeniz Google Play tarafından onay bekliyor. Ödeme tamamlandığında aboneliğiniz otomatik etkinleşecektir."
      };

    case "SUBSCRIPTION_STATE_ACTIVE":
      if (!isUnexpired) {
        return {
          verificationStatus: "EXPIRED",
          persistedStatus: "EXPIRED",
          effectivePlan: "FREE",
          productId,
          basePlanId,
          validUntilMs: expiryMs,
          autoRenewing: false,
          needsServerAcknowledgement: false,
          currentCycleId: null,
          userMessage: "Abonelik süreniz sona erdiği için Ücretsiz plan geçerlidir."
        };
      }
      return {
        verificationStatus: "ACTIVE",
        persistedStatus: "ACTIVE",
        effectivePlan: productTier,
        productId,
        basePlanId,
        validUntilMs: expiryMs,
        autoRenewing,
        needsServerAcknowledgement: !isAlreadyAcknowledged,
        currentCycleId: cycleId,
        userMessage: `${tierLabel} aboneliğiniz sunucu tarafından doğrulandı ve etkinleştirildi.`
      };

    case "SUBSCRIPTION_STATE_IN_GRACE_PERIOD":
      if (!isUnexpired) {
        return {
          verificationStatus: "EXPIRED",
          persistedStatus: "EXPIRED",
          effectivePlan: "FREE",
          productId,
          basePlanId,
          validUntilMs: expiryMs,
          autoRenewing: false,
          needsServerAcknowledgement: false,
          currentCycleId: null,
          userMessage: "Ödeme yeniden deneme süresi dolduğu için hesabınız Ücretsiz plana geçti."
        };
      }
      return {
        verificationStatus: "GRACE_PERIOD",
        persistedStatus: "GRACE_PERIOD",
        effectivePlan: productTier,
        productId,
        basePlanId,
        validUntilMs: expiryMs,
        autoRenewing,
        needsServerAcknowledgement: !isAlreadyAcknowledged,
        currentCycleId: cycleId,
        userMessage:
          `${tierLabel} aboneliğiniz ödeme yeniden deneme (grace period) sürecindedir; haklarınız geçici olarak korunmaktadır.`
      };

    case "SUBSCRIPTION_STATE_CANCELED":
      if (isUnexpired) {
        return {
          verificationStatus: "CANCELLED",
          persistedStatus: "CANCELLED",
          effectivePlan: productTier,
          productId,
          basePlanId,
          validUntilMs: expiryMs,
          autoRenewing: false,
          needsServerAcknowledgement: !isAlreadyAcknowledged,
          currentCycleId: cycleId,
          userMessage:
            `${tierLabel} aboneliğiniz iptal edildi; mevcut dönem sonuna kadar haklarınız geçerlidir.`
        };
      }
      return {
        verificationStatus: "EXPIRED",
        persistedStatus: "EXPIRED",
        effectivePlan: "FREE",
        productId,
        basePlanId,
        validUntilMs: expiryMs,
        autoRenewing: false,
        needsServerAcknowledgement: false,
        currentCycleId: null,
        userMessage: "İptal edilen aboneliğinizin dönemi sona erdi; Ücretsiz plan geçerlidir."
      };

    case "SUBSCRIPTION_STATE_ON_HOLD":
      return {
        verificationStatus: "ON_HOLD",
        persistedStatus: "ON_HOLD",
        effectivePlan: "FREE",
        productId,
        basePlanId,
        validUntilMs: expiryMs,
        autoRenewing: false,
        needsServerAcknowledgement: false,
        currentCycleId: null,
        userMessage:
          "Abonelik ödemeniz askıda (account hold). Google Play ödeme yönteminizi güncellediğinizde erişiminiz geri açılır."
      };

    case "SUBSCRIPTION_STATE_PAUSED":
      return {
        verificationStatus: "PAUSED",
        persistedStatus: "PAUSED",
        effectivePlan: "FREE",
        productId,
        basePlanId,
        validUntilMs: expiryMs,
        autoRenewing: false,
        needsServerAcknowledgement: false,
        currentCycleId: null,
        userMessage: "Aboneliğiniz Google Play üzerinden duraklatılmış durumda."
      };

    case "SUBSCRIPTION_STATE_PENDING_PURCHASE_CANCELED":
    case "SUBSCRIPTION_STATE_EXPIRED":
    case "SUBSCRIPTION_STATE_UNSPECIFIED":
    default:
      return {
        verificationStatus: "EXPIRED",
        persistedStatus: "EXPIRED",
        effectivePlan: "FREE",
        productId,
        basePlanId,
        validUntilMs: expiryMs,
        autoRenewing: false,
        needsServerAcknowledgement: false,
        currentCycleId: null,
        userMessage: "Aboneliğinizin süresi dolduğu için Ücretsiz plan geçerlidir."
      };
  }
}
