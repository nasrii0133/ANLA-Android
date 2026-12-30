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
const ANDROID_PROD_DIRS = [
  "app/src/main/java",
  "app/src/debug/java",
  "app/src/release/java"
];
const SECRET_PATTERNS = [
  { name: "GOOGLE_API_KEY_PREFIX", regex: /AIzaSy[0-9A-Za-z_-]{20,}/ },
  { name: "LEGACY_GEMINI_KEY", regex: /AQ\.Ab8RN6/ },
  { name: "PRIVATE_KEY_BLOCK", regex: /BEGIN (RSA |EC )?PRIVATE KEY/ },
  { name: "WILDCARD_FIRESTORE_ALLOW", regex: /allow\s+read,\s*write:\s*if\s+true/ }
];
const ANDROID_LEGACY_AI_PATTERNS = [
  { name: "ANDROID_FIREBASE_AI_SDK", regex: /com\.google\.firebase\.ai\b|firebase-ai\b|libs\.firebase\.ai\b/ },
  { name: "ANDROID_VERTEX_AI_SDK", regex: /com\.google\.firebase\.vertexai\b|firebase-vertexai\b|\bVertexAI\b/ },
  { name: "ANDROID_GOOGLE_AI_CLIENT", regex: /com\.google\.ai\.client\.generativeai\b|\bGenerativeModel\b/ },
  { name: "ANDROID_DIRECT_GEMINI_ENDPOINT", regex: /generativelanguage\.googleapis\.com|firebaseai\.googleapis\.com|aiplatform\.googleapis\.com/i },
  { name: "ANDROID_GEMINI_KEY_LITERAL", regex: /\bGEMINI_API_KEY\b/ },
  { name: "ANDROID_QUOTA_HMAC_KEY_LITERAL", regex: /\bQUOTA_IDENTITY_HMAC_KEY\b/ },
  { name: "ANDROID_LEGACY_CLIENT_MODE", regex: /\bLEGACY_CLIENT\b|\bFirebaseAiTextGenerator\b|\bFirebaseAiErrorMapper\b/ }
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

const files = [
  join(REPO_ROOT, "firestore.rules"),
  join(REPO_ROOT, "firebase.json"),
  join(REPO_ROOT, "functions/.env.example"),
  join(REPO_ROOT, "app/build.gradle.kts"),
  join(REPO_ROOT, "gradle/libs.versions.toml")
];
for (const rel of SCAN_DIRS) {
  walk(join(REPO_ROOT, rel), files);
}

const androidProdFiles = [
  join(REPO_ROOT, "app/build.gradle.kts"),
  join(REPO_ROOT, "gradle/libs.versions.toml")
];
for (const rel of ANDROID_PROD_DIRS) {
  walk(join(REPO_ROOT, rel), androidProdFiles);
}

let findings = 0;
for (const file of files) {
  const content = readFileSync(file, "utf8");
  for (const pat of SECRET_PATTERNS) {
    if (pat.regex.test(content)) {
      findings += 1;
      console.error(`SECRET_SCAN_HIT [${pat.name}] -> ${file}`);
    }
  }
}

let legacyFindings = 0;
for (const file of androidProdFiles) {
  const content = readFileSync(file, "utf8");
  for (const pat of ANDROID_LEGACY_AI_PATTERNS) {
    if (pat.regex.test(content)) {
      legacyFindings += 1;
      console.error(`LEGACY_AI_SCAN_HIT [${pat.name}] -> ${file}`);
    }
  }
}

console.log(
  `ANLA_SECRET_SCAN_FILES=${files.length} FINDINGS=${findings} ANDROID_LEGACY_AI_FILES=${androidProdFiles.length} LEGACY_FINDINGS=${legacyFindings}`
);
process.exit(findings === 0 && legacyFindings === 0 ? 0 : 1);
