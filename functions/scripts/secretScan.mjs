import { readFileSync, readdirSync, statSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = resolve(__dirname, "..", "..");
const SCAN_DIRS = [
  "functions/src",
  "functions/test",
  "app/src/main/java",
  "app/src/debug/java",
  "app/src/release/java"
];
const PATTERNS = [
  { name: "GOOGLE_API_KEY_PREFIX", regex: /AIzaSy[0-9A-Za-z_-]{20,}/ },
  { name: "LEGACY_GEMINI_KEY", regex: /AQ\.Ab8RN6/ },
  { name: "PRIVATE_KEY_BLOCK", regex: /BEGIN (RSA |EC )?PRIVATE KEY/ },
  { name: "WILDCARD_FIRESTORE_ALLOW", regex: /allow\s+read,\s*write:\s*if\s+true/ }
];

function walk(dir, acc) {
  for (const entry of readdirSync(dir)) {
    const full = join(dir, entry);
    const st = statSync(full);
    if (st.isDirectory()) {
      walk(full, acc);
    } else {
      acc.push(full);
    }
  }
}

const files = [join(REPO_ROOT, "firestore.rules"), join(REPO_ROOT, "firebase.json"), join(REPO_ROOT, "functions/.env.example")];
for (const rel of SCAN_DIRS) {
  walk(join(REPO_ROOT, rel), files);
}

let findings = 0;
for (const file of files) {
  const content = readFileSync(file, "utf8");
  for (const pat of PATTERNS) {
    if (pat.regex.test(content)) {
      findings += 1;
      console.error(`SECRET_SCAN_HIT [${pat.name}] -> ${file}`);
    }
  }
}

console.log(`ANLA_SECRET_SCAN_FILES=${files.length} FINDINGS=${findings}`);
process.exit(findings === 0 ? 0 : 1);
