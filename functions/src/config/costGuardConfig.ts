import { SystemAiControlDoc } from "../shared/types";

/**
 * ANLA Cloud Functions 2nd Gen maliyet koruma (Cost Guard) ve kaynak yapılandırması.
 *
 * NOT: Buradaki tüm eşik değerleri başlangıç önerisidir; canlı trafik ve gerçek
 * usageMetadata ölçümleri sonrasında Firestore systemConfig/aiControl üzerinden
 * yeniden kalibre edilebilir.
 */
export interface CostGuardConfig {
  readonly region: string;
  readonly minInstances: number;
  readonly maxInstances: number;
  readonly concurrency: number;
  readonly timeoutSeconds: number;
  readonly memory: "256MiB" | "512MiB" | "1GiB";
  readonly cpu: number;
  readonly enforceAppCheck: boolean;
  readonly freeUniqueDocumentLimit: number;
  readonly plusMonthlyDocumentLimit: number;
  readonly maxConcurrentPerUser: number;
  readonly maxRequestsPerMinutePerUser: number;
  readonly maxDailyRequestsPerUser: number;
  readonly maxInputChars: number;
  readonly maxDailyInputTokensPerUser: number;
  readonly maxGlobalDailyRequests: number;
  readonly maxGlobalDailyTokens: number;
  readonly maxOutputTokens: number;
  readonly thinkingBudgetTokens: number;
  readonly providerTimeoutMs: number;
  readonly reservationTtlMs: number;
  readonly maxChunksPerLongDocument: number;
  readonly failClosedOnMissingConfig: boolean;
  readonly primaryModel: string;
  readonly economicModel: string;
}

export const DEFAULT_COST_GUARD_CONFIG: CostGuardConfig = {
  region: "europe-west1",
  minInstances: 0,
  maxInstances: 10,
  concurrency: 20,
  timeoutSeconds: 60,
  memory: "512MiB",
  cpu: 1,
  enforceAppCheck: true,
  freeUniqueDocumentLimit: 5,
  plusMonthlyDocumentLimit: 100,
  maxConcurrentPerUser: 1,
  maxRequestsPerMinutePerUser: 3,
  maxDailyRequestsPerUser: 20,
  maxInputChars: 20_000,
  maxDailyInputTokensPerUser: 100_000,
  maxGlobalDailyRequests: 100,
  maxGlobalDailyTokens: 500_000,
  maxOutputTokens: 2_048,
  thinkingBudgetTokens: 0,
  providerTimeoutMs: 50_000,
  reservationTtlMs: 90_000,
  maxChunksPerLongDocument: 10,
  failClosedOnMissingConfig: false,
  primaryModel: "gemini-3.5-flash-lite",
  economicModel: "gemini-2.5-flash-lite"
};

export function createFailClosedAiControlDoc(nowMs: number): SystemAiControlDoc {
  return {
    aiEnabled: false,
    freeAnalysisEnabled: false,
    premiumAnalysisEnabled: false,
    maintenanceMode: true,
    maxGlobalDailyRequests: 0,
    maxGlobalDailyTokens: 0,
    updatedAtMs: nowMs
  };
}

/**
 * systemConfig/aiControl belgesini bozuk/eksik alanlara karşı fail-closed olarak doğrular.
 * Bozuk veya geçersiz konfigürasyonda ücretli AI çağrısına izin verilmez.
 */
export function parseSystemAiControlSafely(
  raw: unknown,
  nowMs: number,
  failClosedOnMissing: boolean
): SystemAiControlDoc {
  if (raw === null || raw === undefined) {
    return failClosedOnMissing
      ? createFailClosedAiControlDoc(nowMs)
      : createDefaultAiControlDoc(nowMs);
  }
  if (typeof raw !== "object") {
    return createFailClosedAiControlDoc(nowMs);
  }
  const rec = raw as Record<string, unknown>;
  const validBooleans =
    typeof rec.aiEnabled === "boolean" &&
    typeof rec.freeAnalysisEnabled === "boolean" &&
    typeof rec.premiumAnalysisEnabled === "boolean" &&
    typeof rec.maintenanceMode === "boolean";
  const validNumbers =
    typeof rec.maxGlobalDailyRequests === "number" &&
    Number.isFinite(rec.maxGlobalDailyRequests) &&
    rec.maxGlobalDailyRequests >= 0 &&
    typeof rec.maxGlobalDailyTokens === "number" &&
    Number.isFinite(rec.maxGlobalDailyTokens) &&
    rec.maxGlobalDailyTokens >= 0;

  if (!validBooleans || !validNumbers) {
    return createFailClosedAiControlDoc(nowMs);
  }

  return {
    aiEnabled: rec.aiEnabled as boolean,
    freeAnalysisEnabled: rec.freeAnalysisEnabled as boolean,
    premiumAnalysisEnabled: rec.premiumAnalysisEnabled as boolean,
    maintenanceMode: rec.maintenanceMode as boolean,
    maxGlobalDailyRequests: Math.floor(rec.maxGlobalDailyRequests as number),
    maxGlobalDailyTokens: Math.floor(rec.maxGlobalDailyTokens as number),
    updatedAtMs:
      typeof rec.updatedAtMs === "number" && Number.isFinite(rec.updatedAtMs)
        ? (rec.updatedAtMs as number)
        : nowMs
  };
}

export function createDefaultAiControlDoc(nowMs: number): SystemAiControlDoc {
  return {
    aiEnabled: true,
    freeAnalysisEnabled: true,
    premiumAnalysisEnabled: false,
    maintenanceMode: false,
    maxGlobalDailyRequests: DEFAULT_COST_GUARD_CONFIG.maxGlobalDailyRequests,
    maxGlobalDailyTokens: DEFAULT_COST_GUARD_CONFIG.maxGlobalDailyTokens,
    updatedAtMs: nowMs
  };
}

export function isEmulatorEnvironment(): boolean {
  return (
    process.env.FUNCTIONS_EMULATOR === "true" ||
    Boolean(process.env.FIRESTORE_EMULATOR_HOST) ||
    Boolean(process.env.FIREBASE_AUTH_EMULATOR_HOST)
  );
}

export function isSafeDemoProjectId(projectId: string | undefined): boolean {
  if (!projectId) return false;
  return projectId.startsWith("demo-");
}
