package com.ozara.plus.utils

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.ozara.plus.database.ChatMessageEntity
import com.ozara.plus.database.ChatThreadEntity
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.database.StickerEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class LocalBackupStats(
    val threadsCount: Int,
    val messagesCount: Int,
    val stickersCount: Int
)

/**
 * Full WhatsApp-style phone-local backup & restore for chats, messages, and stickers,
 * plus saving chat media directly to the phone's Downloads/Ozara folder.
 */
object ChatLocalBackupHelper {

    private const val SNAPSHOT_DIR = "backups"
    private const val SNAPSHOT_FILE = "ozara_phone_backup.json"

    fun getLocalSnapshotFile(context: Context): File {
        val dir = File(context.filesDir, SNAPSHOT_DIR).apply { mkdirs() }
        return File(dir, SNAPSHOT_FILE)
    }

    suspend fun exportFullBackupJson(context: Context): Pair<String, LocalBackupStats> =
        withContext(Dispatchers.IO) {
            val db = OzaraDatabase.getInstance(context)
            val threads = db.chatDao().getAllThreadsSync()
            val messages = db.chatDao().getAllMessagesSync()
            val stickers = db.stickerDao().getAllStickersSync()

            val now = System.currentTimeMillis()
            val root = JSONObject().apply {
                put("app", "OZARA+")
                put("formatVersion", 2)
                put("storageModel", "WHATSAPP_PHONE_FIRST")
                put("exportedAtMs", now)
                put("threadsCount", threads.size)
                put("messagesCount", messages.size)
                put("stickersCount", stickers.size)

                put("threads", JSONArray().apply {
                    threads.forEach { t ->
                        put(JSONObject().apply {
                            put("chatId", t.chatId)
                            put("peerUid", t.peerUid)
                            put("peerName", t.peerName)
                            put("peerHandle", t.peerHandle)
                            put("peerOzaraNumber", t.peerOzaraNumber)
                            put("peerAvatarUrl", t.peerAvatarUrl)
                            put("lastMessage", t.lastMessage)
                            put("lastMessageTimeMs", t.lastMessageTimeMs)
                            put("unreadCount", t.unreadCount)
                            put("isOnline", t.isOnline)
                            put("isGroup", t.isGroup)
                            put("isChannel", t.isChannel)
                            put("isCommunity", t.isCommunity)
                            put("isArchived", t.isArchived)
                            put("isSavedMessages", t.isSavedMessages)
                            put("isSecretChat", t.isSecretChat)
                            put("isPinned", t.isPinned)
                            put("isMuted", t.isMuted)
                            put("isBlocked", t.isBlocked)
                            put("isPeerVerified", t.isPeerVerified)
                            put("chatFolder", t.chatFolder)
                            put("memberCount", t.memberCount)
                            put("draftText", t.draftText)
                            put("pinnedMessageText", t.pinnedMessageText)
                            put("disappearingSeconds", t.disappearingSeconds)
                            put("lastSeenText", t.lastSeenText)
                        })
                    }
                })

                put("messages", JSONArray().apply {
                    messages.forEach { m ->
                        put(JSONObject().apply {
                            put("id", m.id)
                            put("chatId", m.chatId)
                            put("senderId", m.senderId)
                            put("senderName", m.senderName)
                            put("text", m.text)
                            put("messageType", m.messageType)
                            put("mediaLocalPath", m.mediaLocalPath)
                            put("extraJson", m.extraJson)
                            put("replyToId", m.replyToId)
                            put("replyToSender", m.replyToSender)
                            put("replyToPreview", m.replyToPreview)
                            put("isForwarded", m.isForwarded)
                            put("isEdited", m.isEdited)
                            put("isDeleted", m.isDeleted)
                            put("isStarred", m.isStarred)
                            put("reactionEmoji", m.reactionEmoji)
                            put("reactionCount", m.reactionCount)
                            put("viewCount", m.viewCount)
                            put("scheduledAtMs", m.scheduledAtMs)
                            put("expiresAtMs", m.expiresAtMs)
                            put("deliveryState", m.deliveryState)
                            put("createdAtMs", m.createdAtMs)
                        })
                    }
                })

                put("stickers", JSONArray().apply {
                    stickers.forEach { s ->
                        put(JSONObject().apply {
                            put("id", s.id)
                            put("packName", s.packName)
                            put("imagePath", s.imagePath)
                            put("label", s.label)
                            put("createdAtMs", s.createdAtMs)
                        })
                    }
                })
            }

            val jsonText = root.toString(2)
            runCatching { getLocalSnapshotFile(context).writeText(jsonText) }
            LocalMessageStorePrefs.recordBackupCompleted(context, messages.size, now)
            jsonText to LocalBackupStats(threads.size, messages.size, stickers.size)
        }

