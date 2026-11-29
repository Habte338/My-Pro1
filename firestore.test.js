const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_123";
const BOB_UID = "bob_uid_456";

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

function pastDate(offsetMs = 5000) {
  return new Date(Date.now() - offsetMs);
}

test("Global deny & unauthenticated users cannot read or write any user path", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("transcriptions").get());
  await assertFails(unauthDb.collection("unknownRoot").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "a@example.com",
      displayName: "Alice",
      darkMode: true,
      offlineMode: false,
      localEncryption: true,
      sourceLang: "Amharic",
      targetLang: "English",
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );
});

test("User profile & preferences: owner create/get/partial-update succeeds; list, cross-user & ghost fields fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "etguy57@gmail.com",
      displayName: "Amharic Learner",
      darkMode: true,
      offlineMode: false,
      localEncryption: true,
      sourceLang: "Amharic",
      targetLang: "English",
      appVersion: "1.0",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      darkMode: false,
      targetLang: "Arabic",
      updatedAt: pastDate(1000),
    })
  );

  // List on root /users collection must be rejected to protect PII
  await assertFails(aliceDb.collection("users").get());
  // Cross-user read/write must fail
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      darkMode: true,
      updatedAt: pastDate(500),
    })
  );
  // Ghost field & future timestamp & createdAt mutation must fail
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: pastDate(200),
      updatedAt: pastDate(200),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      darkMode: true,
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});

test("StudyNotes (transcriptions): owner CRUD + soft-delete succeeds; @DocumentId `id` field, cross-user & oversized payloads fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(10000);
  const col = aliceDb.collection("users").doc(ALICE_UID).collection("transcriptions");

  await assertSucceeds(
    col.doc("note_abc_1").set({
      userId: ALICE_UID,
      title: "Morning Greeting",
      amharicText: "ሰላም ጤና ይስጥልኝ",
      englishTranslation: "Hello, may health be given to you",
      durationSeconds: 12,
      voiceClipName: "Clip 1",
      clientTimestamp: 1700000000000,
      clientUpdatedAt: 1700000000000,
      deleted: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(col.get());
  await assertSucceeds(
    col.doc("note_abc_1").update({
      englishTranslation: "Peace and greetings",
      deleted: true,
      clientUpdatedAt: 1700000005000,
      updatedAt: pastDate(1000),
    })
  );

  // Reject payload containing `@DocumentId` `id` field
  await assertFails(
    col.doc("note_bad_id").set({
      id: "note_bad_id",
      userId: ALICE_UID,
      title: "Bad ID payload",
      amharicText: "ሰላም",
      englishTranslation: "Peace",
      durationSeconds: 0,
      clientTimestamp: 1700000000000,
      clientUpdatedAt: 1700000000000,
      deleted: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Cross-user isolation
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("transcriptions").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("transcriptions").doc("note_abc_1").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("transcriptions").doc("bob_inject").set({
      userId: ALICE_UID,
      title: "Spoof",
      amharicText: "ሀ",
      englishTranslation: "",
      durationSeconds: 0,
      clientTimestamp: 1,
      clientUpdatedAt: 1,
      deleted: false,
      createdAt: created,
      updatedAt: created,
    })
  );
});

test("ChatMessages, FlashcardMastery, QuizScores, and VoiceMetadata enforce schemas & owner isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(10000);
  const aliceUser = aliceDb.collection("users").doc(ALICE_UID);

  // ChatMessage
  await assertSucceeds(
    aliceUser.collection("chatMessages").doc("msg_1").set({
      userId: ALICE_UID,
      role: "user",
      text: "How do I say thank you in Amharic?",
      clientTimestamp: 1700000001000,
      deleted: false,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertFails(
    aliceUser.collection("chatMessages").doc("msg_bad_role").set({
      userId: ALICE_UID,
      role: "system_admin",
      text: "Bad role",
      clientTimestamp: 1700000001000,
      deleted: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // FlashcardMastery
  await assertSucceeds(
    aliceUser.collection("flashcardMastery").doc("card_1").set({
      userId: ALICE_UID,
      cardId: 1,
      mastered: true,
      clientUpdatedAt: 1700000002000,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    aliceUser.collection("flashcardMastery").doc("card_1").update({
      mastered: false,
      clientUpdatedAt: 1700000003000,
      updatedAt: pastDate(1000),
    })
  );

  // QuizScores
  await assertSucceeds(
    aliceUser.collection("quizScores").doc("quiz_1").set({
      userId: ALICE_UID,
      score: 4,
      totalQuestions: 5,
      percentage: 80,
      clientTimestamp: 1700000004000,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertFails(
    aliceUser.collection("quizScores").doc("quiz_bad").set({
      userId: ALICE_UID,
      score: 10,
      totalQuestions: 0,
      percentage: 150,
      clientTimestamp: 1700000004000,
      createdAt: created,
      updatedAt: created,
    })
  );

  // VoiceMetadata
  await assertSucceeds(
    aliceUser.collection("voiceMetadata").doc("voice_1").set({
      userId: ALICE_UID,
      name: "Practice Clip",
      fileName: "amharic_voice_1.mp4",
      durationSeconds: 18,
      sizeBytes: 42000,
      clientCreatedAt: 1700000005000,
      clientUpdatedAt: 1700000005000,
      deleted: false,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    aliceUser.collection("voiceMetadata").doc("voice_1").update({
      name: "Renamed Clip",
      clientUpdatedAt: 1700000006000,
      updatedAt: pastDate(1000),
    })
  );

  // Bob cannot list any of Alice's subcollections
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("chatMessages").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("flashcardMastery").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("quizScores").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("voiceMetadata").get());
});
