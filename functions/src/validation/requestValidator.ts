import { CostGuardConfig } from "../config/costGuardConfig";
import { GatewayError } from "../errors/gatewayErrors";
import {
  computeCanonicalPairFingerprint,
  computeCanonicalRequestFingerprint,
  computeServerDocumentFingerprint,
  isValidSha256Hex,
  normalizeTextForFingerprint
} from "../security/fingerprintPolicy";
import {
  AnalysisOperationType,
  AnalysisRequestPayload,
  ConsumeDocumentFeaturePayload,
  LocalDocumentFeatureKey,
  RegisterDocumentScanPayload
} from "../shared/types";

const OPERATION_ID_REGEX = /^[A-Za-z0-9_-]{12,128}$/;
const DOCUMENT_GROUP_ID_REGEX = /^[a-f0-9]{64}$/i;
const FORBIDDEN_PRIVILEGE_KEYS = new Set([
  "uid",
  "planTier",
  "tier",
  "isPremium",
  "premium",
  "entitlement",
  "quotaOverride",
  "freeUniqueDocumentLimit",
  "role",
  "isAdmin",
  "testAccount",
  "isTestUser",
  "isTestAccount",
  "internalTest",
  "internalTestOnly",
  "allowedTestUids",
  "bypassKillSwitch",
  "bypassQuota",
  "forceDuplicate",
  "resetFeature",
  "featureLimit",
  "maxPagesPerDocument",
  "freeMaxPagesPerDocument",
  "plusMaxPagesPerDocument",
  "proMaxPagesPerDocument",
  "pageLimitOverride"
]);
const ALLOWED_TYPES: ReadonlySet<AnalysisOperationType> = new Set([
  "DOCUMENT_ANALYSIS",
  "DOCUMENT_RAG",
  "DOCUMENT_COMPARE"
]);
const ALLOWED_LOCAL_FEATURES: ReadonlySet<LocalDocumentFeatureKey> = new Set([
  "ocrExtraction",
  "pdfProcessing",
  "docxProcessing",
  "txtProcessing",
  "quickSummary",
  "pdfExport"
]);

export interface ValidatedAnalysisRequest {
  readonly operationId: string;
  readonly operationType: AnalysisOperationType;
  readonly normalizedText: string;
  readonly normalizedSecondaryText?: string;
  readonly normalizedQuestion?: string;
  readonly serverDocumentFingerprint: string;
  readonly secondaryServerDocumentFingerprint?: string;
  readonly comparisonPairFingerprint?: string;
  readonly clientReportedHash: string | null;
  readonly secondaryClientReportedHash: string | null;
  readonly requestFingerprint: string;
  readonly totalInputChars: number;
  readonly isIntermediateChunk: boolean;
  readonly documentGroupId: string | null;
  readonly chunkIndex?: number;
  readonly totalChunks?: number;
  readonly isFinalSynthesis?: boolean;
  readonly reportedPageCount: number | null;
  readonly pageCount: number | null;
}

export interface ValidatedRegisterDocumentScanRequest {
  readonly operationId: string;
  readonly documentFingerprint: string;
  readonly sourceFileHash: string | null;
  readonly extractionFeature: LocalDocumentFeatureKey;
  readonly requestFingerprint: string;
  readonly pageCount: number | null;
}

export interface ValidatedConsumeDocumentFeatureRequest {
  readonly operationId: string;
  readonly documentFingerprint: string;
  readonly featureKey: LocalDocumentFeatureKey;
  readonly requestFingerprint: string;
}

