const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_user_001";
const BOB_UID = "bob_user_002";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastTime(offsetMs = 5000) {
  return new Date(Date.now() - offsetMs);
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
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Unauthenticated users are denied all reads and writes", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauth.collection("users").doc(ALICE_UID).collection("conversations").get()
  );
  await assertFails(
    unauth.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Anon",
      email: "anon@example.com",
      responseStyle: "balanced",
      darkMode: false,
      serifResponses: true,
      memoryEnabled: true,
      createdAt: pastTime(),
      updatedAt: pastTime(),
    })
  );
});

test("User profile create, partial update, shadow field & immutable guards", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = pastTime(10000);

  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
      role: "Développeuse",
      bio: "Travaille sur Android.",
      responseStyle: "balanced",
      darkMode: false,
      serifResponses: true,
      memoryEnabled: true,
      customInstructions: "",
      lastSyncedAt: created,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update preserves createdAt and userId
  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).update({
      displayName: "Alice M.",
      darkMode: true,
      updatedAt: pastTime(1000),
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    alice.collection("users").doc(ALICE_UID).update({
      createdAt: pastTime(500),
      updatedAt: pastTime(500),
    })
  );

  // Reject shadow/ghost field injection
  await assertFails(
    alice.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: pastTime(500),
    })
  );

  // Reject invalid future timestamp
  await assertFails(
    alice.collection("users").doc(ALICE_UID).update({
      updatedAt: new Date(Date.now() + 120000),
    })
  );
});

test("Cross-user isolation blocks reads, writes, and lists across all collections", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const ts = pastTime(10000);
    await db.collection("users").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob",
      email: "bob@example.com",
      responseStyle: "concise",
      darkMode: false,
      serifResponses: true,
      memoryEnabled: true,
      createdAt: ts,
      updatedAt: ts,
    });
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("conversations")
      .doc("sess_bob_1")
      .set({
        userId: BOB_UID,
        title: "Secret Bob chat",
        mode: "work",
        pinned: false,
        messageCount: 1,
        localCreated: 1700000000,
        localUpdated: 1700000100,
        createdAt: ts,
        updatedAt: ts,
      });
  });

  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(alice.collection("users").doc(BOB_UID).get());
  await assertFails(
    alice.collection("users").doc(BOB_UID).collection("conversations").get()
  );
  await assertFails(
    alice
      .collection("users")
      .doc(BOB_UID)
      .collection("conversations")
      .doc("sess_bob_1")
      .get()
  );
  await assertFails(
    alice
      .collection("users")
      .doc(BOB_UID)
      .collection("conversations")
      .doc("sess_bob_1")
      .update({ title: "Hijacked", updatedAt: pastTime(500) })
  );
  await assertFails(
    alice
      .collection("users")
      .doc(BOB_UID)
      .collection("memories")
      .doc("mem_1")
      .set({
        userId: BOB_UID,
        content: "Injected",
        localCreated: 1700000000,
        createdAt: pastTime(),
        updatedAt: pastTime(),
      })
  );
});

