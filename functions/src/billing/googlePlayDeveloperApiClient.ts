import { GoogleAuth } from "google-auth-library";
import * as logger from "firebase-functions/logger";
import { GatewayError } from "../errors/gatewayErrors";

export const GOOGLE_PLAY_ANDROIDPUBLISHER_SCOPE =
  "https://www.googleapis.com/auth/androidpublisher";

/**
 * Google Play Developer API v3 (`purchases.subscriptionsv2.get`) yanıtının
 * ANLA sunucu katmanı için normalize edilmiş sözleşmesi.
 */
export type GooglePlaySubscriptionV2State =
  | "SUBSCRIPTION_STATE_UNSPECIFIED"
  | "SUBSCRIPTION_STATE_PENDING"
  | "SUBSCRIPTION_STATE_ACTIVE"
  | "SUBSCRIPTION_STATE_PAUSED"
  | "SUBSCRIPTION_STATE_IN_GRACE_PERIOD"
  | "SUBSCRIPTION_STATE_ON_HOLD"
  | "SUBSCRIPTION_STATE_CANCELED"
  | "SUBSCRIPTION_STATE_EXPIRED"
  | "SUBSCRIPTION_STATE_PENDING_PURCHASE_CANCELED";

export type GooglePlayAcknowledgementState =
  | "ACKNOWLEDGEMENT_STATE_UNSPECIFIED"
  | "ACKNOWLEDGEMENT_STATE_PENDING"
  | "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED";

export interface GooglePlaySubscriptionLineItem {
  readonly productId: string;
  readonly expiryTimeMs: number | null;
  readonly autoRenewing: boolean;
  readonly basePlanId: string | null;
}

export interface GooglePlaySubscriptionV2Result {
  readonly subscriptionState: GooglePlaySubscriptionV2State;
  readonly acknowledgementState: GooglePlayAcknowledgementState;
  readonly latestOrderId: string | null;
  readonly linkedPurchaseToken: string | null;
  readonly obfuscatedExternalAccountId: string | null;
  readonly isRevokedOrRefunded: boolean;
  readonly isTestPurchase?: boolean;
  readonly lineItems: readonly GooglePlaySubscriptionLineItem[];
  readonly startTimeMs: number | null;
}

export interface PlaySubscriptionsApiClient {
  readonly providerName: string;
  readonly isConfigured: boolean;
  getSubscriptionV2(params: {
    packageName: string;
    purchaseToken: string;
    timeoutMs: number;
  }): Promise<GooglePlaySubscriptionV2Result>;
  acknowledgeSubscription(params: {
    packageName: string;
    subscriptionId: string;
    purchaseToken: string;
    developerPayload?: string;
    timeoutMs: number;
  }): Promise<{ acknowledged: boolean }>;
}

export type PlayApiDiagnosticCategory =
  | "PLAY_API_UNAUTHENTICATED"
  | "PLAY_API_PERMISSION_DENIED"
  | "PURCHASE_NOT_FOUND"
  | "INVALID_PLAY_REQUEST"
  | "OPERATION_CONFLICT"
  | "RATE_LIMITED"
  | "TRANSIENT_PLAY_ERROR"
  | "CONFIGURATION_MISMATCH";

export type UpstreamMessageCategory =
  | "INSUFFICIENT_PERMISSIONS"
  | "PROJECT_NOT_LINKED"
  | "API_NOT_ENABLED"
  | "INVALID_CREDENTIALS"
  | "INSUFFICIENT_SCOPE"
  | "SUBSCRIPTION_NOT_FOUND"
  | "PACKAGE_NOT_FOUND"
  | "INVALID_TOKEN"
  | "ALREADY_ACKNOWLEDGED"
  | "OTHER"
  | "UNKNOWN";

export type TokenPrincipalCategory =
  | "COMPUTE_DEFAULT"
  | "FIREBASE_ADMINSDK"
  | "APPSPOT_DEFAULT"
  | "OTHER"
  | "UNKNOWN";

export interface SafeAccessTokenDiagnostics {
  readonly tokenHasAndroidPublisherScope: boolean | null;
  readonly tokenHasCloudPlatformScope: boolean | null;
  readonly tokenScopeCount: number | null;
  readonly tokenPrincipalType: TokenPrincipalCategory;
}

