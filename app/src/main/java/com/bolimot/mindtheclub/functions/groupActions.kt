package com.bolimot.mindtheclub.functions

import android.content.Context
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.dialogs.dialogInitialOf
import com.bolimot.mindtheclub.dialogs.fitMtcDialogWindow
import com.bolimot.mindtheclub.dialogs.popInOnShow
import com.bolimot.mindtheclub.sending.notifyRemotePeer
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.Notify
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/*
 * Leaving and deleting a group, shared by the group screen (GroupMembersActivity) and the
 * contact list toolbar (AppTab). Moved here unchanged from GroupMembersActivity. What each caller
 * does afterwards (closing its screen, the open chat, clearing a selection) stays with the caller.
 */

private const val TAG = "GroupActions"

/** True when this user is an admin of [groupId]. False on any error, including offline. */
suspend fun isGroupAdmin(groupId: String): Boolean = withContext(Dispatchers.IO) {
    try {
        val currentUserId = MySelf.userId() ?: return@withContext false
        val db = FirebaseFirestore.getInstance()
        val snapshot = db.collection("groups").document(groupId).get().await()
        if (!snapshot.exists()) return@withContext false

        @Suppress("UNCHECKED_CAST")
        val members = snapshot.get("members") as? Map<String, String>
            ?: return@withContext false
        members[currentUserId] == "admin"
    } catch (e: Exception) {
        debugLine(TAG, "Admin check error: ${e.message}")
        false
    }
}

fun showLeaveGroupDialog(activity: ComponentActivity, groupId: String, onLeave: () -> Unit) =
    showGroupExitDialog(activity, groupId, delete = false, onConfirm = onLeave)

fun showDeleteGroupDialog(activity: ComponentActivity, groupId: String, onDelete: () -> Unit) =
    showGroupExitDialog(activity, groupId, delete = true, onConfirm = onDelete)

/**
 * The MtcDialog confirmation (group_exit_dialog.xml): the group's picture or initial, a chip
 * saying what is about to happen, the group name and the consequence. Name and picture come
 * from the local group row; an empty title is acceptable if it is missing.
 */
private fun showGroupExitDialog(
    activity: ComponentActivity,
    groupId: String,
    delete: Boolean,
    onConfirm: () -> Unit
) {
    activity.lifecycleScope.launch {
        val group = try {
            getPeerViewModel().getPeer(groupId)
        } catch (e: Exception) {
            debugLine(TAG, "Group lookup for the exit dialog failed: ${e.message}")
            null
        }
        if (activity.isFinishing || activity.isDestroyed) return@launch

        val view = activity.layoutInflater.inflate(R.layout.group_exit_dialog, null, false)
        val dialog = AlertDialog.Builder(activity).setView(view).create()

        val name = group?.name?.trim().orEmpty()
        view.findViewById<TextView>(R.id.groupName).text = name
        view.findViewById<TextView>(R.id.dialogInitial).text = dialogInitialOf(name)
        val picture = group?.picture
        if (!picture.isNullOrBlank()) {
            val pictureView = view.findViewById<ImageView>(R.id.groupPic)
            pictureView.setImageURI(picture.toUri())
            if (pictureView.drawable != null) pictureView.visibility = View.VISIBLE
        }

        view.findViewById<ImageView>(R.id.exitBadge)
            .setImageResource(if (delete) R.drawable.delete else R.drawable.ic_logout)
        view.findViewById<ImageView>(R.id.exitInfoIcon)
            .setImageResource(if (delete) R.drawable.delete else R.drawable.info)
        view.findViewById<TextView>(R.id.exitChip)
            .setText(if (delete) R.string.delete_group else R.string.leave_group)
        view.findViewById<TextView>(R.id.exitWarning)
            .setText(if (delete) R.string.delete_group_confirm else R.string.leave_group_alert)

        val confirm = view.findViewById<TextView>(R.id.dialogConfirm)
        confirm.setText(if (delete) R.string.delete else R.string.leave)
        confirm.setOnClickListener {
            dialog.dismiss()
            onConfirm()
        }
        view.findViewById<View>(R.id.dialogCancel).setOnClickListener { dialog.dismiss() }

        popInOnShow(dialog, view.findViewById(R.id.dialogHero))
        dialog.show()
        fitMtcDialogWindow(dialog)
    }
}

/** Removes this user from [groupId] on Firestore, then the local group and its messages. Throws on failure. */
suspend fun leaveGroupNow(context: Context, groupId: String) = withContext(Dispatchers.IO) {
    val myUserId = MySelf.userId() ?: return@withContext
    val db = FirebaseFirestore.getInstance()
    val groupRef = db.collection("groups").document(groupId)

    try {
        groupRef.update("members.$myUserId", com.google.firebase.firestore.FieldValue.delete()).await()
        debugLine(TAG, "Removed myself from group $groupId in Firestore")
    } catch (e: Exception) {
        // A group its admin deleted cannot be updated (the rules refuse it): there is nothing to
        // leave, so only the local copy is cleaned up. Any other failure still throws.
        val gone = try {
            !groupRef.get(Source.SERVER).await().exists()
        } catch (_: Exception) {
            false
        }
        if (!gone) throw e
        debugLine(TAG, "Group $groupId no longer exists, cleaning up locally")
    }

    val messageRepository = getMessageRepository(context.applicationContext)
    messageRepository.deleteRemotePeerMessages(groupId)

    val peerViewModel = getPeerViewModel()
    val peer = peerViewModel.getPeer(groupId)
    if (peer != null) {
        peerViewModel.deletePeer(peer)
    }

    debugLine(TAG, "Local group data cleaned up after leaving")
}

/**
 * Tells every other member, deletes [groupId] and its picture, then the local group and its
 * messages. False when the group was already gone from Firestore (nothing else is done then).
 * Throws on failure.
 */
suspend fun deleteGroupNow(context: Context, groupId: String): Boolean = withContext(Dispatchers.IO) {
    val groupRef = FirebaseFirestore.getInstance()
        .collection("groups").document(groupId)
    val snapshot = groupRef.get().await()

    if (!snapshot.exists()) {
        debugLine(TAG, "Group already deleted")
        return@withContext false
    }

    @Suppress("UNCHECKED_CAST")
    val membersMap = snapshot.get("members") as? Map<String, String> ?: emptyMap()
    val myUserId = MySelf.userId() ?: return@withContext false
    val groupName = snapshot.getString("name") ?: ""

    // Deleted before notifying: a member who is not the sender's contact accepts the notice only
    // once the group is gone (isGroupGoneForMe), so it must not arrive while the group still exists.
    groupRef.delete().await()
    debugLine(TAG, "Group $groupId deleted from Firestore")

    membersMap.keys.filter { it != myUserId }.forEach { userId ->
        notifyRemotePeer(userId, groupId, Notify.GROUP_REMOVED, groupName)
    }

    try {
        FirebaseStorage.getInstance().reference
            .child("group_pictures/${groupId}.jpg")
            .delete()
            .await()
        debugLine(TAG, "Group picture deleted from Storage")
    } catch (e: Exception) {
        debugLine(TAG, "Group picture cleanup (may not exist): ${e.message}")
    }

    val messageRepository = getMessageRepository(context.applicationContext)
    messageRepository.deleteRemotePeerMessages(groupId)

    val peerViewModel = getPeerViewModel()
    val peer = peerViewModel.getPeer(groupId)
    if (peer != null) {
        peerViewModel.deletePeer(peer)
    }

    debugLine(TAG, "Local group data cleaned up")
    true
}
