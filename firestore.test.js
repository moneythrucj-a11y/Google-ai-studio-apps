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

test("Unauthenticated users cannot read or write any user collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const past = new Date(Date.now() - 2000);

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("sessions").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1").set({
      title: "Secret",
      content: "Blocked",
      createdAt: past,
      updatedAt: past,
    })
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("custom_tools").doc("my_tool").set({
      name: "my_tool",
      description: "Blocked",
      category: "Custom",
      parametersJson: "[]",
      executionMode: "TEMPLATE",
      enabled: true,
      createdAt: past,
      updatedAt: past,
    })
  );
});

test("Owner can manage profile, sessions, messages, notes, and custom tools with exact Kotlin payloads", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const updated = new Date(Date.now() - 1000);

  // User profile (no id field)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      displayName: "Alice Dev",
      email: "alice@example.com",
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Alice Updated",
      updatedAt: updated,
    })
  );

  // Agent session
  const sessionRef = aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1");
  await assertSucceeds(
    sessionRef.set({
      title: "Deep Sea Story Research",
      modelId: "gemini-4-hydrogen",
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("sessions").get());
  await assertSucceeds(
    sessionRef.update({
      title: "Deep Sea Thriller Outline",
      updatedAt: updated,
    })
  );

  // Reject immutable createdAt change and unexpected ghost field
  await assertFails(
    sessionRef.update({
      createdAt: updated,
      updatedAt: updated,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_ghost").set({
      id: "sess_ghost",
      title: "Bad ID field",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Chat message
  const msgRef = sessionRef.collection("messages").doc("msg_1");
  await assertSucceeds(
    msgRef.set({
      sessionId: "sess_1",
      role: "assistant",
      content: "Here is your Save the Cat beat sheet.",
      traceJson: "[]",
      tokensPerSec: 42.5,
      durationMs: 1200,
      modelName: "gemini-4-hydrogen",
      backend: "GEMINI • Firebase AI",
      hasError: false,
      createdAt: created,
    })
  );
  await assertSucceeds(sessionRef.collection("messages").get());
  // Mismatched sessionId fails
  await assertFails(
    sessionRef.collection("messages").doc("msg_bad").set({
      sessionId: "other_session",
      role: "user",
      content: "Spoofed",
      hasError: false,
      createdAt: created,
    })
  );

  // Note
  const noteRef = aliceDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1");
  await assertSucceeds(
    noteRef.set({
      title: "Character Sheet: Captain Mara",
      content: "Stubborn salvage diver.",
      tags: "story,character",
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    noteRef.update({
      content: "Stubborn salvage diver with claustrophobia.",
      updatedAt: updated,
    })
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("notes").get());

  // Custom tool
  const toolRef = aliceDb.collection("users").doc(ALICE_UID).collection("custom_tools").doc("scene_prompt");
  await assertSucceeds(
    toolRef.set({
      name: "scene_prompt",
      description: "Formats a scene opening prompt",
      category: "Writing",
      parametersJson: "[]",
      executionMode: "TEMPLATE",
      outputTemplate: "INT. {location} - NIGHT",
      enabled: true,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    toolRef.update({
      enabled: false,
      updatedAt: updated,
    })
  );
  // Reject invalid tool name casing
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("custom_tools").doc("bad_tool").set({
      name: "BadTool",
      description: "Uppercase rejected",
      category: "Writing",
      parametersJson: "[]",
      executionMode: "TEMPLATE",
      enabled: true,
      createdAt: created,
      updatedAt: created,
    })
  );
});

test("Cross-user isolation blocks Bob from reading or writing Alice's data", async () => {
  const created = new Date(Date.now() - 10000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await adminDb.collection("users").doc(ALICE_UID).set({
      displayName: "Alice",
      email: "alice@example.com",
      createdAt: created,
      updatedAt: created,
    });
    await adminDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_secret").set({
      title: "Private Story Bible",
      content: "Top secret plot twist",
      createdAt: created,
      updatedAt: created,
    });
    await adminDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1").set({
      title: "Private Session",
      createdAt: created,
      updatedAt: created,
    });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_secret").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("notes").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_secret").update({
      title: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("sessions").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("custom_tools").get());
});

test("Future timestamps and blank required titles are rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const future = new Date(Date.now() + 60000);
  const past = new Date(Date.now() - 1000);

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_future").set({
      title: "Future Note",
      content: "Spoofed timestamp",
      createdAt: future,
      updatedAt: future,
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_empty").set({
      title: "",
      content: "Missing title",
      createdAt: past,
      updatedAt: past,
    })
  );
});
