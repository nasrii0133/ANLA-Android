import { PlanTier, SystemAiControlDoc } from "../shared/types";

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
  readonly freeMaxPagesPerDocument: number;
  readonly plusMaxPagesPerDocument: number;
  readonly proMaxPagesPerDocument: number;
  readonly freeMaxInputChars: number;
  readonly plusMaxInputChars: number;
  readonly proMaxInputChars: number;
  /** Plan bazlı toplam belge kümülatif karakter ve parça sınırları (chunk bypass engeli) */
  readonly freeMaxTotalDocumentChars: number;
  readonly plusMaxTotalDocumentChars: number;
  readonly proMaxTotalDocumentChars: number;
  readonly freeMaxChunks: number;
  readonly plusMaxChunks: number;
  readonly proMaxChunks: number;
  readonly freeMaxOutputTokens: number;
  readonly plusMaxOutputTokens: number;
  readonly proMaxOutputTokens: number;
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
  readonly maxEstimatedCostPerOperationUsd: number;
  readonly maxEstimatedDailyCostUsd: number;
  readonly failClosedOnMissingConfig: boolean;
  readonly primaryModel: string;
  readonly economicModel: string;
  /** Ücretsiz kota defterine erişim için normal e-posta hesaplarında doğrulama zorunluluğu */
  readonly requireVerifiedEmailForFreeQuota: boolean;
  /** Kota suistimal önleme defteri veri saklama süresi (gün) — süresiz saklama varsaymaz */
  readonly quotaIdentityRetentionDays: number;
  /** Silinen UID yarış durumu mezar taşı saklama süresi (gün) */
  readonly deletedAccountTombstoneDays: number;
  /** Hesap silme işleminde sunucu tarafı yakın giriş (recent login) tazelik eşiği (saniye) */
  readonly accountDeletionRecentAuthMaxAgeSeconds: number;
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
  freeMaxPagesPerDocument: 5,
  plusMaxPagesPerDocument: 30,
  proMaxPagesPerDocument: 100,
  freeMaxInputChars: 20_000,
  plusMaxInputChars: 120_000,
  proMaxInputChars: 220_000,
  freeMaxTotalDocumentChars: 25_000,
  plusMaxTotalDocumentChars: 150_000,
  proMaxTotalDocumentChars: 600_000,
  freeMaxChunks: 2,
  plusMaxChunks: 3,
  proMaxChunks: 6,
  freeMaxOutputTokens: 2_048,
  plusMaxOutputTokens: 4_096,
  proMaxOutputTokens: 8_192,
  maxConcurrentPerUser: 1,
  maxRequestsPerMinutePerUser: 3,
  maxDailyRequestsPerUser: 20,
  maxInputChars: 20_000,
  maxDailyInputTokensPerUser: 100_000,
  maxGlobalDailyRequests: 100,
  maxGlobalDailyTokens: 500_000,
  maxOutputTokens: 8_192,
  thinkingBudgetTokens: 0,
  providerTimeoutMs: 50_000,
  reservationTtlMs: 90_000,
  maxChunksPerLongDocument: 10,
  maxEstimatedCostPerOperationUsd: 0.02,
  maxEstimatedDailyCostUsd: 0.25,
  failClosedOnMissingConfig: false,
  primaryModel: "gemini-3.5-flash-lite",
  economicModel: "gemini-3.5-flash-lite",
  requireVerifiedEmailForFreeQuota: true,
  quotaIdentityRetentionDays: 365,
  deletedAccountTombstoneDays: 7,
  accountDeletionRecentAuthMaxAgeSeconds: 300
};

/**
 * Kapalı test (Closed Test) ve ilk üretim geçişi için sıkılaştırılmış düşük maliyet profili.
 * - minInstances: 0 (boşta ücret yok)
 * - maxInstances: 5 (ani trafik tavanı)
 * - failClosedOnMissingConfig: true (config yoksa veya bozuksa 0 AI çağrısı)
 */