function assertCleanPayloadAndAuth(uid: string, payload: unknown): string {
  const cleanUid = uid.trim();
  if (!cleanUid) {
    throw new GatewayError({
      code: "UNAUTHENTICATED",
      userMessage: "Bu işlem için aktif bir kullanıcı oturumu gereklidir."
    });
  }

  if (!payload || typeof payload !== "object") {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Geçersiz istek gövdesi gönderildi."
    });
  }

  // İstemci kaynaklı yetki / kota manipülasyonu alanlarını açıkça reddet
  const rawRecord = payload as Record<string, unknown>;
  for (const forbiddenKey of FORBIDDEN_PRIVILEGE_KEYS) {
    if (forbiddenKey in rawRecord && rawRecord[forbiddenKey] !== undefined) {
      throw new GatewayError({
        code: "INVALID_REQUEST",
        userMessage: "İstek güvenlik kurallarına aykırı yetki alanı içeriyor."
      });
    }
  }

  return cleanUid;
}

function parseOptionalPageCount(raw: unknown): number | null {
  if (raw === undefined || raw === null) return null;
  if (
    typeof raw !== "number" ||
    !Number.isInteger(raw) ||
    raw < 1 ||
    raw > 10_000
  ) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Geçersiz belge sayfa sayısı gönderildi."
    });
  }
  return raw;
}

/**
 * PDF metin katmanı veya OCR çıktısındaki bağımsız satır `SAYFA N` işaretlerinden
 * sunucu tarafı minimum sayfa sayısını çıkarır; düzyazı içindeki "Sayfa 120'ye bakınız"
 * ifadelerinden yanlış pozitif üretmez, ancak istemcinin `pageCount` düşürmesini yakalar.
 */
export function inferMinimumPageCountFromText(text: string): number {
  if (!text) return 0;
  let maxPageNumber = 0;
  let markerCount = 0;
  const regex = /(?:^|\n)[ \t]*SAYFA[ \t]+(\d{1,4})[ \t]*(?=\n|$)/g;
  let match: RegExpExecArray | null;
  while ((match = regex.exec(text)) !== null) {
    markerCount += 1;
    const parsed = Number.parseInt(match[1], 10);
    if (Number.isFinite(parsed) && parsed > maxPageNumber && parsed <= 10_000) {
      maxPageNumber = parsed;
    }
  }
  return Math.max(maxPageNumber, markerCount);
}

export function validateRegisterDocumentScanRequest(
  uid: string,
  payload: RegisterDocumentScanPayload
): ValidatedRegisterDocumentScanRequest {
  const cleanUid = assertCleanPayloadAndAuth(uid, payload);

  const operationId = typeof payload.operationId === "string" ? payload.operationId.trim() : "";
  if (!OPERATION_ID_REGEX.test(operationId)) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Geçersiz işlem kimliği (operationId) gönderildi."
    });
  }

  if (!isValidSha256Hex(payload.documentFingerprint)) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Geçersiz belge parmak izi (SHA-256) gönderildi."
    });
  }
  const documentFingerprint = payload.documentFingerprint.trim().toLowerCase();

  let sourceFileHash: string | null = null;
  if (payload.sourceFileHash !== undefined && payload.sourceFileHash !== null) {
    if (typeof payload.sourceFileHash !== "string" || !isValidSha256Hex(payload.sourceFileHash)) {
      throw new GatewayError({
        code: "INVALID_REQUEST",
        userMessage: "Geçersiz kaynak dosya SHA-256 özeti gönderildi."
      });
    }
    sourceFileHash = payload.sourceFileHash.trim().toLowerCase();
  }

  if (!ALLOWED_LOCAL_FEATURES.has(payload.extractionFeature)) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Geçersiz belge çıkarma özelliği türü gönderildi."
    });
  }

  const pageCount = parseOptionalPageCount(payload.pageCount);

  const requestFingerprint = computeCanonicalRequestFingerprint({
    uid: cleanUid,
    operationType: "DOCUMENT_SCAN",
    documentFingerprint
  });

  return {
    operationId,
    documentFingerprint,
    sourceFileHash,
    extractionFeature: payload.extractionFeature,
    requestFingerprint,
    pageCount
  };
}

