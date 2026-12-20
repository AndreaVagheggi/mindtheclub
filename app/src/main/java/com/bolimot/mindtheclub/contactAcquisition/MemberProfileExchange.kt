package com.bolimot.mindtheclub.contactAcquisition

import android.content.Context
import androidx.core.content.edit
import androidx.core.net.toUri
import com.bolimot.mindtheclub.database.database.DatabaseProvider
import com.bolimot.mindtheclub.database.inbox.Inbox
import com.bolimot.mindtheclub.database.memberProfile.MemberProfile
import com.bolimot.mindtheclub.database.memberProfile.MemberProfileDao
import com.bolimot.mindtheclub.database.message.Message
import com.bolimot.mindtheclub.database.peer.Peer
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getBlockedUserRepository
import com.bolimot.mindtheclub.functions.getPeerDao
import com.bolimot.mindtheclub.functions.guid
import com.bolimot.mindtheclub.functions.loadBitmap
import com.bolimot.mindtheclub.functions.saveBitmap
import com.bolimot.mindtheclub.functions.saveBitmapFromUri
import com.bolimot.mindtheclub.sending.notifyRemotePeer
import com.bolimot.mindtheclub.sending.sendProfile
import com.bolimot.mindtheclub.tools.Contact
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.NO_PICTURE
import com.bolimot.mindtheclub.tools.Notify
import com.bolimot.mindtheclub.tools.SubType
import com.bolimot.mindtheclub.tools.Type
import com.google.firebase.Firebase
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Name, bio and picture of fellow group members who are not my contacts.
 *
 * Without it a group showed every non contact as a generic "Member" with no picture. Names and
 * pictures are never published on Firestore or Storage (a contact request seals the name, a
 * picture only ever travels over the data channel), so neither are these: the member's own phone
 * sends them, peer to peer, to a fellow member who asks.
 *
 *  - resolve: contact first (Peer), then the stored member profile. A missing or stale one is
 *    asked for in the background, at most once every [ASK_COOLDOWN_MS] per member and group.
 *  - ask: MEMBER_PROFILE_REQUEST to the member, content groupId.
 *  - serve: the member's phone checks that both are in that group, then sends a reduced profile
 *    (name, bio, picture at [PICTURE_SIZE] px; never privateId nor the Bluetooth MAC) as an
 *    ordinary Type.PROFILE message marked SubType.MEMBER_PROFILE, so transport and recovery are
 *    the usual ones.
 *  - receive: stored only when this phone asked for it and the sender is still not a contact.
 *
 * Display data only: no key is stored, nothing becomes a contact. A contact is acquired with
 * "Request contact", see MemberCard.
 */
object MemberProfileExchange {

    private const val TAG = "MemberProfile"
    private const val ASKED_PREFS = "MemberProfileAsked"
    private const val SERVED_PREFS = "MemberProfileServed"

    /** One request per member at most this often, so a member on an older version (who never
     *  answers) costs one FCM every few hours while their messages are on screen, no more. */
    private const val ASK_COOLDOWN_MS = 6 * 60 * 60 * 1000L

    /** A profile is stored only if asked for within this window: recovery may deliver it late. */
    private const val ACCEPT_WINDOW_MS = 7 * 24 * 60 * 60 * 1000L

    /** A stored profile older than this is asked for again, to follow name and picture changes. */
    private const val REFRESH_AFTER_MS = 7 * 24 * 60 * 60 * 1000L

    /** A second request a few seconds later must not deliver two profiles. */
    private const val SERVE_COOLDOWN_MS = 10 * 60 * 1000L

    private const val PICTURE_SIZE = 512
    private const val MAX_NAME_LENGTH = 100
    private const val MAX_BIO_LENGTH = 500
    private const val SEND_FILE_NAME = "memberProfileToSend.jpg"
    private const val PICTURE_FILE_PREFIX = "member_"

    /** Marks a name the member chose for themself, with no verified key behind it, so a stranger
     *  in a group cannot pass for one of my contacts. */
    private const val NON_CONTACT_MARK = "~ "

