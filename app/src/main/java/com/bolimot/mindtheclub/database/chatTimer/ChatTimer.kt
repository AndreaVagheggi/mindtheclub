package com.bolimot.mindtheclub.database.chatTimer

import androidx.annotation.Keep
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * The disappearing messages setting of one chat, see docs/disappearing-messages.md.
 *
 * Deliberately a table of its own and never a field on Peer: the whole Peer row is serialised
 * into contact cards (contactCard.kt) and decoded with a STRICT Json in ChatScreen and the profile
 * view holders, so a new Peer field would make older phones fail to read the card.
 *
 * No row means the timer is off. A chat whose row says 0 is off as well.
 */
@Entity(tableName = "ChatTimer")
@Keep
@Serializable
data class ChatTimer(
    /** The peer's userId for a 1:1 chat, the chatGroupId ("group...") for a group. */
    @PrimaryKey val chatId: String,
    /** Seconds a new message lives; 0 = off. */
    val seconds: Long,
    /** Send date of the change that set this value: a remote change older than this is ignored. */
    val since: Long,
    /** userId of whoever made the change. */
    val changedBy: String
)
