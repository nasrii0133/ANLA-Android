import { getApps, initializeApp } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getFirestore } from "firebase-admin/firestore";
import { defineSecret } from "firebase-functions/params";
import * as functionsV1 from "firebase-functions/v1";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { onMessagePublished } from "firebase-functions/v2/pubsub";
import * as logger from "firebase-functions/logger";
import {
  AccountDeletionService,
  FirebaseAdminAuthDeleter,
  FirestoreAccountDeletionStore
} from "./account/accountDeletionService";
import {
  CLOSED_TEST_PRODUCTION_CONFIG,
  isEmulatorEnvironment,
  isSafeDemoProjectId
} from "./config/costGuardConfig";
import { GatewayError, toHttpsErrorCode } from "./errors/gatewayErrors";
import { AnalysisGatewayService } from "./gateway/analysisGatewayService";
import { FirestoreReservationStore } from "./operations/reservationService";
import { createSafeServerProvider } from "./providers/providerFactory";
import {
  extractVerifiedAuthIdentity,
  extractVerifiedIdentityFromUserRecord,
  HmacKeyRing,
  resolveIdentityKeys
} from "./security/identityFingerprint";
import {
  GooglePlayDeveloperApiClient,
  PlaySubscriptionsApiClient,
  UnconfiguredPlaySubscriptionsApiClient
} from "./billing/googlePlayDeveloperApiClient";
import {
  FirestoreBillingVerificationStore,
  PurchaseVerificationService
} from "./billing/purchaseVerificationService";
import {
  FirestoreRtdnEventStore,
  PlayRtdnProcessor
} from "./billing/rtdnProcessor";
import {
  AnalysisRequestPayload,
  ConsumeDocumentFeaturePayload,
  RegisterDocumentScanPayload,
  VerifyGooglePlayPurchasePayload
} from "./shared/types";

if (getApps().length === 0) {
  initializeApp();
}

function resolveRuntimeProjectId(): string | undefined {
  if (process.env.GCLOUD_PROJECT) return process.env.GCLOUD_PROJECT;
  if (process.env.FIREBASE_CONFIG) {
    try {
      const parsed = JSON.parse(process.env.FIREBASE_CONFIG) as { projectId?: string };
      return parsed.projectId;
    } catch {
      return undefined;
    }
  }
  return undefined;
}

const IS_SAFE_LOCAL_DEMO_EMULATOR =
  isEmulatorEnvironment() && isSafeDemoProjectId(resolveRuntimeProjectId());

// Google Cloud Secret Manager bağlamları (en az yetki ilkesi):
// - GEMINI_API_KEY YALNIZCA analyzeDocumentGateway fonksiyonuna enjekte edilir.
// - QUOTA_IDENTITY_HMAC_KEY yalnızca kalıcı kota kimlik defteri ve hesap silme
//   işlemlerini yürüten yetkilendirilmiş fonksiyonlara enjekte edilir.
const GEMINI_API_KEY_SECRET = defineSecret("GEMINI_API_KEY");
const QUOTA_IDENTITY_HMAC_KEY_SECRET = defineSecret("QUOTA_IDENTITY_HMAC_KEY");

// YALNIZCA izole demo-anla-local yerel emülatöründe (üretimde ASLA kullanılmaz) deterministik test anahtarı.
const LOCAL_EMULATOR_ONLY_HMAC_TEST_KEY =
  "demo-anla-local-emulator-only-hmac-key-never-used-in-production-01";

// Üretimde (anla-f9e70) HER ZAMAN CLOSED_TEST_PRODUCTION_CONFIG (minInstances=0, maxInstances=5,
// concurrency=10, failClosedOnMissingConfig=true, requireVerifiedEmailForFreeQuota=true) uygulanır.
// Yalnızca izole demo-anla-local emülatöründe boş seed ile kolay test için failClosedOnMissingConfig gevşetilir.
const ACTIVE_RUNTIME_CONFIG = IS_SAFE_LOCAL_DEMO_EMULATOR
  ? {
      ...CLOSED_TEST_PRODUCTION_CONFIG,
      failClosedOnMissingConfig: false
    }
  : CLOSED_TEST_PRODUCTION_CONFIG;