export interface PlayApiDiagnosticEvent {
  readonly operation: "GET_SUBSCRIPTION_V2" | "ACKNOWLEDGE_SUBSCRIPTION";
  readonly diagnosticCategory: PlayApiDiagnosticCategory;
  readonly httpStatus: number | null;
  readonly method: "GET" | "POST";
  readonly upstreamStatus: string;
  readonly upstreamReason: string;
  readonly upstreamDomain: string;
  readonly upstreamMessageCategory?: UpstreamMessageCategory;
  readonly tokenDiagnostics?: SafeAccessTokenDiagnostics;
  readonly retriedWithEnforcedScope?: boolean;
  readonly durationMs: number;
}

export const USER_FACING_BILLING_VERIFY_TEMP_ERROR =
  "Google Play aboneliğinizi tespit ettik. Doğrulama şu anda tamamlanamadı. Lütfen tekrar deneyin.";

/**
 * Fail-closed varsayılan istemci: Google Play Developer API doğrulama yetkisi
 * açıkça etkinleştirilmediğinde hiçbir dış ağ çağrısı yapmaz ve sahte onay üretmez.
 */
export class UnconfiguredPlaySubscriptionsApiClient implements PlaySubscriptionsApiClient {
  public readonly providerName = "UNCONFIGURED_GOOGLE_PLAY_API";
  public readonly isConfigured = false;

  async getSubscriptionV2(): Promise<GooglePlaySubscriptionV2Result> {
    logger.warn("GooglePlayDeveloperApi upstream error", {
      operation: "GET_SUBSCRIPTION_V2",
      diagnosticCategory: "CONFIGURATION_MISMATCH" as PlayApiDiagnosticCategory,
      httpStatus: null,
      method: "GET",
      upstreamStatus: "UNCONFIGURED",
      upstreamReason: "PLAY_API_DISABLED",
      upstreamDomain: "anla.billing"
    });
    throw new GatewayError({
      code: "BILLING_PROVIDER_UNCONFIGURED",
      userMessage: USER_FACING_BILLING_VERIFY_TEMP_ERROR,
      retryable: true
    });
  }

  async acknowledgeSubscription(): Promise<{ acknowledged: boolean }> {
    logger.warn("GooglePlayDeveloperApi upstream error", {
      operation: "ACKNOWLEDGE_SUBSCRIPTION",
      diagnosticCategory: "CONFIGURATION_MISMATCH" as PlayApiDiagnosticCategory,
      httpStatus: null,
      method: "POST",
      upstreamStatus: "UNCONFIGURED",
      upstreamReason: "PLAY_API_DISABLED",
      upstreamDomain: "anla.billing"
    });
    throw new GatewayError({
      code: "BILLING_PROVIDER_UNCONFIGURED",
      userMessage: USER_FACING_BILLING_VERIFY_TEMP_ERROR,
      retryable: true
    });
  }
}

export type FetchLike = typeof fetch;

/**
 * Gerçek Google Play Developer API v3 (`androidpublisher`) istemcisi.
 *
 * - Yetkili sunucu kimlik bilgisi (`applicationDefault()` / ADC service account) kullanır;
 *   hardcoded anahtar veya istemci sırrı içermez.
 * - Ham `purchaseToken` hiçbir log satırına veya hata mesajına yazılmaz.
 * - Tüm çağrılar sıkı zaman aşımı (`AbortController`) ile sınırlıdır.
 */
export class GooglePlayDeveloperApiClient implements PlaySubscriptionsApiClient {
  public readonly providerName = "GOOGLE_PLAY_DEVELOPER_API_V3";
  public readonly isConfigured = true;

  private readonly accessTokenProvider: () => Promise<string>;
  private readonly enforcedScopeTokenProvider?: () => Promise<string | null>;
  private readonly tokenDiagnosticsProvider?: (token: string) => Promise<SafeAccessTokenDiagnostics>;
  private readonly fetchImpl: FetchLike;
  private readonly onDiagnosticEvent?: (event: PlayApiDiagnosticEvent) => void;

