/**
 * ANLA Gemini Girdi Optimizasyonu (Anlam-Korumalı OCR/PDF Ön İşleyici).
 *
 * Amaç:
 * - Sunucu belge parmak izini (`serverDocumentFingerprint`) ve Privacy Shield
 *   `[MASKED_*]` belirteçlerini BOZMADAN, yalnızca yapay zekâ sağlayıcısına
 *   gönderilen metindeki anlamsız OCR gürültüsünü ve tekrarlayan sayfa üst/alt
 *   bilgilerini temizleyerek gereksiz input token tüketimini azaltmak.
 *
 * Güvenlik & Anlam Koruması:
 * - `SAYFA N` işaretlerine, rakamlara, tarihlere, tutarlara ve `[MASKED_*]`
 *   etiketlerine ASLA dokunmaz.
 * - Yalnızca 4 veya daha fazla farklı sayfada birebir tekrarlanan kısa üst/alt
 *   bilgi satırlarının ilk örneğini koruyup sonraki kopyalarını temizler.
 */

export interface TextOptimizationResult {
  readonly optimizedText: string;
  readonly originalChars: number;
  readonly optimizedChars: number;
  readonly charsSaved: number;
  readonly separatorCharsRemoved: number;
  readonly repeatedBoilerplateLinesRemoved: number;
}

const PAGE_MARKER_LINE_RE = /^SAYFA\s+\d{1,4}$/;
const DECORATIVE_RUN_RE = /([_\-.=*~•·])\1{4,}/g;
const PURE_NOISE_LINE_RE = /^[\s|¦!.,:;_\-=*~•·/\\]+$/;
const MASKED_TOKEN_RE = /\[MASKED_[A-Z0-9_]+\]/;
const DIGIT_RE = /\d/;

export function optimizeTextForAiProvider(sanitizedText: string): TextOptimizationResult {
  if (!sanitizedText || !sanitizedText.trim()) {
    return {
      optimizedText: sanitizedText,
      originalChars: sanitizedText?.length ?? 0,
      optimizedChars: sanitizedText?.length ?? 0,
      charsSaved: 0,
      separatorCharsRemoved: 0,
      repeatedBoilerplateLinesRemoved: 0
    };
  }

  const originalChars = sanitizedText.length;
  let separatorCharsRemoved = 0;

  // 1. Uzun dekoratif ayraç dizilerini (ör. "__________", "..........", "----------")
  // tek kısa ayraca indirge; gerçek metin ve rakamları koru.
  const withoutLongSeparators = sanitizedText.replace(DECORATIVE_RUN_RE, (match, ch: string) => {
    const replacement = ch.repeat(3);
    separatorCharsRemoved += match.length - replacement.length;
    return replacement;
  });

  // 2. Satır düzeyinde yalnızca gürültü (ör. "| | | |", "...") içeren satırları at
  // ve çok sayfalı belgelerde >= 4 sayfada birebir tekrarlanan kısa üst/alt bilgileri tekilleştir.
  const rawLines = withoutLongSeparators.split("\n");
  const pageCountByLine = new Map<string, Set<number>>();
  let currentPageIdx = 0;

  for (const rawLine of rawLines) {
    const trimmed = rawLine.trim();
    if (PAGE_MARKER_LINE_RE.test(trimmed)) {
      currentPageIdx += 1;
      continue;
    }
    if (
      trimmed.length >= 6 &&
      trimmed.length <= 90 &&
      !MASKED_TOKEN_RE.test(trimmed) &&
      !DIGIT_RE.test(trimmed) &&
      !PURE_NOISE_LINE_RE.test(trimmed)
    ) {
      let pages = pageCountByLine.get(trimmed);
      if (!pages) {
        pages = new Set<number>();
        pageCountByLine.set(trimmed, pages);
      }
      pages.add(currentPageIdx);
    }
  }

  const repeatedBoilerplate = new Set<string>();
  if (currentPageIdx >= 4) {
    for (const [line, pages] of pageCountByLine.entries()) {
      if (pages.size >= 4) {
        repeatedBoilerplate.add(line);
      }
    }
  }

  const keptFirstBoilerplate = new Set<string>();
  const cleanedLines: string[] = [];
  let repeatedBoilerplateLinesRemoved = 0;

  for (const rawLine of rawLines) {
    const trimmed = rawLine.trim();
    if (!trimmed) {
      if (cleanedLines.length > 0 && cleanedLines[cleanedLines.length - 1] !== "") {
        cleanedLines.push("");
      }
      continue;
    }
    if (PURE_NOISE_LINE_RE.test(trimmed)) {
      separatorCharsRemoved += trimmed.length;
      continue;
    }
    if (repeatedBoilerplate.has(trimmed)) {
      if (keptFirstBoilerplate.has(trimmed)) {
        repeatedBoilerplateLinesRemoved += 1;
        continue;
      }
      keptFirstBoilerplate.add(trimmed);
    }
    cleanedLines.push(trimmed.replace(/[ \t]{2,}/g, " "));
  }

  const optimizedText = cleanedLines.join("\n").replace(/\n{3,}/g, "\n\n").trim();
  const optimizedChars = optimizedText.length;

  return {
    optimizedText,
    originalChars,
    optimizedChars,
    charsSaved: Math.max(0, originalChars - optimizedChars),
    separatorCharsRemoved,
    repeatedBoilerplateLinesRemoved
  };
}
