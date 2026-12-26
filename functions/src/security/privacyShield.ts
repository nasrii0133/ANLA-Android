/**
 * ANLA Sunucu Tarafı Privacy Shield (Derinlemesine Savunma Katmanı).
 *
 * İstemci tarafı maskelemeye ek olarak, herhangi bir AI sağlayıcısına (Gemini) gönderilmeden önce
 * hassas kişisel verileri ve gizli anahtarları deterministik olarak maskeler.
 * Ham belge içeriği veya kişisel veri hiçbir zaman loglanmaz.
 */

export type ServerSensitiveCategory =
  | "SECRET"
  | "IBAN"
  | "EMAIL"
  | "CARD_NUMBER"
  | "TCKN"
  | "PHONE"
  | "PASSPORT_OR_ID"
  | "TAX_ID"
  | "ADDRESS"
  | "HEALTH_SENSITIVITY";

export interface ServerPrivacyShieldResult {
  readonly sanitizedText: string;
  readonly redactionCount: number;
  readonly maskedCategories: readonly ServerSensitiveCategory[];
  readonly containsHealthSensitivity: boolean;
}

const PEM_PRIVATE_KEY_RE =
  /-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----/gi;
const GOOGLE_API_KEY_RE = /\bAIza[0-9A-Za-z\-_]{35}\b/g;
const PREFIX_SECRET_RE = /\b(?:sk|pk|rk|ghp|gho|xoxb|xoxp)-[0-9A-Za-z\-_]{16,}\b/g;
const BEARER_TOKEN_RE = /\bBearer\s+[A-Za-z0-9\-._~+/]+=*\b/gi;
const JWT_RE = /\beyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b/g;
const KEY_VALUE_SECRET_RE =
  /\b(api[_-]?key|secret[_-]?key|access[_-]?token|refresh[_-]?token|private[_-]?key|password|parola|sifre|şifre)\s*[:=]\s*([^\s,;'"\n]{6,})/gi;

const TR_IBAN_RE = /\bTR\d{2}(?:[\s-]?\d{4}){5}[\s-]?\d{2}\b/gi;
const INTL_IBAN_RE = /\b[A-Z]{2}\d{2}(?:[\s-]?[A-Z0-9]{4}){3,7}(?:[\s-]?[A-Z0-9]{1,4})?\b/gi;
const EMAIL_RE = /\b[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9.-]{1,253}\.[A-Za-z]{2,24}\b/g;
const CARD_CANDIDATE_RE = /(?<!\d)(?:\d[ -]?){13,19}(?!\d)/g;
const LABELED_TCKN_RE =
  /(\b(?:T\.?\s*C\.?\s*(?:Kimlik\s*)?(?:No|Numaras[ıi])?|TCKN)\s*[:#-]?\s*)(\d{11})\b/gi;
const STANDALONE_11_DIGITS_RE = /(?<!\d)([1-9]\d{10})(?!\d)/g;
const TR_PHONE_RE =
  /(?<!\d)(?:(?:\+90|0090)[\s-]?|0)\(?[2-5]\d{2}\)?[\s-]?\d{3}[\s-]?\d{2}[\s-]?\d{2}(?!\d)/g;
const INTL_PHONE_RE =
  /(?<!\d)\+[1-9]\d{1,2}[\s-]?\(?\d{2,4}\)?[\s-]?\d{3,4}[\s-]?\d{2,4}(?!\d)/g;
const LABELED_PASSPORT_RE =
  /(\b(?:Pasaport\s*(?:No|Numaras[ıi])?|Passport\s*(?:No|Number)?|Kimlik\s*Seri\s*(?:No)?|Seri\s*No)\s*[:#-]?\s*)([A-Z]\d{2}[A-Z0-9]\d{5,6}|[A-Z]{1,2}\d{6,8})\b/gi;
const LABELED_TAX_ID_RE =
  /(\b(?:VKN|Vergi\s*(?:Kimlik\s*)?(?:No|Numaras[ıi])?|Mersis\s*(?:No)?)\s*[:#-]?\s*)(\d{10,16})\b/gi;
const TR_ADDRESS_RE =
  /\b[\p{L}0-9.\- ]{2,40}\s+(?:Mah\.|Mahallesi)\s+[\p{L}0-9.,\-/ ]{3,75}?(?:Cad\.|Caddesi|Sok\.|Soka[ğg][ıi]|Sk\.|Bulvar[ıi]|Blv\.)[\p{L}0-9.,\-/: ]{1,55}?(?:No\s*[:.]?\s*\d+[\p{L}0-9/-]*)(?:\s+(?:Kat|Daire|D)\s*[:.]?\s*\d+[\p{L}0-9/-]*){0,2}/giu;
const HEALTH_SIGNAL_RE =
  /\b(epikriz|tan[ıi]\s*kodu|icd-?10|kan\s*grubu|patoloji\s*raporu|ameliyat\s*notu|re[çc]ete\s*no|psikiyatri|onkoloji|kemoterapi|hiv\s*pozitif|hepatit\s*[bc]|hemoglobin|tahlil\s*sonucu|muayene\s*bulgular[ıi]|kronik\s*hastal[ıi]k)\b/i;

export function isValidTurkishIdNumber(digits: string): boolean {
  if (!/^[1-9]\d{10}$/.test(digits)) return false;
  const d = Array.from(digits, (ch) => Number(ch));
  const oddSum = d[0] + d[2] + d[4] + d[6] + d[8];
  const evenSum = d[1] + d[3] + d[5] + d[7];
  const tenth = (((oddSum * 7 - evenSum) % 10) + 10) % 10;
  if (tenth !== d[9]) return false;
  let firstTenSum = 0;
  for (let i = 0; i < 10; i += 1) firstTenSum += d[i];
  return firstTenSum % 10 === d[10];
}

export function isValidLuhn(digits: string): boolean {
  if (!/^\d{13,19}$/.test(digits)) return false;
  let sum = 0;
  let doubleNext = false;
  for (let i = digits.length - 1; i >= 0; i -= 1) {
    let n = Number(digits[i]);
    if (doubleNext) {
      n *= 2;
      if (n > 9) n -= 9;
    }
    sum += n;
    doubleNext = !doubleNext;
  }
  return sum % 10 === 0;
}

export function isValidIbanMod97(compactUpper: string): boolean {
  if (!/^[A-Z]{2}\d{2}[A-Z0-9]{11,30}$/.test(compactUpper)) return false;
  const rearranged = compactUpper.slice(4) + compactUpper.slice(0, 4);
  let remainder = 0;
  for (let i = 0; i < rearranged.length; i += 1) {
    const code = rearranged.charCodeAt(i);
    if (code >= 48 && code <= 57) {
      remainder = (remainder * 10 + (code - 48)) % 97;
    } else if (code >= 65 && code <= 90) {
      remainder = (remainder * 100 + (code - 55)) % 97;
    } else {
      return false;
    }
  }
  return remainder === 1;
}

export function sanitizeTextForAiProvider(input: string): ServerPrivacyShieldResult {
  if (!input || !input.trim()) {
    return {
      sanitizedText: input,
      redactionCount: 0,
      maskedCategories: [],
      containsHealthSensitivity: false
    };
  }

  let current = input;
  let redactionCount = 0;
  const categories = new Set<ServerSensitiveCategory>();

  const replaceSimple = (
    re: RegExp,
    placeholder: string,
    category: ServerSensitiveCategory
  ): void => {
    let count = 0;
    current = current.replace(re, () => {
      count += 1;
      return placeholder;
    });
    if (count > 0) {
      redactionCount += count;
      categories.add(category);
    }
  };

  replaceSimple(PEM_PRIVATE_KEY_RE, "[MASKED_SECRET]", "SECRET");
  replaceSimple(GOOGLE_API_KEY_RE, "[MASKED_SECRET]", "SECRET");
  replaceSimple(PREFIX_SECRET_RE, "[MASKED_SECRET]", "SECRET");
  replaceSimple(BEARER_TOKEN_RE, "[MASKED_SECRET]", "SECRET");
  replaceSimple(JWT_RE, "[MASKED_SECRET]", "SECRET");
  current = current.replace(KEY_VALUE_SECRET_RE, (full, key: string, val: string) => {
    if (val.startsWith("[MASKED_")) return full;
    redactionCount += 1;
    categories.add("SECRET");
    return `${key}=[MASKED_SECRET]`;
  });

  replaceSimple(TR_IBAN_RE, "[MASKED_IBAN]", "IBAN");
  current = current.replace(INTL_IBAN_RE, (full) => {
    const compact = full.replace(/[\s-]/g, "").toUpperCase();
    if (compact.length >= 15 && compact.length <= 34 && isValidIbanMod97(compact)) {
      redactionCount += 1;
      categories.add("IBAN");
      return "[MASKED_IBAN]";
    }
    return full;
  });

  replaceSimple(EMAIL_RE, "[MASKED_EMAIL]", "EMAIL");

  current = current.replace(CARD_CANDIDATE_RE, (full) => {
    const digits = full.replace(/\D/g, "");
    if (digits.length >= 13 && digits.length <= 19 && isValidLuhn(digits)) {
      redactionCount += 1;
      categories.add("CARD_NUMBER");
      return "[MASKED_CARD]";
    }
    return full;
  });

  current = current.replace(LABELED_TCKN_RE, (_full, prefix: string) => {
    redactionCount += 1;
    categories.add("TCKN");
    return `${prefix}[MASKED_TCKN]`;
  });
  current = current.replace(STANDALONE_11_DIGITS_RE, (full, digits: string) => {
    if (isValidTurkishIdNumber(digits)) {
      redactionCount += 1;
      categories.add("TCKN");
      return "[MASKED_TCKN]";
    }
    return full;
  });

  replaceSimple(TR_PHONE_RE, "[MASKED_PHONE]", "PHONE");
  replaceSimple(INTL_PHONE_RE, "[MASKED_PHONE]", "PHONE");

  current = current.replace(LABELED_PASSPORT_RE, (_full, prefix: string) => {
    redactionCount += 1;
    categories.add("PASSPORT_OR_ID");
    return `${prefix}[MASKED_PASSPORT_OR_ID]`;
  });

  current = current.replace(LABELED_TAX_ID_RE, (_full, prefix: string) => {
    redactionCount += 1;
    categories.add("TAX_ID");
    return `${prefix}[MASKED_TAX_ID]`;
  });

  replaceSimple(TR_ADDRESS_RE, "[MASKED_ADDRESS]", "ADDRESS");

  const containsHealthSensitivity = HEALTH_SIGNAL_RE.test(current);
  if (containsHealthSensitivity) {
    categories.add("HEALTH_SENSITIVITY");
  }

  return {
    sanitizedText: current,
    redactionCount,
    maskedCategories: Array.from(categories),
    containsHealthSensitivity
  };
}
