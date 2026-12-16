const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function validReportPayload(uid, unresolvedCount = 0, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    title: "Full Scan Report",
    deviceSummary: "Android 15 | 8GB RAM",
    cameraSummary: "Rear & Front OK",
    networkSummary: "Online 35ms | DNS OK",
    storageSummary: "24GB free",
    batterySummary: "85% Charging",
    unresolvedCount,
    hasUnresolved: unresolvedCount > 0,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

test("Unauthenticated user cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("reports").limit(10).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("meta").doc("summary").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("reports").doc("rep_1").set(validReportPayload(ALICE_UID))
  );
});

test("Owner can list bounded/paginated reports, filter unresolved, create, update, and delete", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Bounded empty list check (mirrors Kotlin REPORTS_PAGE_SIZE + 1 = 11)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("reports")
      .orderBy("updatedAt", "desc")
      .limit(11)
      .get()
  );

  // Unbounded or oversized list queries must be rejected by rules
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).collection("reports").get());
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).collection("reports").limit(100).get());

  // Create without optional aiInsights
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("reports").doc("rep_1").set(validReportPayload(ALICE_UID, 0))
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("reports").doc("rep_2").set(
      validReportPayload(ALICE_UID, 2, { updatedAt: new Date(Date.now() - 500) })
    )
  );

  // Filtered unresolved query + cursor pagination
  const page1 = await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("reports")
      .where("hasUnresolved", "==", true)
      .orderBy("updatedAt", "desc")
      .limit(11)
      .get()
  );
  if (page1.docs.length > 0) {
    await assertSucceeds(
      aliceDb.collection("users").doc(ALICE_UID).collection("reports")
        .where("hasUnresolved", "==", true)
        .orderBy("updatedAt", "desc")
        .startAfter(page1.docs[page1.docs.length - 1])
        .limit(11)
        .get()
    );
  }

  // Reject inconsistent hasUnresolved vs unresolvedCount
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("reports").doc("rep_bad_flag").set(
      validReportPayload(ALICE_UID, 2, { hasUnresolved: false })
    )
  );

  // Partial update adding aiInsights
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("reports").doc("rep_1").update({
      aiInsights: "Everything looks healthy.",
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Reject immutable createdAt mutation and future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("reports").doc("rep_1").update({
      createdAt: new Date(Date.now() - 200),
      updatedAt: new Date(Date.now() - 200),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("reports").doc("rep_future").set(
      validReportPayload(ALICE_UID, 0, { createdAt: new Date(Date.now() + 60000) })
    )
  );

  // Reject ghost @DocumentId field
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("reports").doc("rep_ghost").set({
      id: "rep_ghost",
      ...validReportPayload(ALICE_UID),
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("reports").doc("rep_1").delete());
});

test("Atomic WriteBatch saves report, quickFix, and meta/summary together", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 1500);
  const userRef = aliceDb.collection("users").doc(ALICE_UID);

  const batch = aliceDb.batch();
  batch.set(userRef.collection("reports").doc("rep_batch_1"), validReportPayload(ALICE_UID, 1, { createdAt: now, updatedAt: now }));
  batch.set(userRef.collection("quickFixes").doc("cam_not_readable"), {
    userId: ALICE_UID,
    module: "Camera",
    title: "Camera Issue: NotReadableError",
    errorDetails: "Camera busy",
    outcome: "OPEN",
    resultDetail: "Camera cannot be opened",
    createdAt: now,
    updatedAt: now,
  });
  batch.set(userRef.collection("meta").doc("summary"), {
    userId: ALICE_UID,
    totalReports: 1,
    lastUnresolvedCount: 1,
    lastScanTitle: "Full Scan Report",
    createdAt: now,
    updatedAt: now,
  });
  await assertSucceeds(batch.commit());

  // Filtered quickFixes queries mirror Kotlin repository
  await assertSucceeds(
    userRef.collection("quickFixes")
      .where("outcome", "==", "OPEN")
      .orderBy("updatedAt", "desc")
      .limit(13)
      .get()
  );
  await assertSucceeds(
    userRef.collection("quickFixes")
      .where("module", "==", "Camera")
      .where("outcome", "==", "OPEN")
      .orderBy("updatedAt", "desc")
      .limit(13)
      .get()
  );

  // Unbounded quickFixes list must fail
  await assertFails(userRef.collection("quickFixes").get());

  // Reject arbitrary meta/other docId or negative summary counts
  await assertFails(
    userRef.collection("meta").doc("arbitrary").set({
      userId: ALICE_UID,
      totalReports: 1,
      lastUnresolvedCount: 0,
      lastScanTitle: "x",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    userRef.collection("meta").doc("summary").update({
      totalReports: -1,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Preferences enforce singleton 'default' id, URL scheme validation, and no collection list", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);
  const prefsCol = aliceDb.collection("users").doc(ALICE_UID).collection("preferences");

  await assertSucceeds(
    prefsCol.doc("default").set({
      userId: ALICE_UID,
      language: "bn",
      networkEndpoint: "https://www.gstatic.com/generate_204",
      largeFileThresholdMb: 10,
      oldFileThresholdDays: 90,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Reject non-default docId, list query, and non-HTTP(S) URL scheme
  await assertFails(prefsCol.limit(5).get());
  await assertFails(
    prefsCol.doc("custom_id").set({
      userId: ALICE_UID,
      language: "bn",
      networkEndpoint: "https://www.gstatic.com/generate_204",
      largeFileThresholdMb: 10,
      oldFileThresholdDays: 90,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    prefsCol.doc("default").update({
      networkEndpoint: "javascript:alert(1)",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Cross-user isolation prevents Bob from reading or writing any Alice data", async () => {
  const created = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const aliceRef = context.firestore().collection("users").doc(ALICE_UID);
    await aliceRef.collection("reports").doc("rep_alice").set(validReportPayload(ALICE_UID, 0, { createdAt: created, updatedAt: created }));
    await aliceRef.collection("meta").doc("summary").set({
      userId: ALICE_UID,
      totalReports: 1,
      lastUnresolvedCount: 0,
      lastScanTitle: "Alice Scan",
      createdAt: created,
      updatedAt: created,
    });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("reports").limit(10).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("reports").doc("rep_alice").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("meta").doc("summary").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("reports").doc("rep_alice").update({
      title: "Hijacked",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("reports").doc("rep_alice").delete()
  );
});