    data class Identity(
        val name: String?,
        val bio: String?,
        val picture: String?,
        val isContact: Boolean
    ) {
        /** The name to show: as is for a contact, marked for a non contact, null when unknown. */
        val displayName: String?
            get() = name?.let { if (isContact) it else NON_CONTACT_MARK + it }
    }

    private fun dao(context: Context): MemberProfileDao =
        DatabaseProvider.provideDatabase(context).memberProfileDao()

    /** Emits when a member profile is stored, for the screens that show members. */
    fun changes(context: Context): Flow<Long?> =
        dao(context).observeLastUpdate().distinctUntilChanged()

    /**
     * Who [userId] is, for display. With [groupId] a missing or stale member profile is also
     * asked for; without it only what is already stored is returned.
     */
    suspend fun resolve(context: Context, userId: String, groupId: String?): Identity {
        val peer = getPeerDao(context).getPeer(userId)
        if (peer != null) return Identity(peer.name, peer.bio, peer.picture, true)

        val profile = try {
            dao(context).get(userId)
        } catch (e: Exception) {
            debugLine(TAG, "Lookup failed for $userId: ${e.message}")
            null
        }

        if (groupId != null &&
            (profile == null || System.currentTimeMillis() - profile.fetchedAt > REFRESH_AFTER_MS)
        ) {
            ask(context, userId, groupId)
        }

        return if (profile != null) {
            Identity(profile.name, profile.bio, profile.picture, false)
        } else {
            Identity(null, null, null, false)
        }
    }

