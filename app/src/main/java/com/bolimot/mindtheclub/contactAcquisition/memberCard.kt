package com.bolimot.mindtheclub.contactAcquisition

import android.content.Context
import androidx.core.content.edit
import androidx.fragment.app.FragmentActivity
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.crypto.KeyManager
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getPeerDao
import com.bolimot.mindtheclub.functions.sendContactCard
import com.bolimot.mindtheclub.functions.showToast
import com.bolimot.mindtheclub.tools.Contact
import com.bolimot.mindtheclub.tools.MySelf
import com.google.firebase.Firebase
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.tasks.await

/**
 * "Request contact" on a group member who is not one of my contacts.
 *
 * Since 20 Dec 2026 a direct contact request, exactly as from a club member list: the key is
 * taken from users/{id}, which since open item 2 step 3a nobody can replace without proving they
 * hold the old one, and the request carries `club: true`, so the member's phone never accepts it
 * on its own: it waits on New contact requests for the member's decision (see isClubRequest).
 *
 * Until then (4 Dec 2026, before step 3a) Firestore was not trusted for keys, and the requester
 * asked a group admin who was their contact to send the member's card instead. That could never
 * work for a member who joined by invite link, whose key no admin holds, nor for an admin asking
 * for a member. [serve] is kept so requests from phones still on that version are answered.
 *
 * The admin's phone serves a card only to its own active contact, only for its own active
 * contact, and only when both are members of the same group: a member can obtain the card of
 * a fellow member and nothing else.
 */
object MemberCard {

    private const val TAG = "MemberCard"
    private const val SERVED_PREFS = "MemberCardServed"
    private const val SERVE_COOLDOWN_MS = 10 * 60 * 1000L

    /**
     * Requester side: asks to add [memberId] with the usual "Add to your contacts" dialog. [name],
     * [bio] and [picture] (the member profile already on this phone) are only what the dialog and
     * the pending contact show until the member's own profile arrives with the acceptance.
     */
    suspend fun request(
        activity: FragmentActivity, memberId: String, name: String, bio: String?, picture: String?
    ) {
        val context = activity.applicationContext
        if (memberId == MySelf.userId()) return
        if (getPeerDao(context).exist(memberId)) {
            showToast(activity.getString(R.string.existing_contact), context)
            return
        }

        val publicKey = try {
            Firebase.firestore.collection("users").document(memberId).get().await().getString("publicKey")
        } catch (e: Exception) {
            debugLine(TAG, "Cannot read the key of $memberId: ${e.message}")
            null
        }
        if (publicKey.isNullOrEmpty()) {
            showToast(activity.getString(R.string.club_member_not_ready), context)
            return
        }

        if (activity.isFinishing || activity.isDestroyed || activity.supportFragmentManager.isStateSaved) return
        debugLine(TAG, "Direct request to group member $memberId")
        acquiringNewContact(
            userId = memberId,
            name = name,
            bio = bio,
            fingerprint = KeyManager.fingerprintOf(publicKey),
            context = context,
            supportFragmentManager = activity.supportFragmentManager,
            finishOnAccept = false,
            club = true,
            picture = picture
        )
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
