package com.ozara.plus.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.net.Uri
import android.widget.Toast
import com.example.data.LiveTvCatalog
import com.example.data.TvCategory
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.SetOptions
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.database.CallLogEntity
import com.ozara.plus.database.ChatMessageEntity
import com.ozara.plus.database.ChatThreadEntity
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.database.OzaraDirectoryEntity
import com.ozara.plus.database.StatusEntity
import com.ozara.plus.database.StickerEntity
import com.ozara.plus.firebase.CountryAccessMode
import com.ozara.plus.firebase.OperationType
import com.ozara.plus.firebase.OzaraCountryControl
import com.ozara.plus.firebase.OzaraFirebase
import com.ozara.plus.models.OzaraFormatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

enum class TvFilterCategory(val title: String) {
    ALL("ALL"),
    NEWS("NEWS"),
    MUSIC("MUSIC"),
    SPORTS("SPORTS"),
    MOVIES("MOVIES"),
    RADIO("RADIO"),
    LIVE("LIVE")
}

data class TvChannelItem(
    val id: String,
    val name: String,
    val categoryTag: TvFilterCategory,
    val displayCategory: String,
    val streamUrl: String,
    val embedUrl: String,
    val isRadioAudioOnly: Boolean = false,
    val isLive: Boolean = true,
    val epgNow: String = "Live Broadcast",
    val epgNext: String = "Next Program • Upcoming",
    val logoUrl: String = "",
    val referer: String = "",
    val paymentLink: String = ""
) {
    val isEmbed: Boolean get() = embedUrl.isNotBlank() && streamUrl.isBlank()
}

object OzaraRepository {

    fun observeChats(context: Context): Flow<List<ChatThreadEntity>> =
        OzaraDatabase.getInstance(context).chatDao().observeAllThreads()

    fun observeThread(context: Context, chatId: String): Flow<ChatThreadEntity?> =
        OzaraDatabase.getInstance(context).chatDao().observeThread(chatId)

    suspend fun markChatRead(context: Context, chatId: String) = withContext(Dispatchers.IO) {
        val dao = OzaraDatabase.getInstance(context).chatDao()
        dao.clearUnread(chatId)
        val myUid = AccountManager.getActiveUid(context) ?: return@withContext
        dao.markIncomingRead(chatId, myUid)
    }

    fun observeMessages(context: Context, chatId: String): Flow<List<ChatMessageEntity>> =
        OzaraDatabase.getInstance(context).chatDao().observeMessages(chatId)

    fun observeStarredMessages(context: Context): Flow<List<ChatMessageEntity>> =
        OzaraDatabase.getInstance(context).chatDao().observeStarredMessages()

    fun observeStatuses(context: Context): Flow<List<StatusEntity>> =
        OzaraDatabase.getInstance(context).statusDao().observeActiveStatuses()

    fun observeCalls(context: Context): Flow<List<CallLogEntity>> =
        OzaraDatabase.getInstance(context).callDao().observeAllCalls()

    fun observeStickers(context: Context): Flow<List<StickerEntity>> =
        OzaraDatabase.getInstance(context).stickerDao().observeAllStickers()

    fun isSyntheticFakeUid(uid: String): Boolean {
        val lower = uid.trim().lowercase()
        return lower.isBlank() ||
            lower.startsWith("peer_") ||
            lower.startsWith("demo_") ||
            lower.startsWith("fake_") ||
            lower.startsWith("test_") ||
            lower.startsWith("bot_") ||
            lower.startsWith("em_") ||
            lower.startsWith("u_") ||
            lower.startsWith("seed_")
    }

    suspend fun purgeLegacyDemoDataIfNeeded(context: Context) = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("ozara_seed_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("migrated_purge_fake_v11", false)) return@withContext

        val db = OzaraDatabase.getInstance(context)
        val chatDao = db.chatDao()
        val statusDao = db.statusDao()
        val callDao = db.callDao()
        val dirDao = db.directoryDao()
        val accountDao = db.accountDao()

        val legacyChatIds = listOf(
            "chat_sarah", "chat_davis", "chat_grace", "chat_brian", "chat_emma",
            "chat_saved_messages", "chat_universal", "chat_channel_dnet",
            "chat_channel_tech", "chat_channel_tools", "chat_group_devs", "chat_bot_tools"
        )
        legacyChatIds.forEach { id ->
            chatDao.deleteMessagesForChat(id)
            chatDao.deleteThread(id)
        }

        runCatching { chatDao.deleteSyntheticFakeThreads() }
        runCatching {
            dirDao.getAll().filter { isSyntheticFakeUid(it.uid) }.forEach {
                dirDao.deleteByUid(it.uid)
            }
        }

        val legacyPeerUids = listOf(
            "peer_sarah", "peer_davis", "peer_grace", "peer_brian", "peer_emma"
        )
        legacyPeerUids.forEach { uid -> dirDao.deleteByUid(uid) }

        val legacyStatusIds = listOf(
            "st_sarah_1", "st_brian_1", "st_tech_1", "st_tools_1", "st_ozara_1", "st_daniel_1"
        ) + (1..15).map { "st_grace_$it" }
        legacyStatusIds.forEach { id -> statusDao.deleteById(id) }

        listOf("call_1", "call_2").forEach { id -> callDao.deleteById(id) }

        val activeFirebaseUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
        accountDao.getAllAccounts().forEach { acc ->
            val isLegacyFakeUid = isSyntheticFakeUid(acc.uid) ||
                (acc.uid.startsWith("g_") && acc.uid != activeFirebaseUid)
            if (isLegacyFakeUid) {
                accountDao.deleteByUid(acc.uid)
            }
        }

        prefs.edit().putBoolean("migrated_purge_fake_v11", true).apply()
    }

