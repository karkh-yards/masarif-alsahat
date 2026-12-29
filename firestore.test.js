const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const DATABASE_ID = "ai-studio-android-da9a7a98-7baa-44a6-a26c-542bfd9a5a6e";
const MANAGER_UID = "manager_uid_1";
const MANAGER_EMAIL = "shrktfydkrbla@gmail.com";
const WORKER_A_UID = "worker_a_123";
const WORKER_B_UID = "worker_b_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function managerContext() {
  return testEnv.authenticatedContext(MANAGER_UID, {
    email: MANAGER_EMAIL,
    email_verified: true,
  });
}

function spoofedManagerContext() {
  return testEnv.authenticatedContext(WORKER_A_UID, {
    email: MANAGER_EMAIL,
    email_verified: false,
  });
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

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore(DATABASE_ID);
  const now = new Date(Date.now() - 1000);
  await assertFails(unauthDb.collection("expenses").get());
  await assertFails(
    unauthDb.collection("expenses").doc("exp_1").set({
      ownerUid: WORKER_A_UID,
      numericId: 1,
      yardId: 1,
      userId: 2,
      yardNameSnapshot: "ساحة الدولي",
      userNameSnapshot: "أبو حيدر",
      category: "FOOD",
      amountIqd: 5000,
      note: "غداء",
      audited: false,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Worker can create and edit own expense, cannot tamper with audit or read others", async () => {
  const workerADb = testEnv.authenticatedContext(WORKER_A_UID).firestore(DATABASE_ID);
  const workerBDb = testEnv.authenticatedContext(WORKER_B_UID).firestore(DATABASE_ID);
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    workerADb.collection("expenses").doc("exp_a1").set({
      ownerUid: WORKER_A_UID,
      numericId: 101,
      yardId: 1,
      userId: 2,
      yardNameSnapshot: "ساحة الدولي",
      userNameSnapshot: "أبو حيدر",
      category: "BENZINE",
      amountIqd: 25000,
      note: "وقود",
      audited: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Scoped query matches Kotlin repository
  await assertSucceeds(
    workerADb.collection("expenses").where("ownerUid", "==", WORKER_A_UID).get()
  );

  // Unfiltered query denied for worker
  await assertFails(workerADb.collection("expenses").get());

  // Cross-user read & write denied
  await assertFails(workerBDb.collection("expenses").doc("exp_a1").get());
  await assertFails(
    workerBDb.collection("expenses").doc("exp_a1").update({
      note: "hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Worker can update own mutable fields
  await assertSucceeds(
    workerADb.collection("expenses").doc("exp_a1").update({
      amountIqd: 30000,
      note: "وقود معدل",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Worker cannot self-audit
  await assertFails(
    workerADb.collection("expenses").doc("exp_a1").update({
      audited: true,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Worker cannot delete another user's expense
  await assertFails(workerBDb.collection("expenses").doc("exp_a1").delete());

  // Worker cannot change yardId of own expense
  await assertFails(
    workerADb.collection("expenses").doc("exp_a1").update({
      yardId: 2,
      yardNameSnapshot: "ساحة الداخلي",
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Worker can delete own expense
  await assertSucceeds(workerADb.collection("expenses").doc("exp_a1").delete());
});

test("Verified manager can list, audit, and delete all expenses; unverified email spoof denied", async () => {
  const workerADb = testEnv.authenticatedContext(WORKER_A_UID).firestore(DATABASE_ID);
  const managerDb = managerContext().firestore(DATABASE_ID);
  const spoofDb = spoofedManagerContext().firestore(DATABASE_ID);
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    workerADb.collection("expenses").doc("exp_a2").set({
      ownerUid: WORKER_A_UID,
      numericId: 102,
      yardId: 2,
      userId: 3,
      yardNameSnapshot: "ساحة الداخلي",
      userNameSnapshot: "كاظم",
      category: "REPAIR",
      amountIqd: 50000,
      note: "تصليح",
      audited: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Spoofed unverified email cannot list or audit
  await assertFails(spoofDb.collection("expenses").get());
  await assertFails(
    spoofDb.collection("expenses").doc("exp_a2").update({
      audited: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Verified manager can list, reassign yard, audit, and delete
  await assertSucceeds(managerDb.collection("expenses").get());
  await assertSucceeds(
    managerDb.collection("expenses").doc("exp_a2").update({
      yardId: 1,
      yardNameSnapshot: "ساحة الدولي",
      audited: true,
      auditedByName: "خضير",
      auditedAt: new Date(Date.now() - 400),
      updatedAt: new Date(Date.now() - 400),
    })
  );
  await assertSucceeds(managerDb.collection("expenses").doc("exp_a2").delete());
});

test("Rejects shadow fields, future timestamps, and role escalation", async () => {
  const workerADb = testEnv.authenticatedContext(WORKER_A_UID).firestore(DATABASE_ID);
  const now = new Date(Date.now() - 1000);

  // Shadow extra field rejected
  await assertFails(
    workerADb.collection("expenses").doc("exp_shadow").set({
      ownerUid: WORKER_A_UID,
      numericId: 103,
      yardId: 1,
      userId: 2,
      yardNameSnapshot: "ساحة الدولي",
      userNameSnapshot: "أبو حيدر",
      category: "FOOD",
      amountIqd: 1000,
      note: "",
      audited: false,
      evilFlag: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Future timestamp rejected
  await assertFails(
    workerADb.collection("expenses").doc("exp_future").set({
      ownerUid: WORKER_A_UID,
      numericId: 104,
      yardId: 1,
      userId: 2,
      yardNameSnapshot: "ساحة الدولي",
      userNameSnapshot: "أبو حيدر",
      category: "FOOD",
      amountIqd: 1000,
      note: "",
      audited: false,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Self-assigned MANAGER role rejected
  await assertFails(
    workerADb.collection("users").doc(WORKER_A_UID).set({
      ownerUid: WORKER_A_UID,
      displayName: "Attacker",
      role: "MANAGER",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Only verified manager can manage hashed-only yard_accounts; plaintext password forbidden", async () => {
  const managerDb = managerContext().firestore(DATABASE_ID);
  const workerADb = testEnv.authenticatedContext(WORKER_A_UID).firestore(DATABASE_ID);
  const now = new Date(Date.now() - 1000);

  await assertSucceeds(
    managerDb.collection("yard_accounts").doc("acct_2").set({
      ownerUid: MANAGER_UID,
      numericId: 2,
      username: "yard_intl",
      displayName: "ساحة الدولي",
      role: "WORKER",
      assignedYardId: 1,
      phone: "07701111111",
      passwordHash: "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
      passwordSalt: "BBBBBBBBBBBBBBBBBBBBBB==",
      isActive: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertFails(
    managerDb.collection("yard_accounts").doc("acct_plain").set({
      ownerUid: MANAGER_UID,
      numericId: 3,
      username: "bad_acct",
      displayName: "ساحة",
      role: "WORKER",
      assignedYardId: 1,
      passwordHash: "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
      passwordSalt: "BBBBBBBBBBBBBBBBBBBBBB==",
      password: "plaintext-should-fail",
      isActive: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertFails(workerADb.collection("yard_accounts").get());
  await assertFails(workerADb.collection("yard_accounts").doc("acct_2").get());
});

test("Supports RECEIPTS category, EXECUTIVE_MANAGER role, and forces audit clear on owner edit", async () => {
  const managerDb = managerContext().firestore(DATABASE_ID);
  const workerADb = testEnv.authenticatedContext(WORKER_A_UID).firestore(DATABASE_ID);
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    managerDb.collection("yard_accounts").doc("acct_exec").set({
      ownerUid: MANAGER_UID,
      numericId: 10,
      username: "executive",
      displayName: "المدير التنفيذي",
      role: "EXECUTIVE_MANAGER",
      passwordHash: "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
      passwordSalt: "BBBBBBBBBBBBBBBBBBBBBB==",
      isActive: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    workerADb.collection("expenses").doc("exp_rcpt").set({
      ownerUid: WORKER_A_UID,
      numericId: 201,
      yardId: 1,
      userId: 2,
      yardNameSnapshot: "ساحة الدولي",
      userNameSnapshot: "أبو حيدر",
      category: "RECEIPTS",
      amountIqd: 2000000,
      note: "الحديد: 1,250,000 د.ع • العتيك: 750,000 د.ع",
      audited: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Manager audits the receipt expense
  await assertSucceeds(
    managerDb.collection("expenses").doc("exp_rcpt").update({
      audited: true,
      auditedByName: "المدير التنفيذي",
      auditedAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Owner cannot edit while keeping audited=true
  await assertFails(
    workerADb.collection("expenses").doc("exp_rcpt").update({
      amountIqd: 2100000,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Owner CAN edit if audit fields are cleared
  const { FieldValue } = require("firebase/firestore");
  await assertSucceeds(
    workerADb.collection("expenses").doc("exp_rcpt").update({
      amountIqd: 2100000,
      audited: false,
      auditedByName: FieldValue.delete(),
      auditedAt: FieldValue.delete(),
      updatedAt: new Date(Date.now() - 400),
    })
  );
});

test("Signed-in workers can read shared yards catalog; only manager can modify yards", async () => {
  const managerDb = managerContext().firestore(DATABASE_ID);
  const workerADb = testEnv.authenticatedContext(WORKER_A_UID).firestore(DATABASE_ID);
  const now = new Date(Date.now() - 1000);

  await assertSucceeds(
    managerDb.collection("yards").doc("3").set({
      ownerUid: MANAGER_UID,
      numericId: 3,
      name: "ساحة الصناعي",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Worker reads shared yard catalog with identical numericId
  await assertSucceeds(workerADb.collection("yards").get());
  await assertSucceeds(workerADb.collection("yards").doc("3").get());

  // Worker cannot create, rename, or delete yards
  await assertFails(
    workerADb.collection("yards").doc("99").set({
      ownerUid: WORKER_A_UID,
      numericId: 99,
      name: "ساحة مزورة",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    workerADb.collection("yards").doc("3").update({
      name: "اسم مزور",
      updatedAt: new Date(Date.now() - 200),
    })
  );
  await assertFails(workerADb.collection("yards").doc("3").delete());
});

test("Only verified manager can edit yard currentEmployeeName, append change logs, and register FCM tokens", async () => {
  const managerDb = managerContext().firestore(DATABASE_ID);
  const workerADb = testEnv.authenticatedContext(WORKER_A_UID).firestore(DATABASE_ID);
  const now = new Date(Date.now() - 1000);

  await assertSucceeds(
    managerDb.collection("yards").doc("1").set({
      ownerUid: MANAGER_UID,
      numericId: 1,
      name: "ساحة الدولي",
      currentEmployeeName: "حسنين",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Manager updates currentEmployeeName
  await assertSucceeds(
    managerDb.collection("yards").doc("1").update({
      currentEmployeeName: "علي البديل",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Worker strictly denied from updating currentEmployeeName
  await assertFails(
    workerADb.collection("yards").doc("1").update({
      currentEmployeeName: "مخترق",
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Manager appends immutable employee change log
  await assertSucceeds(
    managerDb.collection("employee_change_logs").doc("log_1").set({
      ownerUid: MANAGER_UID,
      numericId: 101,
      yardId: 1,
      yardName: "ساحة الدولي",
      oldName: "حسنين",
      newName: "علي البديل",
      changedByName: "غسان (مدير عام)",
      createdAt: now,
      updatedAt: now,
    })
  );
  // Even manager cannot overwrite or delete audit history
  await assertFails(
    managerDb.collection("employee_change_logs").doc("log_1").update({
      newName: "مزور",
      updatedAt: new Date(Date.now() - 100),
    })
  );
  await assertFails(managerDb.collection("employee_change_logs").doc("log_1").delete());

  // Worker cannot read or write employee change logs or manager FCM tokens
  await assertFails(workerADb.collection("employee_change_logs").get());
  await assertFails(
    workerADb.collection("employee_change_logs").doc("log_2").set({
      ownerUid: WORKER_A_UID,
      numericId: 102,
      yardId: 1,
      yardName: "ساحة الدولي",
      oldName: "حسنين",
      newName: "بديل",
      changedByName: "worker",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Manager registers FCM token; worker strictly denied
  await assertSucceeds(
    managerDb.collection("manager_fcm_tokens").doc("tok_ghassan").set({
      ownerUid: MANAGER_UID,
      token: "fcm_valid_token_1234567890abcdef",
      managerName: "غسان",
      role: "MANAGER",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(workerADb.collection("manager_fcm_tokens").get());
  await assertFails(
    workerADb.collection("manager_fcm_tokens").doc("tok_worker").set({
      ownerUid: WORKER_A_UID,
      token: "fcm_valid_token_1234567890abcdef",
      managerName: "ياسر",
      role: "MANAGER",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Received amounts validate OTHER customSourceTitle and allow owner/manager edit and delete", async () => {
  const managerDb = managerContext().firestore(DATABASE_ID);
  const workerADb = testEnv.authenticatedContext(WORKER_A_UID).firestore(DATABASE_ID);
  const workerBDb = testEnv.authenticatedContext(WORKER_B_UID).firestore(DATABASE_ID);
  const now = new Date(Date.now() - 2000);

  // OTHER without customSourceTitle rejected
  await assertFails(
    workerADb.collection("received_amounts").doc("rec_bad").set({
      ownerUid: WORKER_A_UID,
      numericId: 301,
      yardId: 1,
      userId: 2,
      yardNameSnapshot: "ساحة الدولي",
      userNameSnapshot: "حسنين",
      source: "OTHER",
      customSourceTitle: "   ",
      amountIqd: 50000,
      note: "",
      audited: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // OTHER with valid customSourceTitle succeeds
  await assertSucceeds(
    workerADb.collection("received_amounts").doc("rec_ok").set({
      ownerUid: WORKER_A_UID,
      numericId: 302,
      yardId: 1,
      userId: 2,
      yardNameSnapshot: "ساحة الدولي",
      userNameSnapshot: "حسنين",
      source: "OTHER",
      customSourceTitle: "استلمتهن من ابن المدير",
      amountIqd: 120000,
      note: "تسليم مباشر",
      audited: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Cross-user cannot edit or delete
  await assertFails(
    workerBDb.collection("received_amounts").doc("rec_ok").update({
      amountIqd: 999,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(workerBDb.collection("received_amounts").doc("rec_ok").delete());

  // Owner can edit customSourceTitle and amount
  await assertSucceeds(
    workerADb.collection("received_amounts").doc("rec_ok").update({
      customSourceTitle: "من حسابي الخاص دين على الشركة",
      amountIqd: 250000,
      audited: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Manager can audit and delete
  await assertSucceeds(
    managerDb.collection("received_amounts").doc("rec_ok").update({
      audited: true,
      auditedByName: "غسان (مدير عام)",
      auditedAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertSucceeds(workerADb.collection("received_amounts").doc("rec_ok").delete());
});




