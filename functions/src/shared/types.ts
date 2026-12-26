/**
 * ANLA Sunucu Kota, Entitlement ve Güvenli AI Gateway veri sözleşmeleri (Faz 5.3).
 *
 * Gizlilik kuralı: Firestore belgelerinde ham OCR metni, ham belge içeriği,
 * dosya URI/yolu, API anahtarı, Auth token veya App Check token ASLA saklanmaz.
 */

export type PlanTier = "FREE" | "PLUS" | "PRO";

export type SubscriptionStatus =
  | "NONE"
  | "ACTIVE"
  | "GRACE_PERIOD"
  | "ON_HOLD"
  | "PAUSED"
  | "CANCELLED"
  | "EXPIRED"
  | "REVOKED";

export type EntitlementSource = "SERVER_VERIFIED" | "LOCAL_FREE" | "UNKNOWN";

export type AnalysisOperationType = "DOCUMENT_ANALYSIS" | "DOCUMENT_RAG" | "DOCUMENT_COMPARE";

export type OperationStatus =
  | "PENDING"
  | "RESERVED"
  | "PROCESSING"
  | "COMPLETED"
  | "FAILED"
  | "CANCELLED"
  | "EXPIRED"
  | "UNKNOWN";

export type GatewayErrorCode =
  | "UNAUTHENTICATED"
  | "APP_CHECK_FAILED"
  | "INVALID_REQUEST"
  | "QUOTA_EXHAUSTED"
  | "RATE_LIMITED"
  | "TOKEN_BUDGET_EXCEEDED"
  | "GLOBAL_LIMIT_EXCEEDED"
  | "KILL_SWITCH_ACTIVE"
  | "IDEMPOTENCY_CONFLICT"
  | "OPERATION_IN_PROGRESS"
  | "PROVIDER_UNAVAILABLE"
  | "PROVIDER_TIMEOUT"
  | "SAFETY_BLOCKED"
  | "INTERNAL_ERROR";

export interface UserQuotaDoc {
  uid: string;
  planTier: PlanTier;
  quotaVersion: number;
  freeUniqueDocumentLimit: number;
  consumedUniqueDocuments: number;
  remainingUniqueDocuments: number;
  activeOperationsCount: number;
  minuteWindowStartMs: number;
  minuteRequestCount: number;
  dayKeyUtc: string;
  dailyRequestCount: number;
  dailyTokenCount: number;
  monthKeyUtc: string;
  monthlyRequestCount: number;
  monthlyTokenCount: number;
  quotaPeriodStartMs: number;
  quotaPeriodEndMs: number | null;
  lastUpdatedAtMs: number;
  createdAtMs: number;
}

export interface UserEntitlementDoc {
  uid: string;
  tier: PlanTier;
  status: SubscriptionStatus;
  source: EntitlementSource;
  verifiedAtMs: number | null;
  validUntilMs: number | null;
  provider: "NONE" | "GOOGLE_PLAY";
  revision: number;
}

export interface DocumentFingerprintDoc {
  uid: string;
  fingerprint: string;
  clientReportedHash: string | null;
  firstConsumedAtMs: number;
  lastAnalyzedAtMs: number;
  analysisCount: number;
}

export interface UserOperationDoc {
  operationId: string;
  uid: string;
  requestFingerprint: string;
  documentFingerprint: string;
  operationType: AnalysisOperationType;
  status: OperationStatus;
  consumesUniqueDocumentSlot: boolean;
  reservedAtMs: number;
  completedAtMs: number | null;
  expirationAtMs: number;
  inputTokenEstimate: number;
  actualInputTokens: number | null;
  actualOutputTokens: number | null;
  thinkingTokens: number | null;
  provider: string;
  model: string;
  errorCategory: GatewayErrorCode | null;
}

export interface SystemAiControlDoc {
  aiEnabled: boolean;
  freeAnalysisEnabled: boolean;
  premiumAnalysisEnabled: boolean;
  maintenanceMode: boolean;
  maxGlobalDailyRequests: number;
  maxGlobalDailyTokens: number;
  updatedAtMs: number;
  /**
   * Kontrollü dahili test izolasyonu (GATE 10):
   * true olduğunda genel kullanıcılar (freeAnalysisEnabled değerinden bağımsız) engellenir;
   * yalnızca sunucu tarafından Firebase Auth request.auth.uid ile doğrulanan
   * allowedTestUids listesindeki hesap(lar) sıkı maxTestDailyRequests sınırıyla analiz yapabilir.
   */
  internalTestOnly?: boolean;
  allowedTestUids?: readonly string[];
  maxTestDailyRequests?: number;
}

export interface SystemUsageDailyDoc {
  dayKeyUtc: string;
  totalRequests: number;
  activeReservedRequests?: number;
  totalInputTokens: number;
  totalOutputTokens: number;
  totalThinkingTokens: number;
  totalTokens: number;
  updatedAtMs: number;
}

export interface AnalysisRequestPayload {
  operationId: string;
  operationType: AnalysisOperationType;
  clientDocumentHash?: string;
  text: string;
  secondaryText?: string;
  question?: string;
  locale?: string;
  /** Çoklu parça (uzun belge) akışlarında tek belge hakkı politikası için opsiyonel grup bilgisi */
  documentGroupId?: string;
  chunkIndex?: number;
  totalChunks?: number;
  isFinalSynthesis?: boolean;
}

export interface TokenUsageMetadata {
  promptTokenCount: number;
  candidatesTokenCount: number;
  thoughtsTokenCount: number;
  totalTokenCount: number;
}

export interface AnalysisResponsePayload {
  operationId: string;
  status: "COMPLETED";
  provider: string;
  model: string;
  documentFingerprint: string;
  reusedExistingResult: boolean;
  structuredJson: string;
  usage: TokenUsageMetadata;
  quotaSnapshot: QuotaSnapshotResponse;
}

export interface QuotaSnapshotResponse {
  uid: string;
  planTier: PlanTier;
  subscriptionStatus: SubscriptionStatus;
  entitlementSource: EntitlementSource;
  freeUniqueDocumentLimit: number;
  consumedUniqueDocuments: number;
  remainingUniqueDocuments: number;
  dailyRequestCount: number;
  dailyRequestLimit: number;
  dailyTokenCount: number;
  dailyTokenLimit: number;
  aiEnabled: boolean;
  verifiedAtMs: number;
}