export const CLOSED_TEST_PRODUCTION_CONFIG: CostGuardConfig = {
  ...DEFAULT_COST_GUARD_CONFIG,
  maxInstances: 5,
  concurrency: 10,
  maxGlobalDailyRequests: 100,
  maxGlobalDailyTokens: 300_000,
  maxEstimatedCostPerOperationUsd: 0.01,
  maxEstimatedDailyCostUsd: 0.15,
  failClosedOnMissingConfig: true
};

export function maxPagesForPlan(plan: PlanTier, config: CostGuardConfig): number {
  switch (plan) {
    case "PRO":
      return config.proMaxPagesPerDocument;
    case "PLUS":
      return config.plusMaxPagesPerDocument;
    case "FREE":
    default:
      return config.freeMaxPagesPerDocument;
  }
}

export function maxInputCharsForPlan(plan: PlanTier, config: CostGuardConfig): number {
  switch (plan) {
    case "PRO":
      return config.proMaxInputChars;
    case "PLUS":
      return config.plusMaxInputChars;
    case "FREE":
    default:
      return config.freeMaxInputChars;
  }
}

export function maxTotalDocumentCharsForPlan(
  plan: PlanTier,
  config: CostGuardConfig
): number {
  switch (plan) {
    case "PRO":
      return config.proMaxTotalDocumentChars;
    case "PLUS":
      return config.plusMaxTotalDocumentChars;
    case "FREE":
    default:
      return config.freeMaxTotalDocumentChars;
  }
}

export function maxChunksForPlan(plan: PlanTier, config: CostGuardConfig): number {
  switch (plan) {
    case "PRO":
      return config.proMaxChunks;
    case "PLUS":
      return config.plusMaxChunks;
    case "FREE":
    default:
      return config.freeMaxChunks;
  }
}

export function maxOutputTokensForPlan(plan: PlanTier, config: CostGuardConfig): number {
  switch (plan) {
    case "PRO":
      return Math.min(config.proMaxOutputTokens, config.maxOutputTokens);
    case "PLUS":
      return Math.min(config.plusMaxOutputTokens, config.maxOutputTokens);
    case "FREE":
    default:
      return Math.min(config.freeMaxOutputTokens, config.maxOutputTokens);
  }
}

interface ModelRatePerMillionUsd {
  readonly inputUsd: number;
  readonly outputUsd: number;
}

const KNOWN_MODEL_RATES_USD: Record<string, ModelRatePerMillionUsd> = {
  "gemini-2.5-flash-lite": { inputUsd: 0.1, outputUsd: 0.4 },
  "gemini-3.5-flash-lite": { inputUsd: 0.3, outputUsd: 2.5 },
  "gemini-2.5-flash": { inputUsd: 0.3, outputUsd: 2.5 }
};

export function estimateOperationCostUsd(params: {
  readonly model: string;
  readonly inputTokens: number;
  readonly outputTokens: number;
  readonly thinkingTokens?: number;
}): number {
  // Bilinmeyen model adlarında muhafazakâr olarak yüksek fiyat katmanı esas alınır
  const rate = KNOWN_MODEL_RATES_USD[params.model] ?? { inputUsd: 0.3, outputUsd: 2.5 };
  const safeIn = Math.max(0, params.inputTokens);
  const safeOut = Math.max(0, params.outputTokens) + Math.max(0, params.thinkingTokens ?? 0);
  const usd = (safeIn / 1_000_000) * rate.inputUsd + (safeOut / 1_000_000) * rate.outputUsd;
  return Number(usd.toFixed(6));
}

/**
 * Gemini 3 ailesinde `thinkingLevel: "minimal"` gönderildiği ve düşünme tokenları output
 * katmanından ücretlendirildiği için rezervasyonda muhafazakâr minimal düşünme tamponu ayrılır.
 */