    suspend fun createThread(
        context: Context,
        titleRaw: String,
        kind: String, // CHAT, GROUP, CHANNEL, COMMUNITY, SECRET
        description: String = "",
        isPublicOverride: Boolean? = null
    ): ChatThreadEntity = withContext(Dispatchers.IO) {
        val myUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        val me = AccountManager.getActiveAccount(context)
        val clean = titleRaw.trim().ifBlank { "New $kind" }
        val handle = AccountManager.autoGenerateUsername(clean)
        val isGroup = kind == "GROUP" || kind == "COMMUNITY"
        val isChannel = kind == "CHANNEL"
        val isSecret = kind == "SECRET"
        val folder = when {
            isChannel -> "CHANNELS"
            isGroup -> "GROUPS"
            else -> "PERSONAL"
        }
        val chatId = "${kind.lowercase()}_${handle}_${UUID.randomUUID().toString().take(6)}"
        val now = System.currentTimeMillis()
        val preview = when (kind) {
            "SECRET" -> "Encrypted chat started"
            "CHANNEL" -> "Channel created"
            "GROUP" -> "Group created"
            "COMMUNITY" -> "Community created"
            else -> "Say hello to $clean"
        }
        val thread = ChatThreadEntity(
            chatId = chatId,
            peerUid = "group_$handle",
            peerName = clean,
            peerHandle = if (isChannel) "@$handle" else if (isGroup) "Group • 1 member" else "@$handle",
            lastMessage = preview,
            lastMessageTimeMs = now,
            unreadCount = 0,
            isOnline = true,
            isGroup = isGroup,
            isChannel = isChannel,
            isBot = false,
            isCommunity = kind == "COMMUNITY",
            isSecretChat = isSecret,
            chatFolder = folder,
            memberCount = 1,
            disappearingSeconds = if (isSecret) 86_400 else 0,
            lastSeenText = when {
                isChannel -> "1 subscriber"
                isGroup -> "1 member"
                isSecret -> "24h timer"
                else -> "Online"
            }
        )
        OzaraDatabase.getInstance(context).chatDao().upsertThread(thread)

        if (myUid.isNotBlank()) {
            val chatDoc = hashMapOf<String, Any>(
                "chatType" to if (isGroup || isChannel) "GROUP" else "DIRECT",
                "kind" to kind,
                "title" to clean,
                "description" to description.trim(),
                "ownerId" to myUid,
                "createdBy" to myUid,
                "memberUids" to listOf(myUid),
                "adminUids" to listOf(myUid),
                "isPublic" to (isPublicOverride ?: isChannel),
                "disappearingSec" to thread.disappearingSeconds,
                "lastMessagePreview" to preview,
                "lastSenderId" to myUid,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (me != null) {
                chatDoc["memberProfiles"] = mapOf(
                    myUid to mapOf(
                        "name" to me.displayName,
                        "username" to me.username,
                        "avatarUrl" to me.profilePicUrl,
                        "ozaraNumber" to me.ozaraNumberFormatted
                    )
                )
            }
            try {
                OzaraFirebase.firestore(context).collection("chats").document(chatId).set(chatDoc).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "chats/$chatId")
            }
        }
        thread
    }

    suspend fun searchDirectoryByNameOrNumber(
        context: Context,
        rawQuery: String
    ): List<OzaraDirectoryEntity> = withContext(Dispatchers.IO) {
        val myUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
        if (myUid.isNullOrBlank()) return@withContext emptyList()

        val db = OzaraDatabase.getInstance(context)
        val me = AccountManager.getActiveAccount(context)
        val myDial = me?.ozaraCountryCode ?: "+256"

        val localDir = db.directoryDao().getAll().associateBy { it.uid }
        val remoteEntries = try {
            val fs = OzaraFirebase.firestore(context)
            val snap = fs.collection("directory")
                .limit(150)
                .get()
                .await()
            val byUid = linkedMapOf<String, OzaraDirectoryEntity>()
            snap.documents.forEach { doc ->
                val uid = doc.getString("uid")?.takeIf { it.isNotBlank() }
                    ?: doc.getString("userId")?.takeIf { it.isNotBlank() }
                    ?: doc.id
                if (isSyntheticFakeUid(uid)) return@forEach
                val accountStatus = doc.getString("accountStatus").orEmpty().ifBlank { "ACTIVE" }
                if (accountStatus.equals("BANNED", ignoreCase = true)) return@forEach
                val name = doc.getString("displayName")?.takeIf { it.isNotBlank() }
                    ?: doc.getString("username")?.takeIf { it.isNotBlank() }
                    ?: return@forEach
                val uname = doc.getString("username")?.takeIf { it.isNotBlank() }
                    ?: AccountManager.autoGenerateUsername(name)
                val num = doc.getString("ozaraNumber").orEmpty()
                val fmt = doc.getString("ozaraNumberFormatted").orEmpty()
                    .ifBlank { if (num.isNotBlank()) OzaraNumberManager.formatNumber(num) else "" }
                val existingLocal = localDir[uid]
                byUid[uid] = OzaraDirectoryEntity(
                    uid = uid,
                    displayName = name,
                    username = uname,
                    avatarUrl = doc.getString("avatarUrl").orEmpty(),
                    bio = doc.getString("bio").orEmpty().ifBlank { "Hey, I'm on OZARA+" },
                    ozaraNumber = num,
                    ozaraNumberFormatted = fmt,
                    ozaraCountryCode = doc.getString("ozaraCountryCode").orEmpty().ifBlank { "+256" },
                    country = doc.getString("country").orEmpty().ifBlank { "Uganda" },
                    countryCode = doc.getString("countryCode").orEmpty().ifBlank { "UG" },
                    numberFindPrivacy = doc.getString("numberFindPrivacy").orEmpty().ifBlank { "EVERYONE" },
                    isBlocked = existingLocal?.isBlocked ?: false,
                    isOnline = doc.getBoolean("online") ?: doc.getBoolean("isOnline") ?: false,
                    lastSeenText = doc.getString("lastSeenText").orEmpty(),
                    isVerified = (doc.getBoolean("verifiedBlackStar") == true) ||
                        (doc.getBoolean("hasBlueTick") == true) ||
                        (doc.getBoolean("isVerified") == true),
                    isSuspended = accountStatus.equals("SUSPENDED", ignoreCase = true)
                )
            }

            // Boss admin can also list `users` directly to surface any real user missing a directory doc
            val currentEmail = runCatching { Firebase.auth.currentUser?.email }.getOrNull()
            if (OzaraCountryControl.isBossAdminEmail(currentEmail)) {
                runCatching {
                    val userDocs = fs.collection("users").limit(150).get().await().documents
                    userDocs.forEach { uDoc ->
                        val uid = uDoc.id
                        if (isSyntheticFakeUid(uid) || byUid.containsKey(uid)) return@forEach
                        if (uDoc.getBoolean("isBanned") == true) return@forEach
                        val name = uDoc.getString("displayName")?.takeIf { it.isNotBlank() }
                            ?: uDoc.getString("username")?.takeIf { it.isNotBlank() }
                            ?: return@forEach
                        val uname = uDoc.getString("username")?.takeIf { it.isNotBlank() }
                            ?: AccountManager.autoGenerateUsername(name)
                        val num = uDoc.getString("ozaraNumber").orEmpty()
                        val fmt = uDoc.getString("ozaraNumberFormatted").orEmpty()
                            .ifBlank { if (num.isNotBlank()) OzaraNumberManager.formatNumber(num) else "" }
                        val existingLocal = localDir[uid]
                        byUid[uid] = OzaraDirectoryEntity(
                            uid = uid,
                            displayName = name,
                            username = uname,
                            avatarUrl = uDoc.getString("avatarUrl").orEmpty(),
                            bio = uDoc.getString("bio").orEmpty().ifBlank { "Hey, I'm on OZARA+" },
                            ozaraNumber = num,
                            ozaraNumberFormatted = fmt,
                            ozaraCountryCode = uDoc.getString("ozaraCountryCode").orEmpty().ifBlank { "+256" },
                            country = uDoc.getString("country").orEmpty().ifBlank { "Uganda" },
                            countryCode = uDoc.getString("countryCode").orEmpty().ifBlank { "UG" },
                            numberFindPrivacy = uDoc.getString("numberFindPrivacy").orEmpty().ifBlank { "EVERYONE" },
                            isBlocked = existingLocal?.isBlocked ?: false,
                            isOnline = uDoc.getBoolean("isOnline") ?: false,
                            lastSeenText = "",
                            isVerified = (uDoc.getBoolean("hasBlueTick") == true) ||
                                (uDoc.getBoolean("isVerified") == true),
                            isSuspended = uDoc.getBoolean("isSuspended") == true
                        )
                    }
                }
            }

            val list = byUid.values.sortedBy { it.displayName.lowercase() }
            // Reconcile Room cache cleanly so deleted/fake cached users never linger
            db.directoryDao().clearAll()
            list.forEach { db.directoryDao().upsert(it) }
            list
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            OzaraFirebase.handleFirestoreError(e, OperationType.LIST, "directory")
            db.directoryDao().getAll().filterNot { isSyntheticFakeUid(it.uid) }
        }

        val clean = rawQuery.trim()
        remoteEntries.filter { entry ->
            if (entry.uid == myUid) return@filter false
            val dmId = directChatIdFor(myUid, entry.uid)
            val thread = db.chatDao().getThread(dmId)
            if (entry.isBlocked || thread?.isBlocked == true) return@filter false
            when (entry.numberFindPrivacy) {
                "NOBODY" -> false
                "CONTACTS" -> thread != null
                else -> true
            }
        }.filter { entry ->
            if (clean.isBlank()) {
                true
            } else {
                val lower = clean.lowercase()
                val textMatch = entry.displayName.lowercase().contains(lower) ||
                    entry.username.lowercase().contains(lower)
                val numMatch = OzaraNumberManager.matchesOzaraNumber(entry.ozaraNumber, clean, myDial)
                textMatch || numMatch
            }
        }
    }

