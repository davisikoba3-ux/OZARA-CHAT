/**
 * OZARA+ Server Cloud Functions (FCM API V1 + Google Cloud Firestore Database)
 * Hosted against Google Cloud Firestore database: ai-studio-android-mobichat-3303b10b-b9f8-4011-840e-f459e15e9e78
 * Deploy: firebase deploy --only functions
 */
const { onDocumentCreated } = require("firebase-functions/v2/firestore");
const { onCall, HttpsError } = require("firebase-functions/v2/https");
const admin = require("firebase-admin");
const { getFirestore, FieldValue } = require("firebase-admin/firestore");
const crypto = require("crypto");

admin.initializeApp();
const GOOGLE_DATABASE_ID = "ai-studio-android-mobichat-3303b10b-b9f8-4011-840e-f459e15e9e78";
const db = getFirestore(GOOGLE_DATABASE_ID);

function mediaPreview(msg) {
  switch ((msg.type || msg.messageType || "TEXT").toUpperCase()) {
    case "IMAGE": return msg.text ? `Photo: ${msg.text}` : "Photo";
    case "VIDEO": return msg.text ? `Video: ${msg.text}` : "Video";
    case "AUDIO": return "Voice message";
    case "FILE": return msg.text ? `File: ${msg.text}` : "Document";
    case "POLL": return msg.text ? `Poll: ${msg.text}` : "Poll";
    case "LOCATION": return "Location";
    default: return (msg.text || msg.ciphertextB64 || "").toString().slice(0, 140);
  }
}

async function sendDataOnlyToTokens(uid, dataPayload) {
  const userDoc = await db.collection("users").doc(uid).get();
  const user = userDoc.exists ? (userDoc.data() || {}) : {};
  if (user.isBanned) return;

  let tokens = Array.isArray(user.fcmTokens) ? user.fcmTokens.filter(Boolean) : [];
  if (!tokens.length) {
    const devDoc = await db.collection("fcmDevices").doc(uid).get();
    const dev = devDoc.exists ? (devDoc.data() || {}) : {};
    const singleToken = dev.fcmToken || dev.token;
    if (singleToken) tokens = [singleToken];
  }
  if (!tokens.length) return;

  const res = await admin.messaging().sendEachForMulticast({
    tokens,
    data: dataPayload,
    android: { priority: "high", ttl: 86400 * 1000 },
  });

  const invalid = [];
  res.responses.forEach((r, idx) => {
    const code = r.error && r.error.code;
    if (code === "messaging/registration-token-not-registered" || code === "messaging/invalid-registration-token") {
      invalid.push(tokens[idx]);
    }
  });
  if (invalid.length && userDoc.exists) {
    await db.collection("users").doc(uid).update({
      fcmTokens: FieldValue.arrayRemove(...invalid),
    });
  }
}

exports.onChatMessageCreated = onDocumentCreated(
  {
    document: "chats/{chatId}/messages/{msgId}",
    database: GOOGLE_DATABASE_ID,
  },
  async (event) => {
    if (!event.data) return;
    const msg = event.data.data() || {};
    const chatId = event.params.chatId;
    const chatSnap = await db.collection("chats").doc(chatId).get();
    if (!chatSnap.exists) return;
    const chat = chatSnap.data() || {};
    const members = Array.isArray(chat.memberUids)
      ? chat.memberUids
      : (Array.isArray(chat.members) ? chat.members : []);
    const muted = Array.isArray(chat.mutedBy) ? chat.mutedBy : [];
    const senderId = msg.senderId || "";
    const isGroup = chat.chatType === "GROUP" || chat.type === "group" || chat.kind === "GROUP" || chat.kind === "CHANNEL";

    for (const uid of members) {
      if (!uid || uid === senderId || muted.includes(uid)) continue;
      await sendDataOnlyToTokens(uid, {
        type: "message",
        chatId,
        isGroup: isGroup ? "true" : "false",
        groupTitle: isGroup ? (chat.title || chat.name || "Group") : "",
        senderName: msg.senderName || "OZARA+",
        body: mediaPreview(msg),
        msgId: event.params.msgId,
      });
    }
  }
);

exports.onCallCreated = onDocumentCreated(
  {
    document: "calls/{callId}",
    database: GOOGLE_DATABASE_ID,
  },
  async (event) => {
    if (!event.data) return;
    const call = event.data.data() || {};
    const receiverId = call.receiverId || "";
    if (!receiverId || receiverId === call.callerId) return;
    const rawType = (call.callType || call.type || "VOICE").toString().toUpperCase();
    await sendDataOnlyToTokens(receiverId, {
      type: "call",
      callId: event.params.callId,
      callerId: call.callerId || "",
      peerUid: call.callerId || "",
      callerName: call.callerName || "OZARA+",
      peerName: call.callerName || "OZARA+",
      callType: rawType === "VIDEO" ? "VIDEO" : "VOICE",
    });
  }
);

