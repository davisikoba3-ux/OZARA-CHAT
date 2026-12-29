package com.ozara.plus.activities

import android.content.Context
import com.example.BuildConfig
import com.example.data.LiveTvCatalog
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.database.StatusEntity
import com.ozara.plus.firebase.CountryAccessMode
import com.ozara.plus.firebase.OzaraCountryControl
import com.ozara.plus.firebase.OzaraFirebase
import com.ozara.plus.moderation.LinkMonitorEvent
import com.ozara.plus.moderation.ModeratedLinkRule
import com.ozara.plus.moderation.OzaraLinkModeration
import com.ozara.plus.supabase.OzaraSupabaseClient
import com.ozara.plus.utils.AppUpdateConfig
import com.ozara.plus.utils.OzaraAppUpdateManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class AdminCloudUser(
    val uid: String,
    val displayName: String,
    val username: String,
    val email: String,
    val ozaraNumberFormatted: String,
    val countryCode: String,
    val isBanned: Boolean,
    val isSuspended: Boolean,
    val suspendedReason: String,
    val isVerified: Boolean,
    val installedAppVersion: String
)

data class AdminCloudGroup(
    val chatId: String,
    val title: String,
    val chatType: String,
    val memberCount: Int,
    val isSuspended: Boolean,
    val isBlocked: Boolean,
    val isVerified: Boolean
)

data class AdminCloudStatus(
    val id: String,
    val userId: String,
    val username: String,
    val caption: String,
    val mediaType: String,
    val mediaUrl: String
)

data class AdminCloudMessage(
    val chatId: String,
    val chatTitle: String,
    val msgId: String,
    val senderName: String,
    val text: String
)

data class AdminWatchRoom(
    val id: String,
    val channelId: String,
    val channelName: String,
    val hostName: String,
    val viewersCount: Int
)

data class AdminAnnouncement(
    val id: String,
    val title: String,
    val body: String,
    val targetCountry: String
)

data class AdminAuditLog(
    val id: String,
    val action: String,
    val targetType: String,
    val targetId: String,
    val details: String,
    val adminEmail: String,
    val createdAtMs: Long
)

data class AdminDashboardSnapshot(
    val users: List<AdminCloudUser>,
    val groups: List<AdminCloudGroup>,
    val statuses: List<AdminCloudStatus>,
    val messages: List<AdminCloudMessage>,
    val watchRooms: List<AdminWatchRoom>,
    val announcements: List<AdminAnnouncement>,
    val countryModes: Map<String, CountryAccessMode>,
    val appUpdateConfig: AppUpdateConfig?,
    val linkRules: List<ModeratedLinkRule> = emptyList(),
    val linkEvents: List<LinkMonitorEvent> = emptyList(),
    val auditLogs: List<AdminAuditLog> = emptyList(),
    val cloudSynced: Boolean = true,
    val syncNote: String = ""
)

object AdminCloudRepository {

    suspend fun loadLocalSnapshot(context: Context): AdminDashboardSnapshot = withContext(Dispatchers.IO) {
        val db = OzaraDatabase.getInstance(context)
        val localUsers = runCatching {
            db.directoryDao().getAll()
                .filterNot { com.ozara.plus.utils.OzaraRepository.isSyntheticFakeUid(it.uid) }
                .map { d ->
                    AdminCloudUser(
                        uid = d.uid,
                        displayName = d.displayName.ifBlank { "Member" },
                        username = d.username.ifBlank { "user" },
                        email = "",
                        ozaraNumberFormatted = d.ozaraNumberFormatted,
                        countryCode = d.countryCode.ifBlank { "UG" },
                        isBanned = d.isBlocked,
                        isSuspended = d.isSuspended,
                        suspendedReason = "",
                        isVerified = d.isVerified,
                        installedAppVersion = ""
                    )
                }
        }.getOrDefault(emptyList())
        val localStatuses = runCatching {
            db.statusDao().getAllActiveSync().map { s ->
                AdminCloudStatus(
                    id = s.id,
                    userId = s.userId,
                    username = s.username.ifBlank { "Member" },
                    caption = s.caption.ifBlank { s.overlayText },
                    mediaType = s.mediaType.ifBlank { "TEXT" },
                    mediaUrl = s.mediaLocalPath
                )
            }
        }.getOrDefault(emptyList())
        AdminDashboardSnapshot(
            users = localUsers,
            groups = emptyList(),
            statuses = localStatuses,
            messages = emptyList(),
            watchRooms = emptyList(),
            announcements = emptyList(),
            countryModes = OzaraCountryControl.allCountryModes.value,
            appUpdateConfig = null,
            cloudSynced = false,
            syncNote = "Syncing live cloud data..."
        )
    }