    fun directChatIdFor(uidA: String, uidB: String): String {
        val pair = listOf(uidA, uidB).sorted()
        return "dm_${pair[0]}_${pair[1]}"
    }

    suspend fun startOrGetDirectChat(
        context: Context,
        peer: OzaraDirectoryEntity
    ): ChatThreadEntity = withContext(Dispatchers.IO) {
        val myUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        val me = AccountManager.getActiveAccount(context)
        val dao = OzaraDatabase.getInstance(context).chatDao()
        val chatId = if (myUid.isNotBlank()) directChatIdFor(myUid, peer.uid) else "dm_${peer.uid}"
        val found = dao.getThread(chatId)
        if (found != null) return@withContext found

        val newThread = ChatThreadEntity(
            chatId = chatId,
            peerUid = peer.uid,
            peerName = peer.displayName,
            peerHandle = "@${peer.username}",
            peerOzaraNumber = peer.ozaraNumberFormatted,
            peerAvatarUrl = peer.avatarUrl,
            lastMessage = "Say hello to ${peer.displayName}",
            lastMessageTimeMs = System.currentTimeMillis(),
            unreadCount = 0,
            isOnline = peer.isOnline,
            chatFolder = "PERSONAL",
            lastSeenText = peer.lastSeenText
        )
        dao.upsertThread(newThread)

        if (myUid.isNotBlank()) {
            val fs = OzaraFirebase.firestore(context)
            try {
                val existingDoc = fs.collection("chats").document(chatId).get().await()
                if (!existingDoc.exists()) {
                    val profiles = mutableMapOf<String, Any>(
                        peer.uid to mapOf(
                            "name" to peer.displayName,
                            "username" to peer.username,
                            "avatarUrl" to peer.avatarUrl,
                            "ozaraNumber" to peer.ozaraNumberFormatted
                        )
                    )
                    if (me != null) {
                        profiles[myUid] = mapOf(
                            "name" to me.displayName,
                            "username" to me.username,
                            "avatarUrl" to me.profilePicUrl,
                            "ozaraNumber" to me.ozaraNumberFormatted
                        )
                    }
                    fs.collection("chats").document(chatId).set(
                        mapOf(
                            "chatType" to "DIRECT",
                            "kind" to "DIRECT",
                            "title" to peer.displayName,
                            "ownerId" to myUid,
                            "createdBy" to myUid,
                            "memberUids" to listOf(myUid, peer.uid).distinct(),
                            "adminUids" to emptyList<String>(),
                            "memberProfiles" to profiles,
                            "lastMessagePreview" to "",
                            "lastSenderId" to "",
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "chats/$chatId")
            }
        }
        newThread
    }

    suspend fun sendChatMessage(
        context: Context,
        chatId: String,
        text: String,
        messageType: String = "TEXT",
        mediaLocalPath: String = "",
        extraJson: String = "",
        replyToId: String = "",
        replyToSender: String = "",
        replyToPreview: String = "",
        isForwarded: Boolean = false
    ): ChatMessageEntity? = withContext(Dispatchers.IO) {
        val account = AccountManager.getActiveAccount(context) ?: return@withContext null
        val access = OzaraCountryControl.statusFlow.value
        if (access.mode != CountryAccessMode.ALLOW) {
            withContext(Dispatchers.Main) {
                Toast.makeText(context, access.message.ifBlank { "Messaging restricted in your country" }, Toast.LENGTH_LONG).show()
            }
            return@withContext null
        }
        if (account.isSuspended) {
            withContext(Dispatchers.Main) {
                val msg = if (account.suspendedReason.isNotBlank()) "Account suspended: ${account.suspendedReason}" else "Your account is temporarily suspended from posting"
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
            return@withContext null
        }

        val dao = OzaraDatabase.getInstance(context).chatDao()
        val thread = dao.getThread(chatId)
        if (thread?.isSuspended == true || thread?.isBlocked == true) {
            withContext(Dispatchers.Main) {
                val msg = if (thread.suspendedReason.isNotBlank()) thread.suspendedReason else "This chat/group is suspended from posting"
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
            return@withContext null
        }
        val restrictedLink = com.ozara.plus.moderation.OzaraLinkModeration.findRestrictedRuleInText(text)
        if (restrictedLink != null) {
            val (blockedUrl, rule) = restrictedLink
            com.ozara.plus.moderation.OzaraLinkModeration.recordBlockedHit(context, blockedUrl, "CHAT", rule)
            withContext(Dispatchers.Main) {
                val label = if (rule.status == com.ozara.plus.moderation.LinkModerationStatus.BLOCKED) "Link blocked" else "Link suspended"
                Toast.makeText(context, "$label: ${rule.reason.ifBlank { rule.host }}", Toast.LENGTH_LONG).show()
            }
            return@withContext null
        }
        val now = System.currentTimeMillis()
        val expMs = if (thread != null && thread.disappearingSeconds > 0) {
            now + thread.disappearingSeconds * 1000L
        } else 0L

        val msg = ChatMessageEntity(
            id = "msg_${now}_${UUID.randomUUID().toString().take(6)}",
            chatId = chatId,
            senderId = account.uid,
            senderName = account.displayName,
            text = text,
            messageType = messageType,
            mediaLocalPath = mediaLocalPath,
            extraJson = extraJson,
            replyToId = replyToId,
            replyToSender = replyToSender,
            replyToPreview = replyToPreview,
            isForwarded = isForwarded,
            viewCount = if (thread?.isChannel == true) 1 else 0,
            expiresAtMs = expMs,
            pendingSync = true,
            deliveryState = "SENDING",
            createdAtMs = now
        )
        dao.insertMessage(msg)
        dispatchMessageToFirestore(context, msg, account.uid, thread)
    }

    suspend fun retryFailedMessage(context: Context, messageId: String): ChatMessageEntity? =
        withContext(Dispatchers.IO) {
            val dao = OzaraDatabase.getInstance(context).chatDao()
            val msg = dao.getMessageById(messageId) ?: return@withContext null
            val account = AccountManager.getActiveAccount(context) ?: return@withContext msg
            val thread = dao.getThread(msg.chatId)
            val retrying = msg.copy(deliveryState = "SENDING", pendingSync = true)
            dao.insertMessage(retrying)
            dispatchMessageToFirestore(context, retrying, account.uid, thread)
        }

    private suspend fun dispatchMessageToFirestore(
        context: Context,
        msg: ChatMessageEntity,
        myUid: String,
        thread: ChatThreadEntity?
    ): ChatMessageEntity {
        val dao = OzaraDatabase.getInstance(context).chatDao()
        val preview = when (msg.messageType) {
            "IMAGE" -> if (msg.text.isNotBlank()) "Photo: ${msg.text}" else "Photo"
            "VIDEO" -> if (msg.text.isNotBlank()) "Video: ${msg.text}" else "Video"
            "AUDIO" -> "Voice message"
            "APK" -> if (msg.text.isNotBlank()) "App: ${msg.text}" else "App (.apk)"
            "FILE" -> if (msg.text.isNotBlank()) "Doc: ${msg.text}" else "Document"
            "LOCATION" -> "Location shared"
            "CONTACT" -> "Contact card"
            "POLL" -> "Poll: ${msg.text}"
            "STICKER" -> "Sticker"
            "ANIMATED_EMOJI", "GIF" -> if (msg.text.isNotBlank()) "${msg.text} Animated Emoji" else "Animated Emoji"
            else -> msg.text
        }
        val firebaseUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
        if (firebaseUid.isNullOrBlank() || !OzaraFormatters.isOnline(context)) {
            dao.markSyncedAndDelivery(msg.id, "FAILED")
            return msg.copy(deliveryState = "FAILED", pendingSync = true)
        }

        val fs = OzaraFirebase.firestore(context)
        try {
            var mediaRemoteUrl = msg.mediaLocalPath
            if (msg.mediaLocalPath.isNotBlank() && !msg.mediaLocalPath.startsWith("http") && File(msg.mediaLocalPath).exists()) {
                val uploaded = uploadLocalFileToStorage(msg.chatId, msg.id, File(msg.mediaLocalPath))
                if (uploaded != null) mediaRemoteUrl = uploaded
            }

            val chatRef = fs.collection("chats").document(msg.chatId)
            val chatSnap = chatRef.get().await()
            val memberUids = (chatSnap.get("memberUids") as? List<*>)
                ?.mapNotNull { it?.toString() }
                ?.takeIf { it.isNotEmpty() }
                ?: listOfNotNull(firebaseUid, thread?.peerUid?.takeIf { it.isNotBlank() && !it.startsWith("group_") }).distinct()

            if (!chatSnap.exists()) {
                chatRef.set(
                    mapOf(
                        "chatType" to if (thread?.isGroup == true || thread?.isChannel == true) "GROUP" else "DIRECT",
                        "title" to (thread?.peerName ?: "Chat"),
                        "ownerId" to firebaseUid,
                        "createdBy" to firebaseUid,
                        "memberUids" to memberUids,
                        "adminUids" to listOf(firebaseUid),
                        "lastMessagePreview" to preview,
                        "lastSenderId" to firebaseUid,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val payload = hashMapOf<String, Any>(
                "id" to msg.id,
                "chatId" to msg.chatId,
                "senderId" to firebaseUid,
                "senderName" to msg.senderName,
                "memberUids" to memberUids,
                "messageType" to msg.messageType,
                "text" to msg.text,
                "ciphertextB64" to msg.text.ifBlank { msg.messageType },
                "mediaUrl" to mediaRemoteUrl,
                "extraJson" to msg.extraJson,
                "replyToId" to msg.replyToId,
                "replyToSender" to msg.replyToSender,
                "replyToPreview" to msg.replyToPreview,
                "isForwarded" to msg.isForwarded,
                "deliveryState" to "SENT_SINGLE",
                "receivedByUids" to listOf(firebaseUid),
                "readByUids" to listOf(firebaseUid),
                "disappearAtMs" to msg.expiresAtMs,
                "createdAtMs" to msg.createdAtMs,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            chatRef.collection("messages").document(msg.id).set(payload).await()
            chatRef.update(
                mapOf(
                    "lastMessagePreview" to preview,
                    "lastSenderId" to firebaseUid,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            dao.markSyncedAndDelivery(msg.id, "SENT_SINGLE")
            if (thread != null) {
                dao.upsertThread(
                    thread.copy(
                        lastMessage = "You: $preview",
                        lastMessageTimeMs = msg.createdAtMs,
                        unreadCount = 0,
                        draftText = ""
                    )
                )
            }
            return msg.copy(deliveryState = "SENT_SINGLE", pendingSync = false, mediaLocalPath = mediaRemoteUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "chats/${msg.chatId}/messages/${msg.id}")
            dao.markSyncedAndDelivery(msg.id, "FAILED")
            return msg.copy(deliveryState = "FAILED", pendingSync = true)
        }
    }

    suspend fun voteOnPoll(context: Context, messageId: String, optionIndex: Int) = withContext(Dispatchers.IO) {
        val dao = OzaraDatabase.getInstance(context).chatDao()
        val msg = dao.getMessageById(messageId) ?: return@withContext
        val obj = runCatching { JSONObject(msg.extraJson) }.getOrNull() ?: return@withContext
        val options = obj.optJSONArray("options") ?: return@withContext
        val target = options.optJSONObject(optionIndex) ?: return@withContext
        target.put("votes", target.optInt("votes", 0) + 1)
        obj.put("votedIndex", optionIndex)
        val updatedJson = obj.toString()
        dao.updateMessageExtraJson(messageId, updatedJson)

        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
        if (!uid.isNullOrBlank()) {
            runCatching {
                OzaraFirebase.firestore(context)
                    .collection("chats").document(msg.chatId)
                    .collection("messages").document(messageId)
                    .update(
                        mapOf(
                            "pollVotes.$uid" to optionIndex,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
            }
        }
    }

    suspend fun editChatMessage(
        context: Context,
        chatId: String,
        msgId: String,
        newText: String
    ) = withContext(Dispatchers.IO) {
        val clean = newText.trim()
        if (clean.isBlank()) return@withContext
        OzaraDatabase.getInstance(context).chatDao().editMessage(msgId, clean)
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        if (uid.isNotBlank()) {
            runCatching {
                OzaraFirebase.firestore(context)
                    .collection("chats").document(chatId)
                    .collection("messages").document(msgId)
                    .update(
                        mapOf(
                            "text" to clean,
                            "ciphertextB64" to clean,
                            "isEdited" to true,
                            "edited" to true,
                            "editedAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
            }.onFailure { e ->
                OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "chats/$chatId/messages/$msgId")
            }
        }
    }

    suspend fun reactToMessage(
        context: Context,
        chatId: String,
        msgId: String,
        emoji: String,
        currentEmoji: String,
        currentCount: Int
    ) = withContext(Dispatchers.IO) {
        val nextCount = if (currentEmoji == emoji) currentCount + 1 else 1
        OzaraDatabase.getInstance(context).chatDao().setReaction(msgId, emoji, nextCount)
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        if (uid.isNotBlank()) {
            runCatching {
                OzaraFirebase.firestore(context)
                    .collection("chats").document(chatId)
                    .collection("messages").document(msgId)
                    .update(
                        mapOf(
                            "reactionEmoji" to emoji,
                            "reactionCount" to nextCount,
                            "reactions.$uid" to emoji,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
            }.onFailure { e ->
                OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "chats/$chatId/messages/$msgId")
            }
        }
    }

    suspend fun pinChatMessage(
        context: Context,
        chatId: String,
        pinnedText: String
    ) = withContext(Dispatchers.IO) {
        val clean = pinnedText.trim()
        OzaraDatabase.getInstance(context).chatDao().updatePinnedMessage(chatId, clean)
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        val meName = AccountManager.getActiveAccount(context)?.displayName.orEmpty()
        if (uid.isNotBlank()) {
            runCatching {
                OzaraFirebase.firestore(context)
                    .collection("chats").document(chatId)
                    .update(
                        mapOf(
                            "pinnedMessageText" to clean,
                            "pinnedMessagePreview" to clean.take(120),
                            "pinnedByName" to if (clean.isBlank()) "" else meName,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
            }.onFailure { e ->
                OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "chats/$chatId")
            }
        }
    }

    suspend fun deleteMessageForEveryone(
        context: Context,
        chatId: String,
        msgId: String
    ) = withContext(Dispatchers.IO) {
        OzaraDatabase.getInstance(context).chatDao().softDeleteMessage(msgId)
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        if (uid.isNotBlank()) {
            runCatching {
                OzaraFirebase.firestore(context)
                    .collection("chats").document(chatId)
                    .collection("messages").document(msgId)
                    .update(
                        mapOf(
                            "isDeleted" to true,
                            "text" to "This message was deleted",
                            "ciphertextB64" to "DELETED",
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
            }.onFailure { e ->
                OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "chats/$chatId/messages/$msgId")
            }
        }
    }

    suspend fun deleteMessageForMe(
        context: Context,
        msgId: String
    ) = withContext(Dispatchers.IO) {
        LocalMessageStorePrefs.markDeletedForMe(context, msgId)
        OzaraDatabase.getInstance(context).chatDao().deleteMessageById(msgId)
    }

    suspend fun updateDisappearingTimer(
        context: Context,
        chatId: String,
        seconds: Int
    ) = withContext(Dispatchers.IO) {
        OzaraDatabase.getInstance(context).chatDao().updateDisappearingSeconds(chatId, seconds)
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        if (uid.isNotBlank()) {
            runCatching {
                OzaraFirebase.firestore(context)
                    .collection("chats").document(chatId)
                    .update(
                        mapOf(
                            "disappearingSec" to seconds,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
            }.onFailure { e ->
                OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "chats/$chatId")
            }
        }
    }

    suspend fun clearChatHistory(
        context: Context,
        chatId: String
    ) = withContext(Dispatchers.IO) {
        OzaraDatabase.getInstance(context).chatDao().deleteMessagesForChat(chatId)
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        if (uid.isNotBlank()) {
            runCatching {
                val chatRef = OzaraFirebase.firestore(context).collection("chats").document(chatId)
                val msgs = chatRef.collection("messages").whereEqualTo("senderId", uid).limit(100).get().await()
                for (m in msgs.documents) {
                    runCatching { m.reference.delete().await() }
                }
                chatRef.update(
                    mapOf(
                        "lastMessagePreview" to "",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        }
    }

    fun buildPollJson(question: String, options: List<String>, isQuiz: Boolean = false, correctIndex: Int = 0): String {
        val arr = JSONArray()
        options.filter { it.isNotBlank() }.take(4).forEach { opt ->
            arr.put(JSONObject().apply {
                put("text", opt.trim())
                put("votes", 0)
            })
        }
        return JSONObject().apply {
            put("question", question.trim())
            put("options", arr)
            put("votedIndex", -1)
            put("isQuiz", isQuiz)
            put("correctIndex", correctIndex)
        }.toString()
    }

    const val MAX_ACTIVE_STATUSES_24H = 10
    const val STATUS_UPLOAD_COOLDOWN_MS = 10_000L
    private const val PREF_STATUS_CONTROL = "ozara_status_control_prefs"
    private const val KEY_LAST_STATUS_POST_MS = "last_status_post_ms"
    private const val KEY_LAST_STATUS_SIG = "last_status_sig"
    private val statusUploadInFlight = AtomicBoolean(false)

    data class StatusUploadQuota(
        val allowed: Boolean,
        val activeCount: Int,
        val maxCount: Int,
        val cooldownRemainingSec: Int,
        val blockReason: String
    )

    suspend fun checkStatusUploadQuota(
        context: Context,
        caption: String = "",
        mediaType: String = "TEXT",
        hasMediaUri: Boolean = false
    ): StatusUploadQuota = withContext(Dispatchers.IO) {
        val account = AccountManager.getActiveAccount(context)
        if (account?.isSuspended == true) {
            return@withContext StatusUploadQuota(
                allowed = false,
                activeCount = 0,
                maxCount = MAX_ACTIVE_STATUSES_24H,
                cooldownRemainingSec = 0,
                blockReason = "Your account is suspended from posting status updates."
            )
        }
        val firebaseUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        val effectiveUid = firebaseUid.ifBlank { AccountManager.getActiveUid(context).orEmpty() }
        val now = System.currentTimeMillis()
        val activeMine = OzaraDatabase.getInstance(context).statusDao().getAllActiveSync(now)
            .filter {
                (effectiveUid.isNotBlank() && it.userId == effectiveUid) ||
                    (account != null && it.userId == account.uid)
            }
        val count = activeMine.size
        if (count >= MAX_ACTIVE_STATUSES_24H) {
            return@withContext StatusUploadQuota(
                allowed = false,
                activeCount = count,
                maxCount = MAX_ACTIVE_STATUSES_24H,
                cooldownRemainingSec = 0,
                blockReason = "Status limit reached ($count / $MAX_ACTIVE_STATUSES_24H active in 24h). Delete an older status before uploading another."
            )
        }
        val prefs = context.getSharedPreferences(PREF_STATUS_CONTROL, Context.MODE_PRIVATE)
        val lastMs = prefs.getLong(KEY_LAST_STATUS_POST_MS, 0L)
        val elapsed = now - lastMs
        if (lastMs > 0L && elapsed in 0 until STATUS_UPLOAD_COOLDOWN_MS) {
            val sec = ((STATUS_UPLOAD_COOLDOWN_MS - elapsed + 999L) / 1000L).toInt().coerceAtLeast(1)
            return@withContext StatusUploadQuota(
                allowed = false,
                activeCount = count,
                maxCount = MAX_ACTIVE_STATUSES_24H,
                cooldownRemainingSec = sec,
                blockReason = "Please wait ${sec}s before uploading another status."
            )
        }
        val sig = "$mediaType|${caption.trim()}"
        val lastSig = prefs.getString(KEY_LAST_STATUS_SIG, "").orEmpty()
        if (!hasMediaUri && caption.trim().isNotEmpty() && sig == lastSig && elapsed in 0 until 60_000L) {
            return@withContext StatusUploadQuota(
                allowed = false,
                activeCount = count,
                maxCount = MAX_ACTIVE_STATUSES_24H,
                cooldownRemainingSec = 0,
                blockReason = "Duplicate status blocked — edit your text before posting again."
            )
        }
        StatusUploadQuota(
            allowed = true,
            activeCount = count,
            maxCount = MAX_ACTIVE_STATUSES_24H,
            cooldownRemainingSec = 0,
            blockReason = ""
        )
    }

    suspend fun deleteMyOldestStatus(context: Context): Boolean = withContext(Dispatchers.IO) {
        val account = AccountManager.getActiveAccount(context)
        val firebaseUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        val effectiveUid = firebaseUid.ifBlank { AccountManager.getActiveUid(context).orEmpty() }
        val db = OzaraDatabase.getInstance(context)
        val oldest = db.statusDao().getAllActiveSync(System.currentTimeMillis())
            .filter {
                (effectiveUid.isNotBlank() && it.userId == effectiveUid) ||
                    (account != null && it.userId == account.uid)
            }
            .minByOrNull { it.createdAtMs } ?: return@withContext false
        db.statusDao().deleteById(oldest.id)
        if (firebaseUid.isNotBlank()) {
            runCatching {
                OzaraFirebase.firestore(context).collection("statuses").document(oldest.id).delete().await()
            }
        }
        true
    }

    suspend fun clearAllMyStatuses(context: Context): Int = withContext(Dispatchers.IO) {
        val account = AccountManager.getActiveAccount(context)
        val firebaseUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        val effectiveUid = firebaseUid.ifBlank { AccountManager.getActiveUid(context).orEmpty() }
        val db = OzaraDatabase.getInstance(context)
        val mine = db.statusDao().getAllActiveSync(System.currentTimeMillis())
            .filter {
                (effectiveUid.isNotBlank() && it.userId == effectiveUid) ||
                    (account != null && it.userId == account.uid)
            }
        mine.forEach { st ->
            db.statusDao().deleteById(st.id)
            if (firebaseUid.isNotBlank()) {
                runCatching {
                    OzaraFirebase.firestore(context).collection("statuses").document(st.id).delete().await()
                }
            }
        }
        mine.size
    }

    suspend fun postStatus(
        context: Context,
        caption: String,
        mediaType: String,
        mediaUri: Uri? = null,
        bgColorHex: String = "#1565C0",
        filterMode: String = "NORMAL",
        overlayText: String = "",
        overlayColorHex: String = "#FFFFFF",
        trimStartMs: Long = 0L,
        trimEndMs: Long = 60_000L,
        isMutedVideo: Boolean = false,
        privacyMode: String = "MY_CONTACTS",
        songTitle: String = "",
        songArtist: String = "",
        songPreviewUrl: String = "",
        songArtworkUrl: String = "",
        songTrackId: String = "",
        songStartMs: Long = 0L,
        musicVolume: Int = 80,
        videoVolume: Int = 100
    ): StatusEntity? = withContext(Dispatchers.IO) {
        if (!statusUploadInFlight.compareAndSet(false, true)) return@withContext null
        try {
            val account = AccountManager.getActiveAccount(context) ?: return@withContext null
            if (account.isSuspended) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Your account is suspended from posting status updates", Toast.LENGTH_LONG).show()
                }
                return@withContext null
            }
            val firebaseUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull() ?: return@withContext null
            val quota = checkStatusUploadQuota(context, caption, mediaType, mediaUri != null)
            if (!quota.allowed) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, quota.blockReason, Toast.LENGTH_LONG).show()
                }
                return@withContext null
            }
            val localPath = if (mediaUri != null) {
                if (mediaType == "VIDEO") {
                    copyUriToPrivateMedia(context, mediaUri, "status_${System.currentTimeMillis()}.mp4")
                } else {
                    saveFilteredImageStatus(context, mediaUri, filterMode)
                }
            } else {
                ""
            }
            val now = System.currentTimeMillis()
            val statusId = "st_${now}_${UUID.randomUUID().toString().take(6)}"
        var entity = StatusEntity(
            id = statusId,
            userId = firebaseUid,
            username = account.displayName,
            userAvatarUrl = account.profilePicUrl,
            caption = caption.trim(),
            mediaType = mediaType,
            mediaLocalPath = localPath,
            bgColorHex = bgColorHex,
            filterMode = filterMode,
            overlayText = overlayText.trim(),
            overlayColorHex = overlayColorHex,
            trimStartMs = trimStartMs,
            trimEndMs = trimEndMs,
            isMutedVideo = isMutedVideo,
            privacyMode = privacyMode,
            pendingSync = true,
            isViewed = true,
            likesCount = 0,
            viewsCount = 0,
            isVerified = account.isVerified,
            songTitle = songTitle.trim(),
            songArtist = songArtist.trim(),
            songPreviewUrl = songPreviewUrl.trim(),
            songArtworkUrl = songArtworkUrl.trim(),
            songTrackId = songTrackId.trim(),
            songStartMs = songStartMs,
            musicVolume = musicVolume,
            videoVolume = videoVolume,
            createdAtMs = now,
            expiresAtMs = now + 24L * 3600L * 1000L
        )
        val db = OzaraDatabase.getInstance(context)
        db.statusDao().upsert(entity)
        db.accountDao().upsert(account.copy(postsCount = account.postsCount + 1))
        context.getSharedPreferences(PREF_STATUS_CONTROL, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_STATUS_POST_MS, now)
            .putString(KEY_LAST_STATUS_SIG, "$mediaType|${caption.trim()}")
            .apply()

        try {
            var remoteMediaUrl = ""
            if (localPath.isNotBlank() && File(localPath).exists()) {
                remoteMediaUrl = uploadLocalFileToStorage("statuses", statusId, File(localPath)).orEmpty()
            }
            val expDate = com.google.firebase.Timestamp(java.util.Date(entity.expiresAtMs))
            OzaraFirebase.firestore(context).collection("statuses").document(statusId).set(
                hashMapOf(
                    "id" to statusId,
                    "userId" to firebaseUid,
                    "username" to account.displayName,
                    "userAvatarUrl" to account.profilePicUrl,
                    "isVerified" to entity.isVerified,
                    "caption" to entity.caption,
                    "mediaType" to entity.mediaType,
                    "mediaUrl" to remoteMediaUrl,
                    "bgColorHex" to entity.bgColorHex,
                    "overlayText" to entity.overlayText,
                    "overlayColorHex" to entity.overlayColorHex,
                    "privacyMode" to entity.privacyMode,
                    "songTitle" to entity.songTitle,
                    "songArtist" to entity.songArtist,
                    "songPreviewUrl" to entity.songPreviewUrl,
                    "songArtworkUrl" to entity.songArtworkUrl,
                    "songTrackId" to entity.songTrackId,
                    "songStartMs" to entity.songStartMs,
                    "musicVolume" to entity.musicVolume,
                    "videoVolume" to entity.videoVolume,
                    "active" to true,
                    "viewerUids" to emptyList<String>(),
                    "viewerTimes" to emptyMap<String, Any>(),
                    "likedByUids" to emptyList<String>(),
                    "likeCount" to 0,
                    "expiresAt" to expDate,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            ).await()
            entity = entity.copy(
                mediaLocalPath = remoteMediaUrl.ifBlank { localPath },
                pendingSync = false
            )
            db.statusDao().upsert(entity)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "statuses/$statusId")
        }
        entity
        } finally {
            statusUploadInFlight.set(false)
        }
    }

    suspend fun saveCroppedAvatar512(
        context: Context,
        uri: Uri,
        filterMode: String = "NORMAL"
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val rawBitmap = context.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input)
            } ?: error("Unable to read selected image")

            val side = minOf(rawBitmap.width, rawBitmap.height)
            val x = (rawBitmap.width - side) / 2
            val y = (rawBitmap.height - side) / 2
            val square = Bitmap.createBitmap(rawBitmap, x, y, side, side)
            val scaled = Bitmap.createScaledBitmap(square, 512, 512, true)
            if (square !== rawBitmap) square.recycle()
            rawBitmap.recycle()

            val filtered = applyManualColorFilter(scaled, filterMode)
            if (filtered !== scaled) scaled.recycle()

            val avatarsDir = File(context.filesDir, "avatars").apply { mkdirs() }
            val outFile = File(avatarsDir, "avatar_${System.currentTimeMillis()}.jpg")
            verifyInsideBase(avatarsDir, outFile)
            FileOutputStream(outFile).use { fos ->
                filtered.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            filtered.recycle()
            outFile.absolutePath
        }
    }

    suspend fun saveManualSticker128(context: Context, uri: Uri, packName: String): Result<StickerEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                    ?: error("Unable to decode image")
                val side = minOf(raw.width, raw.height)
                val x = (raw.width - side) / 2
                val y = (raw.height - side) / 2
                val square = Bitmap.createBitmap(raw, x, y, side, side)
                val scaled = Bitmap.createScaledBitmap(square, 384, 384, true)
                if (square !== raw) square.recycle()
                raw.recycle()

                val dir = File(context.filesDir, "stickers").apply { mkdirs() }
                val outFile = File(dir, "stk_${System.currentTimeMillis()}.png")
                verifyInsideBase(dir, outFile)
                FileOutputStream(outFile).use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
                scaled.recycle()

                val entity = StickerEntity(
                    id = "stk_${UUID.randomUUID().toString().take(8)}",
                    packName = packName.ifBlank { "My Stickers" },
                    imagePath = outFile.absolutePath,
                    label = packName.ifBlank { "Sticker" }
                )
                OzaraDatabase.getInstance(context).stickerDao().upsert(entity)
                entity
            }
        }

    private fun saveFilteredImageStatus(context: Context, uri: Uri, filterMode: String): String {
        val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            ?: return ""
        val filtered = applyManualColorFilter(raw, filterMode)
        if (filtered !== raw) raw.recycle()
        val mediaDir = File(context.filesDir, "ozara_media").apply { mkdirs() }
        val outFile = File(mediaDir, "status_${System.currentTimeMillis()}.jpg")
        verifyInsideBase(mediaDir, outFile)
        FileOutputStream(outFile).use { filtered.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        filtered.recycle()
        return outFile.absolutePath
    }

    /**
     * Manual image filter processor (Normal, Bright, Black & White, Blue). No AI.
     */
    private fun applyManualColorFilter(source: Bitmap, filterMode: String): Bitmap {
        if (filterMode == "NORMAL") return source
        val result = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        val paint = Paint()
        val cm = ColorMatrix()
        when (filterMode) {
            "BW" -> cm.setSaturation(0f)
            "BRIGHT" -> cm.set(
                floatArrayOf(
                    1.2f, 0f, 0f, 0f, 20f,
                    0f, 1.2f, 0f, 0f, 20f,
                    0f, 0f, 1.2f, 0f, 20f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            "BLUE" -> cm.set(
                floatArrayOf(
                    0.85f, 0f, 0f, 0f, 0f,
                    0f, 0.95f, 0f, 0f, 8f,
                    0f, 0f, 1.35f, 0f, 28f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        }
        paint.colorFilter = ColorMatrixColorFilter(cm)
        canvas.drawBitmap(source, 0f, 0f, paint)
        return result
    }

    suspend fun copyUriToPrivateMedia(context: Context, uri: Uri, safeFileName: String): String =
        withContext(Dispatchers.IO) {
            val cleanName = safeFileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val mediaDir = File(context.filesDir, "ozara_media").apply { mkdirs() }
            val destFile = File(mediaDir, cleanName)
            verifyInsideBase(mediaDir, destFile)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }
            destFile.absolutePath
        }

    private fun verifyInsideBase(baseDir: File, target: File) {
        val baseCanonical = baseDir.canonicalPath.trimEnd(File.separatorChar) + File.separator
        val targetCanonical = target.canonicalPath
        require(targetCanonical.startsWith(baseCanonical)) {
            "Unsafe path outside app-private storage"
        }
    }

    private suspend fun uploadLocalFileToStorage(folder: String, itemId: String, file: File): String? {
        if (!file.exists()) return null
        return runCatching {
            val safeName = file.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val ref = OzaraFirebase.storage().reference.child("$folder/$itemId/$safeName")
            ref.putFile(Uri.fromFile(file)).await()
            ref.downloadUrl.await().toString()
        }.getOrNull()
    }

    suspend fun recordCall(
        context: Context,
        peerUid: String,
        peerName: String,
        callType: String,
        direction: String,
        durationSec: Int
    ) = withContext(Dispatchers.IO) {
        OzaraDatabase.getInstance(context).callDao().insert(
            CallLogEntity(
                id = "call_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(5)}",
                peerUid = peerUid,
                peerName = peerName,
                callType = callType,
                direction = direction,
                durationSec = durationSec,
                timestampMs = System.currentTimeMillis()
            )
        )
    }

    fun getAllTvAndRadioChannels(): List<TvChannelItem> {
        val mapped = LiveTvCatalog.activeChannelsFlow.value.map { ch ->
            val filterCat = when (ch.category) {
                TvCategory.NEWS_SPORTS -> {
                    if (ch.name.contains("sport", true) || ch.name.contains("mutv", true)) {
                        TvFilterCategory.SPORTS
                    } else {
                        TvFilterCategory.NEWS
                    }
                }
                TvCategory.ENTERTAINMENT, TvCategory.KIDS_ANIME -> TvFilterCategory.MOVIES
                TvCategory.FAITH -> TvFilterCategory.MUSIC
                else -> TvFilterCategory.LIVE
            }
            TvChannelItem(
                id = ch.id,
                name = ch.name,
                categoryTag = filterCat,
                displayCategory = ch.category.label,
                streamUrl = ch.url.orEmpty(),
                embedUrl = ch.embedUrl.orEmpty(),
                isRadioAudioOnly = false,
                isLive = true,
                epgNow = "Now: ${ch.description.ifBlank { "${ch.name} Live" }}",
                epgNext = "Next: ${ch.country} Evening Bulletin",
                logoUrl = ch.logoUrl,
                referer = ch.referer,
                paymentLink = ch.paymentLink
            )
        }

        val radioChannels = listOf(
            TvChannelItem(
                id = "radio_capital_fm",
                name = "Capital FM 91.3",
                categoryTag = TvFilterCategory.RADIO,
                displayCategory = "Radio • Uganda",
                streamUrl = "https://capitalradio.co.ug/stream",
                embedUrl = "",
                isRadioAudioOnly = true,
                isLive = true,
                epgNow = "Now: Kampala Drive Mix",
                epgNext = "Next: Evening Top 20 Countdown"
            ),
            TvChannelItem(
                id = "radio_cbs_fm",
                name = "CBS 88.8 FM",
                categoryTag = TvFilterCategory.RADIO,
                displayCategory = "Radio • Music",
                streamUrl = "https://stream.zeno.fm/4c9q0q9a5mzuv",
                embedUrl = "",
                isRadioAudioOnly = true,
                isLive = true,
                epgNow = "Now: Buganda Classics",
                epgNext = "Next: Night Breeze Live"
            ),
            TvChannelItem(
                id = "radio_bbc_world",
                name = "BBC World Radio",
                categoryTag = TvFilterCategory.RADIO,
                displayCategory = "Radio • News",
                streamUrl = "https://stream.live.vc.bbcmedia.co.uk/bbc_world_service",
                embedUrl = "",
                isRadioAudioOnly = true,
                isLive = true,
                epgNow = "Now: Global News Hour",
                epgNext = "Next: Focus on Africa"
            )
        )

        val ytLive = listOf(
            TvChannelItem(
                id = "yt_live_news",
                name = "Al Jazeera Live",
                categoryTag = TvFilterCategory.NEWS,
                displayCategory = "YouTube Live • News",
                streamUrl = "",
                embedUrl = "https://www.youtube.com/embed/gCNeDWCI0vo?autoplay=1",
                isRadioAudioOnly = false,
                isLive = true,
                epgNow = "Now: Breaking World News",
                epgNext = "Next: Inside Story"
            )
        )

        return mapped + radioChannels + ytLive
    }

    fun showOfflineToastIfNeeded(context: Context): Boolean {
        if (!OzaraFormatters.isOnline(context)) {
            Toast.makeText(context, "No internet", Toast.LENGTH_SHORT).show()
            return false
        }
        return true
    }
}