function readBoundGeminiApiKey(): string | undefined {
  if (IS_SAFE_LOCAL_DEMO_EMULATOR) return undefined;
  try {
    const secretValue = GEMINI_API_KEY_SECRET.value()?.trim();
    if (secretValue) return secretValue;
  } catch {
    // Secret henüz tanımlanmadıysa veya çalışma zamanında erişilemiyorsa fail-closed davran.
  }
  return process.env.GEMINI_API_KEY?.trim() || undefined;
}

function readBoundQuotaHmacKeyRing(): HmacKeyRing | null {
  const activeKeyVersion =
    process.env.ANLA_QUOTA_HMAC_KEY_VERSION?.trim() || "v1";
  const previousKeyVersion =
    process.env.ANLA_QUOTA_HMAC_PREV_KEY_VERSION?.trim() || null;

  if (IS_SAFE_LOCAL_DEMO_EMULATOR) {
    const emuKey =
      process.env.ANLA_LOCAL_EMU_HMAC_KEY?.trim() ||
      LOCAL_EMULATOR_ONLY_HMAC_TEST_KEY;
    const emuPrevKey = process.env.ANLA_LOCAL_EMU_HMAC_PREV_KEY?.trim() || null;
    return {
      activeKeyVersion,
      activeKey: emuKey,
      previousKeyVersion: emuPrevKey ? previousKeyVersion : null,
      previousKey: emuPrevKey
    };
  }

  let activeKey: string | undefined;
  try {
    const secretValue = QUOTA_IDENTITY_HMAC_KEY_SECRET.value()?.trim();
    if (secretValue) activeKey = secretValue;
  } catch {
    // Üretimde secret erişilemiyorsa fail-closed (null döner -> resolver hata fırlatır).
  }
  if (!activeKey) {
    activeKey = process.env.QUOTA_IDENTITY_HMAC_KEY?.trim() || undefined;
  }
  if (!activeKey) return null;

  const previousKey = process.env.QUOTA_IDENTITY_HMAC_KEY_PREVIOUS?.trim() || null;
  return {
    activeKeyVersion,
    activeKey,
    previousKeyVersion: previousKey ? previousKeyVersion : null,
    previousKey
  };
}

function buildGatewayAuthContext(request: {
  auth?: { uid?: string; token?: Record<string, unknown> } | null;
  app?: unknown;
}) {
  const verifiedIdentity = extractVerifiedAuthIdentity(request.auth);
  const appCheckVerified = Boolean(request.app) || IS_SAFE_LOCAL_DEMO_EMULATOR;
  const identityKeys = verifiedIdentity.uid
    ? resolveIdentityKeys({
        identity: verifiedIdentity,
        keyRing: readBoundQuotaHmacKeyRing(),
        requireVerifiedEmailForFreeQuota:
          ACTIVE_RUNTIME_CONFIG.requireVerifiedEmailForFreeQuota
      })
    : undefined;

  return {
    uid: verifiedIdentity.uid,
    appCheckVerified,
    identityKeys,
    authTimeSeconds: verifiedIdentity.authTimeSeconds
  };
}

function buildOptionalIdentityGatewayAuthContext(request: {
  auth?: { uid?: string; token?: Record<string, unknown> } | null;
  app?: unknown;
}) {
  const verifiedIdentity = extractVerifiedAuthIdentity(request.auth);
  const appCheckVerified = Boolean(request.app) || IS_SAFE_LOCAL_DEMO_EMULATOR;
  const keyRing = readBoundQuotaHmacKeyRing();
  const identityKeys =
    verifiedIdentity.uid && keyRing
      ? resolveIdentityKeys({
          identity: verifiedIdentity,
          keyRing,
          requireVerifiedEmailForFreeQuota:
            ACTIVE_RUNTIME_CONFIG.requireVerifiedEmailForFreeQuota
        })
      : undefined;

  return {
    uid: verifiedIdentity.uid,
    appCheckVerified,
    identityKeys,
    authTimeSeconds: verifiedIdentity.authTimeSeconds
  };
}

