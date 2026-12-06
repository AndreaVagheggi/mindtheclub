package com.bolimot.mindtheclub.database.memberProfile

import androidx.annotation.Keep
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Name, bio and picture of a fellow group member who is NOT one of my contacts.
 *
 * Deliberately a table of its own and never a Peer row: a Peer row means "contact" everywhere
 * (isRecognisedPeer, DirectContactGate, PeerIdentityResolver, MemberCard, the contact list, the
 * backup). This one is display data only: no key, no token, no trust. A contact always wins over
 * it, see MemberProfileExchange.resolve.
 *
 * Not part of the backup: it refills by itself on demand.
 */
@Entity(tableName = "MemberProfile")
@Keep
data class MemberProfile(
    @PrimaryKey val userId: String,
    val name: String,
    val bio: String?,
    /** Local file uri of the picture, null when the member has none. */
    val picture: String?,
    val fetchedAt: Long
)
