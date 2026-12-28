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
const CHARLIE_UID = "charlie_uid_789";
const ADMIN_UID = "admin_uid_000";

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

test("Unauthenticated user cannot read, list, create, update, or delete profiles or chats", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").get());
  await assertFails(unauthDb.collection("directory").get());
  await assertFails(unauthDb.collection("chats").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      username: "alice_otya",
      displayName: "Alice",
      phoneNumber: "+256700000001",
      phoneVerified: true,
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Authenticated owner: valid profile create, isOnline update, and delete succeed; non-admin cannot list /users", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bossAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: "davisikoba3@gmail.com",
    email_verified: true,
  }).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      username: "alice_otya",
      displayName: "Alice",
      phoneNumber: "+256700000001",
      phoneVerified: true,
      isOnline: true,
      lastSeen: created,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Alice Updated",
      bio: "On OLI OTYA",
      isOnline: false,
      lastSeen: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertFails(aliceDb.collection("users").get());
  await assertSucceeds(bossAdminDb.collection("users").get());
  await assertSucceeds(bossAdminDb.collection("users").where("isOnline", "==", true).get());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).delete());
});

test("Directory: owner creates & updates public profile, cannot self-verify blackStar, signed-in queries active", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("directory").doc(ALICE_UID).set({
      userId: ALICE_UID,
      username: "alice_otya",
      displayName: "Alice",
      bio: "On OLI OTYA",
      phoneHash: "abc123def456",
      phoneVerified: true,
      publicKeyB64: "pubKeyA",
      keyFingerprint: "fpA",
      online: true,
      verifiedBlackStar: false,
      accountStatus: "ACTIVE",
      lastSeen: now,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Self-verification cheat rejected
  await assertFails(
    aliceDb.collection("directory").doc(ALICE_UID).update({
      verifiedBlackStar: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Signed-in active directory query succeeds
  await assertSucceeds(
    bobDb.collection("directory").where("accountStatus", "==", "ACTIVE").get()
  );
});

test("Chats & Real-Time Relay Messages: members read/write relay, non-members denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 3000);
  const chatId = `dm_${ALICE_UID}_${BOB_UID}`;

  await assertSucceeds(
    aliceDb.collection("chats").doc(chatId).set({
      chatType: "DIRECT",
      title: "Bob",
      groupColor: "#25D366",
      ownerId: ALICE_UID,
      memberUids: [ALICE_UID, BOB_UID],
      adminUids: [ALICE_UID, BOB_UID],
      whoCanSend: "EVERYONE",
      whoCanEdit: "EVERYONE",
      whoCanAdd: "EVERYONE",
      approveNewMembers: false,
      allowViewOnce: true,
      lastMessagePreview: "Tap to message",
      lastSenderId: ALICE_UID,
      verified: false,
      blocked: false,
      isPublic: false,
      approvePosts: false,
      createdBy: ALICE_UID,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Member query matches where("memberUids", "array-contains", uid)
  await assertSucceeds(
    bobDb.collection("chats").where("memberUids", "array-contains", BOB_UID).get()
  );

  // Non-member cannot get or list messages in private DM
  await assertFails(charlieDb.collection("chats").doc(chatId).get());
  await assertFails(charlieDb.collection("chats").doc(chatId).collection("messages").get());

  // Member Alice relays a message to Firestore subcollection
  const msgId = "msg_001";
  await assertSucceeds(
    aliceDb.collection("chats").doc(chatId).collection("messages").doc(msgId).set({
      chatId,
      senderId: ALICE_UID,
      senderName: "Alice",
      memberUids: [ALICE_UID, BOB_UID],
      messageType: "TEXT",
      ciphertextB64: "Hello Bob from Google server relay!",
      ivB64: "PLAINTEXT",
      senderPublicKeyB64: "pubKeyA",
      encryptionScheme: "MOBICHAT-PLAIN-V1",
      deliveryState: "SENT",
      readByUids: [ALICE_UID],
      receivedByUids: [ALICE_UID],
      createdAt: now,
      updatedAt: now,
    })
  );

  // Member Bob reads subcollection messages ordered by createdAt
  await assertSucceeds(
    bobDb.collection("chats").doc(chatId).collection("messages").orderBy("createdAt", "asc").get()
  );

  // Member Bob marks read receipt
  await assertSucceeds(
    bobDb.collection("chats").doc(chatId).collection("messages").doc(msgId).update({
      readByUids: [ALICE_UID, BOB_UID],
      receivedByUids: [ALICE_UID, BOB_UID],
      deliveryState: "READ",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Sender can delete relay copy after local persistence
  await assertSucceeds(
    aliceDb.collection("chats").doc(chatId).collection("messages").doc(msgId).delete()
  );
});

test("Universal chat, chatRequests, statuses, and admin role guard work as expected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: "davisikoba3@gmail.com",
    email_verified: true,
  }).firestore();
  const now = new Date(Date.now() - 2000);

  // Universal community message
  await assertSucceeds(
    aliceDb.collection("universalMessages").doc("uni_1").set({
      senderId: ALICE_UID,
      senderUsername: "alice_otya",
      senderName: "Alice",
      messageType: "TEXT",
      text: "Hello community!",
      active: true,
      createdAt: now,
    })
  );
  await assertSucceeds(
    bobDb.collection("universalMessages").where("active", "==", true).get()
  );

  // Status creation & viewing
  await assertSucceeds(
    aliceDb.collection("statuses").doc("st_1").set({
      userId: ALICE_UID,
      username: "alice_otya",
      displayName: "Alice",
      caption: "Hello OLI OTYA",
      mediaType: "TEXT",
      bgColorHex: "#EC4899",
      active: true,
      viewerUids: [],
      viewerTimes: {},
      likedByUids: [],
      likeCount: 0,
      expiresAt: new Date(Date.now() + 86400000),
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    bobDb.collection("statuses").where("active", "==", true).get()
  );
  await assertSucceeds(
    bobDb.collection("statuses").doc("st_1").update({
      viewerUids: [BOB_UID],
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Regular user cannot publish announcements, verified admin can
  await assertFails(
    aliceDb.collection("announcements").doc("ann_1").set({
      title: "Fake",
      body: "Test",
      priority: "INFO",
      authorId: ALICE_UID,
      active: true,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    adminDb.collection("announcements").doc("ann_1").set({
      title: "Welcome",
      body: "OLI OTYA on Google Relay",
      priority: "INFO",
      authorId: ADMIN_UID,
      active: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Verified admin can deactivate/delete announcement
  await assertSucceeds(adminDb.collection("announcements").doc("ann_1").delete());

  // Catch-all denies unmatched paths
  await assertFails(aliceDb.collection("admin_secrets").doc("doc1").get());
});

test("Admin Console: user & group moderation, Super Admin roles, and group deletion", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: "DavisIkoba3@gmail.com",
    email_verified: true,
  }).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("directory").doc(ALICE_UID).set({
      userId: ALICE_UID,
      username: "alice_otya",
      displayName: "Alice",
      online: true,
      verifiedBlackStar: false,
      accountStatus: "ACTIVE",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Regular user Bob cannot moderate Alice or grant Super Admin
  await assertFails(
    bobDb.collection("directory").doc(ALICE_UID).update({
      verifiedBlackStar: true,
      updatedAt: now,
    })
  );
  await assertFails(
    bobDb.collection("admins").doc(BOB_UID).set({ grantedAt: now })
  );

  // Case-insensitive admin email verifies & suspends Alice, then restores
  await assertSucceeds(
    adminDb.collection("directory").doc(ALICE_UID).update({
      verifiedBlackStar: true,
      accountStatus: "SUSPENDED",
      updatedAt: now,
    })
  );
  await assertSucceeds(
    adminDb.collection("directory").doc(ALICE_UID).update({
      accountStatus: "ACTIVE",
      updatedAt: now,
    })
  );

  // Even if listed in /admins, non-boss Bob gets NO admin rights; only davisikoba3@gmail.com has all admin permissions
  await assertSucceeds(
    adminDb.collection("admins").doc(BOB_UID).set({
      uid: BOB_UID,
      grantedBy: ADMIN_UID,
      createdAt: now,
    })
  );

  const grpId = "grp_community_1";
  await assertSucceeds(
    aliceDb.collection("chats").doc(grpId).set({
      chatType: "GROUP",
      title: "Kampala Creators",
      groupColor: "#1DA1F2",
      ownerId: ALICE_UID,
      memberUids: [ALICE_UID],
      adminUids: [ALICE_UID],
      whoCanSend: "EVERYONE",
      verified: false,
      blocked: false,
      isPublic: true,
      createdBy: ALICE_UID,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Non-boss Bob cannot moderate Alice's group even if in /admins
  await assertFails(
    bobDb.collection("chats").doc(grpId).update({
      whoCanSend: "ADMINS_ONLY",
      verified: true,
      blocked: false,
      updatedAt: now,
    })
  );

  // Boss Admin davisikoba3@gmail.com has ALL permissions across groups, arbitrary collections, and moderation
  await assertSucceeds(
    adminDb.collection("chats").doc(grpId).update({
      whoCanSend: "ADMINS_ONLY",
      verified: true,
      blocked: false,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    adminDb.collection("chats").doc(grpId).update({
      groupColor: "#25D366",
      groupWhatsApp: "",
      groupLocation: "",
      cinemaName: "",
      cinemaLayout: "GRID",
      featuredMovieId: "",
      showMoviePrice: true,
      showMovieRating: true,
      showMovieViews: true,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    adminDb.collection("admin_secrets").doc("doc1").set({ note: "boss only", updatedAt: now })
  );

  // Regular user cannot delete group owned by Alice; Admin can delete it
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  await assertFails(charlieDb.collection("chats").doc(grpId).delete());
  await assertSucceeds(adminDb.collection("chats").doc(grpId).delete());

  // Admin can delete user from directory
  await assertSucceeds(adminDb.collection("directory").doc(ALICE_UID).delete());
});

test("Cinema applications, movies, reports, and global watermark config", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: "davisikoba3@gmail.com",
    email_verified: true,
  }).firestore();
  const now = new Date(Date.now() - 2000);

  // Alice submits Cinema Application
  await assertSucceeds(
    aliceDb.collection("cinemaApplications").doc("app_1").set({
      groupId: "grp_1",
      groupName: "Kampala Cinema",
      applicantUid: ALICE_UID,
      applicantName: "Alice",
      status: "PENDING",
      createdAt: now,
    })
  );
  // Bob cannot approve Alice's cinema application or read it
  await assertFails(bobDb.collection("cinemaApplications").doc("app_1").get());
  await assertFails(
    bobDb.collection("cinemaApplications").doc("app_1").update({ status: "APPROVED" })
  );
  // Admin can list and approve
  await assertSucceeds(adminDb.collection("cinemaApplications").get());
  await assertSucceeds(
    adminDb.collection("cinemaApplications").doc("app_1").update({ status: "APPROVED" })
  );

  // Bob submits a cinema fraud report; only Bob or Admin can read, only Admin can resolve
  await assertSucceeds(
    bobDb.collection("cinemaReports").doc("rep_1").set({
      groupId: "grp_1",
      groupName: "Kampala Cinema",
      reporterId: BOB_UID,
      reporterName: "Bob",
      reason: "Fake stream",
      status: "OPEN",
      createdAt: now,
    })
  );
  await assertFails(aliceDb.collection("cinemaReports").doc("rep_1").get());
  await assertSucceeds(adminDb.collection("cinemaReports").doc("rep_1").update({ status: "RESOLVED" }));

  // Global Toobie watermark toggle in appConfig/cinemaSettings
  await assertFails(
    aliceDb.collection("appConfig").doc("cinemaSettings").set({ watermarkEnabled: false })
  );
  await assertSucceeds(
    adminDb.collection("appConfig").doc("cinemaSettings").set({ watermarkEnabled: false })
  );
  await assertSucceeds(aliceDb.collection("appConfig").doc("cinemaSettings").get());
});

test("OZARA+ single-project config, Drive App Update (davisikoba3@gmail.com ONLY), and Top Banner rules", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bossAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: "davisikoba3@gmail.com",
    email_verified: true,
  }).firestore();
  const nonBossAdminDb = testEnv.authenticatedContext(BOB_UID, {
    email: "other.admin@gmail.com",
    email_verified: true,
  }).firestore();
  const now = new Date(Date.now() - 2000);

  // Promote Bob in /admins — Bob still CANNOT write ozara_config/app_update or pricing (only davisikoba3@gmail.com)
  await assertSucceeds(
    bossAdminDb.collection("admins").doc(BOB_UID).set({ uid: BOB_UID, grantedBy: ADMIN_UID, createdAt: now })
  );
  await assertFails(
    nonBossAdminDb.collection("ozara_config").doc("app_update").set({
      active: true,
      latestVersionCode: 99,
      latestVersion: "99.0",
      updateUrl: "https://drive.google.com/file/d/abc/view",
      updatedAt: now,
    })
  );
  await assertFails(
    aliceDb.collection("ozara_config").doc("pricing").set({ paymentEnabled: true, freeDays: 0 })
  );

  // Only davisikoba3@gmail.com writes ozara_config/pricing and ozara_config/app_update
  await assertSucceeds(
    bossAdminDb.collection("ozara_config").doc("pricing").set({
      paymentEnabled: false,
      freeDays: 30,
      priceUGXMonthly: 5000,
      whatsappNumber: "+256747943247",
      updatedAt: now,
    })
  );
  await assertSucceeds(
    bossAdminDb.collection("ozara_config").doc("app_update").set({
      active: true,
      latestVersionCode: 13,
      latestVersion: "13.0",
      updateUrl: "https://drive.google.com/file/d/12345/view",
      updateMessage: "Fixed banner",
      isForceUpdate: false,
      updatedAt: now,
    })
  );
  await assertSucceeds(aliceDb.collection("ozara_config").doc("app_update").get());

  // Top Banner Loop: admin writes, regular user cannot overwrite config, but can increment views/clicks
  await assertSucceeds(
    bossAdminDb.collection("ozara_ads").doc("top_banner_loop").set({
      enabled: true,
      autoPlay: true,
      slideDuration: 4000,
      showTo: "ALL",
      banners: [
        {
          id: "banner_nssf_1",
          imageUrl: "",
          title: "OZARA+ x NSSF",
          subtitle: "Save For Your Future",
          linkUrl: "",
          sponsorName: "NSSF",
          active: true,
          views: 0,
          clicks: 0,
        },
      ],
      updatedAt: now,
    })
  );
  await assertFails(
    aliceDb.collection("ozara_ads").doc("top_banner_loop").update({ enabled: false })
  );
  await assertSucceeds(
    aliceDb.collection("ozara_ads").doc("top_banner_loop").update({
      banners: [
        {
          id: "banner_nssf_1",
          imageUrl: "",
          title: "OZARA+ x NSSF",
          subtitle: "Save For Your Future",
          linkUrl: "",
          sponsorName: "NSSF",
          active: true,
          views: 1,
          clicks: 0,
        },
      ],
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("FCM Devices: owner writes & updates own token, cross-user denied, Boss Admin reads list", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const bossAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: "davisikoba3@gmail.com",
    email_verified: true,
  }).firestore();
  const now = new Date(Date.now() - 2000);

  await assertFails(unauthDb.collection("fcmDevices").doc(ALICE_UID).get());
  await assertSucceeds(
    aliceDb.collection("fcmDevices").doc(ALICE_UID).set({
      userId: ALICE_UID,
      username: "alice_otya",
      displayName: "Alice",
      email: "alice@example.com",
      fcmToken: "fcm_token_sample_alice_123",
      platform: "android",
      appVersion: "12.0",
      topics: ["ozara_all", "ozara_updates"],
      notificationsEnabled: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Update token preserves createdAt
  await assertSucceeds(
    aliceDb.collection("fcmDevices").doc(ALICE_UID).update({
      fcmToken: "fcm_token_sample_alice_456",
      topics: ["ozara_all", "ozara_updates", "ozara_country_UG"],
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cross-user get/list/write denied
  await assertFails(bobDb.collection("fcmDevices").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("fcmDevices").get());
  await assertFails(
    bobDb.collection("fcmDevices").doc(ALICE_UID).set({
      userId: ALICE_UID,
      fcmToken: "hijack",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Boss admin can list all synced FCM devices
  await assertSucceeds(bossAdminDb.collection("fcmDevices").get());
  await assertSucceeds(bossAdminDb.collection("fcmDevices").doc(ALICE_UID).get());
});

test("Trending videos uploads, engagement updates, and global stats counter succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const bossAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: "davisikoba3@gmail.com",
    email_verified: true,
  }).firestore();
  const now = new Date(Date.now() - 1000);

  await assertSucceeds(
    bossAdminDb.collection("ozara_trending_videos").doc("yt_abc_1").set({
      id: "yt_abc_1",
      youtubeUrl: "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
      youtubeVideoId: "dQw4w9WgXcQ",
      title: "OZARA Live Highlight",
      authorName: "OZARA",
      uploaderUid: ADMIN_UID,
      uploaderName: "Davis",
      viewsCount: 1,
      likesCount: 0,
      commentsCount: 0,
      sharesCount: 0,
      likedByUids: [],
      comments: [],
      rightsConfirmed: true,
      createdAtMs: Date.now(),
      createdAt: now,
    })
  );

  await assertFails(
    aliceDb.collection("ozara_trending_videos").doc("yt_abc_1").update({ title: "Hijacked" })
  );
  await assertSucceeds(
    bobDb.collection("ozara_trending_videos").doc("yt_abc_1").update({
      viewsCount: 2,
      likesCount: 1,
      likedByUids: [BOB_UID],
    })
  );
  await assertFails(aliceDb.collection("ozara_trending_videos").doc("yt_abc_1").delete());
  await assertSucceeds(bossAdminDb.collection("ozara_trending_videos").doc("yt_abc_1").delete());

  await assertSucceeds(
    aliceDb.collection("stats").doc("global").set({ totalUsers: 1, totalChats: 1, updatedAt: now })
  );
  await assertSucceeds(aliceDb.collection("stats").doc("global").get());
});

test("OZARA+ Shop products & linked seller stores CRUD and protection rules", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const bossAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: "davisikoba3@gmail.com",
    email_verified: true,
  }).firestore();
  const now = new Date(Date.now() - 1000);

  await assertSucceeds(
    aliceDb.collection("ozara_shop_stores").doc("alice_kicks").set({
      storeId: "alice_kicks",
      ownerUid: ALICE_UID,
      storeName: "Alice Kicks UG",
      location: "Ntinda, Kampala",
      primaryCategory: "Shoes",
      followersUids: [],
      createdAtMs: Date.now(),
    })
  );

  await assertSucceeds(
    aliceDb.collection("ozara_shop_products").doc("prod_1").set({
      id: "prod_1",
      title: "Running Sneakers",
      priceUgx: 95000,
      category: "Shoes",
      location: "Ntinda, Kampala",
      sellerUid: ALICE_UID,
      sellerStoreName: "Alice Kicks UG",
      sellerStoreId: "alice_kicks",
      freeDelivery: true,
      likesCount: 0,
      likedByUids: [],
      viewsCount: 1,
      active: true,
      createdAtMs: Date.now(),
      createdAt: now,
    })
  );

  // Bob can read and like product, or follow store, but cannot overwrite Alice's price/title or delete it
  await assertSucceeds(bobDb.collection("ozara_shop_products").get());
  await assertSucceeds(
    bobDb.collection("ozara_shop_products").doc("prod_1").update({
      likesCount: 1,
      likedByUids: [BOB_UID],
    })
  );
  await assertFails(
    bobDb.collection("ozara_shop_products").doc("prod_1").update({ priceUgx: 1000 })
  );
  await assertFails(bobDb.collection("ozara_shop_products").doc("prod_1").delete());

  // Owner or Boss Admin can delete
  await assertSucceeds(bossAdminDb.collection("ozara_shop_products").doc("prod_1").delete());
});

test("AccountManager users/directory fields, ozaraNumbers reservation, and admin ban/unban", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const bossAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: "davisikoba3@gmail.com",
    email_verified: true,
  }).firestore();
  const now = new Date(Date.now() - 2000);

  // AccountManager create payload for users/{uid} & directory/{uid}
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      userId: ALICE_UID,
      username: "alice_otya",
      displayName: "Alice",
      email: "alice@example.com",
      avatarUrl: "https://example.com/alice.jpg",
      bio: "Hello OZARA+",
      phoneNumber: "+256700000001",
      phoneVerified: true,
      ozaraNumber: "+256790123456",
      ozaraNumberFormatted: "+256 790 123 456",
      ozaraCountryCode: "UG",
      country: "Uganda",
      countryCode: "UG",
      language: "en",
      numberFindPrivacy: "EVERYONE",
      showNumberInGroups: true,
      showOnlineStatus: true,
      readReceipts: true,
      isProfileComplete: true,
      isOnline: true,
      isBanned: false,
      fcmTokens: ["tok_1"],
      lastSeen: now,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Self-banning or self-admin escalation fails
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Boss admin can ban and unban Alice
  await assertSucceeds(
    bossAdminDb.collection("users").doc(ALICE_UID).update({
      isBanned: true,
      bannedReason: "Spam",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertSucceeds(
    bossAdminDb.collection("users").doc(ALICE_UID).update({
      isBanned: false,
      bannedReason: "",
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Directory create & online presence update matching AccountManager
  await assertSucceeds(
    aliceDb.collection("directory").doc(ALICE_UID).set({
      uid: ALICE_UID,
      userId: ALICE_UID,
      username: "alice_otya",
      displayName: "Alice",
      avatarUrl: "https://example.com/alice.jpg",
      country: "Uganda",
      countryCode: "UG",
      ozaraNumber: "+256790123456",
      ozaraNumberFormatted: "+256 790 123 456",
      ozaraCountryCode: "UG",
      online: true,
      isOnline: true,
      lastSeenText: "Online",
      verifiedBlackStar: false,
      accountStatus: "ACTIVE",
      lastSeen: now,
      createdAt: now,
      updatedAt: now,
    })
  );

  // ozaraNumbers reservation: owner create succeeds once; overwrite/delete or impersonation fails
  await assertFails(
    bobDb.collection("ozaraNumbers").doc("+256790123457").set({
      uid: ALICE_UID,
      countryCode: "UG",
      createdAt: now,
    })
  );
  await assertSucceeds(
    aliceDb.collection("ozaraNumbers").doc("+256790123456").set({
      uid: ALICE_UID,
      countryCode: "UG",
      createdAt: now,
    })
  );
  await assertFails(
    bobDb.collection("ozaraNumbers").doc("+256790123456").set({
      uid: BOB_UID,
      countryCode: "UG",
      createdAt: now,
    })
  );
  await assertFails(aliceDb.collection("ozaraNumbers").doc("+256790123456").delete());
});

test("Chat memberProfiles, pollVotes, WebRTC calls/candidates isolation, and countryControl", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const bossAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: "davisikoba3@gmail.com",
    email_verified: true,
  }).firestore();
  const now = new Date(Date.now() - 2000);
  const chatId = `dm_${ALICE_UID}_${BOB_UID}`;

  await assertSucceeds(
    aliceDb.collection("chats").doc(chatId).set({
      chatType: "DIRECT",
      title: "Alice & Bob",
      ownerId: ALICE_UID,
      memberUids: [ALICE_UID, BOB_UID],
      adminUids: [ALICE_UID, BOB_UID],
      memberProfiles: {
        [ALICE_UID]: { name: "Alice", avatar: "" },
        [BOB_UID]: { name: "Bob", avatar: "" },
      },
      createdBy: ALICE_UID,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Member can update memberProfiles & lastMessagePreview
  await assertSucceeds(
    bobDb.collection("chats").doc(chatId).update({
      lastMessagePreview: "Poll: Lunch?",
      lastSenderId: BOB_UID,
      memberProfiles: {
        [ALICE_UID]: { name: "Alice", avatar: "" },
        [BOB_UID]: { name: "Bob B", avatar: "" },
      },
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Message with text & pollVotes
  await assertSucceeds(
    aliceDb.collection("chats").doc(chatId).collection("messages").doc("poll_1").set({
      chatId,
      senderId: ALICE_UID,
      senderName: "Alice",
      memberUids: [ALICE_UID, BOB_UID],
      messageType: "POLL",
      ciphertextB64: "Lunch?",
      text: "Lunch?",
      pollVotes: {},
      receivedByUids: [ALICE_UID],
      readByUids: [ALICE_UID],
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    bobDb.collection("chats").doc(chatId).collection("messages").doc("poll_1").update({
      pollVotes: { [BOB_UID]: 0 },
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // WebRTC call signaling & ICE candidates isolation
  const callId = "call_123";
  await assertSucceeds(
    aliceDb.collection("calls").doc(callId).set({
      callerId: ALICE_UID,
      callerName: "Alice",
      receiverId: BOB_UID,
      receiverName: "Bob",
      callType: "AUDIO",
      status: "RINGING",
      offerSdp: "v=0...",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(charlieDb.collection("calls").doc(callId).get());
  await assertSucceeds(
    bobDb.collection("calls").doc(callId).update({
      status: "CONNECTED",
      answerSdp: "v=0...",
      updatedAt: new Date(Date.now() - 300),
    })
  );
  await assertSucceeds(
    aliceDb.collection("calls").doc(callId).collection("candidates").doc("c1").set({
      senderId: ALICE_UID,
      sdpMid: "0",
      sdpMLineIndex: 0,
      candidate: "candidate:1 1 UDP 2122252543 127.0.0.1 50000 typ host",
      createdAt: now,
    })
  );
  await assertFails(
    charlieDb.collection("calls").doc(callId).collection("candidates").get()
  );
  await assertFails(
    charlieDb.collection("calls").doc(callId).collection("candidates").doc("c2").set({
      senderId: CHARLIE_UID,
      candidate: "bad",
      createdAt: now,
    })
  );
  await assertSucceeds(
    bobDb.collection("calls").doc(callId).collection("candidates").get()
  );

  // Country Cut-Off: non-admin write denied, admin write + signed-in read succeed
  await assertFails(
    aliceDb.collection("appConfig").doc("countryControl").set({
      modes: { UG: "BLOCK" },
      updatedAt: now,
    })
  );
  await assertSucceeds(
    bossAdminDb.collection("appConfig").doc("countryControl").set({
      modes: { UG: "ALLOW", KE: "READ_ONLY" },
      updatedAt: now,
    })
  );
  await assertSucceeds(aliceDb.collection("appConfig").doc("countryControl").get());
});




