package com.bolimot.mindtheclub.contactAcquisition

import android.content.Context
import androidx.core.content.edit
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getPeerDao
import com.bolimot.mindtheclub.functions.sendContactCard
import com.bolimot.mindtheclub.sending.notifyRemotePeer
import com.bolimot.mindtheclub.tools.Contact
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.Notify
import com.google.firebase.Firebase
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.tasks.await

/**
 * "Request contact" on a group member who is not one of my contacts.
 *
 * A contact can only be added with a key confirmed by a trusted source (QR, invite link, or a
 * contact card from a mutual contact): Firestore is never trusted for keys, see
 * docs/arch/identity.md section 2. A fellow group member comes with none of these, so the old
 * direct request was refused by KeyManager on every attempt and never reached the other side
 * (Noemi e Gio, 4 Dec 2026).
 *
 * The trusted source is the group admin: they added the member from their own contacts, so
 * they hold the member's verified key. The requester asks an admin who is THEIR contact; the
 * admin's phone answers by sending the member's contact card with the ordinary contact
 * sharing, and the requester accepts it from the admin's chat as with any shared contact.
 *
 * The admin's phone serves a card only to its own active contact, only for its own active
 * contact, and only when both are members of the same group: a member can obtain the card of
 * a fellow member and nothing else.
 */
object MemberCard {

    private const val TAG = "MemberCard"
    private const val SERVED_PREFS = "MemberCardServed"
    private const val SERVE_COOLDOWN_MS = 10 * 60 * 1000L

    sealed class Outcome {
        /** The request went to this admin. */
        data class Asked(val adminName: String) : Outcome()
        /** No admin of the group is among my contacts: nobody can vouch for the key. */
        object NoAdminContact : Outcome()
        object Failed : Outcome()
    }

    /** Requester side: asks an admin of [groupId] who is my contact for [memberId]'s card. */
    suspend fun request(context: Context, groupId: String, memberId: String): Outcome {
        val myUserId = MySelf.userId() ?: return Outcome.Failed
        return try {
            val doc = Firebase.firestore.collection("groups").document(groupId).get().await()
            if (!doc.exists()) {
                debugLine(TAG, "Group $groupId not found")
                return Outcome.Failed
            }
            val members = doc.get("members") as? Map<*, *> ?: return Outcome.Failed
            if (!members.containsKey(memberId)) {
                debugLine(TAG, "$memberId is no longer in $groupId")
                return Outcome.Failed
            }

            val admins = members.filter { it.value == "admin" }
                .keys.filterIsInstance<String>()
                .filter { it != myUserId && it != memberId }
                .sorted()

            val peerDao = getPeerDao(context)
            for (adminId in admins) {
                val admin = peerDao.getPeer(adminId) ?: continue
                if (admin.status != Contact.ACTIVE || admin.publicKey.isNullOrEmpty()) continue
                notifyRemotePeer(adminId, memberId, Notify.MEMBER_CARD_REQUEST, groupId)
                debugLine(TAG, "Asked admin $adminId for the card of $memberId ($groupId)")
                return Outcome.Asked(admin.name)
            }

            debugLine(TAG, "No admin of $groupId is my contact, cannot ask for $memberId")
            Outcome.NoAdminContact
        } catch (e: Exception) {
            debugLine(TAG, "request failed: ${e.message}")
            Outcome.Failed
        }
    }

    /** Admin side: [requesterId] asked for a card, content "memberUserId#groupId". */
    suspend fun serve(context: Context, requesterId: String, content: String) {
        val parts = content.split("#", limit = 2)
        val memberId = parts[0]
        val groupId = parts.getOrNull(1).orEmpty()
        val myUserId = MySelf.userId() ?: return

        if (memberId.isEmpty() || memberId.startsWith("group") || memberId == requesterId ||
            memberId == myUserId || !groupId.startsWith("group")
        ) {
            debugLine(TAG, "Malformed card request from $requesterId, ignoring")
            return
        }

        val peerDao = getPeerDao(context)
        val requester = peerDao.getPeer(requesterId)
        if (requester == null || requester.status != Contact.ACTIVE) {
            debugLine(TAG, "Card request from $requesterId, not an active contact, ignoring")
            return
        }
        val member = peerDao.getPeer(memberId)
        if (member == null || member.status != Contact.ACTIVE || member.publicKey.isNullOrEmpty()) {
            debugLine(TAG, "Card request for $memberId, not an active contact with a key, ignoring")
            return
        }

        try {
            val doc = Firebase.firestore.collection("groups").document(groupId).get().await()
            val members = doc.get("members") as? Map<*, *>
            if (members == null || !members.containsKey(requesterId) || !members.containsKey(memberId) ||
                !members.containsKey(myUserId)
            ) {
                debugLine(TAG, "Card request $requesterId -> $memberId: not all in $groupId, ignoring")
                return
            }
        } catch (e: Exception) {
            debugLine(TAG, "Card request: group check failed: ${e.message}")
            return
        }

        // A second tap a few seconds later must not deliver two cards.
        val prefs = context.getSharedPreferences(SERVED_PREFS, Context.MODE_PRIVATE)
        val key = "$requesterId|$memberId"
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(key, 0L) < SERVE_COOLDOWN_MS) {
            debugLine(TAG, "Card of $memberId already sent to $requesterId recently, skipping")
            return
        }

        if (sendContactCard(memberId, requesterId, userInitiated = false)) {
            prefs.edit { putLong(key, now) }
            debugLine(TAG, "Sent the card of $memberId to $requesterId ($groupId)")
        }
    }
}
