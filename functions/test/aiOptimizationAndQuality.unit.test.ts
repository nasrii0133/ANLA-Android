import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { CLOSED_TEST_PRODUCTION_CONFIG } from "../src/config/costGuardConfig";
import { optimizeTextForAiProvider } from "../src/cost/ocrTextOptimizer";
import { estimateInputTokens } from "../src/cost/tokenBudget";
import { LiveGeminiProvider } from "../src/providers/liveGeminiProvider";

describe("12. Post-Production Gemini AI Maliyet Optimizasyonu, responseSchema ve Kaynak Sadakati Testleri", () => {
  it("OCR/PDF ön işleyici dekoratif ayraçları ve 4+ sayfada tekrarlanan üst/alt bilgileri anlam kaybı olmadan temizler", () => {
    const pages = Array.from({ length: 10 }, (_, idx) => {
      const p = idx + 1;
      return [
        `SAYFA ${p}`,
        "ANLA ÖRNEK KURUMSAL HİZMET SÖZLEŞMESİ - GİZLİ BELGE",
        "____________________________________________________________",
        `Madde ${p}: Aylık hizmet bedeli ${p * 1000} TL olup son ödeme tarihi 15.0${Math.min(p, 9)}.2026 tarihidir.`,
        "............................................................",
        "| | | | |",
        `Taraf iletişim: [MASKED_EMAIL], IBAN: [MASKED_IBAN]`,
        "Tüm hakları saklıdır - Kurumsal Hukuk Müşavirliği"
      ].join("\n");
    }).join("\n\n");

    const result = optimizeTextForAiProvider(pages);

    assert.ok(result.charsSaved > 1_500, `Beklenen anlamlı karakter tasarrufu >1500, gerçek: ${result.charsSaved}`);
    assert.ok(result.separatorCharsRemoved > 1_000);
    assert.equal(result.repeatedBoilerplateLinesRemoved, 18); // 2 tekrarlayan üst/alt bilgi * 9 sonraki sayfa

    // İlk sayfadaki başlık/alt bilgi korunur; tüm SAYFA işaretleri, tutarlar, tarihler ve [MASKED_*] korunur
    assert.ok(result.optimizedText.includes("ANLA ÖRNEK KURUMSAL HİZMET SÖZLEŞMESİ - GİZLİ BELGE"));
    assert.ok(result.optimizedText.includes("Tüm hakları saklıdır - Kurumsal Hukuk Müşavirliği"));
    for (let p = 1; p <= 10; p++) {
      assert.ok(result.optimizedText.includes(`SAYFA ${p}`));
      assert.ok(result.optimizedText.includes(`${p * 1000} TL`));
    }
    assert.ok(result.optimizedText.includes("[MASKED_EMAIL]"));
    assert.ok(result.optimizedText.includes("[MASKED_IBAN]"));

    const beforeTokens = estimateInputTokens("DOCUMENT_ANALYSIS", result.originalChars);
    const afterTokens = estimateInputTokens("DOCUMENT_ANALYSIS", result.optimizedChars);
    assert.ok(afterTokens < beforeTokens, `Token azalmalı: before=${beforeTokens}, after=${afterTokens}`);
  });

  it("Kısa temiz sözleşmede hiçbir anlamlı satırı veya rakam içeren başlığı silmez", () => {
    const clean = [
      "Kira Sözleşmesi",
      "Aylık bedel: 22.500 TL",
      "Başlangıç tarihi: 01.02.2026",
      "Depozito: 45.000 TL"
    ].join("\n");

    const result = optimizeTextForAiProvider(clean);
    assert.equal(result.optimizedText, clean);
    assert.equal(result.charsSaved, 0);
  });

  it("LiveGeminiProvider tüm 3 işlem türü için yerleşik responseSchema ve halüsinasyon-karşıtı kısa sistem talimatı gönderir", async () => {
    const capturedBodies: Array<{
      generationConfig?: {
        responseMimeType?: string;
        responseSchema?: { type?: string; required?: string[] };
        thinkingConfig?: { thinkingLevel?: string };
      };
      systemInstruction?: { parts?: Array<{ text?: string }> };
    }> = [];

    const provider = new LiveGeminiProvider(
      CLOSED_TEST_PRODUCTION_CONFIG,
      () => "fake_test_secret_not_real",
      async (_url, init) => {
        capturedBodies.push(JSON.parse(init?.body ?? "{}"));
        return {
          ok: true,
          status: 200,
          json: async () => ({
            candidates: [
              {
                finishReason: "STOP",
                content: {
                  parts: [{ text: JSON.stringify({ summary: "ok", answer: "ok", generalSummary: "ok" }) }]
                }
              }
            ],
            usageMetadata: { promptTokenCount: 100, candidatesTokenCount: 40, thoughtsTokenCount: 0, totalTokenCount: 140 }
          })
        };
      }
    );

    await provider.generateStructured({
      operationId: "op_schema_doc_001",
      operationType: "DOCUMENT_ANALYSIS",
      text: "Test belgesi",
      model: "gemini-3.5-flash-lite",
      maxOutputTokens: 2048,
      thinkingBudgetTokens: 0,
      effectivePlan: "FREE"
    });
    await provider.generateStructured({
      operationId: "op_schema_rag_002",
      operationType: "DOCUMENT_RAG",
      text: "Test parçası",
      question: "Tarih nedir?",
      model: "gemini-3.5-flash-lite",
      maxOutputTokens: 4096,
      thinkingBudgetTokens: 0,
      effectivePlan: "PLUS"
    });
    await provider.generateStructured({
      operationId: "op_schema_cmp_003",
      operationType: "DOCUMENT_COMPARE",
      text: "Belge 1",
      secondaryText: "Belge 2",
      model: "gemini-3.5-flash-lite",
      maxOutputTokens: 8192,
      thinkingBudgetTokens: 0,
      effectivePlan: "PRO"
    });

    assert.equal(capturedBodies.length, 3);
    assert.deepEqual(
      capturedBodies[0].generationConfig?.responseSchema?.required,
      ["documentType", "detectedLanguage", "summary", "keyPoints", "difficultTerms", "criticalDetails"]
    );
    assert.deepEqual(
      capturedBodies[1].generationConfig?.responseSchema?.required,
      ["foundInDocument", "answer", "citedSections", "generalInfoNote"]
    );
    assert.deepEqual(
      capturedBodies[2].generationConfig?.responseSchema?.required,
      ["generalSummary", "commonPoints", "differences", "changedDates", "changedAmounts", "differentObligations", "attentionPoints"]
    );

    for (const body of capturedBodies) {
      assert.equal(body.generationConfig?.responseMimeType, "application/json");
      assert.equal(body.generationConfig?.thinkingConfig?.thinkingLevel, "minimal");
      const sysText = body.systemInstruction?.parts?.[0]?.text ?? "";
      assert.ok(sysText.includes("uydurma"), "Halüsinasyon karşıtı kaynak sadakati talimatı bulunmalı");
      assert.ok(sysText.length < 450, `Sistem talimatı kısa ve token-verimli olmalı (uzunluk: ${sysText.length})`);
    }
  });
});
