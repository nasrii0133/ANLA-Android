import { AnalysisOperationType } from "../shared/types";

/**
 * Türkçe metinler ve yapılandırılmış JSON şemaları için muhafazakâr yerel token tahminleyici.
 *
 * Türkçe sondan eklemeli yapıda karakter/token oranı İngilizceye (~4.0) kıyasla
 * daha düşüktür (~3.2 - 3.6). Maliyet korumasında eksik tahmini önlemek için
 * 3.3 karakter/token konservatif katsayısı kullanılır.
 */
const TURKISH_CHARS_PER_TOKEN = 3.3;

const PROMPT_AND_SCHEMA_OVERHEAD_TOKENS: Record<AnalysisOperationType, number> = {
  DOCUMENT_ANALYSIS: 620,
  DOCUMENT_RAG: 560,
  DOCUMENT_COMPARE: 680
};

export function estimateInputTokens(
  operationType: AnalysisOperationType,
  totalInputChars: number
): number {
  const safeChars = Math.max(0, totalInputChars);
  const textTokens = Math.ceil(safeChars / TURKISH_CHARS_PER_TOKEN);
  const overhead = PROMPT_AND_SCHEMA_OVERHEAD_TOKENS[operationType];
  return textTokens + overhead;
}

export function utcDayKey(timestampMs: number): string {
  return new Date(timestampMs).toISOString().slice(0, 10);
}

export function utcMonthKey(timestampMs: number): string {
  return new Date(timestampMs).toISOString().slice(0, 7);
}
