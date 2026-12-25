import { getApps, initializeApp } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import * as logger from "firebase-functions/logger";
import {
  DEFAULT_COST_GUARD_CONFIG,
  isEmulatorEnvironment,
  isSafeDemoProjectId
} from "./config/costGuardConfig";
import { GatewayError, toHttpsErrorCode } from "./errors/gatewayErrors";
import { AnalysisGatewayService } from "./gateway/analysisGatewayService";
import { FirestoreReservationStore } from "./operations/reservationService";
import {
  DisabledLiveGeminiProvider,
  MockGeminiProvider,
  ServerAiProvider
} from "./providers/aiProvider";
import { AnalysisRequestPayload } from "./shared/types";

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

function createGatewayService(): AnalysisGatewayService {
  const db = getFirestore();
  const store = new FirestoreReservationStore(db, DEFAULT_COST_GUARD_CONFIG);

  // Güvenlik kilidi: Faz 5.4'te yalnızca izole demo-anla-local emülatöründe MockGeminiProvider kullanılır.
  // Üretim ortamında canlı ücretli Gemini çağrısı açık onay olmadan çalışmaz.
  const provider: ServerAiProvider = IS_SAFE_LOCAL_DEMO_EMULATOR
    ? new MockGeminiProvider("SUCCESS")
    : new DisabledLiveGeminiProvider(DEFAULT_COST_GUARD_CONFIG);

  return new AnalysisGatewayService(store, provider, DEFAULT_COST_GUARD_CONFIG);
}

// NOT: Firebase Local Emulator Suite yerel App Check emülatörü sunmadığından,
// enforceAppCheck üretimde (anla-f9e70) HER ZAMAN true kalır; yalnızca izole
// demo-anla-local yerel emülatör testlerinde Auth Emulator çağrılarını sınamak için gevşetilir.
const CALLABLE_OPTIONS = {
  region: DEFAULT_COST_GUARD_CONFIG.region,
  enforceAppCheck: IS_SAFE_LOCAL_DEMO_EMULATOR
    ? false
    : DEFAULT_COST_GUARD_CONFIG.enforceAppCheck,
  minInstances: DEFAULT_COST_GUARD_CONFIG.minInstances,
  maxInstances: DEFAULT_COST_GUARD_CONFIG.maxInstances,
  concurrency: DEFAULT_COST_GUARD_CONFIG.concurrency,
  timeoutSeconds: DEFAULT_COST_GUARD_CONFIG.timeoutSeconds,
  memory: DEFAULT_COST_GUARD_CONFIG.memory,
  cpu: DEFAULT_COST_GUARD_CONFIG.cpu
} as const;

export const getQuotaStatusGateway = onCall(CALLABLE_OPTIONS, async (request) => {
  const uid = request.auth?.uid ?? "";
  const appCheckVerified = Boolean(request.app) || isEmulatorEnvironment();
  const service = createGatewayService();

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

export const analyzeDocumentGateway = onCall(CALLABLE_OPTIONS, async (request) => {
  const uid = request.auth?.uid ?? "";
  const appCheckVerified = Boolean(request.app) || isEmulatorEnvironment();
  const service = createGatewayService();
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
