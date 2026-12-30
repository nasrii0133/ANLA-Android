import { createHmac } from "node:crypto";
import { GatewayError } from "../errors/gatewayErrors";

/**
 * ANLA Kalıcı ve Gizlilik Odaklı Kota Kimliği Parmak İzi Modülü.
 *
 * Güvenlik ve gizlilik ilkeleri:
 * - Ham e-posta veya Google hesap kimliği `quotaIdentityLedger` belgelerinde ASLA saklanmaz.
 * - Yalnızca sunucu tarafındaki gizli anahtarla (Google Cloud Secret Manager:
 *   `QUOTA_IDENTITY_HMAC_KEY`) üretilen tek yönlü, anahtarlı HMAC-SHA256 parmak izi kullanılır.
 * - Gmail nokta/alias normalizasyonu YALNIZCA `gmail.com` ve `googlemail.com` alan adlarına
 *   uygulanır; diğer kurumsal/üniversite/özel e-posta sağlayıcılarına körü körüne uygulanmaz.
 * - Doğrulanmamış e-posta adresleri (`emailVerified !== true`) asla mevcut bir kimlik defterine
 *   bağlanmaz veya başka bir kullanıcının kota geçmişini ifşa etmez.
 */

export const IDENTITY_FINGERPRINT_VERSION = 1;
export const MIN_HMAC_KEY_LENGTH = 32;

const GMAIL_DOMAINS: ReadonlySet<string> = new Set(["gmail.com", "googlemail.com"]);

export interface VerifiedAuthIdentity {
  readonly uid: string;
  readonly email: string | null;
  readonly emailVerified: boolean;
  readonly signInProvider: string | null;
  readonly googleSub: string | null;
  readonly authTimeSeconds: number | null;
}

export interface HmacKeyRing {
  readonly activeKeyVersion: string;
  readonly activeKey: string;
  readonly previousKeyVersion?: string | null;
  readonly previousKey?: string | null;
}

export interface ResolvedIdentityKeys {
  readonly uid: string;
  readonly primaryEmailFingerprint: string | null;
  readonly previousEmailFingerprint: string | null;
  readonly googleSubFingerprint: string | null;
  readonly previousGoogleSubFingerprint: string | null;
  readonly keyVersion: string;
  /** Doğrulanmış e-posta veya Google hesap kimliği üzerinden kalıcı kota defterine bağlanabilir mi? */
  readonly canAccessPersistentLedger: boolean;
  /** Normal e-posta hesabında e-posta sahipliği henüz doğrulanmadıysa true. */
  readonly emailVerificationRequired: boolean;
  readonly signInProvider: string | null;
  readonly authTimeSeconds: number | null;
  /**
   * Gizlilik-minimal anahtarlı belge belirteci türetici (yalnızca bellek içi fonksiyon;
   * JSON serileştirmesinde veya Firestore yazımlarında asla ham anahtar sızdırmaz).
   */
  readonly deriveDocumentTokens?: (documentFingerprint: string) => {
    readonly activeToken: string;
    readonly previousToken: string | null;
  };
}

/**
 * Firebase Auth `UserRecord` (ör. V11 eski istemcinin doğrudan `firebaseUser.delete()`
 * çağrısını yakalayan `auth.user().onDelete` sunucu tetikleyicisi) üzerinden doğrulanmış
 * kimlik bilgisini çıkarır.
 */
export function extractVerifiedIdentityFromUserRecord(user: {
  uid?: string;
  email?: string | null;
  emailVerified?: boolean;
  providerData?: ReadonlyArray<{
    providerId?: string;
    uid?: string;
    email?: string | null;
  }>;
}): VerifiedAuthIdentity {
  const uid = typeof user.uid === "string" ? user.uid.trim() : "";
  const providers = Array.isArray(user.providerData) ? user.providerData : [];
  const googleProvider = providers.find((p) => p?.providerId === "google.com");
  const googleSub =
    typeof googleProvider?.uid === "string" && googleProvider.uid.trim().length > 0
      ? googleProvider.uid.trim().slice(0, 128)
      : null;

  const rawEmail =
    (typeof user.email === "string" && user.email.trim()) ||
    (typeof googleProvider?.email === "string" && googleProvider.email.trim()) ||
    "";
  const email = rawEmail.length > 0 ? rawEmail : null;
  const emailVerified = user.emailVerified === true || Boolean(googleProvider);
  const signInProvider = googleProvider
    ? "google.com"
    : providers[0]?.providerId?.trim() || null;

  return {
    uid,
    email,
    emailVerified,
    signInProvider,
    googleSub,
    authTimeSeconds: null
  };
}

