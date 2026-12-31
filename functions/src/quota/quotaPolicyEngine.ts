import {
  CostGuardConfig,
  isServerVerifiedTestUid,
  maxInputCharsForPlan,
  maxOutputTokensForPlan,
  maxPagesForPlan
} from "../config/costGuardConfig";
import { utcDayKey, utcMonthKey } from "../cost/tokenBudget";
import { GatewayError } from "../errors/gatewayErrors";
import {
  PlanTier,
  SystemAiControlDoc,
  SystemUsageDailyDoc,
  UserEntitlementDoc,
  UserQuotaDoc
} from "../shared/types";

export interface QuotaPolicyCheckInput {
  readonly uid: string;
  readonly nowMs: number;
  readonly config: CostGuardConfig;
  readonly aiControl: SystemAiControlDoc;
  readonly globalUsage: SystemUsageDailyDoc;
  readonly userQuota: UserQuotaDoc;
  readonly entitlement: UserEntitlementDoc;
  readonly isKnownDocumentFingerprint: boolean;
  readonly isIntermediateChunk?: boolean;
  readonly estimatedInputTokens: number;
  readonly totalInputChars?: number;
  readonly pageCount?: number | null;
}

export interface QuotaPolicyEvaluation {
  readonly effectivePlan: PlanTier;
  readonly willConsumeUniqueDocumentSlot: boolean;
  readonly maxPagesPerDocument: number;
  readonly maxOutputTokens: number;
}

export function assertPlanPageLimit(
  effectivePlan: PlanTier,
  pageCount: number | null | undefined,
  config: CostGuardConfig
): number {
  const maxPages = maxPagesForPlan(effectivePlan, config);
  if (pageCount !== null && pageCount !== undefined && pageCount > maxPages) {
    const planLabel =
      effectivePlan === "PRO"
        ? "ANLA Pro"
        : effectivePlan === "PLUS"
          ? "ANLA Plus"
          : "Ücretsiz";
    const upgradeHint =
      effectivePlan === "FREE"
        ? " Daha uzun belgeler için ANLA Plus (30 sayfa) veya ANLA Pro (100 sayfa) planlarını inceleyebilirsiniz."
        : effectivePlan === "PLUS"
          ? " 100 sayfaya kadar belgeler için ANLA Pro planını inceleyebilirsiniz."
          : "";
    throw new GatewayError({
      code: "PAGE_LIMIT_EXCEEDED",
      userMessage: `${planLabel} planında tek belgede en fazla ${maxPages} sayfa desteklenmektedir (gönderilen belge: ${pageCount} sayfa).${upgradeHint}`,
      retryable: false
    });
  }
  return maxPages;
}

export function createInitialUserQuotaDoc(
  uid: string,
  nowMs: number,
  config: CostGuardConfig
): UserQuotaDoc {
  return {
    uid,
    planTier: "FREE",
    quotaVersion: 1,
    freeUniqueDocumentLimit: config.freeUniqueDocumentLimit,
    consumedUniqueDocuments: 0,
    remainingUniqueDocuments: config.freeUniqueDocumentLimit,
    activeOperationsCount: 0,
    minuteWindowStartMs: nowMs,
    minuteRequestCount: 0,
    dayKeyUtc: utcDayKey(nowMs),
    dailyRequestCount: 0,
    dailyTokenCount: 0,
    monthKeyUtc: utcMonthKey(nowMs),
    monthlyRequestCount: 0,
    monthlyTokenCount: 0,
    quotaPeriodStartMs: nowMs,
    quotaPeriodEndMs: null,
    lastUpdatedAtMs: nowMs,
    createdAtMs: nowMs
  };
}

export function createDefaultFreeEntitlementDoc(uid: string): UserEntitlementDoc {
  return {
    uid,
    tier: "FREE",
    status: "NONE",
    source: "SERVER_VERIFIED",
    verifiedAtMs: null,
    validUntilMs: null,
    provider: "NONE",
    revision: 1
  };
}

export function resolveEffectivePlan(
  entitlement: UserEntitlementDoc,
  expectedUid: string,
  nowMs: number
): PlanTier {
  if (!entitlement || entitlement.uid !== expectedUid) return "FREE";
  if (entitlement.tier === "FREE") return "FREE";
  if (entitlement.source !== "SERVER_VERIFIED") return "FREE";

  const activeStatuses = new Set(["ACTIVE", "GRACE_PERIOD", "CANCELLED"]);
  if (!activeStatuses.has(entitlement.status)) return "FREE";

  if (entitlement.validUntilMs !== null && nowMs >= entitlement.validUntilMs) {
    return "FREE";
  }

  return entitlement.tier;
}

