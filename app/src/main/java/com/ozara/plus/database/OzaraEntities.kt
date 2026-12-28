package com.ozara.plus.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "accounts",
    indices = [
        Index(value = ["username"], unique = true),
        Index(value = ["ozaraNumber"])
    ]
)
data class AccountEntity(
    @PrimaryKey val uid: String,
    val username: String,
    val displayName: String,
    val email: String = "",
    val googleId: String = "",
    val profilePicUrl: String = "",
    val bio: String = "Hey, I'm on OZARA+",
    val ozaraNumber: String = "",
    val ozaraNumberFormatted: String = "",
    val ozaraCountryCode: String = "+256",
    val country: String = "Uganda",
    val countryCode: String = "UG",
    val language: String = "en", // en, lg, sw
    val numberFindPrivacy: String = "EVERYONE", // EVERYONE, CONTACTS, NOBODY
    val showNumberInGroups: Boolean = true,
    val isProfileComplete: Boolean = true,
    val postsCount: Int = 0,
    val followersCount: Int = 0,
    val followingCount: Int = 0,
    val showOnlineStatus: Boolean = true,
    val readReceipts: Boolean = true,
    val vpsSyncEnabled: Boolean = true,
    val twoStepEnabled: Boolean = false,
    val fingerprintLockEnabled: Boolean = false,
    val fontSizeMode: String = "MEDIUM", // SMALL(13sp), MEDIUM(15sp), LARGE(17sp)
    val usernameEditedOnce: Boolean = false,
    val isVerified: Boolean = false,
    val isAdmin: Boolean = false,
    val isSuspended: Boolean = false,
    val suspendedReason: String = "",
    val installedAppVersion: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "chat_threads",
    indices = [Index(value = ["lastMessageTimeMs"]), Index(value = ["chatFolder"])]
)
data class ChatThreadEntity(
    @PrimaryKey val chatId: String,
    val peerUid: String,
    val peerName: String,
    val peerHandle: String,
    val peerOzaraNumber: String = "",
    val peerAvatarUrl: String = "",
    val lastMessage: String = "",
    val lastMessageTimeMs: Long = System.currentTimeMillis(),
    val unreadCount: Int = 0,
    val isOnline: Boolean = false,
    val isTyping: Boolean = false,
    val isGroup: Boolean = false,
    val isChannel: Boolean = false,
    val isBot: Boolean = false,
    val isCommunity: Boolean = false,
    val isUniversal: Boolean = false,
    val isArchived: Boolean = false,
    val isSavedMessages: Boolean = false,
    val isSecretChat: Boolean = false,
    val isPinned: Boolean = false,
    val isMuted: Boolean = false,
    val isBlocked: Boolean = false,
    @androidx.room.ColumnInfo(name = "isVerified") val isPeerVerified: Boolean = false,
    val isSuspended: Boolean = false,
    val suspendedReason: String = "",
    val chatFolder: String = "PERSONAL", // PERSONAL, GROUPS, CHANNELS, BOTS
    val memberCount: Int = 2,
    val draftText: String = "",
    val pinnedMessageText: String = "",
    val disappearingSeconds: Int = 0, // 0, 86400 (24h), 604800 (7d), 7776000 (90d)
    val lastSeenText: String = ""
)

@Entity(
    tableName = "ozara_directory",
    indices = [
        Index(value = ["ozaraNumber"]),
        Index(value = ["username"])
    ]
)
data class OzaraDirectoryEntity(
    @PrimaryKey val uid: String,
    val displayName: String,
    val username: String,
    val avatarUrl: String = "",
    val bio: String = "Hey, I'm on OZARA+",
    val ozaraNumber: String,
    val ozaraNumberFormatted: String,
    val ozaraCountryCode: String = "+256",
    val country: String = "Uganda",
    val countryCode: String = "UG",
    val numberFindPrivacy: String = "EVERYONE", // EVERYONE, CONTACTS, NOBODY
    val isBlocked: Boolean = false,
    val isVerified: Boolean = false,
    val isSuspended: Boolean = false,
    val isOnline: Boolean = false,
    val lastSeenText: String = ""
)

@Entity(
    tableName = "chat_messages",
    indices = [Index(value = ["chatId", "createdAtMs"])]
)
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val chatId: String,
    val senderId: String,
    val senderName: String,
    val text: String,
    val messageType: String = "TEXT", // TEXT, IMAGE, VIDEO, AUDIO, FILE, LOCATION, CONTACT, POLL, STICKER, BIZ_PAY
    val mediaLocalPath: String = "",
    val extraJson: String = "",
    val replyToId: String = "",
    val replyToSender: String = "",
    val replyToPreview: String = "",
    val isForwarded: Boolean = false,
    val isEdited: Boolean = false,
    val isDeleted: Boolean = false,
    val isStarred: Boolean = false,
    val reactionEmoji: String = "",
    val reactionCount: Int = 0,
    val viewCount: Int = 1,
    val scheduledAtMs: Long = 0L,
    val expiresAtMs: Long = 0L,
    val pendingSync: Boolean = false,
    val deliveryState: String = "READ", // SENT_SINGLE, DELIVERED, READ
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "statuses",
    indices = [Index(value = ["createdAtMs"])]
)
data class StatusEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val username: String,
    val userAvatarUrl: String = "",
    val caption: String = "",
    val mediaType: String = "TEXT", // TEXT, IMAGE, VIDEO
    val mediaLocalPath: String = "",
    val bgColorHex: String = "#1565C0",
    val filterMode: String = "NORMAL", // NORMAL, BRIGHT, BW, BLUE
    val overlayText: String = "",
    val overlayColorHex: String = "#FFFFFF",
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 60_000L,
    val isMutedVideo: Boolean = false,
    val privacyMode: String = "MY_CONTACTS", // MY_CONTACTS, EXCEPT, ONLY_SHARE
    val pendingSync: Boolean = false,
    val isVerified: Boolean = false,
    val isViewed: Boolean = false,
    val isLiked: Boolean = false,
    val likesCount: Int = 0,
    val viewsCount: Int = 1,
    val songTitle: String = "",
    val songArtist: String = "",
    val songPreviewUrl: String = "",
    val songArtworkUrl: String = "",
    val songTrackId: String = "",
    val songStartMs: Long = 0L,
    val musicVolume: Int = 80,
    val videoVolume: Int = 100,
    val createdAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long = System.currentTimeMillis() + 24L * 3600L * 1000L
)

@Entity(
    tableName = "call_logs",
    indices = [Index(value = ["timestampMs"])]
)
data class CallLogEntity(
    @PrimaryKey val id: String,
    val peerUid: String,
    val peerName: String,
    val peerAvatarUrl: String = "",
    val callType: String = "VOICE", // VOICE, VIDEO
    val direction: String = "OUTGOING", // OUTGOING, INCOMING, MISSED
    val durationSec: Int = 0,
    val timestampMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "stickers",
    indices = [Index(value = ["packName"])]
)
data class StickerEntity(
    @PrimaryKey val id: String,
    val packName: String,
    val imagePath: String,
    val label: String = "Sticker",
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "browser_downloads",
    indices = [Index(value = ["timestampMs"])]
)
data class BrowserDownloadEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val url: String,
    val mimeType: String,
    val timestampMs: Long = System.currentTimeMillis()
)