    suspend fun loadSnapshot(context: Context): AdminDashboardSnapshot = withContext(Dispatchers.IO) {
        val fs = OzaraFirebase.firestore(context)
        val errors = mutableListOf<String>()
        val timeoutMs = 8_000L

        val localFallback = loadLocalSnapshot(context)

        coroutineScope {
            val countryJob = async {
                withTimeoutOrNull(timeoutMs) {
                    runCatching { OzaraCountryControl.refreshForCountry(context, "UG") }
                }
            }
            val dirJob = async {
                withTimeoutOrNull(timeoutMs) {
                    runCatching {
                        fs.collection("directory").limit(200).get().await().documents.associateBy { it.id }
                    }.onFailure { errors.add("directory: ${it.localizedMessage ?: "error"}") }.getOrNull()
                }
            }
            val usersDocsJob = async {
                withTimeoutOrNull(timeoutMs) {
                    runCatching {
                        fs.collection("users").limit(200).get().await().documents
                    }.onFailure { errors.add("users: ${it.localizedMessage ?: "error"}") }.getOrNull()
                }
            }
            val chatsJob = async {
                withTimeoutOrNull(timeoutMs) {
                    runCatching {
                        fs.collection("chats").limit(100).get().await().documents
                    }.onFailure { errors.add("chats: ${it.localizedMessage ?: "error"}") }.getOrNull()
                }
            }
            val statusesJob = async {
                withTimeoutOrNull(timeoutMs) {
                    runCatching {
                        fs.collection("statuses").whereEqualTo("active", true).limit(100).get().await().documents.map { d ->
                            AdminCloudStatus(
                                id = d.id,
                                userId = d.getString("userId").orEmpty(),
                                username = d.getString("username").orEmpty().ifBlank { "Member" },
                                caption = d.getString("caption").orEmpty().ifBlank { d.getString("overlayText").orEmpty() },
                                mediaType = d.getString("mediaType").orEmpty().ifBlank { "TEXT" },
                                mediaUrl = d.getString("mediaUrl").orEmpty()
                            )
                        }
                    }.getOrNull()
                }
            }
            val watchJob = async {
                withTimeoutOrNull(timeoutMs) {
                    runCatching {
                        fs.collection("watchTogetherRooms").whereEqualTo("active", true).limit(30).get().await().documents.map { d ->
                            val parts = (d.get("participantUids") as? List<*>)?.size ?: 1
                            AdminWatchRoom(
                                id = d.id,
                                channelId = d.getString("channelId").orEmpty(),
                                channelName = d.getString("channelName").orEmpty().ifBlank { "Live Stream" },
                                hostName = d.getString("hostName").orEmpty().ifBlank { "Host" },
                                viewersCount = parts
                            )
                        }
                    }.getOrNull()
                }
            }
            val annJob = async {
                withTimeoutOrNull(timeoutMs) {
                    runCatching {
                        fs.collection("announcements").limit(30).get().await().documents.map { doc ->
                            AdminAnnouncement(
                                id = doc.id,
                                title = doc.getString("title").orEmpty().ifBlank { "OZARA+ Official" },
                                body = doc.getString("body").orEmpty(),
                                targetCountry = doc.getString("targetCountry").orEmpty().ifBlank { "ALL" }
                            )
                        }
                    }.getOrNull()
                }
            }
            val appUpdateJob = async {
                withTimeoutOrNull(timeoutMs) {
                    runCatching { OzaraAppUpdateManager.fetchRemoteUpdateConfig(context) }.getOrNull()
                }
            }
            val linkRulesJob = async {
                withTimeoutOrNull(timeoutMs) {
                    runCatching { OzaraLinkModeration.refreshRules(context) }.getOrNull()
                }
            }
            val linkEventsJob = async {
                withTimeoutOrNull(timeoutMs) {
                    runCatching { OzaraLinkModeration.fetchRecentEvents(context) }.getOrNull()
                }
            }
            val auditJob = async {
                withTimeoutOrNull(timeoutMs) {
                    runCatching {
                        fs.collection("adminAuditLogs").limit(80).get().await().documents.map { doc ->
                            AdminAuditLog(
                                id = doc.id,
                                action = doc.getString("action").orEmpty(),
                                targetType = doc.getString("targetType").orEmpty(),
                                targetId = doc.getString("targetId").orEmpty(),
                                details = doc.getString("details").orEmpty(),
                                adminEmail = doc.getString("adminEmail").orEmpty(),
                                createdAtMs = doc.getTimestamp("createdAt")?.toDate()?.time ?: 0L
                            )
                        }.sortedByDescending { it.createdAtMs }
                    }.getOrNull()
                }
            }

            countryJob.await()
            val dirMap = dirJob.await() ?: emptyMap()
            val userDocs = usersDocsJob.await()
            val chatDocs = chatsJob.await() ?: emptyList()

            val users = if (userDocs != null) {
                userDocs.mapNotNull { doc ->
                    if (com.ozara.plus.utils.OzaraRepository.isSyntheticFakeUid(doc.id)) return@mapNotNull null
                    val dir = dirMap[doc.id]
                    val verified = (doc.getBoolean("hasBlueTick") == true) ||
                        (doc.getBoolean("isVerified") == true) ||
                        (dir?.getBoolean("verifiedBlackStar") == true)
                    AdminCloudUser(
                        uid = doc.id,
                        displayName = doc.getString("displayName").orEmpty().ifBlank { "Member" },
                        username = doc.getString("username").orEmpty().ifBlank { "user" },
                        email = doc.getString("email").orEmpty(),
                        ozaraNumberFormatted = doc.getString("ozaraNumberFormatted").orEmpty(),
                        countryCode = doc.getString("countryCode").orEmpty().ifBlank { "UG" },
                        isBanned = doc.getBoolean("isBanned") == true,
                        isSuspended = doc.getBoolean("isSuspended") == true,
                        suspendedReason = doc.getString("suspendedReason").orEmpty(),
                        isVerified = verified,
                        installedAppVersion = doc.getString("installedAppVersion").orEmpty()
                    )
                }
            } else {
                localFallback.users
            }

            val groups = chatDocs.filter { doc ->
                val type = doc.getString("chatType").orEmpty()
                val kind = doc.getString("kind").orEmpty()
                type == "GROUP" || kind == "GROUP" || kind == "CHANNEL" || kind == "COMMUNITY"
            }.map { doc ->
                val members = (doc.get("memberUids") as? List<*>)?.size ?: 0
                AdminCloudGroup(
                    chatId = doc.id,
                    title = doc.getString("title").orEmpty().ifBlank { "Group" },
                    chatType = doc.getString("kind").orEmpty().ifBlank { doc.getString("chatType").orEmpty() },
                    memberCount = members,
                    isSuspended = doc.getBoolean("isSuspended") == true,
                    isBlocked = doc.getBoolean("blocked") == true,
                    isVerified = doc.getBoolean("verified") == true
                )
            }

            val cloudMessages = chatDocs.take(10).map { chatDoc ->
                async {
                    val chatTitle = chatDoc.getString("title").orEmpty().ifBlank { chatDoc.id.take(12) }
                    withTimeoutOrNull(5_000L) {
                        runCatching {
                            val msgs = fs.collection("chats").document(chatDoc.id)
                                .collection("messages")
                                .orderBy("createdAtMs", Query.Direction.DESCENDING)
                                .limit(5)
                                .get()
                                .await()
                            msgs.documents.map { m ->
                                val txt = m.getString("text").orEmpty().ifBlank {
                                    m.getString("messageType").orEmpty().ifBlank { "Media" }
                                }
                                AdminCloudMessage(
                                    chatId = chatDoc.id,
                                    chatTitle = chatTitle,
                                    msgId = m.id,
                                    senderName = m.getString("senderName").orEmpty().ifBlank { "Member" },
                                    text = txt
                                )
                            }
                        }.getOrDefault(emptyList())
                    } ?: emptyList()
                }
            }.awaitAll().flatten()

            val statuses = statusesJob.await() ?: localFallback.statuses
            val watchRooms = watchJob.await() ?: emptyList()
            val announcements = annJob.await() ?: emptyList()
            val appUpdateConfig = appUpdateJob.await()
            val linkRules = linkRulesJob.await() ?: emptyList()
            val linkEvents = linkEventsJob.await() ?: emptyList()
            val auditLogs = auditJob.await() ?: emptyList()

            val syncOk = userDocs != null
            val note = when {
                errors.isNotEmpty() -> "Cloud sync warning: ${errors.first()} (showing available data)"
                !syncOk -> "Cloud timed out — showing cached data. Tap ✓ to retry."
                else -> ""
            }

            AdminDashboardSnapshot(
                users = users,
                groups = groups,
                statuses = statuses,
                messages = cloudMessages,
                watchRooms = watchRooms,
                announcements = announcements,
                countryModes = OzaraCountryControl.allCountryModes.value,
                appUpdateConfig = appUpdateConfig,
                linkRules = linkRules,
                linkEvents = linkEvents,
                auditLogs = auditLogs,
                cloudSynced = syncOk,
                syncNote = note
            )
        }
    }

