package com.bolimot.mindtheclub.database.message

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao{
    @Delete
    suspend fun delete(message: Message)

    @Query("SELECT * FROM Message")
    suspend fun getAllMessages(): List<Message>

    @Insert
    suspend fun insert(message: Message): Long

    @Query("SELECT messageId, originalSenderId FROM Message WHERE status != 'Seen' AND status != 'Receiving' AND expired = 0 AND fromUserId = :groupId AND originalSenderId IS NOT NULL")
    suspend fun getUnseenGroupMessages(groupId: String): List<UnseenGroupMessage>

    data class UnseenGroupMessage(
        val messageId: String,
        val originalSenderId: String
    )

    // uid breaks ties on date. Paging addresses pages by absolute offset, so the
    // ordering has to be total: with date alone SQLite is free to return equally
    // dated rows in a different order from one LIMIT/OFFSET query to the next, and
    // a row at a page boundary then gets served twice or skipped.
    @Query("""
    SELECT * FROM Message
    WHERE ((fromUserId = :myUserId AND toUserId = :remoteUserId)
       OR (fromUserId = :remoteUserId AND toUserId = :myUserId))
      AND expired = 0
     ORDER BY date DESC, uid DESC
    """)
    fun getMessagesPagingSource(myUserId: String, remoteUserId: String): PagingSource<Int, Message>

    @Query("""
    SELECT * FROM Message
    WHERE (fromUserId = :myUserId AND toUserId = :remoteUserId)
       OR (fromUserId = :remoteUserId AND toUserId = :myUserId)
     ORDER BY date DESC
     LIMIT :limit
    """)
    suspend fun getRecentMessages(myUserId: String, remoteUserId: String, limit: Int): List<Message>

    @Query("""
    SELECT COUNT(*) FROM Message
    WHERE ((fromUserId = :myUserId AND toUserId = :remoteUserId) 
           OR (fromUserId = :remoteUserId AND toUserId = :myUserId))
      AND expired = 0
      AND (
          date > (SELECT date FROM Message WHERE messageId = :messageId)
          OR (date = (SELECT date FROM Message WHERE messageId = :messageId)
              AND messageId > :messageId)
      )
""")
    suspend fun getMessageGlobalPosition(
        myUserId: String,
        remoteUserId: String,
        messageId: String
    ): Int

    @Query("""
        SELECT date FROM Message 
        WHERE ((fromUserId = :myUserId AND toUserId = :remoteUserId) 
           OR (fromUserId = :remoteUserId AND toUserId = :myUserId))
          AND expired = 0
        ORDER BY date DESC
    """)
    suspend fun getAllMessageDates(myUserId: String, remoteUserId: String): List<Long>

    @Query("""
    SELECT * FROM Message 
    WHERE text LIKE '%' || :query || '%' 
    AND type IN ('text', 'web')
    AND expired = 0
    ORDER BY date DESC 
    LIMIT 50
""")
    suspend fun searchMessages(query: String): List<Message>

    @Query("""
        SELECT COUNT(*) FROM Message
        WHERE ((fromUserId = :myUserId AND toUserId = :remoteUserId) 
               OR (fromUserId = :remoteUserId AND toUserId = :myUserId))
          AND expired = 0
          AND date >= :timestamp
    """)
    suspend fun countMessagesNewerThan(myUserId: String, remoteUserId: String, timestamp: Long): Int

    @Query("""
    SELECT * FROM Message 
    WHERE ((fromUserId = :myUserId AND toUserId = :remoteUserId) 
       OR (fromUserId = :remoteUserId AND toUserId = :myUserId))
    AND expired = 0
    AND text LIKE '%' || :query || '%'
    ORDER BY date DESC, uid DESC
""")
    fun getFilteredMessagesPagingSource(
        myUserId: String,
        remoteUserId: String,
        query: String
    ): PagingSource<Int, Message>

    @Query("SELECT * FROM Message WHERE messageId = :messageId LIMIT 1")
    suspend fun getMessage(messageId: String): Message?

    /** Disappearing messages: the timer and deadline of an outgoing message (DisappearingTimer.stampOutgoing). */
    @Query("UPDATE Message SET expireAfter = :expireAfter, expiresAt = :expiresAt WHERE messageId = :messageId")
    suspend fun setExpiry(messageId: String, expireAfter: Long, expiresAt: Long?): Int

    // ---- Disappearing messages: the sweep (functions/DisappearingSweep) ----

    /** Messages whose deadline has passed and that are not tombstones yet. */
    @Query("SELECT * FROM Message WHERE expired = 0 AND expiresAt IS NOT NULL AND expiresAt <= :now")
    suspend fun getDueExpiries(now: Long): List<Message>

    /** The next deadline on this phone, null when no message has one. */
    @Query("SELECT MIN(expiresAt) FROM Message WHERE expired = 0 AND expiresAt IS NOT NULL")
    suspend fun getNextExpiry(): Long?

    /** The next deadline in one chat, re-emitted on every change of the table. */
    @Query("""
    SELECT MIN(expiresAt) FROM Message
    WHERE ((fromUserId = :myUserId AND toUserId = :remoteUserId)
       OR (fromUserId = :remoteUserId AND toUserId = :myUserId))
      AND expired = 0 AND expiresAt IS NOT NULL
    """)
    fun observeNextExpiryForChat(myUserId: String, remoteUserId: String): Flow<Long?>

    /**
     * Empties an expired message and keeps its row as a tombstone: ids, date, group coordinates
     * and type stay, so every duplicate guard still recognises the content. A placeholder leaves
     * the Receiving status, or InboxRecoveryWorker would go on asking for it.
     */
    @Query("""
    UPDATE Message
    SET text = '', textAttached = NULL, nameAttached = NULL, uri = '', reaction = NULL,
        expired = 1,
        status = CASE WHEN status = 'Receiving' THEN '' ELSE status END
    WHERE messageId = :messageId
    """)
    suspend fun markTombstone(messageId: String): Int

    /**
     * How many OTHER live messages point at a file. A forward reuses the original's file and
     * received media are de-duplicated by hash, so one file can belong to several messages.
     * LIKE also matches inside the comma separated list of an album; its wildcards can only
     * produce a false match, which keeps a file, never one that deletes it.
     */
    @Query("SELECT COUNT(*) FROM Message WHERE expired = 0 AND messageId != :messageId AND uri LIKE '%' || :uri || '%'")
    suspend fun countOtherUsersOfUri(uri: String, messageId: String): Int

    /** Tombstones past their guard period. */
    @Query("DELETE FROM Message WHERE expired = 1 AND expiresAt IS NOT NULL AND expiresAt < :before")
    suspend fun deleteOldTombstones(before: Long): Int

    @Query("SELECT * FROM Message WHERE status = 'Receiving'")
    suspend fun getReceivingMessages(): List<Message>

    @Query("SELECT messageId FROM Message WHERE status != 'Seen' AND status != 'Receiving' AND expired = 0 AND fromUserId = :remoteUserId")
    suspend fun getUnseenMessages(remoteUserId: String): List<String>

    @Query("SELECT messageId FROM Message WHERE fromUserId = :peerUserId")
    suspend fun getPeerMessages(peerUserId: String): List<String>

    @Query("SELECT uri FROM Message WHERE messageId = :replyId LIMIT 1")
    suspend fun getReplyImage(replyId: String): String?

    @Query("SELECT replyId FROM Message WHERE messageId = :replyId LIMIT 1")
    suspend fun getReplyImageWeb(replyId: String): String?

    @Query("SELECT type FROM Message WHERE messageId = :replyId LIMIT 1")
    suspend fun getReplyType(replyId: String): String?

    @Query("SELECT messageId FROM Message WHERE messageId = :replyId LIMIT 1")
    suspend fun getReplyMessageId(replyId: String): String?

    @Query("UPDATE Message SET status = :status WHERE messageId = :messageId")
    suspend fun updateStatus(messageId: String, status: String): Int

    @Query("""
    UPDATE Message 
    SET reaction = :emoji 
    WHERE messageId = :messageId 
    """)
    suspend fun updateReaction(messageId: String, emoji: String): Int

    @Query("""
    SELECT COUNT(*) FROM Message 
    WHERE (fromUserId = :myUserId AND toUserId = :remoteUserId) 
       OR (fromUserId = :remoteUserId AND toUserId = :myUserId)
    """)
    fun getMessageCount(myUserId: String, remoteUserId: String): Int

    @Query("SELECT EXISTS(SELECT 1 FROM Message WHERE messageId = :messageId)")
    suspend fun messageExists(messageId: String): Boolean

    @Query("DELETE FROM Message WHERE messageId = :messageId")
    suspend fun deleteMessage(messageId: String): Int

    @Query("SELECT * FROM Message WHERE uid = :uid LIMIT 1")
    suspend fun getMessageById(uid: Int): Message?

    @Query("SELECT COUNT(*) FROM Message WHERE groupId = :groupId")
    fun getImagesCount(groupId: String): Int

    @Query("SELECT uri FROM Message WHERE groupId = :groupId")
    fun getUriList(groupId: String): List<String>

    @Query("SELECT * FROM Message WHERE fromUserId = :remoteUserId OR toUserId = :remoteUserId")
    fun getMessagesByRemotePeer(remoteUserId: String): List<Message>

    @Query("DELETE FROM Message WHERE groupId = :groupId")
    suspend fun deleteMessagesByGroupId(groupId: String)

    @Query("SELECT * FROM Message WHERE (fromUserId = :peerId OR toUserId = :peerId) AND expired = 0 ORDER BY date DESC LIMIT 1")
    suspend fun getLastMessage(peerId: String): Message?

    @Query("SELECT COUNT(*) FROM Message WHERE chatGroupId = :chatGroupId AND originalSenderId = :senderId AND date = :date AND status != 'Receiving'")
    suspend fun countGroupMessage(chatGroupId: String, senderId: String, date: Long): Int

    @Query("SELECT * FROM Message WHERE chatGroupId = :chatGroupId AND originalSenderId = :senderId AND date = :date AND status != 'Receiving' LIMIT 1")
    suspend fun getGroupMessage(chatGroupId: String, senderId: String, date: Long): Message?

    @Query("""
    SELECT * FROM Message 
    WHERE status = 'Sent' 
    AND date < (
        CAST(strftime('%s','now') AS INTEGER) * 1000 
        - (20 * 60 * 1000)
    )
""")
    suspend fun getPendingMessages(): List<Message>
}
