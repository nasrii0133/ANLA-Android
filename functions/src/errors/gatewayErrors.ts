import { GatewayErrorCode } from "../shared/types";

export class GatewayError extends Error {
  public readonly code: GatewayErrorCode;
  public readonly userMessage: string;
  public readonly retryable: boolean;
  public readonly retryAfterSeconds?: number;
  /** Başlatılmış Gemini çağrısında upstream maliyet oluşmuş olabileceğini işaretler */
  public readonly maybeIncurredCost: boolean;

  constructor(params: {
    code: GatewayErrorCode;
    userMessage: string;
    retryable?: boolean;
    retryAfterSeconds?: number;
    maybeIncurredCost?: boolean;
  }) {
    super(`${params.code}: ${params.userMessage}`);
    this.name = "GatewayError";
    this.code = params.code;
    this.userMessage = params.userMessage;
    this.retryable = params.retryable ?? false;
    this.retryAfterSeconds = params.retryAfterSeconds;
    this.maybeIncurredCost = params.maybeIncurredCost ?? false;
  }
}

export function toHttpsErrorCode(
  code: GatewayErrorCode
):
  | "unauthenticated"
  | "failed-precondition"
  | "invalid-argument"
  | "resource-exhausted"
  | "already-exists"
  | "aborted"
  | "unavailable"
  | "deadline-exceeded"
  | "permission-denied"
  | "internal" {
  switch (code) {
    case "UNAUTHENTICATED":
    case "ACCOUNT_DELETED":
      return "unauthenticated";
    case "APP_CHECK_FAILED":
      return "permission-denied";
    case "INVALID_REQUEST":
      return "invalid-argument";
    case "QUOTA_EXHAUSTED":
    case "RATE_LIMITED":
    case "TOKEN_BUDGET_EXCEEDED":
    case "GLOBAL_LIMIT_EXCEEDED":
      return "resource-exhausted";
    case "KILL_SWITCH_ACTIVE":
    case "PAGE_LIMIT_EXCEEDED":
    case "FEATURE_RIGHT_EXHAUSTED":
    case "EMAIL_VERIFICATION_REQUIRED":
    case "REQUIRES_RECENT_LOGIN":
    case "BILLING_VERIFICATION_FAILED":
    case "BILLING_PROVIDER_UNCONFIGURED":
      return "failed-precondition";
    case "PURCHASE_TOKEN_OWNERSHIP_CONFLICT":
      return "permission-denied";
    case "IDEMPOTENCY_CONFLICT":
      return "already-exists";
    case "OPERATION_IN_PROGRESS":
      return "aborted";
    case "PROVIDER_UNAVAILABLE":
      return "unavailable";
    case "PROVIDER_TIMEOUT":
      return "deadline-exceeded";
    case "SAFETY_BLOCKED":
      return "failed-precondition";
    case "INTERNAL_ERROR":
      return "internal";
  }
}