export const GEMINI3_MINIMAL_THINKING_RESERVE_TOKENS = 256;

export function reservedThinkingTokensForModel(
  model: string,
  config: CostGuardConfig
): number {
  const configured = Math.max(0, Math.floor(config.thinkingBudgetTokens));
  const normalized = model.trim().toLowerCase();
  if (normalized.startsWith("gemini-3")) {
    return Math.max(configured, GEMINI3_MINIMAL_THINKING_RESERVE_TOKENS);
  }
  return configured;
}

export interface WorstCaseReservationBudget {
  readonly reservedInputTokens: number;
  readonly reservedOutputTokens: number;
  readonly reservedThinkingTokens: number;
  readonly reservedTokenBudget: number;
  readonly reservedCostUsd: number;
}

/**
 * Gemini çağrısından ÖNCE Firestore transaction içinde ayrılacak plan-duyarlı en kötü senaryo
 * token ve maliyet rezervasyonunu hesaplar:
 * - FREE: 2.048 output token + düşünme tamponu
 * - PLUS: 4.096 output token + düşünme tamponu
 * - PRO:  8.192 output token + düşünme tamponu
 */
export function computeWorstCaseReservation(params: {
  readonly model: string;
  readonly effectivePlan: PlanTier;
  readonly estimatedInputTokens: number;
  readonly config: CostGuardConfig;
}): WorstCaseReservationBudget {
  const reservedInputTokens = Math.max(0, Math.ceil(params.estimatedInputTokens));
  const reservedOutputTokens = maxOutputTokensForPlan(params.effectivePlan, params.config);
  const reservedThinkingTokens = reservedThinkingTokensForModel(params.model, params.config);
  const reservedTokenBudget =
    reservedInputTokens + reservedOutputTokens + reservedThinkingTokens;
  const reservedCostUsd = estimateOperationCostUsd({
    model: params.model,
    inputTokens: reservedInputTokens,
    outputTokens: reservedOutputTokens,
    thinkingTokens: reservedThinkingTokens
  });

  return {
    reservedInputTokens,
    reservedOutputTokens,
    reservedThinkingTokens,
    reservedTokenBudget,
    reservedCostUsd
  };
}

export function createFailClosedAiControlDoc(nowMs: number): SystemAiControlDoc {
  return {
    aiEnabled: false,
    freeAnalysisEnabled: false,
    premiumAnalysisEnabled: false,
    maintenanceMode: true,
    maxGlobalDailyRequests: 0,
    maxGlobalDailyTokens: 0,
    updatedAtMs: nowMs,
    internalTestOnly: false,
    allowedTestUids: [],
    maxTestDailyRequests: 0
  };
}

/**
 * Sunucu tarafında doğrulanmış Firebase Auth UID'sinin kontrollü dahili test listesinde
 * olup olmadığını belirler. İstemciden gelen hiçbir alan dikkate alınmaz.
 */
