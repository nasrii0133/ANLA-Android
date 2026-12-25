// ANLA Faz 5.5 Statik Maliyet Hesaplayıcı (0 canlı API çağrısı)
// Parametrik referans kur: 1 USD = 40.00 TRY (örnek tahmin; resmi sabit değildir)
const TRY_RATE = 40.0;
const MODELS = {
  "gemini-2.5-flash-lite": { inPer1M: 0.1, outPer1M: 0.4 },
  "gemini-3.5-flash-lite": { inPer1M: 0.3, outPer1M: 2.5 }
};
const SCENARIOS = [
  { label: "10 kullanıcı / 50 analiz", ops: 50 },
  { label: "20 kullanıcı / 100 analiz", ops: 100 },
  { label: "50 kullanıcı / 250 analiz", ops: 250 },
  { label: "100 kullanıcı / 500 analiz", ops: 500 },
  { label: "100 kullanıcı / 1.000 analiz", ops: 1000 },
  { label: "500 kullanıcı / 2.500 analiz", ops: 2500 },
  { label: "1.000 kullanıcı / 5.000 analiz", ops: 5000 },
  { label: "1.000 kullanıcı / 10.000 analiz", ops: 10000 }
];

const AVG_IN = 2500;
const AVG_OUT = 650;
const AVG_THINKING = 0;

for (const [model, rate] of Object.entries(MODELS)) {
  console.log(`\n=== ${model} (in=$${rate.inPer1M}/1M, out=$${rate.outPer1M}/1M, 1 USD=${TRY_RATE} TRY) ===`);
  for (const s of SCENARIOS) {
    const inTok = s.ops * AVG_IN;
    const outTok = s.ops * (AVG_OUT + AVG_THINKING);
    const usd = (inTok / 1e6) * rate.inPer1M + (outTok / 1e6) * rate.outPer1M;
    const tryVal = usd * TRY_RATE;
    const fsReads = s.ops * 6;
    const fsWrites = s.ops * 3;
    console.log(
      `${s.label.padEnd(32)} | in=${String(inTok).padStart(8)} | out=${String(outTok).padStart(7)} | fsR=${String(fsReads).padStart(6)} | fsW=${String(fsWrites).padStart(6)} | USD=$${usd.toFixed(3)} | ~TRY=${tryVal.toFixed(2)} TL`
    );
  }
}