    suspend fun setUserBlueTick(context: Context, targetUid: String, verified: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val fs = OzaraFirebase.firestore(context)
                fs.collection("users").document(targetUid).set(
                    mapOf(
                        "hasBlueTick" to verified,
                        "isVerified" to verified,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                ).await()
                fs.collection("directory").document(targetUid).set(
                    mapOf(
                        "verifiedBlackStar" to verified,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                ).await()
                val db = OzaraDatabase.getInstance(context)
                db.directoryDao().setVerified(targetUid, verified)
                db.chatDao().setPeerVerified(targetUid, verified)
                logAdminAction(
                    context,
                    if (verified) "BLUETICK_GRANTED" else "BLUETICK_REMOVED",
                    "USER",
                    targetUid,
                    "verified=$verified"
                )
                true
            }.getOrDefault(false)
        }

    suspend fun updateUserModeration(
        context: Context,
        targetUid: String,
        suspend: Boolean? = null,
        ban: Boolean? = null,
        reason: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val fs = OzaraFirebase.firestore(context)
            val userUpdates = mutableMapOf<String, Any>(
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (suspend != null) {
                userUpdates["isSuspended"] = suspend
                userUpdates["suspendedReason"] = if (suspend) reason.ifBlank { "Temporarily suspended from posting" } else ""
            }
            if (ban != null) {
                userUpdates["isBanned"] = ban
                userUpdates["bannedReason"] = if (ban) reason.ifBlank { "Permanently banned by administrator" } else ""
            }
            fs.collection("users").document(targetUid).set(userUpdates, SetOptions.merge()).await()

            val dirStatus = when {
                ban == true -> "BANNED"
                suspend == true -> "SUSPENDED"
                else -> "ACTIVE"
            }
            if (ban != null || suspend != null) {
                fs.collection("directory").document(targetUid).set(
                    mapOf(
                        "accountStatus" to dirStatus,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                ).await()
            }
            val act = when {
                ban == true -> "USER_BANNED"
                ban == false -> "USER_UNBANNED"
                suspend == true -> "USER_SUSPENDED"
                suspend == false -> "USER_UNSUSPENDED"
                else -> "USER_UPDATED"
            }
            logAdminAction(context, act, "USER", targetUid, reason.ifBlank { dirStatus })
            true
        }.getOrDefault(false)
    }

    suspend fun updateGroupModeration(
        context: Context,
        chatId: String,
        suspend: Boolean? = null,
        ban: Boolean? = null,
        newTitle: String? = null,
        reason: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val fs = OzaraFirebase.firestore(context)
            val updates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
            if (suspend != null) {
                updates["isSuspended"] = suspend
                updates["suspendedReason"] = if (suspend) reason.ifBlank { "Group posting paused by admin" } else ""
            }
            if (ban != null) {
                updates["blocked"] = ban
                updates["suspendedReason"] = if (ban) reason.ifBlank { "Group blocked by admin" } else ""
            }
            if (!newTitle.isNullOrBlank()) {
                updates["title"] = newTitle.trim()
            }
            fs.collection("chats").document(chatId).update(updates).await()
            if (suspend != null) {
                OzaraDatabase.getInstance(context).chatDao()
                    .setThreadSuspended(chatId, suspend, reason)
            }
            true
        }.getOrDefault(false)
    }

    suspend fun deleteGroup(context: Context, chatId: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            OzaraFirebase.firestore(context).collection("chats").document(chatId).delete().await()
            OzaraDatabase.getInstance(context).chatDao().deleteThread(chatId)
            true
        }.getOrDefault(false)
    }

