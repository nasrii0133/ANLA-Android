import * as logger from "firebase-functions/logger";

/**
 * ANLA gizlilik dostu, sıfır ek ücretli yapılandırılmış sunucu telemetrisi.
 *
 * Kurallar:
 * - Yalnızca izinli (allowlist) olay adları ve sayısal/enum parametreler kaydedilir.
 * - Belge içeriği, OCR metni, e-posta, UID, satın alma tokenı, gizli anahtar veya
 *   serbest kullanıcı metni yapısal olarak reddedilir ve ASLA loglanmaz.
 */
export type AllowedBackendTelemetryEvent =
  | "ai_analysis_started"
  | "ai_analysis_completed"
  | "ai_analysis_failed"
  | "ai_analysis_rejected"
  | "quota_exhausted"
  | "document_scan_completed"
  | "document_scan_failed"
  | "purchase_verified"
  | "purchase_failed";

const ALLOWED_PARAM_KEYS: ReadonlySet<string> = new Set([
  "operationType",
  "effectivePlan",
  "provider",
  "model",
  "durationMs",
  "promptTokens",
  "outputTokens",
  "thinkingTokens",
  "totalTokens",
  "estimatedCostUsd",
  "charsSavedByOptimizer",
  "reusedExistingResult",
  "errorCode",
  "extractionFeature",
  "productId",
  "verificationStatus",
  "consumedScanSlot",
  "pageCount"
]);

const FORBIDDEN_KEY_PATTERN =
  /(text|content|document|ocr|prompt|email|mail|uid|user|token|secret|key|password|phone|iban|tckn|name|address)/i;

const SAFE_STRING_VALUE_MAX_LEN = 64;
const EMAIL_LIKE_VALUE_RE = /\S+@\S+\.\S+/;

export interface SanitizedTelemetryRecord {
  readonly event: AllowedBackendTelemetryEvent;
  readonly schemaVersion: 1;
  readonly params: Record<string, string | number | boolean>;
}

export type TelemetrySink = (record: SanitizedTelemetryRecord) => void;

export function sanitizeTelemetryParams(
  rawParams: Record<string, unknown>
): Record<string, string | number | boolean> {
  const safe: Record<string, string | number | boolean> = {};
  for (const [key, value] of Object.entries(rawParams)) {
    if (!ALLOWED_PARAM_KEYS.has(key) || FORBIDDEN_KEY_PATTERN.test(key)) {
      continue;
    }
    if (typeof value === "boolean") {
      safe[key] = value;
    } else if (typeof value === "number" && Number.isFinite(value)) {
      safe[key] = value;
    } else if (typeof value === "string") {
      const trimmed = value.trim();
      if (
        trimmed.length > 0 &&
        trimmed.length <= SAFE_STRING_VALUE_MAX_LEN &&
        !EMAIL_LIKE_VALUE_RE.test(trimmed)
      ) {
        safe[key] = trimmed;
      }
    }
  }
  return safe;
}

const defaultSink: TelemetrySink = (record) => {
  logger.info("anla_telemetry_event", record);
};

let activeSink: TelemetrySink = defaultSink;

export function setTelemetrySinkForTests(sink: TelemetrySink | null): void {
  activeSink = sink ?? defaultSink;
}

export function emitSafeTelemetryEvent(
  event: AllowedBackendTelemetryEvent,
  rawParams: Record<string, unknown> = {}
): SanitizedTelemetryRecord {
  const record: SanitizedTelemetryRecord = {
    event,
    schemaVersion: 1,
    params: sanitizeTelemetryParams(rawParams)
  };
  try {
    activeSink(record);
  } catch {
    // Telemetri hatası asla ana işlem akışını veya rollback mekanizmasını etkilemez.
  }
  return record;
}
