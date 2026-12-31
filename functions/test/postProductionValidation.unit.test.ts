import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { CLOSED_TEST_PRODUCTION_CONFIG } from "../src/config/costGuardConfig";
import { optimizeTextForAiProvider } from "../src/cost/ocrTextOptimizer";
import { estimateInputTokens } from "../src/cost/tokenBudget";
import { AnalysisGatewayService } from "../src/gateway/analysisGatewayService";
import { InMemoryReservationStore } from "../src/operations/reservationService";
import { ServerAiProvider } from "../src/providers/aiProvider";
import { LiveGeminiProvider } from "../src/providers/liveGeminiProvider";
import {
  emitSafeTelemetryEvent,
  SanitizedTelemetryRecord,
  setTelemetrySinkForTests
} from "../src/telemetry/structuredTelemetry";

interface DocumentFixture {
  readonly id: string;
  readonly text: string;
  readonly mustPreserve: readonly string[];
  readonly expectZeroLoss?: boolean;
}

const TWENTY_DOCUMENT_FIXTURES: readonly DocumentFixture[] = [
  {
    id: "01_kira_sozlesmesi",
    text: [
      "KONUT KİRA SÖZLEŞMESİ",
      "Madde 1: Aylık kira bedeli 24.500 TL olup her ayın 5. gününe kadar ödenir.",
      "Madde 2: Depozito 49.000 TL'dir; kira süresi bitiminde hasar hariç iade edilir.",
      "Madde 3: Kiracı yazılı onay olmadan taşınmazı devredemez; aksi halde fesih sebebidir."
    ].join("\n"),
    mustPreserve: ["Madde 1", "24.500 TL", "49.000 TL", "hariç", "devredemez", "fesih"],
    expectZeroLoss: true
  },
  {
    id: "02_is_sozlesmesi",
    text: [
      "BELİRSİZ SÜRELİ İŞ SÖZLEŞMESİ",
      "Başlangıç Tarihi: 01.03.2026 | Brüt Ücret: 65.000 TRY",
      "Deneme süresi 2 aydır; taraflar bu süre içinde ihbarsız fesih hakkına sahiptir.",
      "Rekabet yasağı sözleşme bitiminden itibaren 12 ay geçerlidir; ihlal cezası %25'tir."
    ].join("\n"),
    mustPreserve: ["01.03.2026", "65.000 TRY", "2 aydır", "ihbarsız fesih", "12 ay", "%25"],
    expectZeroLoss: true
  },
  {
    id: "03_elektrik_faturasi",
    text: [
      "ENERJİ DAĞITIM A.Ş. ELEKTRİK FATURASI",
      "------------------------------------------------------------",
      "Abone No: 90441233   Son Ödeme Tarihi: 22.05.2026",
      "Tüketim: 318 kWh     Ödenecek Tutar: 1.482,75 TL",
      "Gecikme halinde günlük %0,15 gecikme zammı uygulanır."
    ].join("\n"),
    mustPreserve: ["90441233", "22.05.2026", "318 kWh", "1.482,75 TL", "%0,15"]
  },
  {
    id: "04_banka_dekontu",
    text: [
      "EFT / FAST İŞLEM DEKONTU",
      "İşlem Tarihi: 14.04.2026 11:32",
      "Alıcı IBAN: [MASKED_IBAN]",
      "Gönderilen Tutar: 18.750,00 TL | Masraf: 0,00 TL",
      "Referans No: REF-2026-88412"
    ].join("\n"),
    mustPreserve: ["14.04.2026", "[MASKED_IBAN]", "18.750,00 TL", "0,00 TL", "REF-2026-88412"],
    expectZeroLoss: true
  },
  {
    id: "05_resmi_tebligat",
    text: [
      "T.C. İSTANBUL 4. İCRA MÜDÜRLÜĞÜ TEBLİGATI",
      "Dosya No: 2026/4418 E.",
      "İşbu ödeme emrinin tebliğinden itibaren 7 gün içinde borcu ödemeniz veya itiraz etmeniz zorunludur.",
      "Süresinde itiraz edilmemesi halinde takip kesinleşir."
    ].join("\n"),
    mustPreserve: ["2026/4418 E.", "7 gün", "itiraz", "kesinleşir"],
    expectZeroLoss: true
  },
  {
    id: "06_universite_belgesi",
    text: [
      "ÜNİVERSİTE ÖĞRENCİ İŞLERİ TRANSKRİPT BELGESİ",
      "Öğrenci No: 220104088 | GANO: 3,42 / 4,00",
      "Ders Kayıt Son Tarihi: 18.09.2026",
      "Devamsızlık sınırı %30 olup aşılması durumunda dersten başarısız sayılır."
    ].join("\n"),
    mustPreserve: ["220104088", "3,42 / 4,00", "18.09.2026", "%30", "başarısız"],
    expectZeroLoss: true
  },
  {
    id: "07_saglik_belgesi",
    text: [
      "LABORATUVAR SONUÇ RAPORU",
      "Rapor Tarihi: 09.06.2026 | Protokol: PR-7719",
      "Glukoz (Açlık): 118 mg/dL (Referans: 70-100)",
      "Not: Bu rapor hekim değerlendirmesi yerine geçmez."
    ].join("\n"),
    mustPreserve: ["09.06.2026", "PR-7719", "118 mg/dL", "70-100", "yerine geçmez"],
    expectZeroLoss: true
  },
  {
    id: "08_tablo_iceren_belge",
    text: [
      "HİZMET FİYAT TABLOSU",
      "Kalem        Miktar        Birim Fiyat        Toplam",
      "Sunucu Bakım        2        12.000 TL        24.000 TL",
      "Güvenlik Denetimi        1        15.500 TL        15.500 TL",
      "KDV (%20) | 7.900 TL | Genel Toplam | 47.400 TL"
    ].join("\n"),
    mustPreserve: ["Kalem  Miktar  Birim Fiyat  Toplam", "24.000 TL", "15.500 TL", "KDV (%20) | 7.900 TL | Genel Toplam | 47.400 TL"]
  },
  {
    id: "09_iki_sutunlu_belge",
    text: [
      "BÖLÜM A: HAKLAR          BÖLÜM B: İSTİSNALAR",
      "14 gün cayma hakkı          Özel üretim hariçtir",
      "Ücretsiz iade kargo          Kullanılmış ürün iade edilmez"
    ].join("\n"),
    mustPreserve: ["BÖLÜM A: HAKLAR  BÖLÜM B: İSTİSNALAR", "14 gün cayma hakkı", "hariçtir", "iade edilmez"]
  },
  {
    id: "10_turkce_karakter_bozuk_ocr",
    text: [
      "SOZLESME OZETI - 12.08.2026",
      "Odeme yapilmamasi halinde sozlesme otomatik yenilenmez ve ceza tutari 5.000 TL uygulanir."
    ].join("\n"),
    mustPreserve: ["12.08.2026", "otomatik yenilenmez", "5.000 TL"],
    expectZeroLoss: true
  },
  {
    id: "11_japonca_belge",
    text: [
      "賃貸借契約書",
      "第1条：月額賃料は120,000円とし、毎月25日までに支払うものとする。",
      "第2条：解約通知は退去の1ヶ月前までに行う。敷金は特段の損傷を除き返還される。"
    ].join("\n"),
    mustPreserve: ["第1条", "120,000円", "毎月25日", "第2条", "解約通知", "1ヶ月前", "除き返還"],
    expectZeroLoss: true
  },
  {
    id: "12_ingilizce_belge",
    text: [
      "MASTER SERVICE AGREEMENT — Ref: MSA-2026-09",
      "Payment of $4,250.00 USD is due within 15 days of invoice date.",
      "Subscriptions auto-renew unless cancelled at least 30 days prior to renewal; fees are non-refundable."
    ].join("\n"),
    mustPreserve: ["MSA-2026-09", "$4,250.00 USD", "15 days", "unless cancelled", "30 days", "non-refundable"],
    expectZeroLoss: true
  },
  {
    id: "13_cok_kisa_belge",
    text: "Onaylandı: 500 TL — 03.07.2026.",
    mustPreserve: ["Onaylandı", "500 TL", "03.07.2026"],
    expectZeroLoss: true
  },
  {
    id: "14_cok_uzun_belge_marjin_tekrarli",
    text: Array.from({ length: 12 }, (_, idx) => {
      const p = idx + 1;
      return [
        `SAYFA ${p}`,
        "ANLA ÖRNEK KURUMSAL BÜLTENİ - GİZLİ",
        "__________________________________________________",
        `Madde ${p}: Dönem tutarı ${p * 1500} TL, vade tarihi ${String(p).padStart(2, "0")}.11.2026.`,
        "Taraflar yazılı onay olmaksızın devir yapamaz.",
        "..................................................",
        "| | | | |",
        "Kurumsal Arşiv Kopyası"
      ].join("\n");
    }).join("\n\n"),
    mustPreserve: [
      "SAYFA 1",
      "SAYFA 12",
      "ANLA ÖRNEK KURUMSAL BÜLTENİ - GİZLİ",
      "Kurumsal Arşiv Kopyası",
      "1500 TL",
      "18000 TL",
      "12.11.2026",
      "Taraflar yazılı onay olmaksızın devir yapamaz."
    ]
  },
  {
    id: "15_tekrarlanan_hukuken_anlamli_maddeler",
    text: Array.from({ length: 5 }, (_, idx) => {
      const p = idx + 1;
      return [
        `SAYFA ${p}`,
        "Ödeme yapılmaması halinde sözleşme feshedilir.",
        `Ek ${p} kapsamındaki özel yükümlülük bedeli ${p * 500} EUR olarak belirlenmiştir.`,
        "Kiracı bu haktan feragat edemez ve istisna uygulanmaz.",
        "İmza / Kaşe"
      ].join("\n");
    }).join("\n\n"),
    mustPreserve: [
      "SAYFA 1",
      "SAYFA 5",
      "Ödeme yapılmaması halinde sözleşme feshedilir.",
      "Kiracı bu haktan feragat edemez ve istisna uygulanmaz.",
      "İmza / Kaşe",
      "2500 EUR"
    ]
  },
  {
    id: "16_sayfa_numarasi_ve_tarih",
    text: [
      "SAYFA 1",
      "Sayfa 1 / 4 — Tarih: 01.01.2026",
      "İlk sayfa hükmü: %10 indirim yalnızca peşin ödemede geçerlidir.",
      "SAYFA 2",
      "Sayfa 2 / 4 — Tarih: 01.01.2026",
      "İkinci sayfa hükmü: Taksitli ödemede indirim uygulanmaz."
    ].join("\n"),
    mustPreserve: ["SAYFA 1", "SAYFA 2", "Sayfa 1 / 4", "Sayfa 2 / 4", "01.01.2026", "%10", "uygulanmaz"],
    expectZeroLoss: true
  },
  {
    id: "17_imza_ve_kase_aciklamalari",
    text: [
      "YETKİLİ İMZA VE KAŞE BÖLÜMÜ",
      "Alıcı İmza: _______________   Satıcı Kaşe ve İmza: _______________",
      "Noter Onay No: 11204 — Tarih: 19.10.2026"
    ].join("\n"),
    mustPreserve: ["Alıcı İmza:", "Satıcı Kaşe ve İmza:", "Noter Onay No: 11204", "19.10.2026"]
  },
  {
    id: "18_maskelenmis_kisisel_alanlar",
    text: [
      "MÜŞTERİ BİLGİ FORMU",
      "TC Kimlik: [MASKED_TCKN]",
      "Telefon: [MASKED_PHONE]",
      "E-posta: [MASKED_EMAIL]",
      "IBAN: [MASKED_IBAN]",
      "Kredi Kartı: [MASKED_CARD]"
    ].join("\n"),
    mustPreserve: ["[MASKED_TCKN]", "[MASKED_PHONE]", "[MASKED_EMAIL]", "[MASKED_IBAN]", "[MASKED_CARD]"],
    expectZeroLoss: true
  },
  {
    id: "19_bozuk_ocr_ciktisi_sadece_gurultu",
    text: "| | | | |\n________________\n.... ---- ====",
    mustPreserve: ["| | | | |"]
  },
  {
    id: "20_tamamen_bos_belge",
    text: "   \n\t  ",
    mustPreserve: []
  }
];

