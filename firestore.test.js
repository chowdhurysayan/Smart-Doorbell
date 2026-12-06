const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_resident_001";
const BOB_UID = "bob_resident_002";
const DOOR_ID = "front-door";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

async function seedAliceDoor() {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const now = new Date(Date.now() - 5000);
    await db.collection("doors").doc(DOOR_ID).set({
      ownerId: ALICE_UID,
      doorId: DOOR_ID,
      label: "Front Door",
      baseUrl: "https://example.github.io/smart-doorbell/",
      createdAt: now,
      updatedAt: now,
    });
  });
}

test("Unauthenticated user: denied read/write on doors, messages, and calls", async () => {
  await seedAliceDoor();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(unauthDb.collection("doors").doc(DOOR_ID).get());
  await assertFails(
    unauthDb.collection("doors").doc("side-gate").set({
      ownerId: ALICE_UID,
      doorId: "side-gate",
      label: "Side Gate",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    unauthDb.collection("doors").doc(DOOR_ID).collection("messages").get()
  );
  await assertFails(
    unauthDb.collection("doors").doc(DOOR_ID).collection("calls").get()
  );
});

test("Door registration: owner can create/update; cross-user and ghost fields fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);

  // Valid create mirroring Kotlin DoorRepository
  await assertSucceeds(
    aliceDb.collection("doors").doc(DOOR_ID).set({
      ownerId: ALICE_UID,
      doorId: DOOR_ID,
      label: "Front Door",
      baseUrl: "https://alice.github.io/smart-doorbell/",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Valid partial update
  await assertSucceeds(
    aliceDb.collection("doors").doc(DOOR_ID).update({
      baseUrl: "https://alice.github.io/doorbell-v2/",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field on create
  await assertFails(
    aliceDb.collection("doors").doc("back-door").set({
      ownerId: ALICE_UID,
      doorId: "back-door",
      label: "Back Door",
      isVerified: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("doors").doc("future-door").set({
      ownerId: ALICE_UID,
      doorId: "future-door",
      label: "Future Door",
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Reject immutable field mutation
  await assertFails(
    aliceDb.collection("doors").doc(DOOR_ID).update({
      ownerId: BOB_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cross-user read & update fail
  await assertFails(bobDb.collection("doors").doc(DOOR_ID).get());
  await assertFails(
    bobDb.collection("doors").doc(DOOR_ID).update({
      label: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Messages: owner can create reply, query with ownerId filter; updates & unfiltered queries fail", async () => {
  await seedAliceDoor();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 2000);

  // Valid owner reply mirroring Kotlin DoorRepository.sendOwnerReply
  await assertSucceeds(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .doc("msg_1")
      .set({
        ownerId: ALICE_UID,
        visitorName: "Resident",
        reason: "Other",
        message: "Coming right down!",
        sender: "owner",
        createdAt: created,
      })
  );

  // Reject @DocumentId 'id' in payload
  await assertFails(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .doc("msg_bad_id")
      .set({
        id: "msg_bad_id",
        ownerId: ALICE_UID,
        visitorName: "Resident",
        reason: "Other",
        message: "Should fail",
        sender: "owner",
        createdAt: created,
      })
  );

  // Reject invalid reason enum
  await assertFails(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .doc("msg_bad_reason")
      .set({
        ownerId: ALICE_UID,
        visitorName: "Visitor",
        reason: "Solicitor",
        message: "Hi",
        sender: "visitor",
        createdAt: created,
      })
  );

  // Reject message update (append-only log)
  await assertFails(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .doc("msg_1")
      .update({ message: "Edited" })
  );

  // Kotlin-aligned filtered query succeeds
  await assertSucceeds(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .where("ownerId", "==", ALICE_UID)
      .get()
  );

  // Unfiltered query fails
  await assertFails(
    aliceDb.collection("doors").doc(DOOR_ID).collection("messages").get()
  );

  // Cross-user read and write fail
  await assertFails(
    bobDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .where("ownerId", "==", ALICE_UID)
      .get()
  );
  await assertFails(
    bobDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .doc("msg_bob")
      .set({
        ownerId: BOB_UID,
        visitorName: "Bob",
        reason: "Guest",
        message: "Sneaking in",
        sender: "visitor",
        createdAt: created,
      })
  );
});

test("Calls: valid ringing -> answered -> ended lifecycle; terminal states locked", async () => {
  await seedAliceDoor();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 4000);

  // Create ringing call
  await assertSucceeds(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("calls")
      .doc("call_1")
      .set({
        ownerId: ALICE_UID,
        visitorName: "Alex Courier",
        reason: "Delivery",
        status: "ringing",
        peerId: "visitor-peer-123",
        createdAt: created,
        updatedAt: created,
      })
  );

  // Kotlin-aligned filtered query succeeds
  await assertSucceeds(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("calls")
      .where("ownerId", "==", ALICE_UID)
      .get()
  );

  // Unfiltered query fails
  await assertFails(
    aliceDb.collection("doors").doc(DOOR_ID).collection("calls").get()
  );

  // Answer ringing call succeeds
  await assertSucceeds(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("calls")
      .doc("call_1")
      .update({
        status: "answered",
        updatedAt: new Date(Date.now() - 2000),
      })
  );

  // End answered call succeeds
  await assertSucceeds(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("calls")
      .doc("call_1")
      .update({
        status: "ended",
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  // Terminal state lock: cannot update ended call back to ringing
  await assertFails(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("calls")
      .doc("call_1")
      .update({
        status: "ringing",
        updatedAt: new Date(Date.now() - 500),
      })
  );

  // Cross-user cannot decline or read call
  await assertFails(
    bobDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("calls")
      .doc("call_1")
      .get()
  );
});