function createQuotaGatewayService(): AnalysisGatewayService {
  const db = getFirestore();
  const store = new FirestoreReservationStore(db, ACTIVE_RUNTIME_CONFIG);
  // En az yetki ilkesi: getQuotaStatusGateway asla Gemini gizli anahtarına erişmez.
  const provider = createSafeServerProvider({
    config: ACTIVE_RUNTIME_CONFIG,
    projectId: resolveRuntimeProjectId(),
    liveGeminiEnvFlag: "false",
    hasConfiguredSecret: false,
    apiKeyProvider: () => undefined
  });

  return new AnalysisGatewayService(store, provider, ACTIVE_RUNTIME_CONFIG);
}

function createAnalyzeGatewayService(): AnalysisGatewayService {
  const db = getFirestore();
  const store = new FirestoreReservationStore(db, ACTIVE_RUNTIME_CONFIG);
  const resolvedApiKey = readBoundGeminiApiKey();
  // Yalnızca analyzeDocumentGateway üretimde Secret Manager GEMINI_API_KEY ile canlı sağlayıcıyı kullanır;
  // yine de Firestore systemConfig/aiControl (fail-closed) + App Check + Auth + Kota + Privacy Shield zorunludur.
  const effectiveLiveFlag = IS_SAFE_LOCAL_DEMO_EMULATOR
    ? "false"
    : (process.env.ANLA_ENABLE_LIVE_GEMINI ?? "true");
  const provider = createSafeServerProvider({
    config: ACTIVE_RUNTIME_CONFIG,
    projectId: resolveRuntimeProjectId(),
    liveGeminiEnvFlag: effectiveLiveFlag,
    hasConfiguredSecret: Boolean(resolvedApiKey),
    apiKeyProvider: () => readBoundGeminiApiKey()
  });

  return new AnalysisGatewayService(store, provider, ACTIVE_RUNTIME_CONFIG);
}

function createAccountDeletionService(): AccountDeletionService {
  const db = getFirestore();
  const store = new FirestoreAccountDeletionStore(db, ACTIVE_RUNTIME_CONFIG);
  const authDeleter = new FirebaseAdminAuthDeleter(getAuth());
  return new AccountDeletionService(store, authDeleter, ACTIVE_RUNTIME_CONFIG);
}

const PLAY_RTDN_TOPIC =
  process.env.ANLA_PLAY_RTDN_TOPIC?.trim() || "anla-play-rtdn";

function createPlaySubscriptionsApiClient(): PlaySubscriptionsApiClient {
  const enableLivePlayApi =
    !IS_SAFE_LOCAL_DEMO_EMULATOR && process.env.ANLA_ENABLE_PLAY_BILLING_API === "true";
  return enableLivePlayApi
    ? new GooglePlayDeveloperApiClient()
    : new UnconfiguredPlaySubscriptionsApiClient();
}

function createBillingVerificationService(): PurchaseVerificationService {
  const db = getFirestore();
  const store = new FirestoreBillingVerificationStore(db, ACTIVE_RUNTIME_CONFIG);
  return new PurchaseVerificationService(
    store,
    createPlaySubscriptionsApiClient(),
    ACTIVE_RUNTIME_CONFIG
  );
}

function createPlayRtdnProcessor(): PlayRtdnProcessor {
  const db = getFirestore();
  const billingStore = new FirestoreBillingVerificationStore(db, ACTIVE_RUNTIME_CONFIG);
  const eventStore = new FirestoreRtdnEventStore(db);
  return new PlayRtdnProcessor(
    billingStore,
    eventStore,
    createPlaySubscriptionsApiClient()
  );
}

// NOT: Firebase Local Emulator Suite yerel App Check emülatörü sunmadığından,
// enforceAppCheck üretimde (anla-f9e70) HER ZAMAN true kalır; yalnızca izole
// demo-anla-local yerel emülatör testlerinde Auth Emulator çağrılarını sınamak için gevşetilir.
const CALLABLE_OPTIONS = {
  region: CLOSED_TEST_PRODUCTION_CONFIG.region,
  enforceAppCheck: IS_SAFE_LOCAL_DEMO_EMULATOR
    ? false
    : CLOSED_TEST_PRODUCTION_CONFIG.enforceAppCheck,
  minInstances: CLOSED_TEST_PRODUCTION_CONFIG.minInstances,
  maxInstances: CLOSED_TEST_PRODUCTION_CONFIG.maxInstances,
  concurrency: CLOSED_TEST_PRODUCTION_CONFIG.concurrency,
  timeoutSeconds: CLOSED_TEST_PRODUCTION_CONFIG.timeoutSeconds,
  memory: CLOSED_TEST_PRODUCTION_CONFIG.memory,
  cpu: CLOSED_TEST_PRODUCTION_CONFIG.cpu
} as const;