/**
 * Firebase Callable `request.auth` nesnesinden yalnızca sunucu tarafından doğrulanmış
 * token iddialarını çıkarır. İstemci payload alanlarına ASLA bakmaz.
 */
export function extractVerifiedAuthIdentity(auth: {
  uid?: string;
  token?: Record<string, unknown>;
} | null | undefined): VerifiedAuthIdentity {
  const uid = typeof auth?.uid === "string" ? auth.uid.trim() : "";
  const token = (auth?.token && typeof auth.token === "object"
    ? auth.token
    : {}) as Record<string, unknown>;

  const rawEmail = typeof token.email === "string" ? token.email.trim() : "";
  const email = rawEmail.length > 0 ? rawEmail : null;
  const emailVerified = token.email_verified === true;
  const authTimeSeconds =
    typeof token.auth_time === "number" && Number.isFinite(token.auth_time)
      ? Math.floor(token.auth_time)
      : null;

  const firebaseClaim =
    token.firebase && typeof token.firebase === "object"
      ? (token.firebase as Record<string, unknown>)
      : undefined;

  const signInProvider =
    typeof firebaseClaim?.sign_in_provider === "string" &&
    firebaseClaim.sign_in_provider.trim().length > 0
      ? firebaseClaim.sign_in_provider.trim()
      : null;

  let googleSub: string | null = null;
  const identities =
    firebaseClaim?.identities && typeof firebaseClaim.identities === "object"
      ? (firebaseClaim.identities as Record<string, unknown>)
      : undefined;
  const googleIds = identities?.["google.com"];
  if (Array.isArray(googleIds) && googleIds.length > 0 && typeof googleIds[0] === "string") {
    const cleanSub = googleIds[0].trim();
    if (cleanSub.length > 0 && cleanSub.length <= 128) {
      googleSub = cleanSub;
    }
  }

  return {
    uid,
    email,
    emailVerified,
    signInProvider,
    googleSub,
    authTimeSeconds
  };
}

/**
 * Sağlayıcıya duyarlı, deterministik e-posta normalizasyonu.
 *
 * - Unicode NFKC + trim + küçük harf uygulanır.
 * - YALNIZCA `gmail.com` / `googlemail.com` alan adlarında:
 *   1) alan adı `gmail.com` olarak birleştirilir,
 *   2) `+alias` eki kaldırılır,
 *   3) yerel bölümdeki noktalar (`.`) kaldırılır.
 * - Diğer tüm e-posta sağlayıcılarında (Outlook, Yahoo, iCloud, kurumsal, üniversite vb.)
 *   nokta veya `+` karakterleri silinmez; böylece farklı gerçek kullanıcılar çakışmaz.
 */
export function normalizeVerifiedEmailForQuota(rawEmail: string | null | undefined): string | null {
  if (!rawEmail || typeof rawEmail !== "string") return null;
  const cleaned = rawEmail.normalize("NFKC").trim().toLowerCase();
  if (!cleaned || cleaned.length > 320 || /\s/.test(cleaned)) return null;

  const atIndex = cleaned.indexOf("@");
  if (atIndex <= 0 || atIndex !== cleaned.lastIndexOf("@")) return null;

  let localPart = cleaned.slice(0, atIndex);
  let domain = cleaned.slice(atIndex + 1);

  if (!localPart || !domain || !domain.includes(".") || domain.startsWith(".") || domain.endsWith(".")) {
    return null;
  }

  if (GMAIL_DOMAINS.has(domain)) {
    domain = "gmail.com";
    const plusIndex = localPart.indexOf("+");
    if (plusIndex >= 0) {
      localPart = localPart.slice(0, plusIndex);
    }
    localPart = localPart.replace(/\./g, "");
    if (!localPart) return null;
  }

  return `${localPart}@${domain}`;
}

