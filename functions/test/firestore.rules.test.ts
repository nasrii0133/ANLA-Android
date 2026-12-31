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
import { collection, deleteDoc, doc, getDoc, getDocs, setDoc, updateDoc } from "firebase/firestore";

/**
 * ANLA Firestore Security Rules Gerçek Emülatör Test Paketi (Faz 5.4 — 16 Senaryo).
 *
 * GÜVENLİK:
 * Yalnızca yerel Firestore Emulator (demo-anla-local) üzerinde çalışır.
 * Gerçek production projesi anla-f9e70'e ASLA bağlanmaz.
 */
const EMULATOR_PROJECT_ID = "demo-anla-local";

describe("ANLA Firestore Security Rules — 16 Senaryo (Gerçek Emülatör)", () => {
  let testEnv: RulesTestEnvironment;

  before(async () => {
    const host = process.env.FIRESTORE_EMULATOR_HOST;
    if (!host) {
      throw new Error(
        "EMULATOR NOT AVAILABLE: FIRESTORE_EMULATOR_HOST tanımlı değil. Bu test yalnızca yerel Firestore Emulator ile çalıştırılır."
      );
    }

    const [hostname, portRaw] = host.split(":");
    const port = Number(portRaw);
    const rulesPath = resolve(__dirname, "../../..", "firestore.rules");

    testEnv = await initializeTestEnvironment({
      projectId: EMULATOR_PROJECT_ID,
      firestore: {
        host: hostname,
        port,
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
      await setDoc(doc(adminDb, "userDocumentFingerprints/alice/items/fp_hash_1"), {
        uid: "alice",
        fingerprint: "fp_hash_1"
      });
      await setDoc(doc(adminDb, "userOperations/op_alice_1"), {
        operationId: "op_alice_1",
        uid: "alice",
        status: "COMPLETED"
      });
      await setDoc(doc(adminDb, "systemConfig/aiControl"), {
        aiEnabled: true,
        freeAnalysisEnabled: true,
        premiumAnalysisEnabled: false,
        maintenanceMode: false,
        maxGlobalDailyRequests: 100,
        maxGlobalDailyTokens: 500_000
      });
      await setDoc(doc(adminDb, "systemUsage/2026-12-25"), {
        dayKeyUtc: "2026-12-25",
        totalRequests: 10
      });
    });
  });

  after(async () => {
    await testEnv?.cleanup();
  });

  it("1. Oturumsuz okuma reddedilir", async () => {
    const anonDb = testEnv.unauthenticatedContext().firestore();
    await assertFails(getDoc(doc(anonDb, "users/alice")));
    await assertFails(getDoc(doc(anonDb, "userQuotas/alice")));
    await assertFails(getDoc(doc(anonDb, "userEntitlements/alice")));
    await assertFails(getDoc(doc(anonDb, "systemConfig/aiControl")));
  });

  it("2. Oturumsuz yazma reddedilir", async () => {
    const anonDb = testEnv.unauthenticatedContext().firestore();
    await assertFails(setDoc(doc(anonDb, "users/anon"), { uid: "anon" }));
    await assertFails(setDoc(doc(anonDb, "userQuotas/anon"), { consumedUniqueDocuments: 0 }));
    await assertFails(setDoc(doc(anonDb, "systemConfig/aiControl"), { aiEnabled: false }));
  });

  it("3. Kullanıcının kendi kotasını değiştirmesi reddedilir (kendi kotasını okuyabilir)", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    await assertSucceeds(getDoc(doc(aliceDb, "userQuotas/alice")));
    await assertFails(updateDoc(doc(aliceDb, "userQuotas/alice"), { consumedUniqueDocuments: 0 }));
    await assertFails(deleteDoc(doc(aliceDb, "userQuotas/alice")));
  });

  it("4. Başkasının kotasını okuması reddedilir", async () => {
    const bobDb = testEnv.authenticatedContext("bob").firestore();
    await assertFails(getDoc(doc(bobDb, "userQuotas/alice")));
    await assertFails(getDoc(doc(bobDb, "users/alice")));
    await assertFails(getDoc(doc(bobDb, "userEntitlements/alice")));
  });

  it("5. Başkasının kotasını değiştirmesi reddedilir", async () => {
    const bobDb = testEnv.authenticatedContext("bob").firestore();
    await assertFails(updateDoc(doc(bobDb, "userQuotas/alice"), { consumedUniqueDocuments: 99 }));
  });

  it("6. Kendi premium durumunu değiştirmesi reddedilir (kendi entitlement'ını okuyabilir)", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    await assertSucceeds(getDoc(doc(aliceDb, "userEntitlements/alice")));
    await assertFails(
      setDoc(doc(aliceDb, "userEntitlements/alice"), { tier: "PRO", status: "ACTIVE" })
    );
  });

  it("7. Başkasına premium yetkisi vermesi reddedilir", async () => {
    const bobDb = testEnv.authenticatedContext("bob").firestore();
    await assertFails(
      setDoc(doc(bobDb, "userEntitlements/alice"), { tier: "PLUS", status: "ACTIVE" })
    );
  });

  it("8. Operation status değiştirmesi reddedilir (kendi tekil operation'ını okuyabilir)", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    await assertSucceeds(getDoc(doc(aliceDb, "userOperations/op_alice_1")));
    await assertFails(updateDoc(doc(aliceDb, "userOperations/op_alice_1"), { status: "FAILED" }));
  });

  it("9. İstemcinin yeni operation oluşturması reddedilir", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    await assertFails(
      setDoc(doc(aliceDb, "userOperations/op_forged_1"), {
        operationId: "op_forged_1",
        uid: "alice",
        status: "COMPLETED"
      })
    );
  });

  it("10. İstemcinin fingerprint eklemesi reddedilir", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    await assertSucceeds(getDoc(doc(aliceDb, "userDocumentFingerprints/alice/items/fp_hash_1")));
    await assertFails(
      setDoc(doc(aliceDb, "userDocumentFingerprints/alice/items/fp_forged"), {
        uid: "alice",
        fingerprint: "fp_forged"
      })
    );
  });

  it("11. İstemcinin fingerprint silmesi reddedilir", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    await assertFails(deleteDoc(doc(aliceDb, "userDocumentFingerprints/alice/items/fp_hash_1")));
  });

  it("12. İstemcinin global sayaç okuması ve değiştirmesi reddedilir", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    await assertFails(getDoc(doc(aliceDb, "systemUsage/2026-12-25")));
    await assertFails(updateDoc(doc(aliceDb, "systemUsage/2026-12-25"), { totalRequests: 0 }));
  });

  it("13. İstemcinin kill switch okuması ve değiştirmesi reddedilir", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    await assertFails(getDoc(doc(aliceDb, "systemConfig/aiControl")));
    await assertFails(updateDoc(doc(aliceDb, "systemConfig/aiControl"), { aiEnabled: true }));
  });

  it("14. İstemcinin maintenance mode değiştirmesi reddedilir", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    await assertFails(
      updateDoc(doc(aliceDb, "systemConfig/aiControl"), { maintenanceMode: false })
    );
  });

  it("15. Yetkisiz toplu okuma (collection list) reddedilir", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    await assertFails(getDocs(collection(aliceDb, "userOperations")));
    await assertFails(getDocs(collection(aliceDb, "userQuotas")));
    await assertFails(getDocs(collection(aliceDb, "userEntitlements")));
    await assertFails(getDocs(collection(aliceDb, "users")));
  });

  it("16. Admin/server bağlamı yetkili yazma/okuma işlemini amaçlanan biçimde gerçekleştirir", async () => {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const adminDb = ctx.firestore();
      await setDoc(doc(adminDb, "userQuotas/server_user"), {
        uid: "server_user",
        consumedUniqueDocuments: 1,
        remainingUniqueDocuments: 4
      });
      const snap = await getDoc(doc(adminDb, "userQuotas/server_user"));
      assert.equal(snap.exists(), true);
      assert.equal(snap.data()?.consumedUniqueDocuments, 1);
    });
  });

  it("17. Karşılaştırma çifti ve özellik hakları yazmaları istemciye kapalıdır, çapraz hesap okuma reddedilir", async () => {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const adminDb = ctx.firestore();
      await setDoc(doc(adminDb, "userDocumentComparisons/alice/pairs/pair_ab_1"), {
        uid: "alice",
        pairId: "pair_ab_1",
        completedAtMs: 100
      });
    });

    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    const bobDb = testEnv.authenticatedContext("bob").firestore();

    await assertSucceeds(getDoc(doc(aliceDb, "userDocumentComparisons/alice/pairs/pair_ab_1")));
    await assertFails(getDoc(doc(bobDb, "userDocumentComparisons/alice/pairs/pair_ab_1")));
    await assertFails(
      setDoc(doc(aliceDb, "userDocumentComparisons/alice/pairs/pair_forged"), {
        uid: "alice",
        pairId: "pair_forged"
      })
    );
    await assertFails(
      updateDoc(doc(aliceDb, "userDocumentFingerprints/alice/items/fp_hash_1"), {
        features: { aiAnalysis: { limit: 99, used: 0 } }
      })
    );
  });

  it("18. FAZ 6 purchaseTokens ve subscriptionEvents istemci okuma/yazma/listeleme işlemlerine tamamen kapalıdır", async () => {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const adminDb = ctx.firestore();
      await setDoc(doc(adminDb, "purchaseTokens/token_hash_1"), {
        tokenHash: "token_hash_1",
        uid: "alice",
        productId: "anla_plus",
        status: "ACTIVE"
      });
      await setDoc(doc(adminDb, "subscriptionEvents/msg_rtdn_1"), {
        eventId: "msg_rtdn_1",
        source: "RTDN",
        uid: "alice"
      });
    });

    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    const bobDb = testEnv.authenticatedContext("bob").firestore();
    const guestDb = testEnv.unauthenticatedContext().firestore();

    for (const dbCtx of [aliceDb, bobDb, guestDb]) {
      await assertFails(getDoc(doc(dbCtx, "purchaseTokens/token_hash_1")));
      await assertFails(getDocs(collection(dbCtx, "purchaseTokens")));
      await assertFails(
        setDoc(doc(dbCtx, "purchaseTokens/forged_hash"), {
          uid: "alice",
          productId: "anla_pro"
        })
      );
      await assertFails(getDoc(doc(dbCtx, "subscriptionEvents/msg_rtdn_1")));
      await assertFails(getDocs(collection(dbCtx, "subscriptionEvents")));
      await assertFails(
        setDoc(doc(dbCtx, "subscriptionEvents/forged_event"), {
          eventId: "forged_event"
        })
      );
    }
  });

  it("19. quotaIdentityLedger ve deletedAccounts koleksiyonları tüm istemci okuma/yazma/listeleme işlemlerine tamamen kapalıdır", async () => {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const adminDb = ctx.firestore();
      await setDoc(doc(adminDb, "quotaIdentityLedger/v1_deadbeef0123456789"), {
        fingerprintVersion: 1,
        keyVersion: "v1",
        identityType: "VERIFIED_EMAIL",
        freeUniqueDocumentLimit: 5,
        consumedUniqueDocuments: 4,
        activeFreeSlotReservations: 0
      });
      await setDoc(doc(adminDb, "quotaIdentityLedger/v1_deadbeef0123456789/events/ev1"), {
        type: "DELETE"
      });
      await setDoc(doc(adminDb, "deletedAccounts/alice"), {
        uid: "alice",
        status: "DELETED"
      });
    });

    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    const bobDb = testEnv.authenticatedContext("bob").firestore();
    const guestDb = testEnv.unauthenticatedContext().firestore();

    for (const dbCtx of [aliceDb, bobDb, guestDb]) {
      await assertFails(getDoc(doc(dbCtx, "quotaIdentityLedger/v1_deadbeef0123456789")));
      await assertFails(getDocs(collection(dbCtx, "quotaIdentityLedger")));
      await assertFails(getDoc(doc(dbCtx, "quotaIdentityLedger/v1_deadbeef0123456789/events/ev1")));
      await assertFails(
        setDoc(doc(dbCtx, "quotaIdentityLedger/v1_deadbeef0123456789"), {
          consumedUniqueDocuments: 0
        })
      );
      await assertFails(
        updateDoc(doc(dbCtx, "quotaIdentityLedger/v1_deadbeef0123456789"), {
          consumedUniqueDocuments: 0
        })
      );
      await assertFails(deleteDoc(doc(dbCtx, "quotaIdentityLedger/v1_deadbeef0123456789")));

      await assertFails(getDoc(doc(dbCtx, "deletedAccounts/alice")));
      await assertFails(getDocs(collection(dbCtx, "deletedAccounts")));
      await assertFails(setDoc(doc(dbCtx, "deletedAccounts/alice"), { status: "ACTIVE" }));
      await assertFails(deleteDoc(doc(dbCtx, "deletedAccounts/alice")));
    }
  });

  it("20. userDocumentGroups manifest kayıtları tüm istemci okuma/yazma/listeleme işlemlerine kapalıdır", async () => {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const adminDb = ctx.firestore();
      await setDoc(doc(adminDb, "userDocumentGroups/alice_group_hash_1"), {
        uid: "alice",
        groupId: "group_hash_1",
        effectivePlan: "PRO",
        cumulativeContentChars: 120_000,
        seenChunkIndices: [0]
      });
    });

    const aliceDb = testEnv.authenticatedContext("alice").firestore();
    const bobDb = testEnv.authenticatedContext("bob").firestore();
    const guestDb = testEnv.unauthenticatedContext().firestore();

    for (const dbCtx of [aliceDb, bobDb, guestDb]) {
      await assertFails(getDoc(doc(dbCtx, "userDocumentGroups/alice_group_hash_1")));
      await assertFails(getDocs(collection(dbCtx, "userDocumentGroups")));
      await assertFails(
        setDoc(doc(dbCtx, "userDocumentGroups/alice_group_hash_1"), {
          cumulativeContentChars: 0
        })
      );
      await assertFails(deleteDoc(doc(dbCtx, "userDocumentGroups/alice_group_hash_1")));
    }
  });
});