test("Conversations & messages match Kotlin payloads and reject @DocumentId field", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = pastTime(8000);
  const convRef = alice
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("session-abc-123");

  await assertSucceeds(
    convRef.set({
      userId: ALICE_UID,
      title: "Architecture Firebase",
      mode: "code",
      pinned: true,
      workspaceName: "NEMESIS",
      messageCount: 1,
      localCreated: 1700000000,
      localUpdated: 1700000120,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Listing own subcollection succeeds even with empty or populated docs
  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).collection("conversations").get()
  );

  // Reject extra `id` field (@DocumentId forbidden in write maps)
  await assertFails(
    alice
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("session-bad-id")
      .set({
        id: "session-bad-id",
        userId: ALICE_UID,
        title: "Bad",
        mode: "work",
        pinned: false,
        messageCount: 0,
        localCreated: 1700000000,
        localUpdated: 1700000000,
        createdAt: ts,
        updatedAt: ts,
      })
  );

  // Valid message write
  await assertSucceeds(
    convRef.collection("messages").doc("msg_1").set({
      userId: ALICE_UID,
      sessionId: "session-abc-123",
      localId: 1,
      role: "user",
      text: "Bonjour NEMESIS",
      phase: "",
      rating: 0,
      localCreated: 1700000010,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Reject mismatched sessionId
  await assertFails(
    convRef.collection("messages").doc("msg_2").set({
      userId: ALICE_UID,
      sessionId: "other-session",
      localId: 2,
      role: "assistant",
      text: "Spoof",
      phase: "",
      rating: 0,
      localCreated: 1700000020,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Reject invalid role enum
  await assertFails(
    convRef.collection("messages").doc("msg_3").set({
      userId: ALICE_UID,
      sessionId: "session-abc-123",
      localId: 3,
      role: "system_hack",
      text: "Bad role",
      phase: "",
      rating: 0,
      localCreated: 1700000030,
      createdAt: ts,
      updatedAt: ts,
    })
  );
});

test("Memories, projects, and automations validate bounds and ownership", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = pastTime(6000);

  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).collection("memories").doc("mem-1").set({
      userId: ALICE_UID,
      content: "Préfère des réponses structurées en français.",
      localCreated: 1700000000,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Oversized memory (> 1000 chars) rejected
  await assertFails(
    alice.collection("users").doc(ALICE_UID).collection("memories").doc("mem-2").set({
      userId: ALICE_UID,
      content: "a".repeat(1001),
      localCreated: 1700000000,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).collection("projects").doc("proj-1").set({
      userId: ALICE_UID,
      name: "NEMESIS",
      mode: "code",
      instructions: "Utiliser Kotlin proprement.",
      localCreated: 1700000000,
      localUpdated: 1700000100,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).collection("automations").doc("auto-1").set({
      userId: ALICE_UID,
      sessionId: "session-abc-123",
      title: "Brief matinal",
      prompt: "Résume mes tâches.",
      runAt: 1700050000,
      repeat: "daily",
      status: "scheduled",
      runCount: 0,
      lastError: "",
      localCreated: 1700000000,
      localUpdated: 1700000000,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).collection("memories").get()
  );
  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).collection("projects").get()
  );
  await assertSucceeds(
    alice.collection("users").doc(ALICE_UID).collection("automations").get()
  );
});

test("Devices & providers enforce strict owner isolation, revocation, and schema validation", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();
  const unauth = testEnv.unauthenticatedContext().firestore();
  const ts = pastTime(6000);

  const devRef = alice
    .collection("users")
    .doc(ALICE_UID)
    .collection("devices")
    .doc("dev_pixel_001");

  // Unauthenticated denied
  await assertFails(unauth.collection("users").doc(ALICE_UID).collection("devices").get());
  await assertFails(unauth.collection("users").doc(ALICE_UID).collection("providers").get());

  // Owner creates active device session
  await assertSucceeds(
    devRef.set({
      userId: ALICE_UID,
      deviceId: "dev_pixel_001",
      deviceName: "Google Pixel 8",
      manufacturer: "Google",
      model: "Pixel 8",
      androidVersion: "15",
      appVersion: "1.0.0",
      status: "active",
      lastActiveAt: ts,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Reject mismatched deviceId
  await assertFails(
    alice
      .collection("users")
      .doc(ALICE_UID)
      .collection("devices")
      .doc("dev_pixel_002")
      .set({
        userId: ALICE_UID,
        deviceId: "wrong_id",
        deviceName: "Phone",
        manufacturer: "X",
        model: "Y",
        androidVersion: "14",
        appVersion: "1.0.0",
        status: "active",
        lastActiveAt: ts,
        createdAt: ts,
        updatedAt: ts,
      })
  );

  // Owner revokes device
  await assertSucceeds(
    devRef.update({
      status: "revoked",
      updatedAt: pastTime(1000),
    })
  );

  // Reject shadow field on device update
  await assertFails(
    devRef.update({
      isAdmin: true,
      updatedAt: pastTime(500),
    })
  );

  // Reject invalid status enum
  await assertFails(
    devRef.update({
      status: "banned",
      updatedAt: pastTime(500),
    })
  );

  // Cross-user denied reading/writing Alice's devices
  await assertFails(
    bob.collection("users").doc(ALICE_UID).collection("devices").doc("dev_pixel_001").get()
  );
  await assertFails(
    bob.collection("users").doc(ALICE_UID).collection("devices").get()
  );

  // Owner saves custom provider config with API key
  const provRef = alice
    .collection("users")
    .doc(ALICE_UID)
    .collection("providers")
    .doc("custom_ab12cd34");

  await assertSucceeds(
    provRef.set({
      userId: ALICE_UID,
      providerId: "custom:ab12cd34",
      kind: "custom",
      name: "OpenRouter",
      baseUrl: "https://openrouter.ai/api/v1",
      model: "deepseek/deepseek-chat",
      apiKey: "sk-or-test-key-123456",
      temperature: 0.2,
      maxTokens: 4096,
      contextLength: 128000,
      topP: 0.9,
      toolsEnabled: true,
      reasoningEffort: "",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Reject extra `id` field on provider
  await assertFails(
    alice
      .collection("users")
      .doc(ALICE_UID)
      .collection("providers")
      .doc("tokenharbor")
      .set({
        id: "tokenharbor",
        userId: ALICE_UID,
        providerId: "tokenharbor",
        kind: "tokenharbor",
        name: "TokenHarbor",
        baseUrl: "",
        model: "",
        temperature: 0.2,
        maxTokens: 4096,
        contextLength: 128000,
        topP: 0.9,
        toolsEnabled: true,
        reasoningEffort: "",
        createdAt: ts,
        updatedAt: ts,
      })
  );

  // Cross-user strictly denied reading/listing/updating Alice's API keys
  await assertFails(
    bob.collection("users").doc(ALICE_UID).collection("providers").doc("custom_ab12cd34").get()
  );
  await assertFails(
    bob.collection("users").doc(ALICE_UID).collection("providers").get()
  );
  await assertFails(
    bob
      .collection("users")
      .doc(ALICE_UID)
      .collection("providers")
      .doc("custom_ab12cd34")
      .update({ apiKey: "stolen", updatedAt: pastTime(500) })
  );

  // Owner updates provider config & deletes
  await assertSucceeds(
    provRef.update({
      model: "anthropic/claude-3.5-sonnet",
      updatedAt: pastTime(1000),
    })
  );
  await assertSucceeds(provRef.delete());
});

