package com.ozara.plus.firebase

import android.content.Context
import android.content.Intent
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.ozara.plus.activities.CallActivity
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.database.ChatMessageEntity
import com.ozara.plus.database.ChatThreadEntity
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.database.StatusEntity
import com.ozara.plus.notifications.OzaraNotificationManager
import com.ozara.plus.utils.OzaraAppState
import com.ozara.plus.utils.OzaraNumberManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections

internal object NotificationDedupStore {
    private const val MAX_IDS_PER_BUCKET = 250

    private fun prefsName(uid: String): String = "ozara_notif_seen_v1_${uid.take(28)}"

    @Synchronized
    fun markIfNew(context: Context, uid: String, bucket: String, id: String): Boolean {
        if (uid.isBlank() || id.isBlank()) return false
        val prefs = context.applicationContext.getSharedPreferences(prefsName(uid), Context.MODE_PRIVATE)
        val list = readList(prefs.getString(bucket, null))
        if (id in list) return false
        list.add(id)
        while (list.size > MAX_IDS_PER_BUCKET) {
            list.removeAt(0)
        }
        prefs.edit().putString(bucket, JSONArray(list).toString()).apply()
        return true
    }

    @Synchronized
    fun markAllSeen(context: Context, uid: String, bucket: String, ids: Collection<String>) {
        if (uid.isBlank() || ids.isEmpty()) return
        val prefs = context.applicationContext.getSharedPreferences(prefsName(uid), Context.MODE_PRIVATE)
        val list = readList(prefs.getString(bucket, null))
        var changed = false
        for (id in ids) {
            if (id.isNotBlank() && id !in list) {
                list.add(id)
                changed = true
            }
        }
        if (!changed) return
        while (list.size > MAX_IDS_PER_BUCKET) {
            list.removeAt(0)
        }
        prefs.edit().putString(bucket, JSONArray(list).toString()).apply()
    }

    private fun readList(raw: String?): MutableList<String> {
        if (raw.isNullOrBlank()) return mutableListOf()
        return runCatching {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { idx -> arr.optString(idx) }.filter { it.isNotBlank() }.toMutableList()
        }.getOrDefault(mutableListOf())
    }
}

object OzaraFirestoreSync {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var activeUid: String = ""
    private var startedAtMs: Long = 0L
    private var chatsReg: ListenerRegistration? = null
    private var statusesReg: ListenerRegistration? = null
    private var callsReg: ListenerRegistration? = null
    private var tvCatalogReg: ListenerRegistration? = null
    private var countryControlReg: ListenerRegistration? = null
    private var liveBroadcastsReg: ListenerRegistration? = null
    private var announcementsReg: ListenerRegistration? = null
    private var messagesReg: ListenerRegistration? = null
    private var activeMessagesChatId: String = ""
    private val seenCallIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val seenStatusNotifIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val seenLiveNotifIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val seenAnnouncementNotifIds = Collections.synchronizedSet(mutableSetOf<String>())
    @Volatile
    private var statusesBaselineDone = false
    @Volatile
    private var liveBaselineDone = false
    @Volatile
    private var announcementsBaselineDone = false

    @Synchronized
    fun start(context: Context) {
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        if (uid.isBlank()) {
            stopAll()
            return
        }
        if (activeUid == uid && chatsReg != null && statusesReg != null && callsReg != null) {
            return
        }
        stopAll()
        activeUid = uid
        startedAtMs = System.currentTimeMillis()

        val appCtx = context.applicationContext
        val fs = OzaraFirebase.firestore(appCtx)

        chatsReg = fs.collection("chats")
            .whereArrayContains("memberUids", uid)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    OzaraFirebase.handleFirestoreError(err, OperationType.LIST, "chats")
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener
                scope.launch {
                    syncChatsSnapshot(appCtx, uid, snap.documents)
                }
            }