export function normalizeQuotaWindows(
  quota: UserQuotaDoc,
  nowMs: number
): UserQuotaDoc {
  const currentDay = utcDayKey(nowMs);
  const currentMonth = utcMonthKey(nowMs);
  const minuteExpired = nowMs - quota.minuteWindowStartMs >= 60_000;

  return {
    ...quota,
    minuteWindowStartMs: minuteExpired ? nowMs : quota.minuteWindowStartMs,
    minuteRequestCount: minuteExpired ? 0 : quota.minuteRequestCount,
    dayKeyUtc: currentDay,
    dailyRequestCount: quota.dayKeyUtc === currentDay ? quota.dailyRequestCount : 0,
    dailyTokenCount: quota.dayKeyUtc === currentDay ? quota.dailyTokenCount : 0,
    monthKeyUtc: currentMonth,
    monthlyRequestCount: quota.monthKeyUtc === currentMonth ? quota.monthlyRequestCount : 0,
    monthlyTokenCount: quota.monthKeyUtc === currentMonth ? quota.monthlyTokenCount : 0
  };
}

export function evaluateServerQuotaPolicy(
  input: QuotaPolicyCheckInput
): QuotaPolicyEvaluation {
  const { nowMs, config, aiControl, globalUsage, entitlement, isKnownDocumentFingerprint } = input;

  // 1. Global acil durum kill switch ve bakım modu kontrolü (Gemini çağrısı sıfır maliyetle engellenir)
  if (aiControl.maintenanceMode || !aiControl.aiEnabled) {
    throw new GatewayError({
      code: "KILL_SWITCH_ACTIVE",
      userMessage: "Yapay zekâ analizi şu anda geçici olarak bakım modunda duraklatılmıştır."
    });
  }

  const effectivePlan = resolveEffectivePlan(entitlement, input.uid, nowMs);
  const maxPagesPerDocument = assertPlanPageLimit(effectivePlan, input.pageCount, config);

  const planMaxChars = maxInputCharsForPlan(effectivePlan, config);
  if (
    input.totalInputChars !== undefined &&
    input.totalInputChars > planMaxChars
  ) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: `Gönderilen metin aktif planın tek istek sınırını (${planMaxChars} karakter) aşıyor.`
    });
  }

  const isInternalTestMode = aiControl.internalTestOnly === true;
  const isAllowedTestAccount = isServerVerifiedTestUid(input.uid, aiControl);

  if (isInternalTestMode) {
    // Kontrollü dahili test izolasyonu: genel kullanıcılar KESİNLİKLE engellenir;
    // yalnızca sunucu tarafından request.auth.uid ile doğrulanan test hesabı geçebilir.
    // Test hesabı dahi premium yetkisi kazanmaz (effectivePlan korunur).
    if (!isAllowedTestAccount) {
      throw new GatewayError({
        code: "KILL_SWITCH_ACTIVE",
        userMessage: "Yapay zekâ analizi şu anda yalnızca kontrollü dahili test kapsamındadır."
      });
    }
    if (effectivePlan !== "FREE" && !aiControl.premiumAnalysisEnabled) {
      throw new GatewayError({
        code: "KILL_SWITCH_ACTIVE",
        userMessage: "Ücretli plan yapay zekâ servisi henüz etkinleştirilmemiştir."
      });
    }
  } else {
    if (effectivePlan === "FREE" && !aiControl.freeAnalysisEnabled) {
      throw new GatewayError({
        code: "KILL_SWITCH_ACTIVE",
        userMessage: "Ücretsiz yapay zekâ analizi şu anda geçici olarak duraklatılmıştır."
      });
    }

    if (effectivePlan !== "FREE" && !aiControl.premiumAnalysisEnabled) {
      throw new GatewayError({
        code: "KILL_SWITCH_ACTIVE",
        userMessage: "Ücretli plan yapay zekâ servisi henüz etkinleştirilmemiştir."
      });
    }
  }

  // 2. Global günlük istek ve token tavanı (aktif rezervasyonlar dahil — yarış durumlarına dayanıklı)
  const inFlightGlobalRequests = Math.max(0, globalUsage.activeReservedRequests ?? 0);
  const effectiveGlobalReqLimit = isInternalTestMode
    ? Math.min(
        aiControl.maxTestDailyRequests ?? 1,
        aiControl.maxGlobalDailyRequests,
        config.maxGlobalDailyRequests
      )
    : Math.min(aiControl.maxGlobalDailyRequests, config.maxGlobalDailyRequests);

  if (globalUsage.totalRequests + inFlightGlobalRequests >= effectiveGlobalReqLimit) {
    throw new GatewayError({
      code: "GLOBAL_LIMIT_EXCEEDED",
      userMessage: isInternalTestMode
        ? "Kontrollü dahili test günlük yapay zekâ çağrı sınırına ulaşıldı."
        : "Sistem günlük yapay zekâ işlem kapasitesine ulaştı. Lütfen daha sonra tekrar deneyin.",
      retryable: !isInternalTestMode,
      retryAfterSeconds: isInternalTestMode ? undefined : 3600
    });
  }

  const effectiveGlobalTokenLimit = Math.min(
    aiControl.maxGlobalDailyTokens,
    config.maxGlobalDailyTokens
  );
  if (globalUsage.totalTokens + input.estimatedInputTokens > effectiveGlobalTokenLimit) {
    throw new GatewayError({
      code: "GLOBAL_LIMIT_EXCEEDED",
      userMessage: "Sistem günlük yapay zekâ token bütçesine ulaştı. Lütfen daha sonra tekrar deneyin.",
      retryable: true,
      retryAfterSeconds: 3600
    });
  }

  // 3. Kullanıcı pencerelerini normalize et
  const normalizedQuota = normalizeQuotaWindows(input.userQuota, nowMs);

  // 4. Eşzamanlı işlem limiti
  if (normalizedQuota.activeOperationsCount >= config.maxConcurrentPerUser) {
    throw new GatewayError({
      code: "RATE_LIMITED",
      userMessage: "Aynı anda yalnızca bir yapay zekâ analizi çalıştırabilirsiniz.",
      retryable: true,
      retryAfterSeconds: 5
    });
  }

  // 5. Dakikalık ve günlük hız / token limitleri (aynı belge tekrarında dahi geçerlidir)
  // PRO kullanıcılar için teknik adil kullanım limitleri (10/dk, 150/gün) belge kotasından ayrı uygulanır;
  // 100 sayfalık uzun belge chunk+sentez akışı (en fazla 5 çağrı) kendi içinde rate-limit'e takılmaz.
  const effectiveMinuteLimit =
    effectivePlan === "PRO"
      ? Math.max(config.maxRequestsPerMinutePerUser, 10)
      : config.maxRequestsPerMinutePerUser;

  if (normalizedQuota.minuteRequestCount >= effectiveMinuteLimit) {
    throw new GatewayError({
      code: "RATE_LIMITED",
      userMessage: "Çok hızlı yapay zekâ isteği gönderdiniz. Lütfen bir dakika bekleyip tekrar deneyin.",
      retryable: true,
      retryAfterSeconds: 60
    });
  }

  const baseDailyLimit =
    effectivePlan === "PRO"
      ? Math.max(config.maxDailyRequestsPerUser, 150)
      : config.maxDailyRequestsPerUser;

  const effectiveUserDailyReqLimit = isInternalTestMode
    ? Math.min(aiControl.maxTestDailyRequests ?? 1, baseDailyLimit)
    : baseDailyLimit;

  if (normalizedQuota.dailyRequestCount >= effectiveUserDailyReqLimit) {
    throw new GatewayError({
      code: "RATE_LIMITED",
      userMessage: "Günlük yapay zekâ istek limitinize ulaştınız. Lütfen yarın tekrar deneyin.",
      retryable: false
    });
  }

  const effectiveUserDailyTokenLimit =
    effectivePlan === "PRO"
      ? Math.max(config.maxDailyInputTokensPerUser, 500_000)
      : config.maxDailyInputTokensPerUser;

  if (
    normalizedQuota.dailyTokenCount + input.estimatedInputTokens >
    effectiveUserDailyTokenLimit
  ) {
    throw new GatewayError({
      code: "TOKEN_BUDGET_EXCEEDED",
      userMessage: "Günlük yapay zekâ token bütçenize ulaştınız. Daha kısa bir belge deneyin veya yarın tekrar deneyin.",
      retryable: false
    });
  }

  // 6. Benzersiz belge kotası:
  // - FREE: toplam 5 benzersiz belge (aynı belge tekrarında tüketilmez)
  // - PLUS: aylık fatura dönemi başına 100 benzersiz belge (FREE sayacını sıfırlamaz)
  // - PRO: sayısal belge kotası yok (yalnızca yukarıdaki teknik adil kullanım limitleri geçerlidir)
  const needsUniqueDocumentEligibility =
    (effectivePlan === "FREE" || effectivePlan === "PLUS") && !isKnownDocumentFingerprint;

  if (
    effectivePlan === "FREE" &&
    needsUniqueDocumentEligibility &&
    normalizedQuota.consumedUniqueDocuments >= normalizedQuota.freeUniqueDocumentLimit
  ) {
    throw new GatewayError({
      code: "QUOTA_EXHAUSTED",
      userMessage: `Ücretsiz plandaki ${normalizedQuota.freeUniqueDocumentLimit} benzersiz belge hakkınız doldu.`,
      retryable: false
    });
  }

  if (effectivePlan === "PLUS" && needsUniqueDocumentEligibility) {
    const plusLimit =
      normalizedQuota.plusMonthlyDocumentLimit ?? config.plusMonthlyDocumentLimit;
    const sameCycle =
      Boolean(entitlement.currentCycleId) &&
      normalizedQuota.plusCycleId === entitlement.currentCycleId;
    const plusUsed = sameCycle ? (normalizedQuota.plusCycleUsedDocuments ?? 0) : 0;
    if (plusUsed >= plusLimit) {
      throw new GatewayError({
        code: "QUOTA_EXHAUSTED",
        userMessage: `ANLA Plus aylık ${plusLimit} benzersiz belge hakkınız doldu. Yeni fatura döneminde kotanız yenilenecektir.`,
        retryable: false
      });
    }
  }

  const willConsumeUniqueDocumentSlot =
    needsUniqueDocumentEligibility && !input.isIntermediateChunk;

  return {
    effectivePlan,
    willConsumeUniqueDocumentSlot,
    maxPagesPerDocument,
    maxOutputTokens: maxOutputTokensForPlan(effectivePlan, config)
  };
}