/**
 * Anahtarlı HMAC-SHA256 kimlik parmak izi üretir.
 * Çıktı biçimi: `<keyVersion>_<64-hex-hmac>` (Firestore belge kimliği olarak güvenlidir).
 */
export function computeKeyedIdentityFingerprint(params: {
  readonly secretKey: string;
  readonly keyVersion: string;
  readonly identityType: "VERIFIED_EMAIL" | "GOOGLE_SUB";
  readonly canonicalValue: string;
}): string {
  const key = params.secretKey;
  if (!key || key.length < MIN_HMAC_KEY_LENGTH) {
    throw new GatewayError({
      code: "INTERNAL_ERROR",
      userMessage: "Sunucu kimlik güvenlik anahtarı yapılandırılmamış."
    });
  }
  const cleanVersion = params.keyVersion.trim().replace(/[^A-Za-z0-9_-]/g, "") || "v1";
  const payload = `anla:quota-identity:${cleanVersion}:${params.identityType}:${params.canonicalValue}`;
  const digest = createHmac("sha256", Buffer.from(key, "utf8"))
    .update(payload, "utf8")
    .digest("hex");
  return `${cleanVersion}_${digest}`;
}

/**
 * Hesap silme + yeniden kayıt sonrası aynı belgenin haksız çift kredi düşmesini önlemek
 * için gizlilik-minimal, sunucu anahtarlı belge belirteci üretir.
 * Ham belge içeriği, dosya adı veya ham belge SHA-256 değeri defterde ASLA saklanmaz.
 */
export function computeKeyedDocumentToken(params: {
  readonly secretKey: string;
  readonly keyVersion: string;
  readonly documentFingerprint: string;
}): string {
  const key = params.secretKey;
  if (!key || key.length < MIN_HMAC_KEY_LENGTH) {
    throw new GatewayError({
      code: "INTERNAL_ERROR",
      userMessage: "Sunucu kimlik güvenlik anahtarı yapılandırılmamış."
    });
  }
  const cleanDoc = params.documentFingerprint.trim().toLowerCase();
  const cleanVersion = params.keyVersion.trim().replace(/[^A-Za-z0-9_-]/g, "") || "v1";
  const payload = `anla:quota-doc:${cleanVersion}:${cleanDoc}`;
  const digest = createHmac("sha256", Buffer.from(key, "utf8"))
    .update(payload, "utf8")
    .digest("hex");
  return `${cleanVersion}_doc_${digest.slice(0, 32)}`;
}

/**
 * Sunucu tarafı doğrulanmış kimlik bağlamından kalıcı kota defteri anahtarlarını çözer.
 * - Üretim ortamında gizli anahtar eksik veya kısaysa fail-closed hata fırlatır.
 * - Doğrulanmamış normal e-posta hesaplarında parmak izi hesaplamaz ve defter erişimi vermez.
 */