exports.onAnnouncementCreated = onDocumentCreated(
  {
    document: "announcements/{annId}",
    database: GOOGLE_DATABASE_ID,
  },
  async (event) => {
    if (!event.data) return;
    const ann = event.data.data() || {};
    if (ann.active === false) return;
    const topic = String(ann.fcmTopic || "announcements").trim() || "announcements";
    const title = String(ann.title || "OZARA+ Official");
    const body = String(ann.body || "").slice(0, 240);
    if (!body) return;
    await admin.messaging().send({
      topic,
      data: {
        type: "announcement",
        annId: event.params.annId,
        title,
        body,
        targetCountry: String(ann.targetCountry || "ALL"),
      },
      android: { priority: "high", ttl: 86400 * 1000 },
    });
  }
);

const COUNTRY_CONFIGS = {
  UG: { dial: "+256", len: 9, first: [7], groups: [3, 3, 3], name: "Uganda" },
  KE: { dial: "+254", len: 9, first: [7, 1], groups: [3, 3, 3], name: "Kenya" },
  TZ: { dial: "+255", len: 9, first: [7, 6], groups: [3, 3, 3], name: "Tanzania" },
  RW: { dial: "+250", len: 9, first: [7], groups: [3, 3, 3], name: "Rwanda" },
  NG: { dial: "+234", len: 10, first: [7, 8, 9], groups: [3, 3, 4], name: "Nigeria" },
  ZA: { dial: "+27", len: 9, first: [6, 7, 8], groups: [2, 3, 4], name: "South Africa" },
  GH: { dial: "+233", len: 9, first: [2, 5], groups: [2, 3, 4], name: "Ghana" },
  US: { dial: "+1", len: 10, first: [2, 3, 4, 5, 6, 7, 8, 9], groups: [3, 3, 4], name: "United States" },
  GB: { dial: "+44", len: 10, first: [7], groups: [4, 6], name: "United Kingdom" },
  IN: { dial: "+91", len: 10, first: [7, 8, 9], groups: [5, 5], name: "India" },
  AE: { dial: "+971", len: 9, first: [5], groups: [2, 3, 4], name: "United Arab Emirates" },
};

function formatNational(dial, national, groups) {
  const parts = [dial];
  let cursor = 0;
  for (const g of groups) {
    if (cursor >= national.length) break;
    parts.push(national.slice(cursor, cursor + g));
    cursor += g;
  }
  if (cursor < national.length) parts.push(national.slice(cursor));
  return parts.join(" ");
}

exports.assignOzaraNumber = onCall(async (request) => {
  if (!request.auth || !request.auth.uid) {
    throw new HttpsError("unauthenticated", "Sign in required");
  }
  const uid = request.auth.uid;
  const code = String((request.data && request.data.countryCode) || "UG").toUpperCase();
  const cfg = COUNTRY_CONFIGS[code] || COUNTRY_CONFIGS.UG;

  const userRef = db.collection("users").doc(uid);
  return await db.runTransaction(async (tx) => {
    const existing = await tx.get(userRef);
    if (existing.exists && existing.data().ozaraNumber) {
      const d = existing.data();
      return {
        ozaraNumber: d.ozaraNumber,
        ozaraNumberFormatted: d.ozaraNumberFormatted,
        ozaraCountryCode: d.ozaraCountryCode,
        countryCode: d.countryCode,
      };
    }

    for (let attempt = 0; attempt < 25; attempt++) {
      const first = cfg.first[crypto.randomInt(cfg.first.length)];
      let national = String(first);
      for (let i = 1; i < cfg.len; i++) {
        national += String(crypto.randomInt(10));
      }
      const raw = `${cfg.dial}${national}`;
      const numRef = db.collection("ozaraNumbers").doc(raw);
      const numSnap = await tx.get(numRef);
      if (!numSnap.exists) {
        const formatted = formatNational(cfg.dial, national, cfg.groups);
        const now = FieldValue.serverTimestamp();
        tx.set(numRef, { uid, countryCode: code, createdAt: now });
        tx.set(
          userRef,
          {
            ozaraNumber: raw,
            ozaraNumberFormatted: formatted,
            ozaraCountryCode: cfg.dial,
            country: cfg.name,
            countryCode: code,
            updatedAt: now,
          },
          { merge: true }
        );
        return {
          ozaraNumber: raw,
          ozaraNumberFormatted: formatted,
          ozaraCountryCode: cfg.dial,
          countryCode: code,
        };
      }
    }
    throw new HttpsError("resource-exhausted", "Could not allocate unique OZARA+ number");
  });
});
