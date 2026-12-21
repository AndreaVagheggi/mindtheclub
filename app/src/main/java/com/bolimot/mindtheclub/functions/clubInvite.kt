package com.bolimot.mindtheclub.functions

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.dataModels.MessageData
import com.bolimot.mindtheclub.database.club.Club
import com.bolimot.mindtheclub.database.message.Message
import com.bolimot.mindtheclub.sending.sendMessage
import com.bolimot.mindtheclub.start.App
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.SubType
import com.bolimot.mindtheclub.tools.Type
import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject

/*
 * The club link, www.mindtheclub.com/club?c=<clubId>&n=<club name>, shared next to the club's QR
 * card, so whoever receives it in another app can tap it instead of scanning. Like the QR code
 * it carries no key and no userId: whoever opens it joins the club, never becomes a contact.
 *
 *  - App not installed: the /club page forwards the parameters to the Play Store as the install
 *    referrer (captureInstallReferrerOnce). Installing was the yes, so after onboarding the club
 *    is joined without asking again (AppTab.consumePendingClubInvite).
 *  - App installed: the link opens the app (LinkEntryActivity -> MainActivity) and the person
 *    confirms in ClubInviteDialog.
 */

private const val TAG = "ClubInvite"

/** A club link waiting for onboarding to finish, JSON, see [stashClubInvite]. */
private const val PREF_PENDING_CLUB_INVITE = "mtc_pending_club_invite"

data class ClubInvite(
    val clubId: String,
    val clubName: String,
    /** True when it arrived with the install: the person already accepted by installing. */
    val fromInstall: Boolean
)

/** What a phone that is not (yet) a member can read about a club. */
data class ClubInfo(
    val name: String,
    val description: String,
    val picture: String,
    val memberCount: Int?
)

enum class ClubJoinResult { JOINED, NOT_FOUND, FAILED }

/** [cardId] is the k of the link's preview card (inviteCard.kt); the app itself never reads it. */
fun buildClubLink(clubId: String, clubName: String, cardId: String? = null): String {
    val builder = Uri.Builder()
        .scheme("https")
        .authority("www.mindtheclub.com")
        .appendPath("club")
        .appendQueryParameter("c", clubId)
        .appendQueryParameter("n", clubName)
    if (cardId != null) builder.appendQueryParameter("k", cardId)
    return builder.build().toString()
}

/**
 * Opens the Android share sheet with the club's invite text and link, like the group invite.
 * Plain text, not the QR card: Facebook and Instagram drop the text of a picture post, so the
 * link would be lost, while a link becomes a tappable card in every app, the club's own card
 * (inviteCard.kt). The QR code is on "Show QR", for showing face to face.
 */
fun shareClubInvite(context: Context, clubId: String, clubName: String) {
    withClubCard(context, clubId, clubName) { target, cardId ->
        startClubShare(target, clubId, clubName, cardId)
    }
}

/** The share sheet itself, with the preview card's k when one was made. */
private fun startClubShare(context: Context, clubId: String, clubName: String, cardId: String?) {
    val text = context.getString(R.string.club_invite_share_text, clubName) + "\n\n" +
            buildClubLink(clubId, clubName, cardId)
    val title = context.getString(R.string.group_invite_share_title, clubName)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TITLE, title)
    }
    val chooser = Intent.createChooser(send, null)
    if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(chooser)
}

/**
 * "Share with a contact" (the club card's menu): sends the club to each of [toUserIds] as a link
 * message marked SubType.CLUB. Link, name, description and picture travel in the usual places of
 * a link preview (text, nameAttached, textAttached, replyId), so an older version shows it as an
 * ordinary preview and its link still opens the club invite.
 */
suspend fun sendClubCard(
    toUserIds: List<String>,
    clubId: String,
    clubName: String,
    description: String,
    picture: String?
) = withContext(Dispatchers.IO) {
    val myUserId = MySelf.userId() ?: return@withContext
    val context = App.context()
    val repository = getMessageRepository(context)
    val link = buildClubLink(clubId, clubName)

    toUserIds.filter { it.isNotEmpty() && !it.startsWith("group") }.forEach { userId ->
        try {
            val message = Message(
                uid = 0,
                fromUserId = myUserId,
                toUserId = userId,
                messageId = guid(),
                replyId = picture?.takeIf { it.isNotBlank() }.orEmpty(),
                groupId = "",
                groupSize = 0,
                text = link,
                textAttached = description,
                nameAttached = clubName,
                uri = "",
                type = Type.WEB,
                subType = SubType.CLUB,
                date = System.currentTimeMillis(),
                status = context.getString(R.string.sending)
            )
            if (repository.saveMessage(message, false)) {
                sendMessage(MessageData.fromMessage(message))
                debugLine(TAG, "Club $clubId shared with $userId")
            }
        } catch (e: Exception) {
            debugLine(TAG, "Cannot share club $clubId with $userId: ${e.message}")
        }
    }
}