    suspend fun editStatusCaption(context: Context, statusId: String, newCaption: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                OzaraFirebase.firestore(context).collection("statuses").document(statusId).update(
                    mapOf(
                        "caption" to newCaption.trim(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                OzaraDatabase.getInstance(context).statusDao().updateCaption(statusId, newCaption.trim())
                true
            }.getOrDefault(false)
        }

    suspend fun deleteStatus(context: Context, statusId: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            OzaraFirebase.firestore(context).collection("statuses").document(statusId).delete().await()
            OzaraDatabase.getInstance(context).statusDao().deleteById(statusId)
            true
        }.getOrDefault(false)
    }

    suspend fun editMessageText(context: Context, chatId: String, msgId: String, newText: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                OzaraFirebase.firestore(context)
                    .collection("chats").document(chatId)
                    .collection("messages").document(msgId)
                    .update(
                        mapOf(
                            "text" to newText.trim(),
                            "isEdited" to true,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                OzaraDatabase.getInstance(context).chatDao().editMessage(msgId, newText.trim())
                true
            }.getOrDefault(false)
        }

    suspend fun deleteMessage(context: Context, chatId: String, msgId: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                OzaraFirebase.firestore(context)
                    .collection("chats").document(chatId)
                    .collection("messages").document(msgId)
                    .delete().await()
                OzaraDatabase.getInstance(context).chatDao().softDeleteMessage(msgId)
                true
            }.getOrDefault(false)
        }

    suspend fun endWatchRoom(context: Context, roomId: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            OzaraFirebase.firestore(context).collection("watchTogetherRooms").document(roomId).delete().await()
            true
        }.getOrDefault(false)
    }

