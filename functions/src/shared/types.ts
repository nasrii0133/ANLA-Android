/**
 * ANLA Sunucu Kota, Entitlement ve Güvenli AI Gateway veri sözleşmeleri (Faz 5.3 / GATE 12 v2).
 *
 * Belge-merkezli kota politikası:
 * - 1 benzersiz belge = 1 ana tarama hakkı (FREE limit: 5 benzersiz belge).
 * - Aynı belge tekrarı yeni ana tarama hakkı tüketmez.
 * - Her belge kendi bağımsız özellik haklarına (limit = 1) sahiptir.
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

export type GatewayOperationKind =
  | AnalysisOperationType
  | "DOCUMENT_SCAN"
  | "DOCUMENT_FEATURE_CONSUME"
  | "BILLING_PURCHASE_VERIFY";

export type DocumentFeatureKey =
  | "ocrExtraction"
  | "pdfProcessing"
  | "docxProcessing"
  | "txtProcessing"
  | "quickSummary"
  | "pdfExport"
  | "aiAnalysis"
  | "documentQa"
  | "comparison";

export type LocalDocumentFeatureKey =
  | "ocrExtraction"
  | "pdfProcessing"
  | "docxProcessing"
  | "txtProcessing"
  | "quickSummary"
  | "pdfExport";

export type AiDocumentFeatureKey = "aiAnalysis" | "documentQa" | "comparison";

export interface DocumentFeatureRightDoc {
  limit: number;
  used: number;
  lastUsedAtMs: number | null;
}

export type DocumentFeatureRightsMap = Partial<
  Record<DocumentFeatureKey, DocumentFeatureRightDoc>
>;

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
  | "ACCOUNT_DELETED"
  | "REQUIRES_RECENT_LOGIN"
  | "EMAIL_VERIFICATION_REQUIRED"
  | "APP_CHECK_FAILED"
  | "INVALID_REQUEST"
  | "PAGE_LIMIT_EXCEEDED"
  | "QUOTA_EXHAUSTED"
  | "FEATURE_RIGHT_EXHAUSTED"
  | "RATE_LIMITED"
  | "TOKEN_BUDGET_EXCEEDED"
  | "GLOBAL_LIMIT_EXCEEDED"
  | "KILL_SWITCH_ACTIVE"
  | "IDEMPOTENCY_CONFLICT"
  | "OPERATION_IN_PROGRESS"
  | "PURCHASE_TOKEN_OWNERSHIP_CONFLICT"
  | "BILLING_VERIFICATION_FAILED"
  | "BILLING_PROVIDER_UNCONFIGURED"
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
  /** FAZ 6: PLUS aylık dönem benzersiz belge kotası (FREE kullanımını asla sıfırlamaz) */
  plusMonthlyDocumentLimit?: number;
  plusCycleId?: string | null;
  plusCycleUsedDocuments?: number;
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
  /** FAZ 6: Google Play abonelik meta verileri (ham purchaseToken ASLA saklanmaz) */
  productId?: string | null;
  basePlanId?: string | null;
  autoRenewing?: boolean;
  purchaseTokenHash?: string | null;
  latestOrderIdHash?: string | null;
  acknowledgementState?: "PENDING" | "ACKNOWLEDGED" | "NOT_REQUIRED";
  currentCycleId?: string | null;
  lastRtdnEventTimeMs?: number | null;
  updatedAtMs?: number;
}

/**
 * FAZ 6 — Sunucu içi satın alma belirteci sahiplik kaydı (`purchaseTokens/{tokenHash}`).
 * İstemci erişimine tamamen kapalıdır; çapraz hesap tekrar kullanımını (cross-account replay) engeller.
 * Ham purchaseToken ASLA saklanmaz; yalnızca SHA-256 hash kullanılır.
 */
