import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { after, before, beforeEach, describe, it } from "node:test";
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment,
  RulesTestEnvironment
} from "@firebase/rules-unit-testing";
import { doc, getDoc, setDoc, updateDoc } from "firebase/firestore";

/**
 * ANLA Firestore Security Rules Emülatör Test Paketi (Faz 5.3).
 *
 * ÇALIŞTIRMA KOŞULU:
 * Yalnızca yerel Firestore Emulator (demo-anla-local) ile çalıştırılır.
 * Production Firebase projesine asla bağlanmaz.
 */
const EMULATOR_PROJECT_ID = "demo-anla-local";

describe("ANLA Firestore Security Rules (Emulator Only)", () => {
  let testEnv: RulesTestEnvironment;

  before(async () => {
    if (!process.env.FIRESTORE_EMULATOR_HOST) {
      throw new Error(
        "EMULATOR NOT AVAILABLE: FIRESTORE_EMULATOR_HOST tanımlı değil. Bu test yalnızca yerel Firestore Emulator ile çalıştırılır."
      );
    }

    const rulesPath = resolve(__dirname, "../../..", "firestore.rules");
    testEnv = await initializeTestEnvironment({
      projectId: EMULATOR_PROJECT_ID,
      firestore: {
        rules: readFileSync(rulesPath, "utf8")
      }
    });
  });

  beforeEach(async () => {
    await testEnv.clearFirestore();
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const adminDb = ctx.firestore();
      await setDoc(doc(adminDb, "users/alice"), { uid: "alice", createdAtMs: 1 });
      await setDoc(doc(adminDb, "userQuotas/alice"), {
        uid: "alice",
        consumedUniqueDocuments: 2,
        remainingUniqueDocuments: 3
      });
      await setDoc(doc(adminDb, "userEntitlements/alice"), {
        uid: "alice",
        tier: "FREE",
        status: "NONE"
      });
      await setDoc(doc(adminDb, "userOperations/op_alice_1"), {
        operationId: "op_alice_1",
        uid: "alice",
        status: "COMPLETED"
      });
      await setDoc(doc(adminDb, "systemConfig/aiControl"), {
        aiEnabled: true,
        maintenanceMode: false
      });
      await setDoc(doc(adminDb, "systemUsage/2026-12-25"), {
        totalRequests: 10
      });
    });
  });

  after(async () => {
    await testEnv?.cleanup();
  });

  it("allows authenticated user to read own quota, entitlement, profile, and single operation", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    await assertSucceeds(getDoc(doc(aliceDb, "users/alice")));
    await assertSucceeds(getDoc(doc(aliceDb, "userQuotas/alice")));
    await assertSucceeds(getDoc(doc(aliceDb, "userEntitlements/alice")));
    await assertSucceeds(getDoc(doc(aliceDb, "userOperations/op_alice_1")));
  });

  it("denies other authenticated user from reading Alice's records", async () => {
    const bobDb = testEnv.authenticatedContext("bob").firestore();
    await assertFails(getDoc(doc(bobDb, "users/alice")));
    await assertFails(getDoc(doc(bobDb, "userQuotas/alice")));
    await assertFails(getDoc(doc(bobDb, "userEntitlements/alice")));
    await assertFails(getDoc(doc(bobDb, "userOperations/op_alice_1")));
  });

  it("denies unauthenticated read and write across all collections", async () => {
    const anonDb = testEnv.unauthenticatedContext().firestore();
    await assertFails(getDoc(doc(anonDb, "userQuotas/alice")));
    await assertFails(getDoc(doc(anonDb, "systemConfig/aiControl")));
    await assertFails(setDoc(doc(anonDb, "userQuotas/anon"), { consumedUniqueDocuments: 0 }));
  });

  it("denies client write to userQuotas, userEntitlements, userOperations, systemConfig, and systemUsage", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    await assertFails(
      updateDoc(doc(aliceDb, "userQuotas/alice"), { consumedUniqueDocuments: 0 })
    );
    await assertFails(
      setDoc(doc(aliceDb, "userEntitlements/alice"), { tier: "PRO", status: "ACTIVE" })
    );
    await assertFails(
      updateDoc(doc(aliceDb, "userOperations/op_alice_1"), { status: "FAILED" })
    );
    await assertFails(
      setDoc(doc(aliceDb, "systemConfig/aiControl"), { aiEnabled: true, maxGlobalDailyRequests: 999999 })
    );
    await assertFails(
      setDoc(doc(aliceDb, "systemUsage/2026-12-25"), { totalRequests: 0 })
    );
  });

  it("denies client role spoofing or invalid field writes on users/{uid}", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    await assertFails(
      updateDoc(doc(aliceDb, "users/alice"), { role: "admin", planTier: "PRO" })
    );
    await assertFails(
      setDoc(doc(aliceDb, "unknownCollection/doc1"), { hacked: true })
    );
    assert.ok(true);
  });
});
