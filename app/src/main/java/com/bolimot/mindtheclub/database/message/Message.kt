package com.bolimot.mindtheclub.database.message

import androidx.annotation.Keep
import kotlinx.serialization.Serializable
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "Message",
    indices = [
        Index(value = ["messageId"], unique = true),
        // Disappearing messages: the sweep looks for the next deadline.
        Index(value = ["expiresAt"])
    ]
)
@Keep
@Serializable
data class Message(
    @PrimaryKey(autoGenerate = true) val uid: Int,
    val fromUserId: String,
    val toUserId: String,
    val messageId: String,
    val replyId: String?,
    val groupId: String,
    val groupSize: Int,
    var text: String,
    var textAttached: String?,
    var nameAttached: String?,
    var uri: String,
    var type: String,
    val subType: String?,
    var date: Long,
    var status: String,
    var reaction: String? = null,
    val chatGroupId: String? = null,
    val originalSenderId: String? = null,
    // Local reception time, stamped in saveMessage() for incoming messages.
    // Feeds DeliveryHealth's latency statistics only; it is never displayed.
    val receivedAt: Long? = null,
    // Disappearing messages, see docs/disappearing-messages.md. All three stay at their defaults
    // for every message unless a chat timer is on, so a message without a timer is stored exactly
    // as before. Kept LAST: several callers build Message positionally.
    // Seconds the sender attached: 0 = off, null = the sender did not say (older version).
    val expireAfter: Long? = null,
    // Epoch millis after which the message disappears from this phone; null = never.
    val expiresAt: Long? = null,
    // True once expired: the row stays a few days as an empty tombstone so that late copies of
    // the same content are recognised and acknowledged instead of saved again.
    val expired: Boolean = false,
)