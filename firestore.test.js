const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_builder_123";
const BOB_UID = "bob_visitor_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validSitePayload(uid, overrides = {}) {
  const past = new Date(Date.now() - 5000);
  return {
    userId: uid,
    title: "Lumina Studio",
    prompt: "Build a sleek dark portfolio with AI concierge",
    category: "portfolio",
    htmlContent: "<!DOCTYPE html><html><body><h1>Lumina</h1></body></html>",
    slug: "lumina-studio-a1b2",
    aiEnabled: true,
    aiPersona: "guide",
    aiGreeting: "Ask me about our creative services!",
    published: false,
    version: 1,
    createdAt: past,
    updatedAt: past,
    ...overrides,
  };
}

function validPublishedPayload(ownerId, siteId, overrides = {}) {
  const past = new Date(Date.now() - 5000);
  return {
    ownerId,
    ownerName: "Alice",
    siteId,
    title: "Lumina Studio",
    summary: "Sleek dark portfolio with built-in AI guide",
    category: "portfolio",
    htmlContent: "<!DOCTYPE html><html><body><h1>Lumina</h1></body></html>",
    aiEnabled: true,
    aiPersona: "guide",
    aiGreeting: "Ask me about our creative services!",
    version: 1,
    views: 0,
    createdAt: past,
    updatedAt: past,
    ...overrides,
  };
}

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

test("Unauthenticated users cannot read or write private or published sites", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("sites").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("sites")
      .doc("site_1")
      .set(validSitePayload(ALICE_UID))
  );
  await assertFails(
    unauthDb.collection("published_sites").doc("lumina-studio-a1b2").get()
  );
  await assertFails(unauthDb.collection("published_sites").get());
});

test("Owner can create, list, partially update, and delete private site", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ref = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("sites")
    .doc("site_1");

  await assertSucceeds(ref.set(validSitePayload(ALICE_UID)));
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("sites").get()
  );
  await assertSucceeds(
    ref.update({
      title: "Lumina Studio v2",
      published: true,
      version: 2,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field / @DocumentId 'id'
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("sites")
      .doc("site_bad_id")
      .set(validSitePayload(ALICE_UID, { id: "site_bad_id" }))
  );

  // Reject future timestamp
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("sites")
      .doc("site_future")
      .set(
        validSitePayload(ALICE_UID, {
          updatedAt: new Date(Date.now() + 60000),
        })
      )
  );

  // Reject immutable createdAt mutation
  await assertFails(
    ref.update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );

  await assertSucceeds(ref.delete());
});

test("Cross-user access to private sites is blocked", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("sites")
      .doc("site_1")
      .set(validSitePayload(ALICE_UID))
  );

  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("sites")
      .doc("site_1")
      .get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("sites").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("sites")
      .doc("site_1")
      .update({ title: "Hijacked", updatedAt: new Date(Date.now() - 1000) })
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("sites")
      .doc("site_1")
      .delete()
  );
});

test("Published site lifecycle: owner deploys, visitor views & increments views once, owner unpublishes", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const slug = "lumina-studio-a1b2";

  // Cannot publish orphan site without parent private site existing
  await assertFails(
    aliceDb
      .collection("published_sites")
      .doc(slug)
      .set(validPublishedPayload(ALICE_UID, "missing_site"))
  );

  // Create source private site
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("sites")
      .doc("site_1")
      .set(validSitePayload(ALICE_UID))
  );

  // Deploy published snapshot
  await assertSucceeds(
    aliceDb
      .collection("published_sites")
      .doc(slug)
      .set(validPublishedPayload(ALICE_UID, "site_1"))
  );

  // Visitor can get by exact slug, cannot list all published sites
  await assertSucceeds(bobDb.collection("published_sites").doc(slug).get());
  await assertFails(bobDb.collection("published_sites").get());

  // Owner can list their own published sites using aligned where filter
  await assertSucceeds(
    aliceDb
      .collection("published_sites")
      .where("ownerId", "==", ALICE_UID)
      .get()
  );

  // Visitor can increment views by exactly 1
  await assertSucceeds(
    bobDb.collection("published_sites").doc(slug).update({ views: 1 })
  );

  // Visitor cannot jump views or alter content
  await assertFails(
    bobDb.collection("published_sites").doc(slug).update({ views: 99 })
  );
  await assertFails(
    bobDb.collection("published_sites").doc(slug).update({
      title: "Defaced",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Owner can update published content
  await assertSucceeds(
    aliceDb.collection("published_sites").doc(slug).update({
      title: "Lumina Studio Pro",
      version: 2,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Non-owner cannot delete
  await assertFails(bobDb.collection("published_sites").doc(slug).delete());

  // Owner can unpublish
  await assertSucceeds(aliceDb.collection("published_sites").doc(slug).delete());
});