const IDENTITY_LEDGER_CALLABLE_OPTIONS = {
  ...CALLABLE_OPTIONS,
  ...(IS_SAFE_LOCAL_DEMO_EMULATOR ? {} : { secrets: [QUOTA_IDENTITY_HMAC_KEY_SECRET] })
};

const ANALYZE_CALLABLE_OPTIONS = {
  ...CALLABLE_OPTIONS,
  // GEMINI_API_KEY bağlamı YALNIZCA analyzeDocumentGateway için tanımlıdır.
  ...(IS_SAFE_LOCAL_DEMO_EMULATOR
    ? {}
    : { secrets: [GEMINI_API_KEY_SECRET, QUOTA_IDENTITY_HMAC_KEY_SECRET] })
};

export const getQuotaStatusGateway = onCall(IDENTITY_LEDGER_CALLABLE_OPTIONS, async (request) => {
  try {
    const authCtx = buildGatewayAuthContext(request);
    const service = createQuotaGatewayService();
    return await service.getQuotaStatus(authCtx);
  } catch (err) {
    if (err instanceof GatewayError) {
      logger.warn("getQuotaStatusGateway rejected", { code: err.code });
      throw new HttpsError(toHttpsErrorCode(err.code), err.userMessage, {
        gatewayCode: err.code,
        retryable: err.retryable
      });
    }
    logger.error("getQuotaStatusGateway unexpected error");
    throw new HttpsError("internal", "Kota bilgisi şu anda alınamadı.");
  }
});

// En az yetki ilkesi: registerDocumentScanGateway ve consumeDocumentFeatureGateway
// GEMINI_API_KEY sırrına veya canlı Gemini sağlayıcısına erişmez; yalnızca belge tarama ve
// yerel özellik haklarını kalıcı kota defteri ile atomik Firestore transaction içinde yönetir.
export const registerDocumentScanGateway = onCall(
  IDENTITY_LEDGER_CALLABLE_OPTIONS,
  async (request) => {
    const payload = (request.data ?? {}) as RegisterDocumentScanPayload;

    try {
      const authCtx = buildGatewayAuthContext(request);
      const service = createQuotaGatewayService();
      logger.info("registerDocumentScanGateway invoked", {
        extractionFeature: payload.extractionFeature ?? "UNKNOWN",
        hasOperationId: Boolean(payload.operationId)
      });
      return await service.registerDocumentScan(authCtx, payload);
    } catch (err) {
      if (err instanceof GatewayError) {
        logger.warn("registerDocumentScanGateway rejected", { code: err.code });
        throw new HttpsError(toHttpsErrorCode(err.code), err.userMessage, {
          gatewayCode: err.code,
          retryable: err.retryable
        });
      }
      logger.error("registerDocumentScanGateway unexpected error");
      throw new HttpsError("internal", "Belge tarama kaydı şu anda tamamlanamadı.");
    }
  }
);

export const consumeDocumentFeatureGateway = onCall(
  IDENTITY_LEDGER_CALLABLE_OPTIONS,
  async (request) => {
    const payload = (request.data ?? {}) as ConsumeDocumentFeaturePayload;

    try {
      const authCtx = buildGatewayAuthContext(request);
      const service = createQuotaGatewayService();
      logger.info("consumeDocumentFeatureGateway invoked", {
        featureKey: payload.featureKey ?? "UNKNOWN",
        hasOperationId: Boolean(payload.operationId)
      });
      return await service.consumeDocumentFeature(authCtx, payload);
    } catch (err) {
      if (err instanceof GatewayError) {
        logger.warn("consumeDocumentFeatureGateway rejected", { code: err.code });
        throw new HttpsError(toHttpsErrorCode(err.code), err.userMessage, {
          gatewayCode: err.code,
          retryable: err.retryable
        });
      }
      logger.error("consumeDocumentFeatureGateway unexpected error");
      throw new HttpsError("internal", "Belge özellik hakkı şu anda güncellenemedi.");
    }
  }
);

