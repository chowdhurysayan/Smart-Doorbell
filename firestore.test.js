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

test("Unauthenticated visitor: denied door access, call listing, deletes & spoofing; allowed two-way chat & call hangup on existing door", async () => {
  await seedAliceDoor();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);

  // Denied: reading/creating doors or listing call history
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
    unauthDb.collection("doors").doc(DOOR_ID).collection("calls").get()
  );

  // Allowed: visitor drops a validated message on existing registered door
  await assertSucceeds(
    unauthDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .doc("visitor_msg_1")
      .set({
        visitorName: "Maya Courier",
        reason: "Delivery",
        text: "Package left at the porch!",
        sender: "visitor",
        createdAt: now,
      })
  );

  // Allowed: visitor reads live two-way message thread for that registered door (to see owner replies)
  await assertSucceeds(
    unauthDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .orderBy("createdAt", "asc")
      .get()
  );

  // Allowed: visitor message with epoch-millisecond timestamp
  await assertSucceeds(
    unauthDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .doc("visitor_msg_ms")
      .set({
        visitorName: "Sam",
        reason: "Guest",
        text: "At the gate now",
        sender: "visitor",
        createdAt: Date.now(),
      })
  );

  // Allowed: visitor creates a ringing call, observes its status by ID, and hangs up (-> ended)
  const visitorCallRef = unauthDb
    .collection("doors")
    .doc(DOOR_ID)
    .collection("calls")
    .doc("visitor_call_1");
  await assertSucceeds(
    visitorCallRef.set({
      visitorName: "Maya Courier",
      reason: "Delivery",
      status: "ringing",
      createdAt: now,
    })
  );
  await assertSucceeds(visitorCallRef.get());
  // Denied: visitor cannot mark call answered or declined
  await assertFails(visitorCallRef.update({ status: "answered" }));
  await assertFails(visitorCallRef.update({ status: "declined" }));
  // Allowed: visitor can end their own call
  await assertSucceeds(visitorCallRef.update({ status: "ended" }));

  // Denied: visitor cannot spoof sender == 'owner'
  await assertFails(
    unauthDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .doc("spoof_owner")
      .set({
        visitorName: "Attacker",
        reason: "Other",
        text: "Fake owner reply",
        sender: "owner",
        createdAt: now,
      })
  );

  // Denied: visitor cannot write to non-existent door
  await assertFails(
    unauthDb
      .collection("doors")
      .doc("unknown-door")
      .collection("messages")
      .doc("orphan_msg")
      .set({
        visitorName: "Stranger",
        reason: "Other",
        text: "Spam",
        sender: "visitor",
        createdAt: now,
      })
  );

  // Denied: visitor cannot create non-ringing call or delete messages/calls
  await assertFails(
    unauthDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("calls")
      .doc("bad_call")
      .set({
        visitorName: "Stranger",
        reason: "Other",
        status: "answered",
        createdAt: now,
      })
  );
  await assertFails(
    unauthDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .doc("visitor_msg_1")
      .delete()
  );
  await assertFails(visitorCallRef.delete());
});

test("Door registration: owner can create/update; cross-user and ghost fields fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);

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

  await assertSucceeds(
    aliceDb.collection("doors").doc(DOOR_ID).update({
      baseUrl: "https://alice.github.io/doorbell-v2/",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field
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

  // Reject cross-user access
  await assertFails(bobDb.collection("doors").doc(DOOR_ID).get());
  await assertFails(
    bobDb.collection("doors").doc(DOOR_ID).update({
      label: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Messages: exact fields succeed for owner; cross-user deletes, owner-spoofing & mutations fail", async () => {
  await seedAliceDoor();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 2000);

  // Valid owner reply mirroring Kotlin DoorbellRepository.sendOwnerReply
  await assertSucceeds(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .doc("msg_1")
      .set({
        visitorName: "Resident",
        reason: "Other",
        text: "Coming right down!",
        sender: "owner",
        createdAt: created,
      })
  );

  // Reject @DocumentId 'id' ghost field
  await assertFails(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .doc("msg_bad")
      .set({
        id: "msg_bad",
        visitorName: "Resident",
        reason: "Other",
        text: "Should fail",
        sender: "owner",
        createdAt: created,
      })
  );

  // Reject update (append-only log)
  await assertFails(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .doc("msg_1")
      .update({ text: "Edited" })
  );

  // Kotlin-aligned ordered query succeeds for owner
  await assertSucceeds(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .orderBy("createdAt", "asc")
      .get()
  );

  // Cross-user delete and owner-spoofing fail
  await assertFails(
    bobDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .doc("msg_1")
      .delete()
  );
  await assertFails(
    bobDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("messages")
      .doc("msg_bob_spoof")
      .set({
        visitorName: "Bob",
        reason: "Guest",
        text: "Unauthorized owner reply",
        sender: "owner",
        createdAt: created,
      })
  );
});

test("Calls: exact fields (visitorName, reason, status, createdAt) and ringing -> answered -> ended lifecycle", async () => {
  await seedAliceDoor();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 4000);

  // Seed call matching GitHub Pages website schema (no ownerId, no updatedAt)
  await assertSucceeds(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("calls")
      .doc("call_1")
      .set({
        visitorName: "Alex Courier",
        reason: "Delivery",
        status: "ringing",
        createdAt: created,
      })
  );

  // Owner list query succeeds
  await assertSucceeds(
    aliceDb.collection("doors").doc(DOOR_ID).collection("calls").get()
  );

  // Owner answer call (status-only partial update) succeeds
  await assertSucceeds(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("calls")
      .doc("call_1")
      .update({
        status: "answered",
      })
  );

  // Owner end call succeeds
  await assertSucceeds(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("calls")
      .doc("call_1")
      .update({
        status: "ended",
      })
  );

  // Terminal state lock: cannot reopen ended call
  await assertFails(
    aliceDb
      .collection("doors")
      .doc(DOOR_ID)
      .collection("calls")
      .doc("call_1")
      .update({
        status: "ringing",
      })
  );

  // Cross-user cannot list call history or delete calls
  await assertFails(
    bobDb.collection("doors").doc(DOOR_ID).collection("calls").get()
  );
  await assertFails(
    bobDb.collection("doors").doc(DOOR_ID).collection("calls").doc("call_1").delete()
  );
});