export function validateConsumeDocumentFeatureRequest(
  uid: string,
  payload: ConsumeDocumentFeaturePayload
): ValidatedConsumeDocumentFeatureRequest {
  const cleanUid = assertCleanPayloadAndAuth(uid, payload);

  const operationId = typeof payload.operationId === "string" ? payload.operationId.trim() : "";
  if (!OPERATION_ID_REGEX.test(operationId)) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Geçersiz işlem kimliği (operationId) gönderildi."
    });
  }

  if (!isValidSha256Hex(payload.documentFingerprint)) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Geçersiz belge parmak izi (SHA-256) gönderildi."
    });
  }
  const documentFingerprint = payload.documentFingerprint.trim().toLowerCase();

  if (!ALLOWED_LOCAL_FEATURES.has(payload.featureKey)) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Bu uç nokta yalnızca yerel belge özellikleri için kullanılabilir."
    });
  }

  const requestFingerprint = computeCanonicalRequestFingerprint({
    uid: cleanUid,
    operationType: `DOCUMENT_FEATURE_CONSUME:${payload.featureKey}`,
    documentFingerprint
  });

  return {
    operationId,
    documentFingerprint,
    featureKey: payload.featureKey,
    requestFingerprint
  };
}

export function validateAnalysisRequest(
  uid: string,
  payload: AnalysisRequestPayload,
  config: CostGuardConfig,
  options?: { readonly allowPlanScopedInputCeiling?: boolean }
): ValidatedAnalysisRequest {
  const cleanUid = assertCleanPayloadAndAuth(uid, payload);

  const operationId = typeof payload.operationId === "string" ? payload.operationId.trim() : "";
  if (!OPERATION_ID_REGEX.test(operationId)) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Geçersiz işlem kimliği (operationId) gönderildi."
    });
  }

  if (!ALLOWED_TYPES.has(payload.operationType)) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Desteklenmeyen analiz işlem türü."
    });
  }

  const normalizedText =
    typeof payload.text === "string" ? normalizeTextForFingerprint(payload.text) : "";
  if (!normalizedText) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Analiz edilecek okunabilir belge metni boş olamaz."
    });
  }

  const normalizedSecondaryText =
    typeof payload.secondaryText === "string"
      ? normalizeTextForFingerprint(payload.secondaryText)
      : undefined;
  const normalizedQuestion =
    typeof payload.question === "string"
      ? normalizeTextForFingerprint(payload.question)
      : undefined;

  if (payload.operationType === "DOCUMENT_COMPARE" && !normalizedSecondaryText) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Karşılaştırma işlemi için ikinci belge metni gereklidir."
    });
  }

  if (payload.operationType === "DOCUMENT_RAG" && !normalizedQuestion) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Belge içi soru-cevap işlemi için soru metni gereklidir."
    });
  }

  const totalInputChars =
    normalizedText.length +
    (normalizedSecondaryText?.length ?? 0) +
    (normalizedQuestion?.length ?? 0);

  const preValidationCharCeiling = options?.allowPlanScopedInputCeiling
    ? Math.max(config.maxInputChars, config.proMaxInputChars)
    : config.maxInputChars;

  if (totalInputChars > preValidationCharCeiling) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: `Gönderilen metin sunucu tek istek sınırını (${preValidationCharCeiling} karakter) aşıyor.`
    });
  }

  // Çoklu parça (uzun belge) doğrulaması: tek benzersiz belge = 1 belge hakkı,
  // ancak her parça ayrı maliyet ve rate limit kontrolünden geçer.
  let isIntermediateChunk = false;
  let effectiveGroupFingerprint: string | null = null;
  let chunkIndex: number | undefined;
  let totalChunks: number | undefined;
  let isFinalSynthesis: boolean | undefined;
  if (payload.documentGroupId !== undefined || payload.totalChunks !== undefined) {
    const groupId =
      typeof payload.documentGroupId === "string" ? payload.documentGroupId.trim().toLowerCase() : "";
    const parsedTotalChunks = payload.totalChunks ?? 1;
    const parsedChunkIndex = payload.chunkIndex ?? 0;

    if (
      !DOCUMENT_GROUP_ID_REGEX.test(groupId) ||
      !Number.isInteger(parsedTotalChunks) ||
      parsedTotalChunks < 1 ||
      parsedTotalChunks > config.maxChunksPerLongDocument ||
      !Number.isInteger(parsedChunkIndex) ||
      parsedChunkIndex < 0 ||
      parsedChunkIndex > parsedTotalChunks
    ) {
      throw new GatewayError({
        code: "INVALID_REQUEST",
        userMessage: "Geçersiz uzun belge parça bilgisi gönderildi."
      });
    }
    effectiveGroupFingerprint = groupId;
    chunkIndex = parsedChunkIndex;
    totalChunks = parsedTotalChunks;
    isFinalSynthesis = payload.isFinalSynthesis === true;
    isIntermediateChunk = parsedTotalChunks > 1 && payload.isFinalSynthesis !== true;
  }

  const reportedPageCount = parseOptionalPageCount(payload.pageCount);
  const inferredPrimaryPages = inferMinimumPageCountFromText(normalizedText);
  const inferredSecondaryPages = normalizedSecondaryText
    ? inferMinimumPageCountFromText(normalizedSecondaryText)
    : 0;
  const maxDetectedPages = Math.max(
    reportedPageCount ?? 0,
    inferredPrimaryPages,
    inferredSecondaryPages
  );
  const pageCount = maxDetectedPages > 0 ? maxDetectedPages : null;

  const clientReportedHash = isValidSha256Hex(payload.clientDocumentHash)
    ? payload.clientDocumentHash!.trim().toLowerCase()
    : null;
  const secondaryClientReportedHash = isValidSha256Hex(payload.secondaryClientDocumentHash)
    ? payload.secondaryClientDocumentHash!.trim().toLowerCase()
    : null;

  let serverDocumentFingerprint: string;
  let secondaryServerDocumentFingerprint: string | undefined;
  let comparisonPairFingerprint: string | undefined;

  if (payload.operationType === "DOCUMENT_COMPARE" && normalizedSecondaryText) {
    // Güvenlik: Sunucu HER ZAMAN normalize içerik üzerinden deterministik parmak izi hesaplar;
    // clientReportedHash yalnızca Firestore'da bu uid için ZATEN kayıtlı belgeyi eşleştirmek için kullanılır.
    const primaryFp = computeServerDocumentFingerprint(normalizedText);
    const secondaryFp = computeServerDocumentFingerprint(normalizedSecondaryText);
    serverDocumentFingerprint = primaryFp;
    secondaryServerDocumentFingerprint = secondaryFp;
    comparisonPairFingerprint = computeCanonicalPairFingerprint(primaryFp, secondaryFp);
  } else {
    const contentFingerprint = computeServerDocumentFingerprint(
      normalizedText,
      normalizedSecondaryText
    );
    serverDocumentFingerprint = effectiveGroupFingerprint ?? contentFingerprint;
  }

  const requestFingerprint = computeCanonicalRequestFingerprint({
    uid: cleanUid,
    operationType: payload.operationType,
    documentFingerprint: comparisonPairFingerprint ?? serverDocumentFingerprint,
    question: normalizedQuestion
  });

  return {
    operationId,
    operationType: payload.operationType,
    normalizedText,
    normalizedSecondaryText,
    normalizedQuestion,
    serverDocumentFingerprint,
    secondaryServerDocumentFingerprint,
    comparisonPairFingerprint,
    clientReportedHash,
    secondaryClientReportedHash,
    requestFingerprint,
    totalInputChars,
    isIntermediateChunk,
    documentGroupId: effectiveGroupFingerprint,
    chunkIndex,
    totalChunks,
    isFinalSynthesis,
    reportedPageCount,
    pageCount
  };
}