export interface PurchaseTokenOwnershipDoc {
  tokenHash: string;
  uid: string;
  packageName: string;
  productId: string;
  tier: PlanTier;
  status: SubscriptionStatus;
  firstVerifiedAtMs: number;
  lastVerifiedAtMs: number;
  validUntilMs: number | null;
  autoRenewing: boolean;
  acknowledgedByServer: boolean;
  latestOrderIdHash: string | null;
  lastEventTimeMs: number | null;
  currentCycleId: string | null;
  /** Yükseltme/düşürme (linkedPurchaseToken) sonrası eski tokenın yeni tokenla değiştirildiğini işaretler */
  replacedByTokenHash?: string | null;
  /** Hesap silinmişse sahiplik kilidini koruyarak (replay engeli) silinme zamanını kaydeder */
  ownerAccountDeletedAtMs?: number | null;
  /**
   * Aynı doğrulanmış kimlik ile hesabı yeniden oluşturan gerçek ücretli müşterinin
   * aktif Google Play aboneliğini güvenle geri yükleyebilmesi için HMAC-SHA256 parmak izleri.
   * Ham e-posta ASLA saklanmaz; farklı kullanıcıların token ele geçirmesi engellenir.
   */
  ownerEmailFingerprint?: string | null;
  ownerGoogleSubFingerprint?: string | null;
  restoredFromDeletedUid?: string | null;
  restoredAtMs?: number | null;
}

/**
 * Kalıcı ve gizlilik odaklı ücretsiz kota suistimal önleme defteri (`quotaIdentityLedger/{identityFingerprint}`).
 *
 * - İstemci erişimine tamamen kapalıdır (Firestore Rules: allow read, write: if false).
 * - Ham e-posta, ad-soyad, belge metni, OCR metni, token, IP veya donanım kimliği ASLA içermez.
 * - Yalnızca sunucu anahtarlı HMAC-SHA256 parmak iziyle indekslenir.
 * - Belirli saklama süresi (`retentionExpiresAtMs` + native Firestore Timestamp `expireAt`) taşır.
 * - `consumedDocKeyedHashes`: En fazla `freeUniqueDocumentLimit` (5) adet anahtarlı HMAC belge
 *   belirteci tutar; hesap silme + yeniden kayıt sonrası aynı belgede haksız çift kredi düşmesini
 *   önler ve kimlik birleştirmede (Email + Google SUB) eksiksiz küme birleşimi sağlar.
 */
export interface QuotaIdentityLedgerDoc {
  fingerprintVersion: number;
  keyVersion: string;
  identityType: "VERIFIED_EMAIL" | "GOOGLE_SUB";
  freeUniqueDocumentLimit: number;
  consumedUniqueDocuments: number;
  /** En fazla 5 adet anahtarlı HMAC-SHA256 belge belirteci (sıfır belge metni / sıfır dosya adı) */
  consumedDocKeyedHashes?: string[];
  /** Aynı doğrulanmış kimlik için eşzamanlı rezervasyonların son krediyi aşmasını önler */
  activeFreeSlotReservations: number;
  initialGrantIssuedAtMs: number;
  currentBoundUid: string | null;
  boundUidCount: number;
  deletionCount: number;
  lastDeletedAtMs: number | null;
  lastActivityAtMs: number;
  retentionExpiresAtMs: number;
  /** Firestore Native TTL politikası için gerçek Timestamp alanı (Firestore yazımlarında otomatik eklenir) */
  expireAt?: unknown;
  updatedAtMs: number;
}

/**
 * Hesap silme yarış durumu koruması (`deletedAccounts/{uid}`).
 * - İstemci erişimine tamamen kapalıdır.
 * - Kısa süreli mezar taşı (tombstone) kaydıyla silinmekte/silinmiş UID'den gelen geç kalmış
 *   ID token veya paralel tarama isteklerini atomik olarak engeller.
 */
export interface DeletedAccountTombstoneDoc {
  uid: string;
  status: "DELETING" | "DELETED";
  startedAtMs: number;
  completedAtMs: number | null;
  hadActiveGooglePlaySubscription: boolean;
  retentionExpiresAtMs: number;
  /** Firestore Native TTL politikası için gerçek Timestamp alanı (Firestore yazımlarında otomatik eklenir) */
  expireAt?: unknown;
}

export interface DeleteAccountResponse {
  status: "DELETED";
  deletedPersonalData: boolean;
  quotaHistoryPreservedForAntiAbuse: boolean;
  hadActiveGooglePlaySubscription: boolean;
  deletedAtMs: number;
}