describe("13. Bağımsız Post-Production Doğrulama (20 OCR Belge, Şema/Timeout, Premium Koruması, Telemetri)", () => {
  it("20 farklı belge türünde anlam kaybı sıfırdır; gövdedeki tekrarlayan hukuki maddeler ve imza/kaşeler ASLA silinmez", () => {
    for (const fixture of TWENTY_DOCUMENT_FIXTURES) {
      const result = optimizeTextForAiProvider(fixture.text);
      for (const token of fixture.mustPreserve) {
        assert.ok(
          result.optimizedText.includes(token),
          `[${fixture.id}] kritik bilgi kayboldu: "${token}"`
        );
      }
      if (fixture.expectZeroLoss) {
        assert.equal(
          result.charsSaved,
          0,
          `[${fixture.id}] temiz belgede sıfır kayıp bekleniyordu (charsSaved=${result.charsSaved})`
        );
      }
    }

    // Fixture 15 özel kanıtı: 5 sayfada da tekrarlanan hukuki madde ve "İmza / Kaşe" 5/5 korunmalı!
    const repeatedLegal = TWENTY_DOCUMENT_FIXTURES.find(
      (f) => f.id === "15_tekrarlanan_hukuken_anlamli_maddeler"
    )!;
    const legalRes = optimizeTextForAiProvider(repeatedLegal.text);
    assert.equal(legalRes.repeatedBoilerplateLinesRemoved, 0);
    const clauseMatches = legalRes.optimizedText.match(/Ödeme yapılmaması halinde sözleşme feshedilir\./g) ?? [];
    const signatureMatches = legalRes.optimizedText.match(/İmza \/ Kaşe/g) ?? [];
    assert.equal(clauseMatches.length, 5, "Hukuki madde 5 sayfanın tamamında korunmalı");
    assert.equal(signatureMatches.length, 5, "İmza / Kaşe 5 sayfanın tamamında korunmalı");

    // Fixture 14 özel kanıtı: Gerçek marjin başlık/altbilgi temizlenirken gövde cümlesi 12/12 korunmalı!
    const longMargin = TWENTY_DOCUMENT_FIXTURES.find(
      (f) => f.id === "14_cok_uzun_belge_marjin_tekrarli"
    )!;
    const longRes = optimizeTextForAiProvider(longMargin.text);
    assert.equal(longRes.repeatedBoilerplateLinesRemoved, 22); // 2 marjin satırı * 11 sonraki sayfa
    const bodyMatches = longRes.optimizedText.match(/Taraflar yazılı onay olmaksızın devir yapamaz\./g) ?? [];
    assert.equal(bodyMatches.length, 12, "Gövdedeki tekrarlayan hukuki cümle 12 sayfada da korunmalı");
    assert.ok(
      estimateInputTokens("DOCUMENT_ANALYSIS", longRes.optimizedChars) <
        estimateInputTokens("DOCUMENT_ANALYSIS", longRes.originalChars)
    );

    // Fixture 19: Yalnızca gürültüden oluşan bozuk OCR boş string'e dönüşmemeli
    const corrupt = TWENTY_DOCUMENT_FIXTURES.find(
      (f) => f.id === "19_bozuk_ocr_ciktisi_sadece_gurultu"
    )!;
    assert.ok(optimizeTextForAiProvider(corrupt.text).optimizedText.trim().length > 0);
  });

  it("LiveGeminiProvider nullable responseSchema üretir, thought:true parçalarını JSON çıktısından süzer ve geri yüklenen prompt talimatlarını taşır", async () => {
    const capturedBodies: Array<Record<string, unknown>> = [];
    const provider = new LiveGeminiProvider(
      CLOSED_TEST_PRODUCTION_CONFIG,
      () => "fake_secret_for_unit_test",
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
                  parts: [
                    { thought: true, text: "İç düşünme metni JSON'a karışmamalı" },
                    {
                      text: JSON.stringify({
                        foundInDocument: true,
                        answer: "Son ödeme tarihi 22.05.2026'dır.",
                        citedSections: ["SAYFA 1"],
                        generalInfoNote: null
                      })
                    }
                  ]
                }
              }
            ],
            usageMetadata: {
              promptTokenCount: 220,
              candidatesTokenCount: 45,
              thoughtsTokenCount: 15,
              totalTokenCount: 280
            }
          })
        };
      }
    );

    const ragResult = await provider.generateStructured({
      operationId: "op_rag_nullable_001",
      operationType: "DOCUMENT_RAG",
      text: "SAYFA 1\nSon ödeme tarihi 22.05.2026.",
      question: "Son ödeme tarihi nedir?",
      model: "gemini-3.5-flash-lite",
      maxOutputTokens: 2048,
      thinkingBudgetTokens: 0,
      effectivePlan: "FREE"
    });

    const parsedJson = JSON.parse(ragResult.structuredJson) as Record<string, unknown>;
    assert.equal(parsedJson.foundInDocument, true);
    assert.equal(parsedJson.generalInfoNote, null);

    const genConfig = capturedBodies[0].generationConfig as {
      responseSchema: { properties: Record<string, { nullable?: boolean }> };
    };
    assert.equal(genConfig.responseSchema.properties.generalInfoNote.nullable, true);

    await provider.generateStructured({
      operationId: "op_cmp_prompt_002",
      operationType: "DOCUMENT_COMPARE",
      text: "SAYFA 1\nBelge 1",
      secondaryText: "SAYFA 1\nBelge 2",
      model: "gemini-3.5-flash-lite",
      maxOutputTokens: 4096,
      thinkingBudgetTokens: 0,
      effectivePlan: "PLUS"
    });
    const cmpSys = (capturedBodies[1].systemInstruction as { parts: Array<{ text: string }> }).parts[0].text;
    assert.ok(cmpSys.includes("SAYFA N"), "DOCUMENT_COMPARE promptunda SAYFA N referans talimatı korunmalı");
  });

  it("AnalysisGatewayService timeout anında iç AbortController sinyaliyle provider isteğini gerçekten iptal eder", async () => {
    const store = new InMemoryReservationStore(
      { ...CLOSED_TEST_PRODUCTION_CONFIG, providerTimeoutMs: 30 },
      1_700_000_000_000
    );
    store.aiControl = {
      aiEnabled: true,
      freeAnalysisEnabled: true,
      premiumAnalysisEnabled: true,
      maintenanceMode: false,
      maxGlobalDailyRequests: 100,
      maxGlobalDailyTokens: 300_000,
      maxGlobalDailyCostUsd: 0.15,
      updatedAtMs: 1_700_000_000_000
    };

    let observedAbort = false;
    const hangingProvider: ServerAiProvider = {
      providerName: "MOCK_HANGING",
      async generateStructured(req) {
        return new Promise((_resolve, reject) => {
          req.signal?.addEventListener("abort", () => {
            observedAbort = true;
            reject(new Error("aborted"));
          });
        });
      }
    };

    const service = new AnalysisGatewayService(
      store,
      hangingProvider,
      { ...CLOSED_TEST_PRODUCTION_CONFIG, providerTimeoutMs: 30 },
      () => 1_700_000_000_000
    );

    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: "user_timeout_1", appCheckVerified: true },
          {
            operationId: "op_timeout_abort_001",
            operationType: "DOCUMENT_ANALYSIS",
            text: "Kira sözleşmesi metni örnek içerik."
          }
        ),
      /süresi aşıldı/
    );
    assert.equal(observedAbort, true, "Timeout gerçekleştiğinde AbortSignal gerçekten tetiklenmelidir");
  });

  it("Premium kapasite koruması: FREE alt tavanı dolduğunda FREE reddedilirken PLUS ve PRO kesintisiz çalışmaya devam eder", async () => {
    const nowMs = 1_700_000_000_000;
    const store = new InMemoryReservationStore(CLOSED_TEST_PRODUCTION_CONFIG, nowMs);
    store.aiControl = {
      aiEnabled: true,
      freeAnalysisEnabled: true,
      premiumAnalysisEnabled: true,
      maintenanceMode: false,
      maxGlobalDailyRequests: 100,
      maxGlobalDailyTokens: 300_000,
      maxGlobalDailyCostUsd: 0.15,
      maxFreeGlobalDailyRequests: 1,
      maxFreeGlobalDailyCostUsd: 0.05,
      updatedAtMs: nowMs
    };
    store.entitlements.set("plus_user_1", {
      uid: "plus_user_1",
      tier: "PLUS",
      status: "ACTIVE",
      source: "SERVER_VERIFIED",
      verifiedAtMs: nowMs,
      validUntilMs: nowMs + 30 * 86_400_000,
      provider: "GOOGLE_PLAY",
      revision: 2,
      currentCycleId: "anla_plus_cycle1"
    });

    const okProvider: ServerAiProvider = {
      providerName: "MOCK_OK",
      async generateStructured() {
        return {
          provider: "MOCK_OK",
          model: CLOSED_TEST_PRODUCTION_CONFIG.economicModel,
          structuredJson: JSON.stringify({
            documentType: "Sözleşme",
            detectedLanguage: "Türkçe",
            summary: "Özet hazırlandı.",
            keyPoints: ["Madde 1"],
            difficultTerms: [],
            criticalDetails: []
          }),
          usage: {
            promptTokenCount: 300,
            candidatesTokenCount: 120,
            thoughtsTokenCount: 0,
            totalTokenCount: 420
          }
        };
      }
    };

    const service = new AnalysisGatewayService(store, okProvider, CLOSED_TEST_PRODUCTION_CONFIG, () => nowMs);

    // 1. FREE kullanıcı 1. istekle FREE alt tavanını doldurur
    await service.analyzeDocument(
      { uid: "free_user_1", appCheckVerified: true },
      {
        operationId: "op_free_subcap_001",
        operationType: "DOCUMENT_ANALYSIS",
        text: "Birinci ücretsiz belge içeriği."
      }
    );

    // 2. İkinci FREE kullanıcı reddedilir (Premium kapasitesi korunur)
    await assert.rejects(
      () =>
        service.analyzeDocument(
          { uid: "free_user_2", appCheckVerified: true },
          {
            operationId: "op_free_subcap_002",
            operationType: "DOCUMENT_ANALYSIS",
            text: "İkinci ücretsiz belge içeriği."
          }
        ),
      /Ücretsiz yapay zekâ günlük sistem kapasitesi/
    );

    // 3. Ödeme yapan PLUS abonesi aynı gün kesintisiz hizmet almaya devam eder!
    const plusResp = await service.analyzeDocument(
      { uid: "plus_user_1", appCheckVerified: true },
      {
        operationId: "op_plus_protected_001",
        operationType: "DOCUMENT_ANALYSIS",
        text: "Plus abonesine ait belge içeriği."
      }
    );
    assert.equal(plusResp.status, "COMPLETED");
  });

  it("Gizlilik dostu sunucu telemetrisi yasaklı PII alanlarını (text, email, uid, token) yapısal olarak engeller", () => {
    const captured: SanitizedTelemetryRecord[] = [];
    setTelemetrySinkForTests((rec) => captured.push(rec));
    try {
      emitSafeTelemetryEvent("ai_analysis_completed", {
        operationType: "DOCUMENT_ANALYSIS",
        effectivePlan: "PLUS",
        durationMs: 1420,
        promptTokens: 800,
        outputTokens: 210,
        // Aşağıdaki tüm hassas/yasaklı alanlar kesinlikle elenmelidir:
        uid: "secret_uid_123",
        email: "user@example.com",
        documentText: "Gizli kira sözleşmesi içeriği",
        purchaseToken: "gpa.secret.token",
        provider: "user@example.com" // e-posta benzeri değer de elenmeli!
      });
    } finally {
      setTelemetrySinkForTests(null);
    }

    assert.equal(captured.length, 1);
    const params = captured[0].params;
    assert.equal(params.operationType, "DOCUMENT_ANALYSIS");
    assert.equal(params.effectivePlan, "PLUS");
    assert.equal(params.durationMs, 1420);
    assert.equal("uid" in params, false);
    assert.equal("email" in params, false);
    assert.equal("documentText" in params, false);
    assert.equal("purchaseToken" in params, false);
    assert.equal("provider" in params, false);
  });
});
