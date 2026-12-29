package com.ozara.plus.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts WHERE uid = :uid LIMIT 1")
    fun observeAccount(uid: String): Flow<AccountEntity?>

    @Query("SELECT * FROM accounts ORDER BY createdAt DESC")
    fun observeAllAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE uid = :uid LIMIT 1")
    suspend fun getByUid(uid: String): AccountEntity?

    @Query("SELECT * FROM accounts WHERE LOWER(username) = LOWER(:username) LIMIT 1")
    suspend fun findByUsername(username: String): AccountEntity?

    @Query("SELECT * FROM accounts WHERE ozaraNumber = :ozaraNumber LIMIT 1")
    suspend fun findByOzaraNumber(ozaraNumber: String): AccountEntity?

    @Query("SELECT * FROM accounts ORDER BY createdAt DESC")
    suspend fun getAllAccounts(): List<AccountEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: AccountEntity)

    @Query("DELETE FROM accounts WHERE uid = :uid")
    suspend fun deleteByUid(uid: String)
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_threads ORDER BY isPinned DESC, isUniversal DESC, lastMessageTimeMs DESC")
    fun observeAllThreads(): Flow<List<ChatThreadEntity>>

    @Query("SELECT * FROM chat_threads WHERE chatId = :chatId LIMIT 1")
    fun observeThread(chatId: String): Flow<ChatThreadEntity?>

    @Query("SELECT * FROM chat_threads WHERE chatId = :chatId LIMIT 1")
    suspend fun getThread(chatId: String): ChatThreadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertThread(thread: ChatThreadEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertThreadsIfAbsent(threads: List<ChatThreadEntity>)

    @Query("UPDATE chat_threads SET unreadCount = 0 WHERE chatId = :chatId")
    suspend fun clearUnread(chatId: String)

    @Query("UPDATE chat_threads SET unreadCount = :count WHERE chatId = :chatId")
    suspend fun setUnreadCount(chatId: String, count: Int)

    @Query("UPDATE chat_threads SET isArchived = :archived WHERE chatId = :chatId")
    suspend fun setArchived(chatId: String, archived: Boolean)

    @Query("UPDATE chat_threads SET isPinned = :pinned WHERE chatId = :chatId")
    suspend fun setPinned(chatId: String, pinned: Boolean)

    @Query("UPDATE chat_threads SET isMuted = :muted WHERE chatId = :chatId")
    suspend fun setMuted(chatId: String, muted: Boolean)

    @Query("UPDATE chat_threads SET draftText = :draft WHERE chatId = :chatId")
    suspend fun updateDraft(chatId: String, draft: String)

    @Query("UPDATE chat_threads SET pinnedMessageText = :pinnedText WHERE chatId = :chatId")
    suspend fun updatePinnedMessage(chatId: String, pinnedText: String)

    @Query("UPDATE chat_threads SET disappearingSeconds = :seconds WHERE chatId = :chatId")
    suspend fun updateDisappearingSeconds(chatId: String, seconds: Int)

    @Query("UPDATE chat_threads SET isSecretChat = :secret WHERE chatId = :chatId")
    suspend fun updateSecretMode(chatId: String, secret: Boolean)

    @Query("UPDATE chat_threads SET isBlocked = :blocked WHERE peerUid = :peerUid")
    suspend fun setBlockedByPeerUid(peerUid: String, blocked: Boolean)

    @Query("UPDATE chat_threads SET isVerified = :verified WHERE peerUid = :peerUid")
    suspend fun setPeerVerified(peerUid: String, verified: Boolean)

    @Query("UPDATE chat_threads SET isSuspended = :suspended, suspendedReason = :reason WHERE chatId = :chatId")
    suspend fun setThreadSuspended(chatId: String, suspended: Boolean, reason: String)

    @Query("DELETE FROM chat_threads WHERE chatId = :chatId")
    suspend fun deleteThread(chatId: String)

    @Query("DELETE FROM chat_threads WHERE peerUid LIKE 'peer_%' OR peerUid LIKE 'demo_%' OR peerUid LIKE 'fake_%' OR peerUid LIKE 'test_%' OR peerUid LIKE 'bot_%' OR peerUid LIKE 'em_%' OR peerUid LIKE 'u_%' OR peerUid LIKE 'seed_%'")
    suspend fun deleteSyntheticFakeThreads()

    @Query("SELECT * FROM chat_messages WHERE chatId = :chatId AND (expiresAtMs = 0 OR expiresAtMs > :nowMs) ORDER BY createdAtMs ASC")
    fun observeMessages(chatId: String, nowMs: Long = System.currentTimeMillis()): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE isStarred = 1 AND isDeleted = 0 ORDER BY createdAtMs DESC")
    fun observeStarredMessages(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE pendingSync = 1 ORDER BY createdAtMs ASC")
    suspend fun getPendingMessages(): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages WHERE id = :msgId LIMIT 1")
    suspend fun getMessageById(msgId: String): ChatMessageEntity?

    @Query("SELECT * FROM chat_threads ORDER BY isPinned DESC, isUniversal DESC, lastMessageTimeMs DESC")
    suspend fun getAllThreadsSync(): List<ChatThreadEntity>

    @Query("SELECT COUNT(*) FROM chat_threads")
    suspend fun getThreadsCountSync(): Int

    @Query("SELECT * FROM chat_messages ORDER BY createdAtMs ASC")
    suspend fun getAllMessagesSync(): List<ChatMessageEntity>

    @Query("SELECT COUNT(*) FROM chat_messages")
    suspend fun getMessagesCountSync(): Int

    @Query("SELECT * FROM chat_messages ORDER BY createdAtMs DESC LIMIT 200")
    suspend fun getRecentMessages(): List<ChatMessageEntity>

    @Query("DELETE FROM chat_messages WHERE id = :msgId")
    suspend fun deleteMessageById(msgId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessagesIfAbsent(messages: List<ChatMessageEntity>)

    @Query("UPDATE chat_messages SET deliveryState = :state, pendingSync = 0 WHERE id = :msgId")
    suspend fun markSyncedAndDelivery(msgId: String, state: String)

    @Query("UPDATE chat_messages SET text = :newText, isEdited = 1 WHERE id = :msgId")
    suspend fun editMessage(msgId: String, newText: String)

    @Query("UPDATE chat_messages SET isDeleted = 1, text = 'This message was deleted', mediaLocalPath = '', extraJson = '' WHERE id = :msgId")
    suspend fun softDeleteMessage(msgId: String)

    @Query("UPDATE chat_messages SET isStarred = :starred WHERE id = :msgId")
    suspend fun setStarred(msgId: String, starred: Boolean)

    @Query("UPDATE chat_messages SET reactionEmoji = :emoji, reactionCount = :count WHERE id = :msgId")
    suspend fun setReaction(msgId: String, emoji: String, count: Int)

    @Query("UPDATE chat_messages SET extraJson = :extraJson WHERE id = :msgId")
    suspend fun updateMessageExtraJson(msgId: String, extraJson: String)

    @Query("UPDATE chat_messages SET deliveryState = 'READ' WHERE chatId = :chatId AND senderId != :myUid")
    suspend fun markIncomingRead(chatId: String, myUid: String)

    @Query("DELETE FROM chat_messages WHERE chatId = :chatId")
    suspend fun deleteMessagesForChat(chatId: String)

    @Query("DELETE FROM chat_messages WHERE expiresAtMs > 0 AND expiresAtMs <= :nowMs")
    suspend fun purgeExpiredMessages(nowMs: Long = System.currentTimeMillis())

    @Query("DELETE FROM chat_messages")
    suspend fun clearAllMessages()
}

@Dao
interface StatusDao {
    @Query("SELECT * FROM statuses WHERE expiresAtMs > :nowMs ORDER BY createdAtMs DESC")
    fun observeActiveStatuses(nowMs: Long = System.currentTimeMillis()): Flow<List<StatusEntity>>

    @Query("SELECT * FROM statuses WHERE expiresAtMs > :nowMs ORDER BY createdAtMs ASC")
    suspend fun getAllActiveSync(nowMs: Long = System.currentTimeMillis()): List<StatusEntity>

    @Query("SELECT * FROM statuses WHERE pendingSync = 1 AND expiresAtMs > :nowMs")
    suspend fun getPendingStatuses(nowMs: Long = System.currentTimeMillis()): List<StatusEntity>

    @Query("SELECT * FROM statuses WHERE id = :statusId LIMIT 1")
    suspend fun getById(statusId: String): StatusEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(status: StatusEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(statuses: List<StatusEntity>)

    @Query("UPDATE statuses SET isViewed = 1, viewsCount = viewsCount + 1 WHERE id = :statusId")
    suspend fun markViewed(statusId: String)

    @Query("UPDATE statuses SET pendingSync = 0 WHERE id = :statusId")
    suspend fun markSynced(statusId: String)

    @Query("UPDATE statuses SET isLiked = :liked, likesCount = CASE WHEN :liked THEN likesCount + 1 ELSE MAX(0, likesCount - 1) END WHERE id = :statusId")
    suspend fun toggleLike(statusId: String, liked: Boolean)

    @Query("UPDATE statuses SET caption = :caption WHERE id = :statusId")
    suspend fun updateCaption(statusId: String, caption: String)

    @Query("DELETE FROM statuses WHERE expiresAtMs <= :nowMs")
    suspend fun purgeExpired(nowMs: Long = System.currentTimeMillis())

    @Query("DELETE FROM statuses WHERE id = :statusId")
    suspend fun deleteById(statusId: String)
}

@Dao
interface CallDao {
    @Query("SELECT * FROM call_logs ORDER BY timestampMs DESC")
    fun observeAllCalls(): Flow<List<CallLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(call: CallLogEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(calls: List<CallLogEntity>)

    @Query("DELETE FROM call_logs WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM call_logs")
    suspend fun clearAll()
}

@Dao
interface StickerDao {
    @Query("SELECT * FROM stickers ORDER BY createdAtMs DESC")
    fun observeAllStickers(): Flow<List<StickerEntity>>

    @Query("SELECT * FROM stickers ORDER BY createdAtMs DESC")
    suspend fun getAllStickersSync(): List<StickerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(sticker: StickerEntity)

    @Query("DELETE FROM stickers WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface BrowserDownloadDao {
    @Query("SELECT * FROM browser_downloads ORDER BY timestampMs DESC LIMIT 50")
    fun observeDownloads(): Flow<List<BrowserDownloadEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(download: BrowserDownloadEntity)

    @Query("DELETE FROM browser_downloads")
    suspend fun clearAll()
}

@Dao
interface OzaraDirectoryDao {
    @Query("SELECT * FROM ozara_directory ORDER BY displayName ASC")
    fun observeAll(): Flow<List<OzaraDirectoryEntity>>

    @Query("SELECT * FROM ozara_directory ORDER BY displayName ASC")
    suspend fun getAll(): List<OzaraDirectoryEntity>

    @Query("SELECT * FROM ozara_directory WHERE ozaraNumber = :ozaraNumber LIMIT 1")
    suspend fun findByNumber(ozaraNumber: String): OzaraDirectoryEntity?

    @Query("SELECT * FROM ozara_directory WHERE uid = :uid LIMIT 1")
    suspend fun findByUid(uid: String): OzaraDirectoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: OzaraDirectoryEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(entries: List<OzaraDirectoryEntity>)

    @Query("UPDATE ozara_directory SET isBlocked = :blocked WHERE uid = :uid")
    suspend fun setBlocked(uid: String, blocked: Boolean)

    @Query("UPDATE ozara_directory SET isVerified = :verified WHERE uid = :uid")
    suspend fun setVerified(uid: String, verified: Boolean)

    @Query("DELETE FROM ozara_directory WHERE uid = :uid")
    suspend fun deleteByUid(uid: String)

    @Query("DELETE FROM ozara_directory")
    suspend fun clearAll()
}