  constructor(options?: {
    accessTokenProvider?: () => Promise<string>;
    enforcedScopeTokenProvider?: () => Promise<string | null>;
    tokenDiagnosticsProvider?: (token: string) => Promise<SafeAccessTokenDiagnostics>;
    fetchImpl?: FetchLike;
    onDiagnosticEvent?: (event: PlayApiDiagnosticEvent) => void;
  }) {
    const authClient = options?.accessTokenProvider
      ? null
      : new GoogleAuth({
          scopes: [GOOGLE_PLAY_ANDROIDPUBLISHER_SCOPE]
        });

    this.accessTokenProvider =
      options?.accessTokenProvider ??
      (async () => {
        const client = await authClient!.getClient();
        const tokenResp = await client.getAccessToken();
        const token = tokenResp?.token?.trim();
        if (!token) {
          logger.warn("GooglePlayDeveloperApi upstream error", {
            operation: "GET_SUBSCRIPTION_V2",
            diagnosticCategory: "CONFIGURATION_MISMATCH" as PlayApiDiagnosticCategory,
            httpStatus: null,
            method: "GET",
            upstreamStatus: "MISSING_ACCESS_TOKEN",
            upstreamReason: "ADC_TOKEN_EMPTY",
            upstreamDomain: "anla.billing"
          });
          throw new GatewayError({
            code: "BILLING_PROVIDER_UNCONFIGURED",
            userMessage: USER_FACING_BILLING_VERIFY_TEMP_ERROR,
            retryable: true
          });
        }
        return token;
      });
    this.fetchImpl = options?.fetchImpl ?? fetch;
    this.enforcedScopeTokenProvider =
      options?.enforcedScopeTokenProvider ??
      (options?.accessTokenProvider
        ? undefined
        : () => fetchEnforcedScopeMetadataToken(this.fetchImpl));
    this.tokenDiagnosticsProvider =
      options?.tokenDiagnosticsProvider ??
      (options?.accessTokenProvider
        ? undefined
        : (tok) => inspectAccessTokenSafely(tok, this.fetchImpl));
    this.onDiagnosticEvent = options?.onDiagnosticEvent;
  }

  async getSubscriptionV2(params: {
    packageName: string;
    purchaseToken: string;
    timeoutMs: number;
  }): Promise<GooglePlaySubscriptionV2Result> {
    const accessToken = await this.accessTokenProvider();
    const encodedPkg = encodeURIComponent(params.packageName);
    const encodedToken = encodeURIComponent(params.purchaseToken);
    const url =
      `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${encodedPkg}` +
      `/purchases/subscriptionsv2/tokens/${encodedToken}`;

    const raw = await this.executeJsonRequest({
      operation: "GET_SUBSCRIPTION_V2",
      url,
      method: "GET",
      accessToken,
      timeoutMs: params.timeoutMs
    });

    return parseGooglePlaySubscriptionV2Response(raw);
  }

  async acknowledgeSubscription(params: {
    packageName: string;
    subscriptionId: string;
    purchaseToken: string;
    developerPayload?: string;
    timeoutMs: number;
  }): Promise<{ acknowledged: boolean }> {
    const accessToken = await this.accessTokenProvider();
    const encodedPkg = encodeURIComponent(params.packageName);
    const encodedSub = encodeURIComponent(params.subscriptionId);
    const encodedToken = encodeURIComponent(params.purchaseToken);
    const url =
      `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${encodedPkg}` +
      `/purchases/subscriptions/${encodedSub}/tokens/${encodedToken}:acknowledge`;

    await this.executeJsonRequest({
      operation: "ACKNOWLEDGE_SUBSCRIPTION",
      url,
      method: "POST",
      accessToken,
      body: params.developerPayload ? { developerPayload: params.developerPayload } : {},
      timeoutMs: params.timeoutMs,
      allowEmptyBody: true
    });

    return { acknowledged: true };
  }

