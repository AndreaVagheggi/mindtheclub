package com.bolimot.mindtheclub.functions

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.sending.notifyRemotePeer
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.Notify
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/*
 * Groups created from the New group screen, and the invite link that brings people into them.
 *
 * The link is www.mindtheclub.com/join?g=<groupId>&n=<group name>&i=<inviter name>. It carries
 * no key and no userId: whoever opens it joins the group, never becomes the inviter's contact.
 * Members who are not contacts see each other through MemberProfileExchange, as in any group.
 *
 *  - App not installed: the /join page forwards the parameters to the Play Store as the install
 *    referrer (captureInstallReferrerOnce). The person already accepted by installing, so after
 *    onboarding they join without being asked again, and land in the group chat.
 *  - App installed: the link opens the app (LinkEntryActivity -> MainActivity) and the person
 *    confirms in GroupInviteDialog.
 *  - A contact added from the New group screen, or by an admin later, is written into the group
 *    and told with Notify.GROUP, as always, so phones on older versions keep working unchanged.
 *    An updated phone asks first (GroupInviteDialog); "Not now" takes it out of the group.
 *
 * Both invites go through MySelf.name(): nothing is done before onboarding has finished.
 */

private const val TAG = "GroupInvite"

/** The member cap the app enforces, the same as the rest of the group code (rules allow 64). */
const val GROUP_MAX_MEMBERS = 63

const val GROUP_NAME_MAX = 30
const val GROUP_DESCRIPTION_MAX = 110

/** A group invite link waiting for onboarding to finish, JSON, see [stashGroupInvite]. */
const val PREF_PENDING_GROUP_INVITE = "mtc_pending_group_invite"

data class GroupInvite(
    val groupId: String,
    val groupName: String,
    val inviterName: String,
    /** True when it arrived with the install: the person already accepted by installing. */
    val fromInstall: Boolean
)

/** What a phone that is not (yet) a member can read about a group. */
data class GroupInfo(
    val name: String,
    val description: String,
    val picture: String,
    val memberCount: Int,
    val isMember: Boolean
)

enum class GroupJoinResult { JOINED, ALREADY_MEMBER, FULL, NOT_FOUND, FAILED }

fun buildGroupInviteLink(groupId: String, groupName: String, inviterName: String): String {
    return Uri.Builder()
        .scheme("https")
        .authority("www.mindtheclub.com")
        .appendPath("join")
        .appendQueryParameter("g", groupId)
        .appendQueryParameter("n", groupName)
        .appendQueryParameter("i", inviterName)
        .build()
        .toString()
}