    suspend fun restoreFromBackupJson(context: Context, jsonText: String): LocalBackupStats =
        withContext(Dispatchers.IO) {
            val root = JSONObject(jsonText)
            val db = OzaraDatabase.getInstance(context)
            val chatDao = db.chatDao()
            val stickerDao = db.stickerDao()

            val threadsArr = root.optJSONArray("threads") ?: JSONArray()
            val restoredThreads = mutableListOf<ChatThreadEntity>()
            for (i in 0 until threadsArr.length()) {
                val obj = threadsArr.optJSONObject(i) ?: continue
                val chatId = obj.optString("chatId").trim()
                if (chatId.isBlank()) continue
                restoredThreads += ChatThreadEntity(
                    chatId = chatId,
                    peerUid = obj.optString("peerUid"),
                    peerName = obj.optString("peerName").ifBlank { "Chat" },
                    peerHandle = obj.optString("peerHandle"),
                    peerOzaraNumber = obj.optString("peerOzaraNumber"),
                    peerAvatarUrl = obj.optString("peerAvatarUrl"),
                    lastMessage = obj.optString("lastMessage"),
                    lastMessageTimeMs = obj.optLong("lastMessageTimeMs", System.currentTimeMillis()),
                    unreadCount = obj.optInt("unreadCount", 0),
                    isOnline = obj.optBoolean("isOnline", false),
                    isGroup = obj.optBoolean("isGroup", false),
                    isChannel = obj.optBoolean("isChannel", false),
                    isCommunity = obj.optBoolean("isCommunity", false),
                    isArchived = obj.optBoolean("isArchived", false),
                    isSavedMessages = obj.optBoolean("isSavedMessages", false),
                    isSecretChat = obj.optBoolean("isSecretChat", false),
                    isPinned = obj.optBoolean("isPinned", false),
                    isMuted = obj.optBoolean("isMuted", false),
                    isBlocked = obj.optBoolean("isBlocked", false),
                    isPeerVerified = obj.optBoolean("isPeerVerified", false),
                    chatFolder = obj.optString("chatFolder").ifBlank { "PERSONAL" },
                    memberCount = obj.optInt("memberCount", 2),
                    draftText = obj.optString("draftText"),
                    pinnedMessageText = obj.optString("pinnedMessageText"),
                    disappearingSeconds = obj.optInt("disappearingSeconds", 0),
                    lastSeenText = obj.optString("lastSeenText")
                )
            }
            if (restoredThreads.isNotEmpty()) {
                chatDao.insertThreadsIfAbsent(restoredThreads)
            }

            val msgsArr = root.optJSONArray("messages") ?: JSONArray()
            val restoredMsgs = mutableListOf<ChatMessageEntity>()
            for (i in 0 until msgsArr.length()) {
                val obj = msgsArr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                val chatId = obj.optString("chatId").trim()
                if (id.isBlank() || chatId.isBlank()) continue
                LocalMessageStorePrefs.unmarkDeletedForMe(context, id)
                restoredMsgs += ChatMessageEntity(
                    id = id,
                    chatId = chatId,
                    senderId = obj.optString("senderId"),
                    senderName = obj.optString("senderName").ifBlank { "Member" },
                    text = obj.optString("text"),
                    messageType = obj.optString("messageType").ifBlank { "TEXT" },
                    mediaLocalPath = obj.optString("mediaLocalPath"),
                    extraJson = obj.optString("extraJson"),
                    replyToId = obj.optString("replyToId"),
                    replyToSender = obj.optString("replyToSender"),
                    replyToPreview = obj.optString("replyToPreview"),
                    isForwarded = obj.optBoolean("isForwarded", false),
                    isEdited = obj.optBoolean("isEdited", false),
                    isDeleted = obj.optBoolean("isDeleted", false),
                    isStarred = obj.optBoolean("isStarred", false),
                    reactionEmoji = obj.optString("reactionEmoji"),
                    reactionCount = obj.optInt("reactionCount", 0),
                    viewCount = obj.optInt("viewCount", 1),
                    scheduledAtMs = obj.optLong("scheduledAtMs", 0L),
                    expiresAtMs = obj.optLong("expiresAtMs", 0L),
                    pendingSync = false,
                    deliveryState = obj.optString("deliveryState").ifBlank { "READ" },
                    createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis())
                )
            }
            if (restoredMsgs.isNotEmpty()) {
                chatDao.insertMessagesIfAbsent(restoredMsgs)
            }

            val stickersArr = root.optJSONArray("stickers") ?: JSONArray()
            var stickersCount = 0
            for (i in 0 until stickersArr.length()) {
                val obj = stickersArr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                if (id.isBlank()) continue
                stickerDao.upsert(
                    StickerEntity(
                        id = id,
                        packName = obj.optString("packName").ifBlank { "OZARA" },
                        imagePath = obj.optString("imagePath"),
                        label = obj.optString("label").ifBlank { "Sticker" },
                        createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis())
                    )
                )
                stickersCount++
            }

            LocalBackupStats(restoredThreads.size, restoredMsgs.size, stickersCount)
        }

    suspend fun saveMediaToPhone(
        context: Context,
        sourcePathOrUrl: String,
        messageType: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = sourcePathOrUrl.trim()
            require(clean.isNotBlank()) { "No media attached" }

            val bytes: ByteArray = if (clean.startsWith("http://") || clean.startsWith("https://")) {
                val conn = URL(clean).openConnection() as HttpURLConnection
                conn.connectTimeout = 15_000
                conn.readTimeout = 20_000
                conn.inputStream.use { it.readBytes() }
            } else {
                val file = File(clean)
                require(file.exists()) { "Media file not found on device" }
                file.readBytes()
            }

            val ext = when (messageType) {
                "VIDEO" -> "mp4"
                "AUDIO" -> "m4a"
                "FILE" -> clean.substringAfterLast('.', "bin").take(8).ifBlank { "bin" }
                else -> "jpg"
            }
            val mime = when (ext) {
                "mp4" -> "video/mp4"
                "m4a" -> "audio/mp4"
                "jpg", "jpeg", "png", "webp" -> "image/jpeg"
                else -> "application/octet-stream"
            }
            val fileName = "OZARA_${System.currentTimeMillis()}.$ext"

            // Also keep a guaranteed local copy inside app media store so room messages never lose it
            val appMediaDir = File(context.filesDir, "ozara_media").apply { mkdirs() }
            val localCopy = File(appMediaDir, fileName)
            localCopy.writeBytes(bytes)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/OZARA+")
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                }
            }
            localCopy.absolutePath
        }
    }
}