  private async executeJsonRequest(params: {
    operation: "GET_SUBSCRIPTION_V2" | "ACKNOWLEDGE_SUBSCRIPTION";
    url: string;
    method: "GET" | "POST";
    accessToken: string;
    body?: Record<string, unknown>;
    timeoutMs: number;
    allowEmptyBody?: boolean;
    retriedWithEnforcedScope?: boolean;
  }): Promise<Record<string, unknown>> {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), Math.max(1000, params.timeoutMs));
    const startedAtMs = Date.now();

    try {
      const response = await this.fetchImpl(params.url, {
        method: params.method,
        headers: {
          Authorization: `Bearer ${params.accessToken}`,
          Accept: "application/json",
          ...(params.body ? { "Content-Type": "application/json" } : {})
        },
        body: params.body ? JSON.stringify(params.body) : undefined,
        signal: controller.signal
      });

      if (!response.ok) {
        const upstreamDiag = await extractSafeGoogleApiErrorDiagnostics(response);

        // Idempotent acknowledge: Google Play zaten onaylı kayda 400 dönerse başarılı kabul et.
        if (
          params.operation === "ACKNOWLEDGE_SUBSCRIPTION" &&
          response.status === 400 &&
          upstreamDiag.messageCategory === "ALREADY_ACKNOWLEDGED"
        ) {
          return {};
        }

        let tokenDiag: SafeAccessTokenDiagnostics | undefined;
        if (response.status === 401 || response.status === 403) {
          if (this.tokenDiagnosticsProvider) {
            tokenDiag = await this.tokenDiagnosticsProvider(params.accessToken);
          }
          // Cloud Run metadata sunucusu androidpublisher kapsamını atladıysa enforce_scopes=true ile 1 kez kurtar.
          if (
            !params.retriedWithEnforcedScope &&
            tokenDiag?.tokenHasAndroidPublisherScope === false &&
            this.enforcedScopeTokenProvider
          ) {
            const enforcedToken = await this.enforcedScopeTokenProvider();
            if (enforcedToken && enforcedToken !== params.accessToken) {
              clearTimeout(timer);
              return await this.executeJsonRequest({
                ...params,
                accessToken: enforcedToken,
                retriedWithEnforcedScope: true
              });
            }
          }
        }

        const diagnosticCategory = classifyPlayHttpStatus(response.status);
        const event: PlayApiDiagnosticEvent = {
          operation: params.operation,
          diagnosticCategory,
          httpStatus: response.status,
          method: params.method,
          upstreamStatus: upstreamDiag.status,
          upstreamReason: upstreamDiag.reason,
          upstreamDomain: upstreamDiag.domain,
          upstreamMessageCategory: upstreamDiag.messageCategory,
          ...(tokenDiag ? { tokenDiagnostics: tokenDiag } : {}),
          ...(params.retriedWithEnforcedScope ? { retriedWithEnforcedScope: true } : {}),
          durationMs: Math.max(0, Date.now() - startedAtMs)
        };
        this.onDiagnosticEvent?.(event);
        logger.warn("GooglePlayDeveloperApi upstream error", event);

        if (response.status === 404 || response.status === 410) {
          throw new GatewayError({
            code: "BILLING_VERIFICATION_FAILED",
            userMessage:
              "Google Play abonelik kaydı bulunamadı veya süresi dolmuş görünüyor."
          });
        }
        if (response.status === 400) {
          throw new GatewayError({
            code: "BILLING_VERIFICATION_FAILED",
            userMessage:
              "Google Play abonelik kaydı doğrulanamadı. Lütfen tekrar deneyin."
          });
        }
        if (response.status === 401 || response.status === 403) {
          throw new GatewayError({
            code: "BILLING_PROVIDER_UNCONFIGURED",
            userMessage: USER_FACING_BILLING_VERIFY_TEMP_ERROR,
            retryable: true
          });
        }
        if (response.status === 409) {
          throw new GatewayError({
            code: "OPERATION_IN_PROGRESS",
            userMessage:
              "Google Play aboneliğiniz doğrulanıyor. Lütfen birkaç saniye sonra tekrar kontrol edin.",
            retryable: true
          });
        }
        if (response.status === 429) {
          throw new GatewayError({
            code: "RATE_LIMITED",
            userMessage: USER_FACING_BILLING_VERIFY_TEMP_ERROR,
            retryable: true
          });
        }
        throw new GatewayError({
          code: "PROVIDER_UNAVAILABLE",
          userMessage: USER_FACING_BILLING_VERIFY_TEMP_ERROR,
          retryable: true
        });
      }

      if (params.allowEmptyBody) {
        const text = await response.text();
        if (!text.trim()) return {};
        return JSON.parse(text) as Record<string, unknown>;
      }

      const data = (await response.json()) as unknown;
      if (!data || typeof data !== "object" || Array.isArray(data)) {
        throw new GatewayError({
          code: "BILLING_VERIFICATION_FAILED",
          userMessage: USER_FACING_BILLING_VERIFY_TEMP_ERROR,
          retryable: true
        });
      }
      return data as Record<string, unknown>;
    } catch (err) {
      if (err instanceof GatewayError) throw err;
      const isAbort = err instanceof Error && err.name === "AbortError";
      const event: PlayApiDiagnosticEvent = {
        operation: params.operation,
        diagnosticCategory: "TRANSIENT_PLAY_ERROR",
        httpStatus: null,
        method: params.method,
        upstreamStatus: isAbort ? "TIMEOUT" : "NETWORK_ERROR",
        upstreamReason: isAbort ? "ABORT_TIMEOUT" : "FETCH_FAILED",
        upstreamDomain: "anla.billing",
        durationMs: Math.max(0, Date.now() - startedAtMs)
      };
      this.onDiagnosticEvent?.(event);
      logger.warn("GooglePlayDeveloperApi upstream error", event);
      if (isAbort) {
        throw new GatewayError({
          code: "PROVIDER_TIMEOUT",
          userMessage: USER_FACING_BILLING_VERIFY_TEMP_ERROR,
          retryable: true
        });
      }
      throw new GatewayError({
        code: "PROVIDER_UNAVAILABLE",
        userMessage: USER_FACING_BILLING_VERIFY_TEMP_ERROR,
        retryable: true
      });
    } finally {
      clearTimeout(timer);
    }
  }
}

