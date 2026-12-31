import {
  CostGuardConfig,
  computeWorstCaseReservation,
  isServerVerifiedTestUid,
  maxChunksForPlan,
  maxInputCharsForPlan,
  maxPagesForPlan,
  maxTotalDocumentCharsForPlan
} from "../config/costGuardConfig";
import { utcDayKey, utcMonthKey } from "../cost/tokenBudget";
import { GatewayError } from "../errors/gatewayErrors";
import {
  DocumentGroupManifestDoc,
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
  readonly reservedOutputTokens: number;
  readonly reservedThinkingTokens: number;
  readonly reservedTokenBudget: number;
  readonly reservedCostUsd: number;
}

export function assertChunkGroupPolicy(params: {
  readonly effectivePlan: PlanTier;
  readonly config: CostGuardConfig;
  readonly existingGroup: DocumentGroupManifestDoc | undefined;
  readonly reportedPageCount: number | null;
  readonly totalChunks: number | undefined;
  readonly chunkIndex: number | undefined;
  readonly isFinalSynthesis: boolean | undefined;
  readonly inputChars: number;
}): { readonly nextCumulativeChars: number; readonly nextSeenIndices: number[] } {
  const {
    effectivePlan,
    config,
    existingGroup,
    reportedPageCount,
    totalChunks,
    chunkIndex,
    isFinalSynthesis,
    inputChars
  } = params;

  const planMaxChunks = maxChunksForPlan(effectivePlan, config);
  const effectiveTotalChunks = totalChunks ?? 1;
  if (effectiveTotalChunks > planMaxChunks) {
    throw new GatewayError({
      code: "PAGE_LIMIT_EXCEEDED",
      userMessage: `Aktif planınızda bir belge en fazla ${planMaxChunks} parçaya bölünebilir (istenen: ${effectiveTotalChunks}).`,
      retryable: false
    });
  }

  if (existingGroup) {
    if (existingGroup.expectedTotalChunks !== effectiveTotalChunks) {
      throw new GatewayError({
        code: "INVALID_REQUEST",
        userMessage: "Aynı belge grubundaki parça sayısı önceki parçalarla uyuşmuyor."
      });
    }
    if (
      existingGroup.reportedPageCount !== null &&
      reportedPageCount !== null &&
      existingGroup.reportedPageCount !== reportedPageCount
    ) {
      throw new GatewayError({
        code: "INVALID_REQUEST",
        userMessage: "Aynı belge parçaları arasında tutarsız sayfa sayısı bildirildi."
      });
    }
    if (
      chunkIndex !== undefined &&
      !isFinalSynthesis &&
      existingGroup.seenChunkIndices.includes(chunkIndex)
    ) {
      throw new GatewayError({
        code: "IDEMPOTENCY_CONFLICT",
        userMessage: "Bu belge parçası daha önce işlendi."
      });
    }
  }

  const prevChars = existingGroup?.cumulativeContentChars ?? 0;
  const addedChars = isFinalSynthesis ? 0 : Math.max(0, inputChars);
  const nextCumulativeChars = prevChars + addedChars;
  const planMaxTotalChars = maxTotalDocumentCharsForPlan(effectivePlan, config);
  if (!isFinalSynthesis && nextCumulativeChars > planMaxTotalChars) {
    throw new GatewayError({
      code: "PAGE_LIMIT_EXCEEDED",
      userMessage: `Belgenin toplam metin hacmi aktif plan sınırını (${planMaxTotalChars} karakter) aşıyor.`,
      retryable: false
    });
  }

  const seenSet = new Set<number>(existingGroup?.seenChunkIndices ?? []);
  if (chunkIndex !== undefined && !isFinalSynthesis) {
    seenSet.add(chunkIndex);
  }

  return {
    nextCumulativeChars,
    nextSeenIndices: Array.from(seenSet).sort((a, b) => a - b)
  };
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

  const worstCase = computeWorstCaseReservation({
    model: config.economicModel,
    effectivePlan,
    estimatedInputTokens: input.estimatedInputTokens,
    config
  });
  const planMaxOutputTokens = worstCase.reservedOutputTokens;
  const reservedTokenBudget = worstCase.reservedTokenBudget;
  const reservedCostUsd = worstCase.reservedCostUsd;

  const inFlightGlobalTokens = Math.max(0, globalUsage.activeReservedTokens ?? 0);
  const effectiveGlobalTokenLimit = Math.min(
    aiControl.maxGlobalDailyTokens,
    config.maxGlobalDailyTokens
  );
  if (globalUsage.totalTokens + inFlightGlobalTokens + reservedTokenBudget > effectiveGlobalTokenLimit) {
    throw new GatewayError({
      code: "GLOBAL_LIMIT_EXCEEDED",
      userMessage: "Sistem günlük yapay zekâ token bütçesine ulaştı. Lütfen daha sonra tekrar deneyin.",
      retryable: true,
      retryAfterSeconds: 3600
    });
  }

  const effectiveDailyCostLimitUsd =
    aiControl.maxGlobalDailyCostUsd !== undefined && aiControl.maxGlobalDailyCostUsd >= 0
      ? Math.min(aiControl.maxGlobalDailyCostUsd, config.maxEstimatedDailyCostUsd)
      : config.maxEstimatedDailyCostUsd;
  const currentTotalCostUsd = Math.max(0, globalUsage.totalEstimatedCostUsd ?? 0);
  const inFlightCostUsd = Math.max(0, globalUsage.activeReservedCostUsd ?? 0);
  if (
    effectiveDailyCostLimitUsd > 0 &&
    currentTotalCostUsd + inFlightCostUsd + reservedCostUsd > effectiveDailyCostLimitUsd
  ) {
    throw new GatewayError({
      code: "GLOBAL_LIMIT_EXCEEDED",
      userMessage: "Sistem günlük yapay zekâ maliyet koruma eşiğine ulaştı. Lütfen daha sonra tekrar deneyin.",
      retryable: true,
      retryAfterSeconds: 3600
    });
  }

  // 2b. Premium kapasite koruması (opsiyonel FREE alt tavanı):
  // Yapılandırıldığında ücretsiz trafik yalnızca kendine ayrılan alt tavanı kullanır;
  // kalan global kapasite ödeme yapan PLUS ve PRO aboneleri için korunur.
  if (effectivePlan === "FREE" && !isInternalTestMode) {
    if (
      aiControl.maxFreeGlobalDailyRequests !== undefined &&
      aiControl.maxFreeGlobalDailyRequests >= 0
    ) {
      const freeReqs = Math.max(0, globalUsage.freeRequests ?? 0);
      const freeInFlightReqs = Math.max(0, globalUsage.freeActiveReservedRequests ?? 0);
      if (freeReqs + freeInFlightReqs >= aiControl.maxFreeGlobalDailyRequests) {
        throw new GatewayError({
          code: "GLOBAL_LIMIT_EXCEEDED",
          userMessage:
            "Ücretsiz yapay zekâ günlük sistem kapasitesi geçici olarak doldu. Hızlı özet çevrimdışı çalışmaya devam eder veya ANLA Plus/Pro ile öncelikli devam edebilirsiniz.",
          retryable: true,
          retryAfterSeconds: 3600
        });
      }
    }

    if (
      aiControl.maxFreeGlobalDailyCostUsd !== undefined &&
      aiControl.maxFreeGlobalDailyCostUsd >= 0
    ) {
      const freeCost = Math.max(0, globalUsage.freeEstimatedCostUsd ?? 0);
      const freeInFlightCost = Math.max(0, globalUsage.freeActiveReservedCostUsd ?? 0);
      if (freeCost + freeInFlightCost + reservedCostUsd > aiControl.maxFreeGlobalDailyCostUsd) {
        throw new GatewayError({
          code: "GLOBAL_LIMIT_EXCEEDED",
          userMessage:
            "Ücretsiz yapay zekâ günlük bütçe kotası geçici olarak doldu. Hızlı özet çevrimdışı çalışmaya devam eder veya ANLA Plus/Pro ile öncelikli devam edebilirsiniz.",
          retryable: true,
          retryAfterSeconds: 3600
        });
      }
    }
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
    maxOutputTokens: planMaxOutputTokens,
    reservedOutputTokens: worstCase.reservedOutputTokens,
    reservedThinkingTokens: worstCase.reservedThinkingTokens,
    reservedTokenBudget,
    reservedCostUsd
  };
}