        statusesReg = fs.collection("statuses")
            .whereEqualTo("active", true)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    OzaraFirebase.handleFirestoreError(err, OperationType.LIST, "statuses")
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener
                val addedIds = snap.documentChanges
                    .filter { it.type == DocumentChange.Type.ADDED }
                    .map { it.document.id }
                    .toSet()
                val fromCache = snap.metadata.isFromCache
                scope.launch {
                    syncStatusesSnapshot(appCtx, uid, snap.documents, addedIds, fromCache)
                }
            }

        callsReg = fs.collection("calls")
            .whereEqualTo("receiverId", uid)
            .whereEqualTo("status", "RINGING")
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    OzaraFirebase.handleFirestoreError(err, OperationType.LIST, "calls")
                    return@addSnapshotListener
                }
                if (snap == null || snap.metadata.isFromCache) return@addSnapshotListener
                val now = System.currentTimeMillis()
                for (change in snap.documentChanges) {
                    if (change.type != DocumentChange.Type.ADDED && change.type != DocumentChange.Type.MODIFIED) continue
                    val doc = change.document
                    val callId = doc.id
                    val createdMs = doc.getTimestamp("createdAt")?.toDate()?.time
                        ?: doc.getTimestamp("updatedAt")?.toDate()?.time
                        ?: now
                    if (now - createdMs > 2L * 60L * 1000L) {
                        NotificationDedupStore.markAllSeen(appCtx, uid, "call", listOf(callId))
                        continue
                    }
                    if (!seenCallIds.add(callId)) continue
                    if (!NotificationDedupStore.markIfNew(appCtx, uid, "call", callId)) continue
                    val callerId = doc.getString("callerId").orEmpty()
                    val callerName = doc.getString("callerName").orEmpty().ifBlank { "OZARA+ Caller" }
                    val callType = doc.getString("callType").orEmpty().ifBlank { "VOICE" }
                    OzaraNotificationManager.showIncomingCallNotification(
                        context = appCtx,
                        peerUid = callerId,
                        peerName = callerName,
                        callType = callType,
                        callId = callId
                    )
                    if (OzaraAppState.isAppForeground && !OzaraAppState.isCallActive) {
                        val callIntent = Intent(appCtx, CallActivity::class.java).apply {
                            putExtra(CallActivity.EXTRA_CALL_ID, callId)
                            putExtra(CallActivity.EXTRA_IS_INCOMING, true)
                            putExtra(CallActivity.EXTRA_PEER_UID, callerId)
                            putExtra(CallActivity.EXTRA_PEER_NAME, callerName)
                            putExtra(CallActivity.EXTRA_CALL_TYPE, callType)
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        }
                        runCatching { appCtx.startActivity(callIntent) }
                    }
                }
            }

        tvCatalogReg = fs.collection("appConfig")
            .document("tvCatalog")
            .addSnapshotListener { snap, err ->
                if (err != null || snap == null || !snap.exists()) return@addSnapshotListener
                scope.launch {
                    runCatching {
                        com.example.data.LiveTvCatalog.applyCloudCatalogMap(snap.data.orEmpty())
                        com.example.data.LiveTvCatalog.persistLocal(appCtx)
                    }
                }
            }

        countryControlReg = fs.collection("appConfig")
            .document("countryControl")
            .addSnapshotListener { snap, err ->
                if (err != null || snap == null || !snap.exists()) return@addSnapshotListener
                scope.launch {
                    val iso = appCtx.getSharedPreferences("ozara_v5_account_prefs", Context.MODE_PRIVATE)
                        .getString("country_code", "UG").orEmpty().ifBlank { "UG" }
                    runCatching { OzaraCountryControl.refreshForCountry(appCtx, iso) }
                }
            }

        liveBroadcastsReg = fs.collection("liveBroadcasts")
            .whereEqualTo("status", "LIVE")
            .addSnapshotListener { snap, err ->
                if (err != null || snap == null) return@addSnapshotListener
                val fromCache = snap.metadata.isFromCache
                if (!liveBaselineDone || fromCache) {
                    val allIds = snap.documents.map { it.id }
                    seenLiveNotifIds.addAll(allIds)
                    NotificationDedupStore.markAllSeen(appCtx, uid, "live", allIds)
                    if (!fromCache) {
                        liveBaselineDone = true
                    }
                    return@addSnapshotListener
                }
                val now = System.currentTimeMillis()
                for (change in snap.documentChanges) {
                    if (change.type != DocumentChange.Type.ADDED) continue
                    val doc = change.document
                    val roomId = doc.id
                    if (!seenLiveNotifIds.add(roomId)) continue
                    if (!NotificationDedupStore.markIfNew(appCtx, uid, "live", roomId)) continue
                    val hostId = doc.getString("hostId").orEmpty()
                    if (hostId == uid) continue
                    val createdMs = doc.getTimestamp("createdAt")?.toDate()?.time ?: now
                    if (now - createdMs > 5L * 60L * 1000L) continue
                    val hostName = doc.getString("hostName").orEmpty().ifBlank { "Member" }
                    val title = doc.getString("title").orEmpty().ifBlank { "Live Stream" }
                    OzaraNotificationManager.showLiveStreamNotification(appCtx, roomId, hostName, title)
                }
            }

        announcementsReg = fs.collection("announcements")
            .whereEqualTo("active", true)
            .addSnapshotListener { snap, err ->
                if (err != null || snap == null) return@addSnapshotListener
                val fromCache = snap.metadata.isFromCache
                if (!announcementsBaselineDone || fromCache) {
                    val allIds = snap.documents.map { it.id }
                    seenAnnouncementNotifIds.addAll(allIds)
                    NotificationDedupStore.markAllSeen(appCtx, uid, "announcement", allIds)
                    if (!fromCache) {
                        announcementsBaselineDone = true
                    }
                    return@addSnapshotListener
                }
                val now = System.currentTimeMillis()
                for (change in snap.documentChanges) {
                    if (change.type != DocumentChange.Type.ADDED) continue
                    val doc = change.document
                    val annId = doc.id
                    if (!seenAnnouncementNotifIds.add(annId)) continue
                    if (!NotificationDedupStore.markIfNew(appCtx, uid, "announcement", annId)) continue
                    val createdMs = doc.getTimestamp("createdAt")?.toDate()?.time ?: now
                    if (now - createdMs > 24L * 3600L * 1000L) continue
                    val title = doc.getString("title").orEmpty().ifBlank { "OZARA+ Update" }
                    val body = doc.getString("message").orEmpty()
                        .ifBlank { doc.getString("body").orEmpty() }
                        .ifBlank { "New announcement available" }
                    OzaraNotificationManager.showUpdateNotification(appCtx, title, body)
                }
            }
    }

    suspend fun refreshTvCatalog(context: Context) {
        val appCtx = context.applicationContext
        val snap = runCatching {
            OzaraFirebase.firestore(appCtx).collection("appConfig").document("tvCatalog").get().await()
        }.getOrNull() ?: return
        if (snap.exists()) {
            com.example.data.LiveTvCatalog.applyCloudCatalogMap(snap.data.orEmpty())
            com.example.data.LiveTvCatalog.persistLocal(appCtx)
        }
    }

    @Synchronized
    fun listenChatMessages(context: Context, chatId: String) {
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        if (uid.isBlank() || chatId.isBlank()) return
        if (activeMessagesChatId == chatId && messagesReg != null) return

        messagesReg?.remove()
        messagesReg = null
        activeMessagesChatId = chatId

        val appCtx = context.applicationContext
        val fs = OzaraFirebase.firestore(appCtx)
        messagesReg = fs.collection("chats")
            .document(chatId)
            .collection("messages")
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    OzaraFirebase.handleFirestoreError(err, OperationType.LIST, "chats/$chatId/messages")
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener
                scope.launch {
                    syncMessagesSnapshot(appCtx, chatId, uid, snap.documents)
                }
            }
    }

    @Synchronized
    fun stopChatMessages(chatId: String) {
        if (activeMessagesChatId == chatId) {
            messagesReg?.remove()
            messagesReg = null
            activeMessagesChatId = ""
        }
    }

    @Synchronized
    fun stopAll() {
        chatsReg?.remove()
        statusesReg?.remove()
        callsReg?.remove()
        tvCatalogReg?.remove()
        countryControlReg?.remove()
        liveBroadcastsReg?.remove()
        announcementsReg?.remove()
        messagesReg?.remove()
        chatsReg = null
        statusesReg = null
        callsReg = null
        tvCatalogReg = null
        countryControlReg = null
        liveBroadcastsReg = null
        announcementsReg = null
        messagesReg = null
        activeMessagesChatId = ""
        activeUid = ""
        seenCallIds.clear()
        seenStatusNotifIds.clear()
        seenLiveNotifIds.clear()
        seenAnnouncementNotifIds.clear()
        statusesBaselineDone = false
        liveBaselineDone = false
        announcementsBaselineDone = false
    }

    private suspend fun syncChatsSnapshot(
        context: Context,
        myUid: String,
        docs: List<DocumentSnapshot>
    ) {
        val db = OzaraDatabase.getInstance(context)
        val chatDao = db.chatDao()
        val dirDao = db.directoryDao()
        val fs = OzaraFirebase.firestore(context)

        for (doc in docs) {
            val chatId = doc.id
            if (chatId.startsWith("chat_sarah") || chatId.startsWith("chat_brian") ||
                chatId.startsWith("chat_grace") || chatId.startsWith("chat_emma") ||
                chatId.startsWith("chat_davis")
            ) {
                continue
            }
            val local = chatDao.getThread(chatId)
            val chatType = doc.getString("chatType").orEmpty().ifBlank { "DIRECT" }
            val kind = doc.getString("kind").orEmpty().ifBlank { chatType }
            val memberUids = (doc.get("memberUids") as? List<*>)
                ?.mapNotNull { it?.toString() }
                .orEmpty()
            val isGroup = kind == "GROUP" || kind == "COMMUNITY" || chatType == "GROUP"
            val isChannel = kind == "CHANNEL"
            val isCommunity = kind == "COMMUNITY"
            val isDirect = !isGroup && !isChannel
            if (isDirect && memberUids.any { com.ozara.plus.utils.OzaraRepository.isSyntheticFakeUid(it) }) {
                continue
            }

            val updatedAtMs = doc.getTimestamp("updatedAt")?.toDate()?.time
                ?: doc.getTimestamp("createdAt")?.toDate()?.time
                ?: local?.lastMessageTimeMs
                ?: System.currentTimeMillis()
            val rawPreview = doc.getString("lastMessagePreview").orEmpty()
            val lastSenderId = doc.getString("lastSenderId").orEmpty()
            val displayPreview = when {
                rawPreview.isBlank() -> local?.lastMessage.orEmpty()
                lastSenderId == myUid -> "You: $rawPreview"
                else -> rawPreview
            }

            var peerUid = local?.peerUid.orEmpty()
            var peerName = doc.getString("title").orEmpty().ifBlank { local?.peerName ?: "Chat" }
            var peerHandle = local?.peerHandle.orEmpty()
            var peerNumber = local?.peerOzaraNumber.orEmpty()
            var peerAvatar = local?.peerAvatarUrl.orEmpty()
            var isOnline = local?.isOnline ?: false
            var lastSeenText = local?.lastSeenText.orEmpty()
            var isPeerVerified = doc.getBoolean("verified") ?: (local?.isPeerVerified ?: false)
            val isThreadSuspended = doc.getBoolean("isSuspended") ?: false
            val isThreadBlocked = doc.getBoolean("blocked") ?: (local?.isBlocked ?: false)
            val suspendedReason = doc.getString("suspendedReason").orEmpty()

            if (isDirect) {
                val otherUid = memberUids.firstOrNull { it != myUid }.orEmpty().ifBlank { peerUid }
                peerUid = otherUid
                val profilesMap = doc.get("memberProfiles") as? Map<*, *>
                val peerProfile = profilesMap?.get(otherUid) as? Map<*, *>
                if (peerProfile != null) {
                    val pName = peerProfile["name"]?.toString().orEmpty()
                    val pUser = peerProfile["username"]?.toString().orEmpty()
                    val pAvatar = peerProfile["avatarUrl"]?.toString().orEmpty()
                    val pNum = peerProfile["ozaraNumber"]?.toString().orEmpty()
                    if (pName.isNotBlank()) peerName = pName
                    if (pUser.isNotBlank()) peerHandle = "@$pUser"
                    if (pAvatar.isNotBlank()) peerAvatar = pAvatar
                    if (pNum.isNotBlank()) peerNumber = pNum
                }
                if (otherUid.isNotBlank()) {
                    val dirEntry = dirDao.findByUid(otherUid)
                    if (dirEntry != null) {
                        peerName = dirEntry.displayName
                        peerHandle = "@${dirEntry.username}"
                        peerAvatar = dirEntry.avatarUrl
                        peerNumber = dirEntry.ozaraNumberFormatted
                        isOnline = dirEntry.isOnline
                        lastSeenText = dirEntry.lastSeenText
                        isPeerVerified = dirEntry.isVerified
                    } else if (peerName == "Chat" || peerName.isBlank()) {
                        runCatching {
                            val dirSnap = fs.collection("directory").document(otherUid).get().await()
                            if (dirSnap.exists()) {
                                peerName = dirSnap.getString("displayName").orEmpty().ifBlank { peerName }
                                val u = dirSnap.getString("username").orEmpty()
                                if (u.isNotBlank()) peerHandle = "@$u"
                                peerAvatar = dirSnap.getString("avatarUrl").orEmpty().ifBlank { peerAvatar }
                                val num = dirSnap.getString("ozaraNumber").orEmpty()
                                peerNumber = dirSnap.getString("ozaraNumberFormatted").orEmpty()
                                    .ifBlank { if (num.isNotBlank()) OzaraNumberManager.formatNumber(num) else peerNumber }
                                isOnline = dirSnap.getBoolean("online") ?: dirSnap.getBoolean("isOnline") ?: false
                                lastSeenText = dirSnap.getString("lastSeenText").orEmpty()
                                isPeerVerified = dirSnap.getBoolean("verifiedBlackStar") == true
                            }
                        }
                    }
                }
            } else {
                peerUid = "group_$chatId"
                val handleSlug = AccountManager.autoGenerateUsername(peerName)
                val count = memberUids.size.coerceAtLeast(1)
                peerHandle = if (isChannel) "@$handleSlug" else "Group • $count members"
                lastSeenText = if (isChannel) "$count subscribers" else "$count members"
            }

            val isNewRemoteMsg = rawPreview.isNotBlank() &&
                lastSenderId.isNotBlank() &&
                lastSenderId != myUid &&
                updatedAtMs > (local?.lastMessageTimeMs ?: 0L)

            val unreadCount = when {
                OzaraAppState.isViewingSameChat(chatId) -> 0
                isNewRemoteMsg -> (local?.unreadCount ?: 0) + 1
                else -> local?.unreadCount ?: 0
            }

            val entity = ChatThreadEntity(
                chatId = chatId,
                peerUid = peerUid,
                peerName = peerName,
                peerHandle = peerHandle,
                peerOzaraNumber = peerNumber,
                peerAvatarUrl = peerAvatar,
                lastMessage = displayPreview.ifBlank { "No messages yet" },
                lastMessageTimeMs = updatedAtMs,
                unreadCount = unreadCount,
                isOnline = isOnline,
                isTyping = local?.isTyping ?: false,
                isGroup = isGroup && !isChannel,
                isChannel = isChannel,
                isBot = false,
                isCommunity = isCommunity,
                isUniversal = false,
                isArchived = local?.isArchived ?: false,
                isSavedMessages = local?.isSavedMessages ?: false,
                isSecretChat = kind == "SECRET" || (local?.isSecretChat ?: false),
                isPinned = local?.isPinned ?: false,
                isMuted = local?.isMuted ?: false,
                isBlocked = isThreadBlocked,
                chatFolder = when {
                    isChannel -> "CHANNELS"
                    isGroup -> "GROUPS"
                    else -> "PERSONAL"
                },
                memberCount = memberUids.size.coerceAtLeast(1),
                draftText = local?.draftText.orEmpty(),
                pinnedMessageText = if (doc.contains("pinnedMessageText")) {
                    doc.getString("pinnedMessageText").orEmpty()
                } else {
                    local?.pinnedMessageText.orEmpty()
                },
                disappearingSeconds = doc.getLong("disappearingSec")?.toInt()
                    ?: local?.disappearingSeconds
                    ?: 0,
                lastSeenText = lastSeenText,
                isPeerVerified = isPeerVerified,
                isSuspended = isThreadSuspended,
                suspendedReason = suspendedReason
            )
            chatDao.upsertThread(entity)

            if (isNewRemoteMsg && updatedAtMs > startedAtMs && local?.isMuted != true) {
                OzaraNotificationManager.showMessageNotification(
                    context = context,
                    chatId = chatId,
                    senderName = peerName,
                    messageText = rawPreview,
                    unreadCount = unreadCount,
                    isGroup = isGroup || isChannel,
                    groupTitle = if (isGroup || isChannel) peerName else null
                )
            }
        }
    }

    private suspend fun syncMessagesSnapshot(
        context: Context,
        chatId: String,
        myUid: String,
        docs: List<DocumentSnapshot>
    ) {
        val db = OzaraDatabase.getInstance(context)
        val chatDao = db.chatDao()
        val fs = OzaraFirebase.firestore(context)
        val readReceipts = AccountManager.getActiveAccount(context)?.readReceipts ?: true
        val viewingThisChat = OzaraAppState.isViewingSameChat(chatId)
        val autoClearRelay = com.ozara.plus.utils.LocalMessageStorePrefs.isAutoClearDeliveredRelayEnabled(context)
        val isDirectRelayChat = chatId.startsWith("dm_")

        for (doc in docs) {
            val msgId = doc.id
            if (com.ozara.plus.utils.LocalMessageStorePrefs.isDeletedForMe(context, msgId)) {
                chatDao.deleteMessageById(msgId)
                continue
            }
            val existing = chatDao.getMessageById(msgId)
            val senderId = doc.getString("senderId").orEmpty()
            val senderName = doc.getString("senderName").orEmpty().ifBlank { "Member" }
            val text = doc.getString("text").orEmpty()
                .ifBlank { doc.getString("ciphertextB64").orEmpty() }
            val msgType = doc.getString("messageType").orEmpty().ifBlank { "TEXT" }
            val mediaUrl = doc.getString("mediaUrl").orEmpty()
            val remoteExtraJson = doc.getString("extraJson").orEmpty()
            val mergedExtraJson = mergePollVotesIntoExtraJson(remoteExtraJson, doc.get("pollVotes") as? Map<*, *>, myUid)
            val createdAtMs = doc.getLong("createdAtMs")
                ?: doc.getTimestamp("createdAt")?.toDate()?.time
                ?: existing?.createdAtMs
                ?: System.currentTimeMillis()
            val receivedBy = (doc.get("receivedByUids") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
            val readBy = (doc.get("readByUids") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()

            val computedState = if (senderId == myUid) {
                when {
                    readBy.any { it != myUid } -> "READ"
                    receivedBy.any { it != myUid } -> "DELIVERED"
                    else -> doc.getString("deliveryState").orEmpty().ifBlank { "SENT_SINGLE" }
                }
            } else {
                if (viewingThisChat && readReceipts) "READ" else "DELIVERED"
            }

            // Acknowledge real delivery / read receipts on peer messages in Firestore
            if (senderId.isNotBlank() && senderId != myUid) {
                val needDelivered = myUid !in receivedBy
                val needRead = viewingThisChat && readReceipts && (myUid !in readBy)
                if (needDelivered || needRead) {
                    val updates = hashMapOf<String, Any>(
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (needDelivered) updates["receivedByUids"] = FieldValue.arrayUnion(myUid)
                    if (needRead) {
                        updates["readByUids"] = FieldValue.arrayUnion(myUid)
                        updates["deliveryState"] = "READ"
                    } else if (doc.getString("deliveryState") == "SENT_SINGLE") {
                        updates["deliveryState"] = "DELIVERED"
                    }
                    runCatching {
                        fs.collection("chats").document(chatId)
                            .collection("messages").document(msgId)
                            .update(updates)
                            .await()
                    }
                }
            }

            val isDeletedRemote = doc.getBoolean("isDeleted") ?: existing?.isDeleted ?: false
            val existingLocalFile = existing?.mediaLocalPath.orEmpty()
                .takeIf { it.startsWith("/") && java.io.File(it).exists() }
            val resolvedText = if (isDeletedRemote) "This message was deleted" else text
            val resolvedMedia = when {
                isDeletedRemote -> ""
                !existingLocalFile.isNullOrBlank() -> existingLocalFile
                mediaUrl.isNotBlank() -> mediaUrl
                else -> existing?.mediaLocalPath.orEmpty()
            }
            val resolvedExtra = if (isDeletedRemote) "" else mergedExtraJson.ifBlank { existing?.extraJson.orEmpty() }
            val resolvedReaction = if (doc.contains("reactionEmoji")) {
                doc.getString("reactionEmoji").orEmpty()
            } else {
                existing?.reactionEmoji.orEmpty()
            }
            val resolvedReactionCount = if (doc.contains("reactionCount")) {
                doc.getLong("reactionCount")?.toInt() ?: 0
            } else {
                existing?.reactionCount ?: 0
            }
            val entity = ChatMessageEntity(
                id = msgId,
                chatId = chatId,
                senderId = senderId,
                senderName = senderName,
                text = resolvedText,
                messageType = msgType,
                mediaLocalPath = resolvedMedia,
                extraJson = resolvedExtra,
                replyToId = doc.getString("replyToId").orEmpty(),
                replyToSender = doc.getString("replyToSender").orEmpty(),
                replyToPreview = doc.getString("replyToPreview").orEmpty(),
                isForwarded = doc.getBoolean("isForwarded") ?: false,
                isEdited = doc.getBoolean("isEdited") ?: existing?.isEdited ?: false,
                isDeleted = isDeletedRemote,
                isStarred = existing?.isStarred ?: false,
                reactionEmoji = resolvedReaction,
                reactionCount = resolvedReactionCount,
                viewCount = doc.getLong("viewCount")?.toInt() ?: existing?.viewCount ?: 1,
                scheduledAtMs = existing?.scheduledAtMs ?: 0L,
                expiresAtMs = doc.getLong("disappearAtMs") ?: existing?.expiresAtMs ?: 0L,
                pendingSync = false,
                deliveryState = computedState,
                createdAtMs = createdAtMs
            )
            chatDao.insertMessage(entity)

            // WhatsApp-style optional cloud relay cleanup once 1:1 message has been stored & read by peer
            if (autoClearRelay && isDirectRelayChat && senderId == myUid && computedState == "READ" && !isDeletedRemote) {
                runCatching { doc.reference.delete().await() }
            }
        }
    }

    private fun mergePollVotesIntoExtraJson(
        rawExtraJson: String,
        pollVotes: Map<*, *>?,
        myUid: String
    ): String {
        if (rawExtraJson.isBlank() || pollVotes == null) return rawExtraJson
        return runCatching {
            val obj = JSONObject(rawExtraJson)
            val options = obj.optJSONArray("options") ?: return rawExtraJson
            val counts = IntArray(options.length())
            var myChoice = -1
            pollVotes.forEach { (voter, idxAny) ->
                val idx = (idxAny as? Number)?.toInt() ?: -1
                if (idx in counts.indices) {
                    counts[idx]++
                    if (voter?.toString() == myUid) myChoice = idx
                }
            }
            for (i in 0 until options.length()) {
                options.optJSONObject(i)?.put("votes", counts[i])
            }
            if (myChoice >= 0) obj.put("votedIndex", myChoice)
            obj.toString()
        }.getOrDefault(rawExtraJson)
    }

    private suspend fun syncStatusesSnapshot(
        context: Context,
        myUid: String,
        docs: List<DocumentSnapshot>,
        addedIds: Set<String>,
        fromCache: Boolean
    ) {
        val statusDao = OzaraDatabase.getInstance(context).statusDao()
        val now = System.currentTimeMillis()
        val activeRemoteIds = mutableSetOf<String>()
        val baselineReady = statusesBaselineDone && !fromCache

        if (!baselineReady) {
            val ids = docs.map { it.id }
            seenStatusNotifIds.addAll(ids)
            NotificationDedupStore.markAllSeen(context, myUid, "status", ids)
        }

        for (doc in docs) {
            val id = doc.id
            val expiresAtMs = doc.getTimestamp("expiresAt")?.toDate()?.time
                ?: (now + 24L * 3600L * 1000L)
            if (expiresAtMs <= now) continue
            activeRemoteIds.add(id)

            val existing = statusDao.getById(id)
            val viewerUids = (doc.get("viewerUids") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
            val likedByUids = (doc.get("likedByUids") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
            val mediaUrl = doc.getString("mediaUrl").orEmpty()
            val createdMs = doc.getTimestamp("createdAt")?.toDate()?.time
                ?: existing?.createdAtMs
                ?: now

            val entity = StatusEntity(
                id = id,
                userId = doc.getString("userId").orEmpty(),
                username = doc.getString("username").orEmpty().ifBlank { "Member" },
                userAvatarUrl = doc.getString("userAvatarUrl").orEmpty(),
                caption = doc.getString("caption").orEmpty(),
                mediaType = doc.getString("mediaType").orEmpty().ifBlank { "TEXT" },
                mediaLocalPath = mediaUrl.ifBlank { existing?.mediaLocalPath.orEmpty() },
                bgColorHex = doc.getString("bgColorHex").orEmpty().ifBlank { "#1565C0" },
                filterMode = existing?.filterMode ?: "NORMAL",
                overlayText = doc.getString("overlayText").orEmpty(),
                overlayColorHex = doc.getString("overlayColorHex").orEmpty().ifBlank { "#FFFFFF" },
                trimStartMs = existing?.trimStartMs ?: 0L,
                trimEndMs = existing?.trimEndMs ?: 60_000L,
                isMutedVideo = existing?.isMutedVideo ?: false,
                privacyMode = doc.getString("privacyMode").orEmpty().ifBlank { "MY_CONTACTS" },
                pendingSync = false,
                isViewed = (myUid in viewerUids) || (existing?.isViewed ?: false),
                isLiked = (myUid in likedByUids) || (existing?.isLiked ?: false),
                likesCount = (doc.getLong("likeCount")?.toInt() ?: likedByUids.size),
                viewsCount = viewerUids.size,
                isVerified = doc.getBoolean("isVerified") ?: (existing?.isVerified ?: false),
                songTitle = doc.getString("songTitle").orEmpty().ifBlank { existing?.songTitle.orEmpty() },
                songArtist = doc.getString("songArtist").orEmpty().ifBlank { existing?.songArtist.orEmpty() },
                songPreviewUrl = doc.getString("songPreviewUrl").orEmpty().ifBlank { existing?.songPreviewUrl.orEmpty() },
                songArtworkUrl = doc.getString("songArtworkUrl").orEmpty().ifBlank { existing?.songArtworkUrl.orEmpty() },
                songTrackId = doc.getString("songTrackId").orEmpty().ifBlank { existing?.songTrackId.orEmpty() },
                songStartMs = doc.getLong("songStartMs") ?: existing?.songStartMs ?: 0L,
                musicVolume = doc.getLong("musicVolume")?.toInt() ?: existing?.musicVolume ?: 80,
                videoVolume = doc.getLong("videoVolume")?.toInt() ?: existing?.videoVolume ?: 100,
                createdAtMs = createdMs,
                expiresAtMs = expiresAtMs
            )
            statusDao.upsert(entity)
            if (baselineReady &&
                id in addedIds &&
                entity.userId != myUid &&
                (now - createdMs <= 30L * 60L * 1000L) &&
                seenStatusNotifIds.add(id) &&
                NotificationDedupStore.markIfNew(context, myUid, "status", id)
            ) {
                val preview = entity.caption.ifBlank {
                    when (entity.mediaType) {
                        "VIDEO" -> "Shared a new video status"
                        "IMAGE" -> "Shared a new photo status"
                        else -> "Posted a new status update"
                    }
                }
                OzaraNotificationManager.showUpdateNotification(
                    context = context,
                    title = "New Status • ${entity.username}",
                    body = preview
                )
            }
        }
        if (!fromCache) {
            statusesBaselineDone = true
        }

        val currentLocal = statusDao.getAllActiveSync(now)
        for (local in currentLocal) {
            if (!local.pendingSync && local.id !in activeRemoteIds) {
                statusDao.deleteById(local.id)
            }
        }
    }
}