/** Opens the Android share sheet with the invite text and link of [groupId]. */
fun shareGroupInvite(context: Context, groupId: String, groupName: String) {
    val link = buildGroupInviteLink(groupId, groupName, MySelf.name()?.trim().orEmpty())
    val text = context.getString(R.string.group_invite_share_text, groupName) + "\n\n" + link
    val title = context.getString(R.string.group_invite_share_title, groupName)

    // Plain text, like the friend invite: every receiving app unfurls the link into the
    // /join page's preview card.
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

/** The invite carried by a /join link, or null when [uri] is not one. */
fun parseGroupInvite(uri: Uri, fromInstall: Boolean): GroupInvite? {
    val groupId = uri.getQueryParameter("g")?.trim() ?: return null
    // A Firestore document id of ours: "group" + guid, never a path.
    if (!groupId.startsWith("group") || groupId.length > 100 || groupId.contains('/')) return null
    val name = uri.getQueryParameter("n")?.trim()?.take(GROUP_NAME_MAX * 2).orEmpty()
    val inviter = uri.getQueryParameter("i")?.trim()?.take(60).orEmpty()
    return GroupInvite(groupId, name, inviter, fromInstall)
}

/** The group invite inside a Play install referrer ("g=..&n=..&i=.."), or null. */
fun parseGroupInviteReferrer(referrer: String?): GroupInvite? {
    if (referrer.isNullOrBlank() || referrer.startsWith("mtc;")) return null
    return parseGroupInvite("https://x/?$referrer".toUri(), fromInstall = true)
}

fun stashGroupInvite(context: Context, invite: GroupInvite) {
    val json = JSONObject()
        .put("g", invite.groupId)
        .put("n", invite.groupName)
        .put("i", invite.inviterName)
        .put("install", invite.fromInstall)
    setPreference(PREF_PENDING_GROUP_INVITE, json.toString(), context.applicationContext)
}

fun hasPendingGroupInvite(context: Context): Boolean =
    !getPreference(PREF_PENDING_GROUP_INVITE, context).isNullOrEmpty()

/** Returns the stashed invite and clears it, so it can never fire twice. */
fun takePendingGroupInvite(context: Context): GroupInvite? {
    val raw = getPreference(PREF_PENDING_GROUP_INVITE, context)
    if (raw.isNullOrEmpty()) return null
    setPreference(PREF_PENDING_GROUP_INVITE, "", context.applicationContext)
    return try {
        val json = JSONObject(raw)
        GroupInvite(
            json.getString("g"),
            json.optString("n"),
            json.optString("i"),
            json.optBoolean("install")
        )
    } catch (e: Exception) {
        debugLine(TAG, "Unreadable pending invite: ${e.message}")
        null
    }
}

/** Reads [groupId]. Null when the group does not exist; throws when Firestore cannot be reached. */
suspend fun readGroupInfo(groupId: String): GroupInfo? = withContext(Dispatchers.IO) {
    val snapshot = FirebaseFirestore.getInstance()
        .collection("groups").document(groupId).get().await()
    if (!snapshot.exists()) return@withContext null

    @Suppress("UNCHECKED_CAST")
    val members = snapshot.get("members") as? Map<String, String> ?: emptyMap()
    GroupInfo(
        name = snapshot.getString("name").orEmpty(),
        description = snapshot.getString("description").orEmpty(),
        picture = snapshot.getString("picture").orEmpty(),
        memberCount = members.size,
        isMember = MySelf.userId() in members
    )
}

/**
 * Adds this user to [groupId] and saves the group on this phone. Joining is a single write on the
 * group document: no other member has to be online, and every group send reads the member list,
 * so the next message already reaches the newcomer.
 */
suspend fun joinGroupByInvite(groupId: String): GroupJoinResult = withContext(Dispatchers.IO) {
    val me = MySelf.userId() ?: return@withContext GroupJoinResult.FAILED
    try {
        val groupRef = FirebaseFirestore.getInstance().collection("groups").document(groupId)
        val snapshot = groupRef.get().await()
        if (!snapshot.exists()) return@withContext GroupJoinResult.NOT_FOUND

        @Suppress("UNCHECKED_CAST")
        val members = snapshot.get("members") as? Map<String, String> ?: emptyMap()
        val alreadyMember = me in members
        if (!alreadyMember) {
            if (members.size >= GROUP_MAX_MEMBERS) return@withContext GroupJoinResult.FULL
            groupRef.update("members.$me", "member").await()
            debugLine(TAG, "Joined group $groupId by invite link")
        }

        saveNewGroupAsPeer(
            groupId,
            snapshot.getString("name").orEmpty(),
            snapshot.getString("description").orEmpty(),
            snapshot.getString("picture").orEmpty()
        )
        if (alreadyMember) GroupJoinResult.ALREADY_MEMBER else GroupJoinResult.JOINED
    } catch (e: Exception) {
        debugLine(TAG, "Join of $groupId failed: ${e.message}")
        GroupJoinResult.FAILED
    }
}

/**
 * Creates a group with this user as founder and admin, plus [memberIds] (possibly none), and
 * tells those members as always (Notify.GROUP). Returns the groupId, or null when the group
 * document could not be written.
 *
 * The document is created with the same fields as every older version, and the description and
 * picture are written afterwards, each on its own: if either is refused the group still exists
 * and works, it only lacks that detail.
 */
suspend fun createGroupNow(
    context: Context,
    name: String,
    description: String,
    pictureUri: Uri?,
    memberIds: List<String>
): String? = withContext(Dispatchers.IO) {
    val me = MySelf.userId() ?: return@withContext null
    val groupId = "group${guid()}"
    val db = FirebaseFirestore.getInstance()
    val groupRef = db.collection("groups").document(groupId)

    val members = memberIds.associateWith { "member" }.toMutableMap()
    members[me] = "admin"

    try {
        groupRef.set(
            hashMapOf(
                "groupId" to groupId,
                "createdBy" to me,
                "createdAt" to FieldValue.serverTimestamp(),
                "members" to members,
                "name" to name
            )
        ).await()
        debugLine(TAG, "Group $groupId created with ${memberIds.size} invited member(s)")
    } catch (e: Exception) {
        debugLine(TAG, "Group creation failed: ${e.message}")
        return@withContext null
    }

    if (description.isNotEmpty()) {
        try {
            groupRef.update("description", description).await()
        } catch (e: Exception) {
            debugLine(TAG, "Description not saved: ${e.message}")
        }
    }

    var pictureUrl = ""
    if (pictureUri != null) {
        pictureUrl = uploadGroupPicture(context, groupId, pictureUri).orEmpty()
    }

    saveNewGroupAsPeer(groupId, name, description, pictureUrl)

    memberIds.forEach { userId ->
        notifyRemotePeer(userId, groupId, Notify.GROUP, name)
    }
    groupId
}

/**
 * Uploads [imageUri] as the picture of [groupId] and stores its URL on the group document.
 * Returns the URL, or null on failure. Same size and path as the group screen uses.
 */
suspend fun uploadGroupPicture(context: Context, groupId: String, imageUri: Uri): String? =
    withContext(Dispatchers.IO) {
        try {
            val bitmap = context.contentResolver.openInputStream(imageUri)?.use {
                BitmapFactory.decodeStream(it)
            } ?: return@withContext null

            val baos = ByteArrayOutputStream()
            resizeBitmap(bitmap).compress(Bitmap.CompressFormat.JPEG, 80, baos)

            val pictureRef = FirebaseStorage.getInstance().reference
                .child("group_pictures/${groupId}.jpg")
            pictureRef.putBytes(baos.toByteArray()).await()
            val url = pictureRef.downloadUrl.await().toString()

            FirebaseFirestore.getInstance().collection("groups").document(groupId)
                .update("picture", url).await()
            url
        } catch (e: Exception) {
            debugLine(TAG, "Group picture upload failed: ${e.message}")
            null
        }
    }

/**
 * Groups this user was added to by someone else (Notify.GROUP) and has not yet confirmed. The
 * group is already saved, so messages arriving meanwhile are kept; GroupInviteDialog asks, and
 * "Not now" leaves the group. groupId to the userId of who added us.
 */
object GroupInvitesToAccept {
    private const val PREFS = "GroupInvitesToAccept"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun add(context: Context, groupId: String, fromUserId: String) =
        prefs(context).edit { putString(groupId, fromUserId) }

    fun remove(context: Context, groupId: String) =
        prefs(context).edit { remove(groupId) }

    fun inviterOf(context: Context, groupId: String): String? =
        prefs(context).getString(groupId, null)

    /** One waiting invite, if any. */
    fun next(context: Context): Pair<String, String>? =
        prefs(context).all.entries.firstOrNull()?.let { (groupId, from) ->
            groupId to (from as? String).orEmpty()
        }
}
