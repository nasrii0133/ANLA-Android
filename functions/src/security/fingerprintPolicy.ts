import { createHash } from "crypto";

/**
 * Belge parmak izi politikası:
 * - İstemciden gelen SHA-256 ham dosya hash'i tek başına körü körüne kabul edilmez.
 * - Sunucu, gelen normalize edilmiş metin üzerinden deterministik SHA-256 içerik
 *   parmak izi üretir ve kota/deduplication kararında bunu esas alır.
 * - Ham belge metni Firestore'a asla yazılmaz; yalnızca tek yönlü hash saklanır.
 */
export function normalizeTextForFingerprint(raw: string): string {
  return raw
    .normalize("NFC")
    .replace(/\r\n/g, "\n")
    .replace(/\r/g, "\n")
    .replace(/[ \t]+/g, " ")
    .replace(/\n{3,}/g, "\n\n")
    .trim();
}

export function computeServerDocumentFingerprint(primaryText: string, secondaryText?: string): string {
  const canonicalPrimary = normalizeTextForFingerprint(primaryText);
  const canonicalSecondary = secondaryText ? normalizeTextForFingerprint(secondaryText) : "";
  const combined = canonicalSecondary
    ? `${canonicalPrimary}\n<<ANLA_COMPARE_SEP>>\n${canonicalSecondary}`
    : canonicalPrimary;
  return createHash("sha256").update(combined, "utf8").digest("hex");
}

export function computeCanonicalRequestFingerprint(params: {
  uid: string;
  operationType: string;
  documentFingerprint: string;
  question?: string;
}): string {
  const normalizedQuestion = params.question ? normalizeTextForFingerprint(params.question) : "";
  const canonical = `${params.uid}|${params.operationType}|${params.documentFingerprint}|${normalizedQuestion}`;
  return createHash("sha256").update(canonical, "utf8").digest("hex");
}

export function isValidSha256Hex(value: string | undefined): boolean {
  if (!value) return false;
  return /^[a-f0-9]{64}$/i.test(value.trim());
}
