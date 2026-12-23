const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const HOST_UID = "host_alice_123";
const GUEST_UID = "guest_bob_456";
const OTHER_UID = "guest_cara_789";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function makeRoomPayload(overrides = {}) {
  const now = new Date(Date.now() - 1000);
  return {
    title: "Alice's Room",
    hostUid: HOST_UID,
    hostName: "Alice",
    status: "LIVE",
    video: false,
    seatCount: 8,
    occupiedCount: 0,
    likes: 0,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function makeSeatPayload(uid, seatIndex, overrides = {}) {
  return {
    uid,
    hostUid: HOST_UID,
    name: uid === HOST_UID ? "Alice" : "Bob",
    agoraUid: 12345,
    seatIndex,
    joinedAt: new Date(Date.now() - 500),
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

test("Unauthenticated users cannot read or write users, rooms, or seats", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(
    unauthDb
      .collection("rooms")
      .where("status", "==", "LIVE")
      .orderBy("createdAt", "desc")
      .limit(20)
      .get()
  );
  await assertFails(unauthDb.collection("rooms").doc("room_1").set(makeRoomPayload()));
  await assertFails(unauthDb.collection("users").doc(HOST_UID).get());
  await assertFails(unauthDb.collection("rooms").doc("room_1").collection("seats").get());
});

test("User profiles are strictly owner-only for both read and write", async () => {
  const aliceDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const bobDb = testEnv.authenticatedContext(GUEST_UID).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(HOST_UID).set({
      uid: HOST_UID,
      name: "Alice",
      photo: "https://example.com/alice.jpg",
      lastLogin: created,
      createdAt: created,
    })
  );

  // Owner can read & update own profile
  await assertSucceeds(aliceDb.collection("users").doc(HOST_UID).get());
  await assertSucceeds(
    aliceDb.collection("users").doc(HOST_UID).update({
      name: "Alice Pro",
      lastLogin: new Date(Date.now() - 1000),
    })
  );

  // Bob CANNOT read or update Alice's profile
  await assertFails(bobDb.collection("users").doc(HOST_UID).get());
  await assertFails(
    bobDb.collection("users").doc(HOST_UID).update({
      name: "Hijacked",
      lastLogin: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field
  await assertFails(
    bobDb.collection("users").doc(GUEST_UID).set({
      uid: GUEST_UID,
      name: "Bob",
      isAdmin: true,
      lastLogin: created,
      createdAt: created,
    })
  );
});

test("Filtered, ordered, and paginated room queries match Kotlin repository", async () => {
  const aliceDb = testEnv.authenticatedContext(HOST_UID).firestore();

  await assertSucceeds(aliceDb.collection("rooms").doc("room_audio").set(makeRoomPayload()));
  await assertSucceeds(
    aliceDb.collection("rooms").doc("room_video").set(makeRoomPayload({ video: true, seatCount: 4 }))
  );

  // Page 1 query (ALL)
  await assertSucceeds(
    aliceDb
      .collection("rooms")
      .where("status", "==", "LIVE")
      .orderBy("createdAt", "desc")
      .limit(20)
      .get()
  );

  // Filtered query (VIDEO)
  await assertSucceeds(
    aliceDb
      .collection("rooms")
      .where("status", "==", "LIVE")
      .where("video", "==", true)
      .orderBy("createdAt", "desc")
      .limit(20)
      .get()
  );

  // Unfiltered scan fails
  await assertFails(aliceDb.collection("rooms").get());

  // Legacy seats map rejected on room creation
  await assertFails(
    aliceDb.collection("rooms").doc("room_legacy").set(makeRoomPayload({ seats: {} }))
  );
});

test("Seats subcollection enforces per-user ownership and host moderation", async () => {
  const aliceDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const bobDb = testEnv.authenticatedContext(GUEST_UID).firestore();
  const caraDb = testEnv.authenticatedContext(OTHER_UID).firestore();

  await assertSucceeds(aliceDb.collection("rooms").doc("room_1").set(makeRoomPayload()));

  // Bob claims seat 0 with valid hostUid and seatIndex
  await assertSucceeds(
    bobDb.collection("rooms").doc("room_1").collection("seats").doc("0").set(
      makeSeatPayload(GUEST_UID, 0)
    )
  );

  // Bob adjusts occupiedCount by +1
  await assertSucceeds(
    bobDb.collection("rooms").doc("room_1").update({
      occupiedCount: 1,
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Bob cannot spoof Cara's UID when claiming a seat
  await assertFails(
    bobDb.collection("rooms").doc("room_1").collection("seats").doc("1").set(
      makeSeatPayload(OTHER_UID, 1)
    )
  );

  // Bob cannot spoof hostUid
  await assertFails(
    bobDb.collection("rooms").doc("room_1").collection("seats").doc("2").set(
      makeSeatPayload(GUEST_UID, 2, { hostUid: GUEST_UID })
    )
  );

  // Bob cannot claim an out-of-bounds seat (>= seatCount 8)
  await assertFails(
    bobDb.collection("rooms").doc("room_1").collection("seats").doc("9").set(
      makeSeatPayload(GUEST_UID, 9)
    )
  );

  // Cara CANNOT delete or modify Bob's seat
  await assertFails(
    caraDb.collection("rooms").doc("room_1").collection("seats").doc("0").delete()
  );
  await assertFails(
    caraDb.collection("rooms").doc("room_1").collection("seats").doc("0").update({
      name: "Vandal",
      joinedAt: new Date(Date.now() - 200),
    })
  );

  // Bob cannot jump likes by +50 or resize seats
  await assertFails(
    bobDb.collection("rooms").doc("room_1").update({
      likes: 50,
      updatedAt: new Date(Date.now() - 200),
    })
  );
  await assertFails(
    bobDb.collection("rooms").doc("room_1").update({
      seatCount: 4,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Host (Alice) CAN remove Bob's seat
  await assertSucceeds(
    aliceDb.collection("rooms").doc("room_1").collection("seats").doc("0").delete()
  );

  // Host updates room seatCount & occupiedCount, then closes room
  await assertSucceeds(
    aliceDb.collection("rooms").doc("room_1").update({
      seatCount: 4,
      occupiedCount: 0,
      updatedAt: new Date(Date.now() - 100),
    })
  );
  await assertSucceeds(aliceDb.collection("rooms").doc("room_1").delete());
});