function classifyPlayHttpStatus(status: number): PlayApiDiagnosticCategory {
  if (status === 401) return "PLAY_API_UNAUTHENTICATED";
  if (status === 403) return "PLAY_API_PERMISSION_DENIED";
  if (status === 404 || status === 410) return "PURCHASE_NOT_FOUND";
  if (status === 400) return "INVALID_PLAY_REQUEST";
  if (status === 409) return "OPERATION_CONFLICT";
  if (status === 429) return "RATE_LIMITED";
  return "TRANSIENT_PLAY_ERROR";
}

export function classifyUpstreamMessageSafely(rawMessage: unknown): UpstreamMessageCategory {
  if (typeof rawMessage !== "string" || !rawMessage.trim()) return "UNKNOWN";
  const lower = rawMessage.toLowerCase();
  if (lower.includes("already been acknowledged") || lower.includes("already acknowledged")) {
    return "ALREADY_ACKNOWLEDGED";
  }
  if (lower.includes("insufficient permissions") || lower.includes("does not have permission")) {
    return "INSUFFICIENT_PERMISSIONS";
  }
  if (lower.includes("not linked") || lower.includes("not been linked") || lower.includes("project not linked")) {
    return "PROJECT_NOT_LINKED";
  }
  if (lower.includes("has not been used") || lower.includes("api is not enabled") || lower.includes("service disabled")) {
    return "API_NOT_ENABLED";
  }
  if (lower.includes("insufficient authentication scopes") || lower.includes("scope")) {
    return "INSUFFICIENT_SCOPE";
  }
  if (lower.includes("invalid credentials") || lower.includes("invalid authentication") || lower.includes("unauthenticated")) {
    return "INVALID_CREDENTIALS";
  }
  if (lower.includes("package") && lower.includes("not found")) {
    return "PACKAGE_NOT_FOUND";
  }
  if (lower.includes("subscription") && (lower.includes("not found") || lower.includes("expired"))) {
    return "SUBSCRIPTION_NOT_FOUND";
  }
  if (lower.includes("purchase token") || lower.includes("invalid value")) {
    return "INVALID_TOKEN";
  }
  return "OTHER";
}