/**
 * FAZ 6 — RTDN ve satın alma doğrulama denetim/idempotency kaydı (`subscriptionEvents/{eventId}`).
 * İstemci erişimine tamamen kapalıdır; ham purchaseToken içermez.
 */
export interface SubscriptionEventAuditDoc {
  eventId: string;
  source: "CALLABLE" | "RTDN";
  notificationType: number | null;
  tokenHashPrefix: string;
  uid: string | null;
  eventTimeMs: number;
  processedAtMs: number;
  outcome: string;
}

export interface VerifyGooglePlayPurchasePayload {
  operationId: string;
  packageName: string;
  productId: string;
  purchaseToken: string;
  basePlanId?: string;
  orderId?: string;
}

export interface VerifyGooglePlayPurchaseResponse {
  operationId: string;
  verificationStatus: SubscriptionStatus | "PENDING" | "INVALID";
  effectivePlan: PlanTier;
  acknowledgedByServer: boolean;
  reusedExistingVerification: boolean;
  productId: string | null;
  validUntilMs: number | null;
  autoRenewing: boolean;
  currentCycleId: string | null;
  userMessage: string;
  quotaSnapshot: QuotaSnapshotResponse;
}

export interface DocumentFingerprintDoc {
  uid: string;
  fingerprint: string;
  clientReportedHash: string | null;
  firstConsumedAtMs: number;
  lastAnalyzedAtMs: number;
  analysisCount: number;
  /** GATE 12 v2: Belge-merkezli ana tarama kaydı ve belge bazlı bağımsız özellik hakları */
  scanConsumed?: boolean;
  sourceFileHashes?: string[];
  features?: DocumentFeatureRightsMap;
}

export interface DocumentComparisonPairDoc {
  uid: string;
  pairId: string;
  documentFingerprints: [string, string];
  completedAtMs: number;
  lastAccessedAtMs: number;
}

export interface UserOperationDoc {
  operationId: string;
  uid: string;
  requestFingerprint: string;
  documentFingerprint: string;
  secondaryDocumentFingerprint?: string | null;
  comparisonPairFingerprint?: string | null;
  operationType: GatewayOperationKind;
  featureKey?: DocumentFeatureKey | null;
  status: OperationStatus;
  consumesUniqueDocumentSlot: boolean;
  reservedAtMs: number;
  completedAtMs: number | null;
  expirationAtMs: number;
  inputTokenEstimate: number;
  actualInputTokens: number | null;
  actualOutputTokens: number | null;
  thinkingTokens: number | null;
  /** Atomik global token & tahmini maliyet rezervasyonu (rollback / TTL kurtarma için) */
  reservedTokenBudget?: number;
  reservedOutputTokens?: number;
  reservedThinkingTokens?: number;
  reservedCostUsd?: number;
  /** Başlatılan ancak timeout/iptal/bozuk yanıtla biten çağrının muhafazakâr maliyet kaydı */
  incurredUncertainCostUsd?: number;
  /** Rezervasyon anındaki sunucu doğrulamalı plan (FREE vs PREMIUM sayaç geri alımı için) */
  effectivePlan?: PlanTier;
  documentGroupId?: string | null;
  chunkIndex?: number | null;
  totalChunks?: number | null;
  isIntermediateChunk?: boolean;
  inputChars?: number;
  provider: string;
  model: string;
  errorCategory: GatewayErrorCode | null;
}

/**
 * Uzun belge çoklu parça manifesti (`userDocumentGroups/{uid}_{groupId}`).
 * İstemci erişimine tamamen kapalıdır; ham belge metni ASLA saklanmaz.
 * Parçalar arası sayfa sayısı tutarlılığını, parça sayısını ve toplam kümülatif
 * karakter bütçesini sunucu tarafında atomik olarak denetler.
 */
export interface DocumentGroupManifestDoc {
  uid: string;
  groupId: string;
  effectivePlan: PlanTier;
  reportedPageCount: number | null;
  expectedTotalChunks: number;
  cumulativeContentChars: number;
  seenChunkIndices: number[];
  createdAtMs: number;
  updatedAtMs: number;
}

