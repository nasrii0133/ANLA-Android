/**
 * ANLA Gemini Girdi Optimizasyonu (Anlam-Korumalı OCR/PDF Ön İşleyici — Denetlenmiş Sürüm 2).
 *
 * Amaç:
 * - Sunucu belge parmak izini (`serverDocumentFingerprint`) ve Privacy Shield
 *   `[MASKED_*]` belirteçlerini BOZMADAN, yalnızca yapay zekâ sağlayıcısına
 *   gönderilen metindeki anlamsız OCR gürültüsünü ve gerçek sayfa üst/alt
 *   bilgilerini temizleyerek gereksiz input token tüketimini azaltmak.
 *
 * Bağımsız Denetim Sonrası Güvenlik & Anlam Korumaları:
 * - `SAYFA N` işaretlerine, rakamlara, tarihlere, tutarlara, para birimlerine,
 *   yüzdelere, tablo/sütun ayraçlarına (`|`, çoklu sütun boşlukları) ve `[MASKED_*]`
 *   etiketlerine ASLA dokunmaz.
 * - Tekrarlanan üst/alt bilgi tekilleştirmesi YALNIZCA her sayfanın ilk 2 veya
 *   son 2 dolu satırı (kenar/marjin bölgesi) için uygulanır; sayfa gövdesindeki
 *   tekrarlayan hukuki maddeler, imza/kaşe satırları veya tablo başlıkları ASLA silinmez.
 * - Hukuki/yükümlülük/olumsuzluk/istisna/imza anahtar kelimesi içeren satırlar
 *   marjin bölgesinde dahi tekilleştirilmez.
 * - Yalnızca gürültüden oluşan bozuk OCR çıktısını asla boş string'e dönüştürmez.
 */

export interface TextOptimizationResult {
  readonly optimizedText: string;
  readonly originalChars: number;
  readonly optimizedChars: number;
  readonly charsSaved: number;
  readonly separatorCharsRemoved: number;
  readonly repeatedBoilerplateLinesRemoved: number;
}

const PAGE_MARKER_LINE_RE = /^SAYFA\s+\d{1,4}$/i;
const DECORATIVE_RUN_RE = /([_\-.=*~•·])\1{4,}/g;
const PURE_NOISE_LINE_RE = /^[\s|¦!.,:;_\-=*~•·/\\]+$/;
const MASKED_TOKEN_RE = /\[MASKED_[A-Z0-9_]+\]/;
const DIGIT_RE = /\d/;
const CURRENCY_OR_PERCENT_RE = /(?:₺|\$|€|%|¥|\b(?:tl|try|usd|eur|gbp|jpy)\b)/i;
const TABLE_PIPE_RE = /\|/;
const PROTECTED_SEMANTIC_RE =
  /(?:madde|fesih|iptal|ceza|faiz|ödeme|odeme|tutar|bedel|vade|yükümlü|yukumlu|sorumlu|taahhüt|taahhut|değil|degil|hariç|haric|istisna|edilmez|edilemez|geçersiz|gecersiz|imza|kaşe|kase|onay|kabul|red|ihtar|tebligat|süre|sure|tarih|kira|depozito|clause|article|cancel|termination|penalty|payment|amount|deadline|obligation|except|unless|not|non-refundable|signature|stamp|条|契約|支払|期限|解約|禁止|例外|署名|印)/i;

const MARGIN_WINDOW_LINES = 2;
const MIN_REPEATED_PAGES = 4;

interface PageLineRecord {
  readonly rawLine: string;
  readonly trimmed: string;
  readonly pageIdx: number;
  readonly isMarginLine: boolean;
}

function isProtectedFromBoilerplateDeduplication(trimmed: string): boolean {
  if (trimmed.length < 6 || trimmed.length > 90) return true;
  if (PAGE_MARKER_LINE_RE.test(trimmed)) return true;
  if (MASKED_TOKEN_RE.test(trimmed)) return true;
  if (DIGIT_RE.test(trimmed)) return true;
  if (CURRENCY_OR_PERCENT_RE.test(trimmed)) return true;
  if (TABLE_PIPE_RE.test(trimmed)) return true;
  if (PURE_NOISE_LINE_RE.test(trimmed)) return true;
  if (PROTECTED_SEMANTIC_RE.test(trimmed)) return true;
  return false;
}

/**
 * Tablo ve iki sütunlu belgelerdeki sütun boşluklarını tamamen ezmeden yalnızca
 * aşırı uzun yatay boşluk dizilerini (>= 5 boşluk) çift boşluğa indirger; tabları korur.
 */
