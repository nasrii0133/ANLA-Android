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

  const operationId = (payload.operationId ?? "").trim();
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

  const normalizedText = normalizeTextForFingerprint(payload.text ?? "");
  if (!normalizedText) {
    throw new GatewayError({
      code: "INVALID_REQUEST",
      userMessage: "Analiz edilecek okunabilir belge metni boş olamaz."
    });
  }

  const normalizedSecondaryText = payload.secondaryText
    ? normalizeTextForFingerprint(payload.secondaryText)
    : undefined;
  const normalizedQuestion = payload.question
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

  const serverDocumentFingerprint = computeServerDocumentFingerprint(
    normalizedText,
    normalizedSecondaryText
  );

  const clientReportedHash = isValidSha256Hex(payload.clientDocumentHash)
    ? payload.clientDocumentHash!.trim().toLowerCase()
    : null;

  const requestFingerprint = computeCanonicalRequestFingerprint({
    uid: cleanUid,
    operationType: payload.operationType,
    documentFingerprint: serverDocumentFingerprint,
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
    totalInputChars
  };
}