export const analyzeDocumentGateway = onCall(ANALYZE_CALLABLE_OPTIONS, async (request) => {
  const payload = (request.data ?? {}) as AnalysisRequestPayload;

  try {
    const authCtx = buildGatewayAuthContext(request);
    const service = createAnalyzeGatewayService();
    // Gizlilik kuralı: Belge metni, e-posta, parmak izi veya kişisel içerik ASLA loglanmaz.
    logger.info("analyzeDocumentGateway invoked", {
      operationType: payload.operationType ?? "UNKNOWN",
      hasOperationId: Boolean(payload.operationId)
    });
    return await service.analyzeDocument(authCtx, payload);
  } catch (err) {
    if (err instanceof GatewayError) {
      logger.warn("analyzeDocumentGateway rejected", { code: err.code });
      throw new HttpsError(toHttpsErrorCode(err.code), err.userMessage, {
        gatewayCode: err.code,
        retryable: err.retryable,
        retryAfterSeconds: err.retryAfterSeconds
      });
    }
    logger.error("analyzeDocumentGateway unexpected error");
    throw new HttpsError("internal", "Belge analizi sırasında bir sunucu hatası oluştu.");
  }
});

// Güvenli, atomik ve idempotent sunucu hesap silme geçidi:
// - Kullanıcının kişisel Firestore kayıtlarını ve Firebase Auth hesabını siler.
// - Ücretsiz hak suistimalini önlemek için yalnızca gizlilik-minimal HMAC kimlik defterindeki
//   tüketilmiş ücretsiz hak sayacını korur (ham e-posta/belge içermez).
// - Aktif Google Play aboneliğini otomatik iptal etmez; token replay kilidini korur.
export const deleteAccountGateway = onCall(IDENTITY_LEDGER_CALLABLE_OPTIONS, async (request) => {
  try {
    const authCtx = buildGatewayAuthContext(request);
    const service = createAccountDeletionService();
    logger.info("deleteAccountGateway invoked");
    return await service.deleteAccount(authCtx);
  } catch (err) {
    if (err instanceof GatewayError) {
      logger.warn("deleteAccountGateway rejected", { code: err.code });
      throw new HttpsError(toHttpsErrorCode(err.code), err.userMessage, {
        gatewayCode: err.code,
        retryable: err.retryable
      });
    }
    logger.error("deleteAccountGateway unexpected error");
    throw new HttpsError(
      "internal",
      "Hesap silme işlemi şu anda tamamlanamadı. Lütfen internet bağlantınızı kontrol edip tekrar deneyin."
    );
  }
});

// V11 Eski İstemci Doğrudan Auth Silme (Bypass) Koruması:
// Eski bir istemci `deleteAccountGateway` yerine doğrudan Firebase Auth `user.delete()` çağırırsa
// bu sunucu tetikleyicisi otomatik çalışır, `quotaIdentityLedger` defterini mühürler,
// `deletedAccounts/{uid}` kaydını yazar ve kişisel Firestore verilerini temizler.
// V12 istemcisinde zaten `deleteAccountGateway` çağrıldığı için tam idempotent çalışır.
// En az yetki ilkesi: GEMINI_API_KEY sırrına ASLA erişmez.
export const onAuthUserDeletedCleanup = functionsV1
  .region(CLOSED_TEST_PRODUCTION_CONFIG.region)
  .runWith({
    ...(IS_SAFE_LOCAL_DEMO_EMULATOR ? {} : { secrets: [QUOTA_IDENTITY_HMAC_KEY_SECRET] }),
    maxInstances: CLOSED_TEST_PRODUCTION_CONFIG.maxInstances,
    memory: "256MB",
    timeoutSeconds: CLOSED_TEST_PRODUCTION_CONFIG.timeoutSeconds
  })
  .auth.user()
  .onDelete(async (user) => {
    const uid = user.uid?.trim() ?? "";
    if (!uid) return;

    const verifiedIdentity = extractVerifiedIdentityFromUserRecord({
      uid,
      email: user.email,
      emailVerified: user.emailVerified,
      providerData: user.providerData
    });

    const identityKeys = resolveIdentityKeys({
      identity: verifiedIdentity,
      keyRing: readBoundQuotaHmacKeyRing(),
      requireVerifiedEmailForFreeQuota:
        ACTIVE_RUNTIME_CONFIG.requireVerifiedEmailForFreeQuota
    });

    const service = createAccountDeletionService();
    const res = await service.handleDirectAuthUserDeleted({
      uid,
      identityKeys
    });
    logger.info("onAuthUserDeletedCleanup completed", {
      quotaHistoryPreserved: res.quotaHistoryPreservedForAntiAbuse,
      hadActiveGooglePlaySubscription: res.hadActiveGooglePlaySubscription
    });
  });