    suspend fun publishTvCatalogToCloud(context: Context): Boolean = withContext(Dispatchers.IO) {
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        if (uid.isBlank()) return@withContext false
        runCatching {
            val payload = LiveTvCatalog.buildCloudCatalogMap().toMutableMap()
            payload["updatedBy"] = uid
            payload["updatedAt"] = FieldValue.serverTimestamp()
            OzaraFirebase.firestore(context)
                .collection("appConfig")
                .document("tvCatalog")
                .set(payload, SetOptions.merge())
                .await()
            true
        }.getOrDefault(false)
    }

    suspend fun publishAppUpdate(
        context: Context,
        versionName: String,
        whatsNew: String,
        gdriveUrl: String,
        forceUpdate: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        if (uid.isBlank()) return@withContext false
        runCatching {
            OzaraFirebase.firestore(context)
                .collection("appConfig")
                .document("appUpdate")
                .set(
                    mapOf(
                        "versionName" to versionName.trim(),
                        "whatsNew" to whatsNew.trim(),
                        "gdriveUrl" to gdriveUrl.trim(),
                        "forceUpdate" to forceUpdate,
                        "active" to true,
                        "publishedBy" to uid,
                        "minCurrentVersion" to BuildConfig.VERSION_NAME,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                ).await()
            true
        }.getOrDefault(false)
    }

    suspend fun deleteAppUpdate(context: Context): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            OzaraFirebase.firestore(context)
                .collection("appConfig")
                .document("appUpdate")
                .delete()
                .await()
            true
        }.getOrDefault(false)
    }

    suspend fun postOfficialAdminStatus(
        context: Context,
        text: String,
        bgColorHex: String
    ): Boolean = withContext(Dispatchers.IO) {
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        if (uid.isBlank()) return@withContext false
        runCatching {
            val now = System.currentTimeMillis()
            val statusId = "st_admin_${now}_${UUID.randomUUID().toString().take(5)}"
            val expMs = now + 24L * 3600L * 1000L
            val entity = StatusEntity(
                id = statusId,
                userId = uid,
                username = "OZARA+ Official",
                caption = text.trim(),
                mediaType = "TEXT",
                bgColorHex = bgColorHex,
                isVerified = true,
                isViewed = false,
                createdAtMs = now,
                expiresAtMs = expMs
            )
            OzaraDatabase.getInstance(context).statusDao().upsert(entity)
            OzaraFirebase.firestore(context).collection("statuses").document(statusId).set(
                mapOf(
                    "id" to statusId,
                    "userId" to uid,
                    "username" to "OZARA+ Official",
                    "userAvatarUrl" to "",
                    "isVerified" to true,
                    "caption" to text.trim(),
                    "mediaType" to "TEXT",
                    "mediaUrl" to "",
                    "bgColorHex" to bgColorHex,
                    "overlayText" to "",
                    "overlayColorHex" to "#FFFFFF",
                    "privacyMode" to "MY_CONTACTS",
                    "active" to true,
                    "viewerUids" to emptyList<String>(),
                    "viewerTimes" to emptyMap<String, Any>(),
                    "likedByUids" to emptyList<String>(),
                    "likeCount" to 0,
                    "expiresAt" to com.google.firebase.Timestamp(java.util.Date(expMs)),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            logAdminAction(context, "OFFICIAL_STATUS_POSTED", "STATUS", statusId, text.take(80))
            true
        }.getOrDefault(false)
    }

    suspend fun createOfficialChannel(
        context: Context,
        title: String,
        description: String,
        isPublic: Boolean,
        verified: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        val user = runCatching { Firebase.auth.currentUser }.getOrNull()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        val cleanTitle = title.trim()
        if (cleanTitle.length < 3) {
            return@withContext Result.failure(IllegalArgumentException("Channel name must be at least 3 characters"))
        }
        val chatId = "ch_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val cleanDesc = description.trim().ifBlank { "Official OZARA+ Channel" }
        runCatching {
            OzaraFirebase.firestore(context).collection("chats").document(chatId).set(
                mapOf(
                    "chatType" to "GROUP",
                    "kind" to "CHANNEL",
                    "title" to cleanTitle,
                    "description" to cleanDesc,
                    "ownerId" to user.uid,
                    "createdBy" to user.uid,
                    "memberUids" to listOf(user.uid),
                    "adminUids" to listOf(user.uid),
                    "whoCanSend" to "ADMINS",
                    "isPublic" to isPublic,
                    "verified" to verified,
                    "blocked" to false,
                    "isSuspended" to false,
                    "lastMessagePreview" to cleanDesc,
                    "lastSenderId" to user.uid,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            logAdminAction(context, "CHANNEL_CREATED", "CHANNEL", chatId, "$cleanTitle (verified=$verified, public=$isPublic)")
            if (OzaraSupabaseClient.isConfigured()) {
                val arr = JSONArray().put(
                    JSONObject().apply {
                        put("chat_id", chatId)
                        put("title", cleanTitle)
                        put("chat_type", "CHANNEL")
                        put("description", cleanDesc)
                        put("member_count", 1)
                        put("is_public", isPublic)
                        put("is_verified", verified)
                        put("is_suspended", false)
                        put("is_blocked", false)
                    }
                )
                runCatching { OzaraSupabaseClient.upsertRows("ozara_channels", arr, onConflict = "chat_id") }
            }
            chatId
        }
    }

    suspend fun setGroupBlueTick(context: Context, chatId: String, verified: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                OzaraFirebase.firestore(context).collection("chats").document(chatId).update(
                    mapOf(
                        "verified" to verified,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                logAdminAction(
                    context,
                    if (verified) "CHANNEL_BLUETICK_GRANTED" else "CHANNEL_BLUETICK_REMOVED",
                    "CHANNEL",
                    chatId,
                    "verified=$verified"
                )
                true
            }.getOrDefault(false)
        }

    suspend fun updateUserDisplayName(context: Context, targetUid: String, newName: String): Boolean =
        withContext(Dispatchers.IO) {
            val clean = newName.trim().take(25)
            if (clean.length < 3) return@withContext false
            runCatching {
                val fs = OzaraFirebase.firestore(context)
                fs.collection("users").document(targetUid).set(
                    mapOf("displayName" to clean, "updatedAt" to FieldValue.serverTimestamp()),
                    SetOptions.merge()
                ).await()
                fs.collection("directory").document(targetUid).set(
                    mapOf("displayName" to clean, "updatedAt" to FieldValue.serverTimestamp()),
                    SetOptions.merge()
                ).await()
                logAdminAction(context, "USER_RENAMED", "USER", targetUid, "New name: $clean")
                true
            }.getOrDefault(false)
        }

    suspend fun logAdminAction(
        context: Context,
        action: String,
        targetType: String,
        targetId: String,
        details: String
    ) = withContext(Dispatchers.IO) {
        val user = runCatching { Firebase.auth.currentUser }.getOrNull() ?: return@withContext
        val email = user.email.orEmpty()
        if (!OzaraCountryControl.isBossAdminEmail(email)) return@withContext
        val logId = "aud_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        runCatching {
            OzaraFirebase.firestore(context).collection("adminAuditLogs").document(logId).set(
                mapOf(
                    "action" to action,
                    "targetType" to targetType,
                    "targetId" to targetId,
                    "details" to details.take(400),
                    "adminEmail" to email,
                    "adminUid" to user.uid,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }
        OzaraSupabaseClient.mirrorSingleAuditLog(logId, action, targetType, targetId, details, email)
    }

    private fun buildSupabasePayloads(snapshot: AdminDashboardSnapshot): List<Triple<String, JSONArray, String>> {
        val usersArr = JSONArray()
        snapshot.users.forEach { u ->
            usersArr.put(JSONObject().apply {
                put("uid", u.uid)
                put("username", u.username)
                put("display_name", u.displayName)
                put("email", u.email)
                put("ozara_number", u.ozaraNumberFormatted)
                put("country_code", u.countryCode)
                put("is_verified", u.isVerified)
                put("is_suspended", u.isSuspended)
                put("is_banned", u.isBanned)
                put("suspended_reason", u.suspendedReason)
                put("app_version", u.installedAppVersion)
            })
        }

        val chArr = JSONArray()
        snapshot.groups.forEach { g ->
            chArr.put(JSONObject().apply {
                put("chat_id", g.chatId)
                put("title", g.title)
                put("chat_type", g.chatType)
                put("member_count", g.memberCount)
                put("is_public", true)
                put("is_verified", g.isVerified)
                put("is_suspended", g.isSuspended)
                put("is_blocked", g.isBlocked)
            })
        }

        val tvArr = JSONArray()
        LiveTvCatalog.allAvailableChannels().forEach { ch ->
            tvArr.put(JSONObject().apply {
                put("id", ch.id)
                put("name", ch.name)
                put("stream_uri", ch.streamUri)
                put("category", ch.category.name)
                put("country", ch.country)
                put("logo_url", ch.logoUrl)
                put("enabled", LiveTvCatalog.isChannelEnabled(ch.id))
            })
        }

        val linkArr = JSONArray()
        snapshot.linkRules.forEach { r ->
            linkArr.put(JSONObject().apply {
                put("id", r.id)
                put("pattern", r.pattern)
                put("host", r.host)
                put("status", r.status.name)
                put("reason", r.reason)
                put("hit_count", r.hitCount)
            })
        }

        val annArr = JSONArray()
        snapshot.announcements.forEach { a ->
            annArr.put(JSONObject().apply {
                put("id", a.id)
                put("title", a.title)
                put("body", a.body)
                put("target_country", a.targetCountry)
            })
        }

        val audArr = JSONArray()
        snapshot.auditLogs.forEach { l ->
            audArr.put(JSONObject().apply {
                put("id", l.id)
                put("action", l.action)
                put("target_type", l.targetType)
                put("target_id", l.targetId)
                put("details", l.details)
                put("admin_email", l.adminEmail)
            })
        }

        return listOf(
            Triple("ozara_users", usersArr, "uid"),
            Triple("ozara_channels", chArr, "chat_id"),
            Triple("ozara_tv_channels", tvArr, "id"),
            Triple("ozara_blocked_links", linkArr, "id"),
            Triple("ozara_announcements", annArr, "id"),
            Triple("ozara_admin_audit_logs", audArr, "id")
        )
    }

    suspend fun syncAllToSupabase(context: Context, snapshot: AdminDashboardSnapshot): List<String> =
        withContext(Dispatchers.IO) {
            OzaraSupabaseClient.init(context)
            val enabledSlots = com.ozara.plus.supabase.OzaraSupabaseServerPool.getConfiguredEnabledSlots(context)
            if (enabledSlots.isEmpty()) {
                return@withContext listOf("Add a Supabase server slot below (or set SUPABASE_URL & SUPABASE_ANON_KEY in AI Studio Secrets).")
            }
            buildSupabasePayloads(snapshot).map { (table, arr, pk) ->
                OzaraSupabaseClient.upsertRows(table, arr, pk, context).message
            }
        }

    suspend fun syncAllToAllEnabledSlots(context: Context, snapshot: AdminDashboardSnapshot): List<String> =
        withContext(Dispatchers.IO) {
            OzaraSupabaseClient.init(context)
            val slots = com.ozara.plus.supabase.OzaraSupabaseServerPool.getConfiguredEnabledSlots(context)
            if (slots.isEmpty()) {
                return@withContext listOf("No enabled Supabase slots configured yet.")
            }
            val payloads = buildSupabasePayloads(snapshot)
            val out = mutableListOf<String>()
            slots.forEach { slot ->
                out.add("— ${slot.label} (${slot.displayHost()}) —")
                payloads.forEach { (table, arr, pk) ->
                    out.add(OzaraSupabaseClient.upsertRowsToSlot(slot, table, arr, pk, context).message)
                }
            }
            out
        }
}