function normalizeHorizontalWhitespacePreservingColumns(line: string): string {
  return line.replace(/ {5,}/g, "  ").trim();
}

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
  // 3 karakterlik ayraca indirge; gerçek metin, rakam ve tablo borularını koru.
  const withoutLongSeparators = sanitizedText.replace(DECORATIVE_RUN_RE, (match, ch: string) => {
    const replacement = ch.repeat(3);
    separatorCharsRemoved += match.length - replacement.length;
    return replacement;
  });

  // 2. Sayfa sınırlarını (`SAYFA N`) ve her sayfanın üst/alt marjin satırlarını belirle.
  const rawLines = withoutLongSeparators.split("\n");
  const pages: Array<{ pageIdx: number; lines: Array<{ rawLine: string; trimmed: string }> }> = [];
  let currentPageIdx = 0;
  let currentBucket: Array<{ rawLine: string; trimmed: string }> = [];
  let explicitPageMarkerCount = 0;

  for (const rawLine of rawLines) {
    const trimmed = rawLine.trim();
    if (PAGE_MARKER_LINE_RE.test(trimmed)) {
      if (currentBucket.length > 0) {
        pages.push({ pageIdx: currentPageIdx, lines: currentBucket });
        currentBucket = [];
      }
      explicitPageMarkerCount += 1;
      currentPageIdx += 1;
      currentBucket.push({ rawLine, trimmed });
      continue;
    }
    currentBucket.push({ rawLine, trimmed });
  }
  if (currentBucket.length > 0) {
    pages.push({ pageIdx: currentPageIdx, lines: currentBucket });
  }

  // Her sayfadaki anlamlı (boş olmayan, SAYFA N olmayan) satır indekslerini hesapla
  const taggedRecords: PageLineRecord[] = [];
  const marginPageSetByLine = new Map<string, Set<number>>();

  for (const page of pages) {
    const contentPositions: number[] = [];
    page.lines.forEach((entry, idx) => {
      if (entry.trimmed && !PAGE_MARKER_LINE_RE.test(entry.trimmed) && !PURE_NOISE_LINE_RE.test(entry.trimmed)) {
        contentPositions.push(idx);
      }
    });

    const marginPositionSet = new Set<number>();
    for (let i = 0; i < Math.min(MARGIN_WINDOW_LINES, contentPositions.length); i++) {
      marginPositionSet.add(contentPositions[i]);
    }
    for (
      let i = Math.max(0, contentPositions.length - MARGIN_WINDOW_LINES);
      i < contentPositions.length;
      i++
    ) {
      marginPositionSet.add(contentPositions[i]);
    }

    page.lines.forEach((entry, idx) => {
      const isMarginLine = explicitPageMarkerCount >= MIN_REPEATED_PAGES && marginPositionSet.has(idx);
      taggedRecords.push({
        rawLine: entry.rawLine,
        trimmed: entry.trimmed,
        pageIdx: page.pageIdx,
        isMarginLine
      });

      if (isMarginLine && !isProtectedFromBoilerplateDeduplication(entry.trimmed)) {
        let seenPages = marginPageSetByLine.get(entry.trimmed);
        if (!seenPages) {
          seenPages = new Set<number>();
          marginPageSetByLine.set(entry.trimmed, seenPages);
        }
        seenPages.add(page.pageIdx);
      }
    });
  }

  const repeatedMarginBoilerplate = new Set<string>();
  if (explicitPageMarkerCount >= MIN_REPEATED_PAGES) {
    for (const [line, seenPages] of marginPageSetByLine.entries()) {
      if (seenPages.size >= MIN_REPEATED_PAGES) {
        repeatedMarginBoilerplate.add(line);
      }
    }
  }

  const keptFirstBoilerplate = new Set<string>();
  const cleanedLines: string[] = [];
  let repeatedBoilerplateLinesRemoved = 0;

  for (const record of taggedRecords) {
    const trimmed = record.trimmed;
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
    if (record.isMarginLine && repeatedMarginBoilerplate.has(trimmed)) {
      if (keptFirstBoilerplate.has(trimmed)) {
        repeatedBoilerplateLinesRemoved += 1;
        continue;
      }
      keptFirstBoilerplate.add(trimmed);
    }
    cleanedLines.push(normalizeHorizontalWhitespacePreservingColumns(record.rawLine));
  }

  const optimizedText = cleanedLines.join("\n").replace(/\n{3,}/g, "\n\n").trim();

  // Güvenlik ağı: Yalnızca gürültüden oluşan bozuk OCR çıktısını asla boş string'e dönüştürme.
  if (!optimizedText) {
    return {
      optimizedText: sanitizedText,
      originalChars,
      optimizedChars: originalChars,
      charsSaved: 0,
      separatorCharsRemoved: 0,
      repeatedBoilerplateLinesRemoved: 0
    };
  }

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