export function isServerVerifiedTestUid(
  uid: string,
  aiControl: SystemAiControlDoc
): boolean {
  const cleanUid = uid.trim();
  if (!cleanUid) return false;
  if (aiControl.internalTestOnly !== true) return false;
  if (!Array.isArray(aiControl.allowedTestUids) || aiControl.allowedTestUids.length === 0) {
    return false;
  }
  return aiControl.allowedTestUids.includes(cleanUid);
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

  let internalTestOnly: boolean | undefined;
  if (rec.internalTestOnly !== undefined) {
    if (typeof rec.internalTestOnly !== "boolean") {
      return createFailClosedAiControlDoc(nowMs);
    }
    internalTestOnly = rec.internalTestOnly;
  }

  let allowedTestUids: string[] | undefined;
  if (rec.allowedTestUids !== undefined) {
    if (!Array.isArray(rec.allowedTestUids) || rec.allowedTestUids.length > 20) {
      return createFailClosedAiControlDoc(nowMs);
    }
    const deduped = new Set<string>();
    for (const item of rec.allowedTestUids) {
      if (typeof item !== "string") {
        return createFailClosedAiControlDoc(nowMs);
      }
      const trimmed = item.trim();
      if (!trimmed || trimmed.length > 128) {
        return createFailClosedAiControlDoc(nowMs);
      }
      deduped.add(trimmed);
    }
    allowedTestUids = Array.from(deduped);
  }

  let maxTestDailyRequests: number | undefined;
  if (rec.maxTestDailyRequests !== undefined) {
    if (
      typeof rec.maxTestDailyRequests !== "number" ||
      !Number.isFinite(rec.maxTestDailyRequests) ||
      rec.maxTestDailyRequests < 0
    ) {
      return createFailClosedAiControlDoc(nowMs);
    }
    maxTestDailyRequests = Math.floor(rec.maxTestDailyRequests);
  }

  let maxGlobalDailyCostUsd: number | undefined;
  if (rec.maxGlobalDailyCostUsd !== undefined) {
    if (
      typeof rec.maxGlobalDailyCostUsd !== "number" ||
      !Number.isFinite(rec.maxGlobalDailyCostUsd) ||
      rec.maxGlobalDailyCostUsd < 0
    ) {
      return createFailClosedAiControlDoc(nowMs);
    }
    maxGlobalDailyCostUsd = Number(rec.maxGlobalDailyCostUsd.toFixed(6));
  }

  let maxFreeGlobalDailyRequests: number | undefined;
  if (rec.maxFreeGlobalDailyRequests !== undefined) {
    if (
      typeof rec.maxFreeGlobalDailyRequests !== "number" ||
      !Number.isFinite(rec.maxFreeGlobalDailyRequests) ||
      rec.maxFreeGlobalDailyRequests < 0
    ) {
      return createFailClosedAiControlDoc(nowMs);
    }
    maxFreeGlobalDailyRequests = Math.floor(rec.maxFreeGlobalDailyRequests);
  }

  let maxFreeGlobalDailyCostUsd: number | undefined;
  if (rec.maxFreeGlobalDailyCostUsd !== undefined) {
    if (
      typeof rec.maxFreeGlobalDailyCostUsd !== "number" ||
      !Number.isFinite(rec.maxFreeGlobalDailyCostUsd) ||
      rec.maxFreeGlobalDailyCostUsd < 0
    ) {
      return createFailClosedAiControlDoc(nowMs);
    }
    maxFreeGlobalDailyCostUsd = Number(rec.maxFreeGlobalDailyCostUsd.toFixed(6));
  }

  return {
    aiEnabled: rec.aiEnabled as boolean,
    freeAnalysisEnabled: rec.freeAnalysisEnabled as boolean,
    premiumAnalysisEnabled: rec.premiumAnalysisEnabled as boolean,
    maintenanceMode: rec.maintenanceMode as boolean,
    maxGlobalDailyRequests: Math.floor(rec.maxGlobalDailyRequests as number),
    maxGlobalDailyTokens: Math.floor(rec.maxGlobalDailyTokens as number),
    ...(maxGlobalDailyCostUsd !== undefined ? { maxGlobalDailyCostUsd } : {}),
    ...(maxFreeGlobalDailyRequests !== undefined ? { maxFreeGlobalDailyRequests } : {}),
    ...(maxFreeGlobalDailyCostUsd !== undefined ? { maxFreeGlobalDailyCostUsd } : {}),
    updatedAtMs:
      typeof rec.updatedAtMs === "number" && Number.isFinite(rec.updatedAtMs)
        ? (rec.updatedAtMs as number)
        : nowMs,
    ...(internalTestOnly !== undefined ? { internalTestOnly } : {}),
    ...(allowedTestUids !== undefined ? { allowedTestUids } : {}),
    ...(maxTestDailyRequests !== undefined ? { maxTestDailyRequests } : {})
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