export function resolveIdentityKeys(params: {
  readonly identity: VerifiedAuthIdentity;
  readonly keyRing: HmacKeyRing | null;
  readonly requireVerifiedEmailForFreeQuota: boolean;
}): ResolvedIdentityKeys {
  const { identity, keyRing, requireVerifiedEmailForFreeQuota } = params;
  const cleanUid = identity.uid.trim();
  if (!cleanUid) {
    throw new GatewayError({
      code: "UNAUTHENTICATED",
      userMessage: "Bu işlem için aktif bir kullanıcı oturumu gereklidir."
    });
  }

  const hasVerifiedGoogleSub = Boolean(identity.googleSub);
  const isGoogleSignIn = identity.signInProvider === "google.com" || hasVerifiedGoogleSub;
  const effectivelyVerifiedEmail = Boolean(identity.email) && (identity.emailVerified || isGoogleSignIn);

  // Doğrulanmamış normal e-posta hesabı: başka kullanıcının kotasını asla ifşa etmez veya devralmaz.
  if (!effectivelyVerifiedEmail && !hasVerifiedGoogleSub) {
    const needsVerification =
      requireVerifiedEmailForFreeQuota &&
      Boolean(identity.email) &&
      !identity.emailVerified;
    return {
      uid: cleanUid,
      primaryEmailFingerprint: null,
      previousEmailFingerprint: null,
      googleSubFingerprint: null,
      previousGoogleSubFingerprint: null,
      keyVersion: keyRing?.activeKeyVersion ?? "v1",
      canAccessPersistentLedger: false,
      emailVerificationRequired: needsVerification,
      signInProvider: identity.signInProvider,
      authTimeSeconds: identity.authTimeSeconds
    };
  }

  if (!keyRing || !keyRing.activeKey || keyRing.activeKey.length < MIN_HMAC_KEY_LENGTH) {
    throw new GatewayError({
      code: "INTERNAL_ERROR",
      userMessage: "Kota güvenlik yapılandırması tamamlanamadığı için işlem durduruldu."
    });
  }

  const normalizedEmail = effectivelyVerifiedEmail
    ? normalizeVerifiedEmailForQuota(identity.email)
    : null;

  const primaryEmailFingerprint = normalizedEmail
    ? computeKeyedIdentityFingerprint({
        secretKey: keyRing.activeKey,
        keyVersion: keyRing.activeKeyVersion,
        identityType: "VERIFIED_EMAIL",
        canonicalValue: normalizedEmail
      })
    : null;

  const hasRotationPrevKey = Boolean(
    keyRing.previousKey &&
      keyRing.previousKey.length >= MIN_HMAC_KEY_LENGTH &&
      keyRing.previousKeyVersion &&
      keyRing.previousKeyVersion !== keyRing.activeKeyVersion
  );

  const previousEmailFingerprint =
    normalizedEmail && hasRotationPrevKey && keyRing.previousKey && keyRing.previousKeyVersion
      ? computeKeyedIdentityFingerprint({
          secretKey: keyRing.previousKey,
          keyVersion: keyRing.previousKeyVersion,
          identityType: "VERIFIED_EMAIL",
          canonicalValue: normalizedEmail
        })
      : null;

  const googleSubFingerprint = identity.googleSub
    ? computeKeyedIdentityFingerprint({
        secretKey: keyRing.activeKey,
        keyVersion: keyRing.activeKeyVersion,
        identityType: "GOOGLE_SUB",
        canonicalValue: identity.googleSub
      })
    : null;

  const previousGoogleSubFingerprint =
    identity.googleSub && hasRotationPrevKey && keyRing.previousKey && keyRing.previousKeyVersion
      ? computeKeyedIdentityFingerprint({
          secretKey: keyRing.previousKey,
          keyVersion: keyRing.previousKeyVersion,
          identityType: "GOOGLE_SUB",
          canonicalValue: identity.googleSub
        })
      : null;

  const canAccessPersistentLedger = Boolean(primaryEmailFingerprint || googleSubFingerprint);
  const deriveDocumentTokens = canAccessPersistentLedger
    ? (documentFingerprint: string) => ({
        activeToken: computeKeyedDocumentToken({
          secretKey: keyRing.activeKey,
          keyVersion: keyRing.activeKeyVersion,
          documentFingerprint
        }),
        previousToken:
          hasRotationPrevKey && keyRing.previousKey && keyRing.previousKeyVersion
            ? computeKeyedDocumentToken({
                secretKey: keyRing.previousKey,
                keyVersion: keyRing.previousKeyVersion,
                documentFingerprint
              })
            : null
      })
    : undefined;

  return {
    uid: cleanUid,
    primaryEmailFingerprint,
    previousEmailFingerprint,
    googleSubFingerprint,
    previousGoogleSubFingerprint,
    keyVersion: keyRing.activeKeyVersion,
    canAccessPersistentLedger,
    emailVerificationRequired: false,
    signInProvider: identity.signInProvider,
    authTimeSeconds: identity.authTimeSeconds,
    deriveDocumentTokens
  };
}