    /** Requester side. */
    private suspend fun ask(context: Context, userId: String, groupId: String) {
        val myUserId = MySelf.userId() ?: return
        if (userId.isEmpty() || userId == myUserId || userId.startsWith("group") ||
            !groupId.startsWith("group")
        ) return

        // Twelve bubbles of the same sender bind at once: only the first one asks. The cooldown is
        // per group: a request that went unanswered elsewhere (the member had just left that group,
        // so it was dropped as unrecognised) must not keep a new group showing "Member" for hours.
        // The per member stamp is still written, for the accept window in receive().
        val prefs = context.getSharedPreferences(ASKED_PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val groupKey = "$userId|$groupId"
        synchronized(this) {
            if (now - prefs.getLong(groupKey, 0L) < ASK_COOLDOWN_MS) return
            prefs.edit {
                putLong(groupKey, now)
                putLong(userId, now)
            }
        }

        if (getBlockedUserRepository(context).isBlocked(userId)) return

        notifyRemotePeer(userId, groupId, Notify.MEMBER_PROFILE_REQUEST)
        debugLine(TAG, "Asked $userId for their profile ($groupId)")
    }

    /** Member side: [requesterId] asked for my profile, content "groupId". */
    suspend fun serve(context: Context, requesterId: String, groupId: String) {
        val myUserId = MySelf.userId() ?: return
        if (requesterId.isEmpty() || requesterId == myUserId || requesterId.startsWith("group") ||
            !groupId.startsWith("group")
        ) {
            debugLine(TAG, "Malformed profile request from $requesterId, ignoring")
            return
        }

        val myName = MySelf.name()
        if (myName.isNullOrEmpty()) {
            debugLine(TAG, "I have no name yet, cannot answer $requesterId")
            return
        }

        try {
            val doc = Firebase.firestore.collection("groups").document(groupId).get().await()
            val members = doc.get("members") as? Map<*, *>
            if (members == null || !members.containsKey(requesterId) || !members.containsKey(myUserId)) {
                debugLine(TAG, "Profile request from $requesterId: not both in $groupId, ignoring")
                return
            }
        } catch (e: Exception) {
            debugLine(TAG, "Profile request: group check failed: ${e.message}")
            return
        }

        val prefs = context.getSharedPreferences(SERVED_PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(requesterId, 0L) < SERVE_COOLDOWN_MS) {
            debugLine(TAG, "Profile already sent to $requesterId recently, skipping")
            return
        }

        // Only what a fellow member is meant to see: no privateId, no Bluetooth MAC.
        val profile = Peer(
            uid = 0,
            userId = myUserId,
            token = "",
            name = myName,
            bio = MySelf.bio(),
            picture = null,
            status = Contact.NEW,
            privateId = "",
            bluetoothMac = null
        )

        val myPicture = MySelf.pictureUri()?.takeIf { it.isNotEmpty() && it != NO_PICTURE }
        val pictureUri = myPicture?.let { saveBitmapFromUri(it.toUri(), SEND_FILE_NAME, 85, PICTURE_SIZE) }

        val message = Message(
            uid = 0,
            fromUserId = myUserId,
            toUserId = requesterId,
            messageId = guid(),
            replyId = "",
            groupId = "",
            groupSize = 0,
            text = Json.encodeToString(profile),
            textAttached = null,
            nameAttached = null,
            uri = pictureUri?.toString() ?: NO_PICTURE,
            type = Type.PROFILE,
            subType = SubType.MEMBER_PROFILE,
            date = now,
            status = ""
        )

        coroutineScope { sendProfile(message, this) }
        prefs.edit { putLong(requesterId, now) }
        debugLine(TAG, "Sent my profile to $requesterId ($groupId)")
    }

    /** Requester side: a member profile arrived. Called by receiveProfile, before any contact logic. */
    suspend fun receive(context: Context, profile: Peer, content: String, message: Inbox) {
        val userId = profile.userId
        try {
            val askedAt = context.getSharedPreferences(ASKED_PREFS, Context.MODE_PRIVATE)
                .getLong(userId, 0L)
            when {
                userId != message.fromUserId ->
                    debugLine(TAG, "Profile of $userId sent by ${message.fromUserId}, ignoring")
                getPeerDao(context).getPeer(userId) != null ->
                    debugLine(TAG, "$userId is a contact now, member profile not needed")
                System.currentTimeMillis() - askedAt > ACCEPT_WINDOW_MS ->
                    debugLine(TAG, "Unrequested profile from $userId, ignoring")
                else -> store(context, profile, content)
            }
        } catch (e: Exception) {
            debugLine(TAG, "Cannot store the profile of $userId: ${e.message}")
        }

        // Acknowledged whatever was decided above: it WAS received, and an unacknowledged
        // profile keeps the sender announcing it again.
        notifyRemotePeer(message.fromUserId, message.messageId, Notify.ALL_RECEIVED)
    }

    private suspend fun store(context: Context, profile: Peer, content: String) {
        val dao = dao(context)
        val previous = dao.get(profile.userId)
        val now = System.currentTimeMillis()

        // A fresh file name per version, so an image cache keyed on the uri never shows the old one.
        val picture: String? = when {
            content == NO_PICTURE -> null
            content.isEmpty() -> previous?.picture
            else -> {
                val bitmap = loadBitmap(content.toUri(), context)
                val saved = bitmap?.let {
                    saveBitmap(it, "$PICTURE_FILE_PREFIX${profile.userId}_$now.jpg", 90, false)
                }
                saved?.toString() ?: previous?.picture
            }
        }

        dao.upsert(
            MemberProfile(
                userId = profile.userId,
                name = profile.name.take(MAX_NAME_LENGTH),
                bio = profile.bio?.take(MAX_BIO_LENGTH),
                picture = picture,
                fetchedAt = now
            )
        )
        debugLine(TAG, "Stored the profile of ${profile.userId}")

        previous?.picture?.takeIf { it != picture }?.let { deleteOwnPictureFile(context, it) }
    }

    /** Deletes a picture this class wrote, and nothing else: never a contact's avatar. */
    private fun deleteOwnPictureFile(context: Context, uriString: String) {
        try {
            val path = uriString.toUri().path ?: return
            val file = File(path)
            if (file.parentFile?.canonicalPath == context.filesDir.canonicalPath &&
                file.name.startsWith(PICTURE_FILE_PREFIX)
            ) {
                file.delete()
            }
        } catch (e: Exception) {
            debugLine(TAG, "Old picture cleanup failed: ${e.message}")
        }
    }
}
