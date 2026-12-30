import { getApps, initializeApp } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";
import { defineSecret } from "firebase-functions/params";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { onMessagePublished } from "firebase-functions/v2/pubsub";
import * as logger from "firebase-functions/logger";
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

// Google Cloud Secret Manager bağlamı (yalnızca analyzeDocumentGateway fonksiyonuna enjekte edilir;
// getQuotaStatusGateway gizli anahtara erişmez — en az yetki ilkesi).
const GEMINI_API_KEY_SECRET = defineSecret("GEMINI_API_KEY");

// Üretimde (anla-f9e70) HER ZAMAN CLOSED_TEST_PRODUCTION_CONFIG (minInstances=0, maxInstances=5,
// concurrency=10, failClosedOnMissingConfig=true) uygulanır.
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

function createQuotaGatewayService(): AnalysisGatewayService {
  const db = getFirestore();
  const store = new FirestoreReservationStore(db, ACTIVE_RUNTIME_CONFIG);
  // En az yetki ilkesi: getQuotaStatusGateway asla gizli anahtara veya canlı Gemini sağlayıcısına erişmez.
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

const ANALYZE_CALLABLE_OPTIONS = {
  ...CALLABLE_OPTIONS,
  // Google Cloud Secret Manager GEMINI_API_KEY bağlamı yalnızca analyzeDocumentGateway için tanımlıdır
  // (getQuotaStatusGateway gizli anahtara erişmez; demo-anla-local emülatöründe bağlı değildir).
  ...(IS_SAFE_LOCAL_DEMO_EMULATOR ? {} : { secrets: [GEMINI_API_KEY_SECRET] })
};

export const getQuotaStatusGateway = onCall(CALLABLE_OPTIONS, async (request) => {
  const uid = request.auth?.uid ?? "";
  const appCheckVerified = Boolean(request.app) || IS_SAFE_LOCAL_DEMO_EMULATOR;
  const service = createQuotaGatewayService();

  try {
    return await service.getQuotaStatus({ uid, appCheckVerified });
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
// yerel özellik haklarını atomik Firestore transaction ile yönetir (aiEnabled=false iken de çalışır).
export const registerDocumentScanGateway = onCall(CALLABLE_OPTIONS, async (request) => {
  const uid = request.auth?.uid ?? "";
  const appCheckVerified = Boolean(request.app) || IS_SAFE_LOCAL_DEMO_EMULATOR;
  const service = createQuotaGatewayService();
  const payload = (request.data ?? {}) as RegisterDocumentScanPayload;

  try {
    logger.info("registerDocumentScanGateway invoked", {
      extractionFeature: payload.extractionFeature ?? "UNKNOWN",
      hasOperationId: Boolean(payload.operationId)
    });
    return await service.registerDocumentScan({ uid, appCheckVerified }, payload);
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
});

export const consumeDocumentFeatureGateway = onCall(CALLABLE_OPTIONS, async (request) => {
  const uid = request.auth?.uid ?? "";
  const appCheckVerified = Boolean(request.app) || IS_SAFE_LOCAL_DEMO_EMULATOR;
  const service = createQuotaGatewayService();
  const payload = (request.data ?? {}) as ConsumeDocumentFeaturePayload;

  try {
    logger.info("consumeDocumentFeatureGateway invoked", {
      featureKey: payload.featureKey ?? "UNKNOWN",
      hasOperationId: Boolean(payload.operationId)
    });
    return await service.consumeDocumentFeature({ uid, appCheckVerified }, payload);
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
});

export const analyzeDocumentGateway = onCall(ANALYZE_CALLABLE_OPTIONS, async (request) => {
  const uid = request.auth?.uid ?? "";
  const appCheckVerified = Boolean(request.app) || IS_SAFE_LOCAL_DEMO_EMULATOR;
  const service = createAnalyzeGatewayService();
  const payload = (request.data ?? {}) as AnalysisRequestPayload;

  try {
    // Gizlilik kuralı: Belge metni veya kişisel içerik ASLA loglanmaz.
    logger.info("analyzeDocumentGateway invoked", {
      operationType: payload.operationType ?? "UNKNOWN",
      hasOperationId: Boolean(payload.operationId)
    });
    return await service.analyzeDocument({ uid, appCheckVerified }, payload);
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

// FAZ 6: Sunucu yetkili Google Play satın alma doğrulama geçidi.
// En az yetki ilkesi: GEMINI_API_KEY sırrına veya AI sağlayıcısına erişmez;
// ham purchaseToken loglanmaz; üretimde ANLA_ENABLE_PLAY_BILLING_API=true olmadan fail-closed davranır.
export const verifyGooglePlayPurchaseGateway = onCall(CALLABLE_OPTIONS, async (request) => {
  const uid = request.auth?.uid ?? "";
  const appCheckVerified = Boolean(request.app) || IS_SAFE_LOCAL_DEMO_EMULATOR;
  const service = createBillingVerificationService();
  const payload = (request.data ?? {}) as VerifyGooglePlayPurchasePayload;

  try {
    logger.info("verifyGooglePlayPurchaseGateway invoked", {
      productId: typeof payload.productId === "string" ? payload.productId : "UNKNOWN",
      hasOperationId: Boolean(payload.operationId)
    });
    return await service.verifyGooglePlayPurchase({ uid, appCheckVerified }, payload);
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
});

// FAZ 6: Google Play Real-Time Developer Notifications (RTDN) Cloud Pub/Sub dinleyicisi.
// En az yetki ilkesi: GEMINI_API_KEY sırrına erişmez; ham purchaseToken loglamaz;
// üretimde ANLA_ENABLE_PLAY_BILLING_API=true ve Pub/Sub topic onayı olmadan fail-closed çalışır.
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
