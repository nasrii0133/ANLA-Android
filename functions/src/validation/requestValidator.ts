import { CostGuardConfig } from "../config/costGuardConfig";
import { GatewayError } from "../errors/gatewayErrors";
import {
  computeCanonicalRequestFingerprint,
  computeServerDocumentFingerprint,
  isValidSha256Hex,
  normalizeTextForFingerprint
} from "../security/fingerprintPolicy";
import { AnalysisOperationType, AnalysisRequestPayload } from "../shared/types";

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
  "bypassKillSwitch"
]);
const ALLOWED_TYPES: ReadonlySet<AnalysisOperationType> = new Set([
  "DOCUMENT_ANALYSIS",
  "DOCUMENT_RAG",
  "DOCUMENT_COMPARE"
]);

export interface ValidatedAnalysisRequest {
  readonly operationId: string;
  readonly operationType: AnalysisOperationType;
  readonly normalizedText: string;
  readonly normalizedSecondaryText?: string;
  readonly normalizedQuestion?: string;
  readonly serverDocumentFingerprint: string;
  readonly clientReportedHash: string | null;
  readonly requestFingerprint: string;
  readonly totalInputChars: number;
  readonly isIntermediateChunk: boolean;
}

export function validateAnalysisRequest(
  uid: string,
  payload: AnalysisRequestPayload,
  config: CostGuardConfig
): ValidatedAnalysisRequest {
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
  const rawRecord = payload as unknown as Record<string, unknown>;
  for (const forbiddenKey of FORBIDDEN_PRIVILEGE_KEYS) {
    if (forbiddenKey in rawRecord && rawRecord[forbiddenKey] !== undefined) {
      throw new GatewayError({
        code: "INVALID_REQUEST",
        userMessage: "İstek güvenlik kurallarına aykırı yetki alanı içeriyor."
      });
    }
  }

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

  if (totalInputChars > config.maxInputChars) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: `Gönderilen metin sunucu tek istek sınırını (${config.maxInputChars} karakter) aşıyor.`
    });
  }

  // Çoklu parça (uzun belge) doğrulaması: tek benzersiz belge = 1 belge hakkı,
  // ancak her parça ayrı maliyet ve rate limit kontrolünden geçer.
  let isIntermediateChunk = false;
  let effectiveGroupFingerprint: string | null = null;
  if (payload.documentGroupId !== undefined || payload.totalChunks !== undefined) {
    const groupId =
      typeof payload.documentGroupId === "string" ? payload.documentGroupId.trim().toLowerCase() : "";
    const totalChunks = payload.totalChunks ?? 1;
    const chunkIndex = payload.chunkIndex ?? 0;

    if (
      !DOCUMENT_GROUP_ID_REGEX.test(groupId) ||
      !Number.isInteger(totalChunks) ||
      totalChunks < 1 ||
      totalChunks > config.maxChunksPerLongDocument ||
      !Number.isInteger(chunkIndex) ||
      chunkIndex < 0 ||
      chunkIndex > totalChunks
    ) {
      throw new GatewayError({
        code: "INVALID_REQUEST",
        userMessage: "Geçersiz uzun belge parça bilgisi gönderildi."
      });
    }
    effectiveGroupFingerprint = groupId;
    isIntermediateChunk = totalChunks > 1 && payload.isFinalSynthesis !== true;
  }

  const contentFingerprint = computeServerDocumentFingerprint(
    normalizedText,
    normalizedSecondaryText
  );
  const serverDocumentFingerprint = effectiveGroupFingerprint ?? contentFingerprint;

  const clientReportedHash = isValidSha256Hex(payload.clientDocumentHash)
    ? payload.clientDocumentHash!.trim().toLowerCase()
    : null;

  const requestFingerprint = computeCanonicalRequestFingerprint({
    uid: cleanUid,
    operationType: payload.operationType,
    documentFingerprint: contentFingerprint,
    question: normalizedQuestion
  });

  return {
    operationId,
    operationType: payload.operationType,
    normalizedText,
    normalizedSecondaryText,
    normalizedQuestion,
    serverDocumentFingerprint,
    clientReportedHash,
    requestFingerprint,
    totalInputChars,
    isIntermediateChunk
  };
}