async function fetchEnforcedScopeMetadataToken(fetchImpl: FetchLike): Promise<string | null> {
  if (!process.env.K_SERVICE && !process.env.GCE_METADATA_HOST) {
    return null;
  }
  const baseHost = process.env.GCE_METADATA_HOST?.trim() || "metadata.google.internal";
  const prefix = /^https?:\/\//.test(baseHost) ? baseHost : `http://${baseHost}`;
  const url =
    `${prefix}/computeMetadata/v1/instance/service-accounts/default/token` +
    `?enforce_scopes=true&scopes=${encodeURIComponent(GOOGLE_PLAY_ANDROIDPUBLISHER_SCOPE)}`;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 3000);
  try {
    const res = await fetchImpl(url, {
      method: "GET",
      headers: { "Metadata-Flavor": "Google" },
      signal: controller.signal
    });
    if (!res.ok) return null;
    const data = (await res.json()) as { access_token?: unknown };
    return typeof data?.access_token === "string" && data.access_token.trim()
      ? data.access_token.trim()
      : null;
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

async function inspectAccessTokenSafely(
  accessToken: string,
  fetchImpl: FetchLike
): Promise<SafeAccessTokenDiagnostics> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 3000);
  try {
    const res = await fetchImpl("https://oauth2.googleapis.com/tokeninfo", {
      method: "GET",
      headers: {
        Authorization: `Bearer ${accessToken}`,
        Accept: "application/json"
      },
      signal: controller.signal
    });
    if (!res.ok) {
      return {
        tokenHasAndroidPublisherScope: null,
        tokenHasCloudPlatformScope: null,
        tokenScopeCount: null,
        tokenPrincipalType: "UNKNOWN"
      };
    }
    const info = (await res.json()) as { scope?: unknown; email?: unknown };
    const scopes =
      typeof info.scope === "string"
        ? info.scope.split(/\s+/).map((s) => s.trim()).filter(Boolean)
        : [];
    const email = typeof info.email === "string" ? info.email.toLowerCase() : "";
    const principalType: TokenPrincipalCategory = email.endsWith("-compute@developer.gserviceaccount.com")
      ? "COMPUTE_DEFAULT"
      : email.startsWith("firebase-adminsdk")
        ? "FIREBASE_ADMINSDK"
        : email.endsWith("@appspot.gserviceaccount.com")
          ? "APPSPOT_DEFAULT"
          : email
            ? "OTHER"
            : "UNKNOWN";
    return {
      tokenHasAndroidPublisherScope: scopes.includes(GOOGLE_PLAY_ANDROIDPUBLISHER_SCOPE),
      tokenHasCloudPlatformScope: scopes.includes("https://www.googleapis.com/auth/cloud-platform"),
      tokenScopeCount: scopes.length,
      tokenPrincipalType: principalType
    };
  } catch {
    return {
      tokenHasAndroidPublisherScope: null,
      tokenHasCloudPlatformScope: null,
      tokenScopeCount: null,
      tokenPrincipalType: "UNKNOWN"
    };
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Google Play Developer API non-2xx JSON gövdesinden yalnızca güvenli, kişisel veri ve
 * token içermeyen kısa durum/neden kodlarını çıkarır (ham mesaj/token ASLA loglanmaz).
 */
async function extractSafeGoogleApiErrorDiagnostics(response: Response): Promise<{
  readonly status: string;
  readonly reason: string;
  readonly domain: string;
  readonly messageCategory: UpstreamMessageCategory;
}> {
  const safeToken = (val: unknown): string => {
    if (typeof val !== "string") return "UNKNOWN";
    const clean = val.trim().replace(/[^A-Za-z0-9_.-]/g, "").slice(0, 64);
    return clean || "UNKNOWN";
  };

  try {
    const rawText = await response.text();
    if (!rawText || !rawText.trim()) {
      return { status: "UNKNOWN", reason: "UNKNOWN", domain: "UNKNOWN", messageCategory: "UNKNOWN" };
    }
    const parsed = JSON.parse(rawText) as {
      error?: {
        status?: unknown;
        message?: unknown;
        errors?: Array<{ reason?: unknown; domain?: unknown; message?: unknown }>;
        details?: Array<{ reason?: unknown; domain?: unknown }>;
      };
    };
    const errObj = parsed?.error;
    const firstErr = Array.isArray(errObj?.errors) ? errObj.errors[0] : undefined;
    const firstDetail = Array.isArray(errObj?.details)
      ? errObj.details.find((d) => typeof d?.reason === "string")
      : undefined;

    return {
      status: safeToken(errObj?.status),
      reason: safeToken(firstErr?.reason ?? firstDetail?.reason),
      domain: safeToken(firstErr?.domain ?? firstDetail?.domain),
      messageCategory: classifyUpstreamMessageSafely(errObj?.message ?? firstErr?.message)
    };
  } catch {
    return { status: "UNPARSEABLE", reason: "UNKNOWN", domain: "UNKNOWN", messageCategory: "UNKNOWN" };
  }
}

export function parseIsoTimestampMs(raw: unknown): number | null {
  if (typeof raw !== "string" || !raw.trim()) return null;
  const parsed = Date.parse(raw);
  return Number.isFinite(parsed) ? parsed : null;
}

export function parseGooglePlaySubscriptionV2Response(
  raw: Record<string, unknown>
): GooglePlaySubscriptionV2Result {
  const subscriptionState = (
    typeof raw.subscriptionState === "string"
      ? raw.subscriptionState
      : "SUBSCRIPTION_STATE_UNSPECIFIED"
  ) as GooglePlaySubscriptionV2State;

  const acknowledgementState = (
    typeof raw.acknowledgementState === "string"
      ? raw.acknowledgementState
      : "ACKNOWLEDGEMENT_STATE_UNSPECIFIED"
  ) as GooglePlayAcknowledgementState;

  const latestOrderId =
    typeof raw.latestOrderId === "string" && raw.latestOrderId.trim()
      ? raw.latestOrderId.trim()
      : null;

  const linkedPurchaseToken =
    typeof raw.linkedPurchaseToken === "string" && raw.linkedPurchaseToken.trim()
      ? raw.linkedPurchaseToken.trim()
      : null;

  const externalIds =
    raw.externalAccountIdentifiers && typeof raw.externalAccountIdentifiers === "object"
      ? (raw.externalAccountIdentifiers as Record<string, unknown>)
      : null;
  const obfuscatedExternalAccountId =
    externalIds &&
    typeof externalIds.obfuscatedExternalAccountId === "string" &&
    externalIds.obfuscatedExternalAccountId.trim()
      ? externalIds.obfuscatedExternalAccountId.trim()
      : null;

  const canceledCtx =
    raw.canceledStateContext && typeof raw.canceledStateContext === "object"
      ? (raw.canceledStateContext as Record<string, unknown>)
      : null;
  const hasRevocationSignal = Boolean(
    canceledCtx?.developerInitiatedCancellation ||
      canceledCtx?.replacementCancellation ||
      raw.revocationContext
  );

  const rawItems = Array.isArray(raw.lineItems) ? raw.lineItems : [];
  const lineItems: GooglePlaySubscriptionLineItem[] = [];
  for (const item of rawItems) {
    if (!item || typeof item !== "object") continue;
    const rec = item as Record<string, unknown>;
    const productId = typeof rec.productId === "string" ? rec.productId.trim().toLowerCase() : "";
    if (!productId) continue;
    const autoRenewingPlan =
      rec.autoRenewingPlan && typeof rec.autoRenewingPlan === "object"
        ? (rec.autoRenewingPlan as Record<string, unknown>)
        : null;
    const offerDetails =
      rec.offerDetails && typeof rec.offerDetails === "object"
        ? (rec.offerDetails as Record<string, unknown>)
        : null;
    lineItems.push({
      productId,
      expiryTimeMs: parseIsoTimestampMs(rec.expiryTime),
      autoRenewing: autoRenewingPlan?.autoRenewEnabled === true,
      basePlanId:
        offerDetails && typeof offerDetails.basePlanId === "string"
          ? offerDetails.basePlanId.trim()
          : null
    });
  }

  const isTestPurchase = Boolean(raw.testPurchase && typeof raw.testPurchase === "object");

  return {
    subscriptionState,
    acknowledgementState,
    latestOrderId,
    linkedPurchaseToken,
    obfuscatedExternalAccountId,
    isRevokedOrRefunded: hasRevocationSignal,
    isTestPurchase,
    lineItems,
    startTimeMs: parseIsoTimestampMs(raw.startTime)
  };
}