export interface SystemAiControlDoc {
  aiEnabled: boolean;
  freeAnalysisEnabled: boolean;
  premiumAnalysisEnabled: boolean;
  maintenanceMode: boolean;
  maxGlobalDailyRequests: number;
  maxGlobalDailyTokens: number;
  /** Opsiyonel canlı Firestore günlük tahmini maliyet üst sınırı (USD) */
  maxGlobalDailyCostUsd?: number;
  /** Opsiyonel Premium kapasite koruması: FREE trafiğin tüketebileceği günlük istek/maliyet üst sınırı */
  maxFreeGlobalDailyRequests?: number;
  maxFreeGlobalDailyCostUsd?: number;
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
  /** Eşzamanlı çoklu kullanıcı/instance yarışlarında global token aşımını önleyen atomik rezervasyon */
  activeReservedTokens?: number;
  /** Gerçek usageMetadata üzerinden birikimli tahmini günlük maliyet (USD) */
  totalEstimatedCostUsd?: number;
  /** Aktif işlemlerdeki en kötü senaryo tahmini maliyet rezervasyonu (USD) */
  activeReservedCostUsd?: number;
  /** Timeout/iptal/MAX_TOKENS gibi belirsiz sonuçlanan çağrılardan yazılan muhafazakâr maliyet (USD) */
  uncertainCostUsd?: number;
  uncertainCostOperations?: number;
  /** Ücretsiz vs ücretli trafik ayrımı (Premium kapasite koruması ve gözlemlenebilirlik) */
  freeRequests?: number;
  freeActiveReservedRequests?: number;
  freeEstimatedCostUsd?: number;
  freeActiveReservedCostUsd?: number;
  premiumRequests?: number;
  premiumEstimatedCostUsd?: number;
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
  secondaryClientDocumentHash?: string;
  text: string;
  secondaryText?: string;
  question?: string;
  locale?: string;
  /** Çoklu parça (uzun belge) akışlarında tek belge hakkı politikası için opsiyonel grup bilgisi */
  documentGroupId?: string;
  chunkIndex?: number;
  totalChunks?: number;
  isFinalSynthesis?: boolean;
  /** İstemcinin bildirdiği toplam belge sayfa sayısı (sunucu metin işaretleriyle de çapraz kontrol eder) */
  pageCount?: number;
}

export interface RegisterDocumentScanPayload {
  operationId: string;
  documentFingerprint: string;
  sourceFileHash?: string;
  extractionFeature: LocalDocumentFeatureKey;
  /** Belgenin gerçek sayfa sayısı (FREE=5, PLUS=30, PRO=100 sunucu doğrulaması için) */
  pageCount?: number;
}

export interface RegisterDocumentScanResponse {
  operationId: string;
  status: "CONSUMED" | "ALREADY_COUNTED";
  consumedScanSlot: boolean;
  documentFingerprint: string;
  featureRights: DocumentFeatureRightsMap;
  quotaSnapshot: QuotaSnapshotResponse;
}

export interface ConsumeDocumentFeaturePayload {
  operationId: string;
  documentFingerprint: string;
  featureKey: LocalDocumentFeatureKey;
}

export interface ConsumeDocumentFeatureResponse {
  operationId: string;
  status: "CONSUMED" | "ALREADY_USED";
  consumedFeatureRight: boolean;
  documentFingerprint: string;
  featureKey: LocalDocumentFeatureKey;
  featureRights: DocumentFeatureRightsMap;
  quotaSnapshot: QuotaSnapshotResponse;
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
  /** GATE 12 v2 & FAZ 6 geriye dönük uyumlu alanlar */
  policyVersion?: number;
  knownDocumentFingerprints?: string[];
  documentFeatureRights?: Record<string, DocumentFeatureRightsMap>;
  validUntilMs?: number | null;
  autoRenewing?: boolean;
  productId?: string | null;
  plusMonthlyDocumentLimit?: number;
  plusCycleUsedDocuments?: number;
  currentCycleId?: string | null;
  entitlementRevision?: number;
  /** Aktif sunucu doğrulamalı paketin tek belge maksimum sayfa limiti (FREE=5, PLUS=30, PRO=100) */
  maxPagesPerDocument?: number;
  /** Normal e-posta hesabında ücretsiz kota erişimi için e-posta doğrulaması bekleniyorsa true */
  emailVerificationRequired?: boolean;
}
