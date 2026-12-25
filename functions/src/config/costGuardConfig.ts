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
  readonly reservationTtlMs: number;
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
  reservationTtlMs: 90_000,
  primaryModel: "gemini-3.5-flash-lite",
  economicModel: "gemini-2.5-flash-lite"
};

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