/** A club id of ours: a guid, never a path. */
private fun isClubId(id: String): Boolean =
    id.isNotEmpty() && id.length <= 100 && id.all { it.isLetterOrDigit() || it == '_' || it == '-' }

/** The invite carried by a /club link, or null when [uri] is not one. */
fun parseClubInvite(uri: Uri, fromInstall: Boolean): ClubInvite? {
    val clubId = uri.getQueryParameter("c")?.trim() ?: return null
    if (!isClubId(clubId)) return null
    val name = uri.getQueryParameter("n")?.trim()?.take(80).orEmpty()
    return ClubInvite(clubId, name, fromInstall)
}

/** The club invite inside a Play install referrer ("c=..&n=.."), or null. */
fun parseClubInviteReferrer(referrer: String?): ClubInvite? {
    if (referrer.isNullOrBlank() || referrer.startsWith("mtc;")) return null
    return parseClubInvite("https://x/?$referrer".toUri(), fromInstall = true)
}

fun stashClubInvite(context: Context, invite: ClubInvite) {
    val json = JSONObject()
        .put("c", invite.clubId)
        .put("n", invite.clubName)
        .put("install", invite.fromInstall)
    setPreference(PREF_PENDING_CLUB_INVITE, json.toString(), context.applicationContext)
}

/** Returns the stashed invite and clears it, so it can never fire twice. */
fun takePendingClubInvite(context: Context): ClubInvite? {
    val raw = getPreference(PREF_PENDING_CLUB_INVITE, context)
    if (raw.isNullOrEmpty()) return null
    setPreference(PREF_PENDING_CLUB_INVITE, "", context.applicationContext)
    return try {
        val json = JSONObject(raw)
        ClubInvite(json.getString("c"), json.optString("n"), json.optBoolean("install"))
    } catch (e: Exception) {
        debugLine(TAG, "Unreadable pending club invite: ${e.message}")
        null
    }
}

/** Reads [clubId]. Null when the club does not exist; throws when Firestore cannot be reached. */
suspend fun readClubInfo(clubId: String): ClubInfo? = withContext(Dispatchers.IO) {
    val clubRef = FirebaseFirestore.getInstance().collection("clubs").document(clubId)
    val snapshot = clubRef.get().await()
    if (!snapshot.exists()) return@withContext null

    val count = try {
        clubRef.collection("members").count().get(AggregateSource.SERVER).await().count.toInt()
    } catch (e: Exception) {
        debugLine(TAG, "Member count of $clubId not readable: ${e.message}")
        null
    }
    ClubInfo(
        name = snapshot.getString("name").orEmpty(),
        description = snapshot.getString("description").orEmpty(),
        picture = snapshot.getString("picture").orEmpty(),
        memberCount = count
    )
}

/**
 * "Report club" (ClubInviteDialog): one document per club and phone, clubReports/<clubId>_<me>.
 * The Cloud Function reviewClubReport counts them and, at its threshold, takes the club out of
 * Discover and emails the MTC team. A second report from the same phone is refused by the rules
 * (the document exists): for the person it is the same, so it counts as sent. False only when
 * Firestore cannot be reached.
 */
suspend fun reportClub(clubId: String): Boolean = withContext(Dispatchers.IO) {
    val me = MySelf.userId() ?: return@withContext false
    try {
        FirebaseFirestore.getInstance().collection("clubReports").document("${clubId}_$me")
            .set(
                mapOf(
                    "clubId" to clubId,
                    "reporterId" to me,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
        debugLine(TAG, "Club $clubId reported")
        true
    } catch (e: FirebaseFirestoreException) {
        if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
            debugLine(TAG, "Club $clubId already reported from this phone")
            true
        } else {
            debugLine(TAG, "Report of club $clubId failed: ${e.message}")
            false
        }
    } catch (e: Exception) {
        debugLine(TAG, "Report of club $clubId failed: ${e.message}")
        false
    }
}

/**
 * Joins [clubId] the way a scanned QR code does: the local row, then the member document. Only a
 * club that still exists: a link outlives the club it was made for. A club already on this phone
 * counts as joined.
 */
suspend fun joinClubByLink(clubId: String): ClubJoinResult = withContext(Dispatchers.IO) {
    val exists = try {
        FirebaseFirestore.getInstance().collection("clubs").document(clubId).get().await().exists()
    } catch (e: Exception) {
        debugLine(TAG, "Cannot read club $clubId: ${e.message}")
        return@withContext ClubJoinResult.FAILED
    }
    if (!exists) return@withContext ClubJoinResult.NOT_FOUND

    getClubViewModel().addClub(Club(uid = 0, clubId = clubId, owner = false))
    debugLine(TAG, "Joined club $clubId by link")
    ClubJoinResult.JOINED
}