// FAZ 6 + V12: Sunucu yetkili Google Play satın alma doğrulama geçidi.
// En az yetki ilkesi: GEMINI_API_KEY sırrına ASLA erişmez; ayrıca QUOTA_IDENTITY_HMAC_KEY
// henüz canlı Secret Manager'da tanımlı değilken normal abonelik doğrulama ve geri yükleme
// akışını bloke etmez (anahtar mevcutsa Identity-Bound Safe Restore otomatik etkinleşir).
export const verifyGooglePlayPurchaseGateway = onCall(
  CALLABLE_OPTIONS,
  async (request) => {
    const service = createBillingVerificationService();
    const payload = (request.data ?? {}) as VerifyGooglePlayPurchasePayload;

    try {
      const authCtx = buildOptionalIdentityGatewayAuthContext(request);
      logger.info("verifyGooglePlayPurchaseGateway invoked", {
        productId: typeof payload.productId === "string" ? payload.productId : "UNKNOWN",
        hasOperationId: Boolean(payload.operationId)
      });
      return await service.verifyGooglePlayPurchase(authCtx, payload);
    } catch (err) {
      if (err instanceof GatewayError) {
        logger.warn("verifyGooglePlayPurchaseGateway rejected", { code: err.code });
        throw new HttpsError(toHttpsErrorCode(err.code), err.userMessage, {
          gatewayCode: err.code,
          retryable: err.retryable
        });
      }
      logger.error("verifyGooglePlayPurchaseGateway unexpected error");
      throw new HttpsError("internal", "Satın alma doğrulaması şu anda tamamlanamadı.");
    }
  }
);

// FAZ 6: Google Play Real-Time Developer Notifications (RTDN) Cloud Pub/Sub dinleyicisi.
// En az yetki ilkesi: GEMINI_API_KEY veya QUOTA_IDENTITY_HMAC_KEY sırrına erişmez; ham purchaseToken loglamaz.
export const handlePlayRtdnPubSub = onMessagePublished(
  {
    topic: PLAY_RTDN_TOPIC,
    region: CLOSED_TEST_PRODUCTION_CONFIG.region,
    minInstances: CLOSED_TEST_PRODUCTION_CONFIG.minInstances,
    maxInstances: CLOSED_TEST_PRODUCTION_CONFIG.maxInstances,
    concurrency: CLOSED_TEST_PRODUCTION_CONFIG.concurrency,
    timeoutSeconds: CLOSED_TEST_PRODUCTION_CONFIG.timeoutSeconds,
    memory: CLOSED_TEST_PRODUCTION_CONFIG.memory,
    cpu: CLOSED_TEST_PRODUCTION_CONFIG.cpu
  },
  async (event) => {
    const messageId = event.data?.message?.messageId || event.id || "";
    const dataBase64 = event.data?.message?.data || "";
    const processor = createPlayRtdnProcessor();
    const result = await processor.processPubSubMessage({
      messageId,
      dataBase64
    });
    logger.info("handlePlayRtdnPubSub completed", {
      messageId: result.messageId,
      outcome: result.outcome,
      notificationType: result.notificationType,
      tokenHashPrefix: result.tokenHashPrefix
    });
  }
);
