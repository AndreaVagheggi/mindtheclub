package com.bolimot.mindtheclub.dialogs

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.chat.ChatScreen
import com.bolimot.mindtheclub.functions.GroupInvite
import com.bolimot.mindtheclub.functions.GroupInvitesToAccept
import com.bolimot.mindtheclub.functions.GroupJoinResult
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getPeerDao
import com.bolimot.mindtheclub.functions.joinGroupByInvite
import com.bolimot.mindtheclub.functions.leaveGroupNow
import com.bolimot.mindtheclub.functions.readGroupInfo
import com.bolimot.mindtheclub.functions.showToast
import com.bolimot.mindtheclub.start.App
import com.bumptech.glide.Glide
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Join this group?", in two cases:
 *
 *  - LINK: a group invite link opened with the app already installed. Join writes this user
 *    into the group (joinGroupByInvite) and opens its chat; Not now does nothing.
 *  - ADDED: a contact put this user in a group (Notify.GROUP). The group is already on this
 *    phone; Join only confirms it, Not now leaves it.
 *
 * Whoever installed the app through a link is not asked: see AppTab.consumePendingGroupInvite.
 */
class GroupInviteDialog : DialogFragment() {

    companion object {
        const val TAG = "GroupInviteDialog"

        private const val ARG_MODE = "mode"
        private const val ARG_GROUP_ID = "groupId"
        private const val ARG_GROUP_NAME = "groupName"
        private const val ARG_INVITER = "inviter"
        private const val MODE_LINK = "link"
        private const val MODE_ADDED = "added"

        /** ChatScreen extra: the group was joined just now through an install link, by this inviter. */
        const val EXTRA_JOINED_BY_INVITE = "joinedByInvite"

        fun forLink(invite: GroupInvite) = create(
            MODE_LINK, invite.groupId, invite.groupName, invite.inviterName
        )

        fun forAddedBy(groupId: String, groupName: String, inviterName: String) = create(
            MODE_ADDED, groupId, groupName, inviterName
        )

        private fun create(mode: String, groupId: String, name: String, inviter: String) =
            GroupInviteDialog().apply {
                arguments = Bundle().apply {
                    putString(ARG_MODE, mode)
                    putString(ARG_GROUP_ID, groupId)
                    putString(ARG_GROUP_NAME, name)
                    putString(ARG_INVITER, inviter)
                }
            }

        /** One invite dialog at a time. */
        fun show(activity: FragmentActivity, dialog: GroupInviteDialog) {
            val fm = activity.supportFragmentManager
            if (fm.isStateSaved || fm.findFragmentByTag(TAG) != null) return
            dialog.show(fm, TAG)
        }

        /**
         * Asks about the first group this user was added to and has not confirmed yet, if any.
         * [onlyGroupId] limits it to that group (the open chat).
         */
        fun askPendingIfAny(activity: FragmentActivity, onlyGroupId: String? = null) {
            val (groupId, fromUserId) = if (onlyGroupId != null) {
                val from = GroupInvitesToAccept.inviterOf(activity, onlyGroupId) ?: return
                onlyGroupId to from
            } else {
                GroupInvitesToAccept.next(activity) ?: return
            }
            activity.lifecycleScope.launch {
                val dao = getPeerDao(activity.applicationContext)
                val (group, inviter) = withContext(Dispatchers.IO) {
                    dao.getPeer(groupId) to dao.getPeer(fromUserId)
                }
                if (group == null) {
                    // Left or deleted meanwhile: nothing to confirm.
                    GroupInvitesToAccept.remove(activity, groupId)
                    return@launch
                }
                show(activity, forAddedBy(groupId, group.name, inviter?.name.orEmpty()))
            }
        }

        /** Opens the chat of [groupId], which must already be saved on this phone. */
        suspend fun openGroupChat(activity: Activity, groupId: String, joinedByInviter: String? = null) {
            val peer = withContext(Dispatchers.IO) {
                getPeerDao(activity.applicationContext).getPeer(groupId)
            } ?: return
            activity.startActivity(Intent(activity, ChatScreen::class.java).apply {
                putExtra("userId", peer.userId)
                putExtra("name", peer.name)
                putExtra("bio", peer.bio)
                putExtra("picture", peer.picture)
                joinedByInviter?.let { putExtra(EXTRA_JOINED_BY_INVITE, it) }
            })
        }

        /**
         * In the chat of a group joined through an install link: "You joined X, invited by Y",
         * with Leave. Informs without asking: installing was the answer already.
         */
        fun showJoinedNotice(activity: Activity, anchor: View, groupId: String, groupName: String) {
            val intent = activity.intent ?: return
            val inviter = intent.getStringExtra(EXTRA_JOINED_BY_INVITE) ?: return
            // Once only, also across a rotation.
            intent.removeExtra(EXTRA_JOINED_BY_INVITE)

            val text = if (inviter.isNotBlank()) {
                activity.getString(R.string.group_joined_by, groupName, inviter)
            } else {
                activity.getString(R.string.group_joined, groupName)
            }
            Snackbar.make(anchor, text, 8000)
                .setAction(R.string.leave) { leaveAndClose(activity, groupId) }
                .show()
        }

        private fun leaveAndClose(activity: Activity, groupId: String) {
            val context = activity.applicationContext
            GroupInvitesToAccept.remove(context, groupId)
            if (activity is ChatScreen) activity.finish()
            App.instance!!.applicationScope.launch(Dispatchers.IO) {
                try {
                    leaveGroupNow(context, groupId)
                } catch (e: Exception) {
                    debugLine(TAG, "Leave of $groupId failed: ${e.message}")
                }
            }
        }
    }

    private val mode by lazy { arguments?.getString(ARG_MODE) ?: MODE_LINK }
    private val groupId by lazy { arguments?.getString(ARG_GROUP_ID).orEmpty() }
    private val inviterName by lazy { arguments?.getString(ARG_INVITER).orEmpty() }

    private var description: String = ""

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val activity = requireActivity()
        val view = activity.layoutInflater.inflate(R.layout.group_invite_dialog, null, false)
        val dialog = AlertDialog.Builder(activity).setView(view).create()

        val nameView = view.findViewById<TextView>(R.id.groupInviteName)
        val descriptionView = view.findViewById<TextView>(R.id.groupInviteDescription)
        val metaView = view.findViewById<TextView>(R.id.groupInviteMeta)
        val picView = view.findViewById<ImageView>(R.id.groupInvitePic)

        nameView.text = arguments?.getString(ARG_GROUP_NAME).orEmpty()
        showMeta(metaView, null)

        // Picture, description and size come from the group itself, the link only names it.
        lifecycleScope.launch {
            val info = try {
                readGroupInfo(groupId)
            } catch (e: Exception) {
                debugLine(TAG, "Group info not readable: ${e.message}")
                null
            } ?: return@launch
            if (info.name.isNotEmpty()) nameView.text = info.name
            description = info.description
            descriptionView.text = info.description
            descriptionView.visibility = if (info.description.isEmpty()) View.GONE else View.VISIBLE
            showMeta(metaView, info.memberCount)
            if (info.picture.isNotEmpty()) {
                Glide.with(this@GroupInviteDialog).load(info.picture)
                    .placeholder(R.drawable.group_placeholder)
                    .error(R.drawable.group_placeholder)
                    .into(picView)
            }
        }

        val confirm = view.findViewById<View>(R.id.dialogConfirm)
        val cancel = view.findViewById<View>(R.id.dialogCancel)

        confirm.setOnClickListener {
            if (mode == MODE_ADDED) {
                confirmAdded(activity)
                dialog.dismiss()
            } else {
                confirm.isEnabled = false
                cancel.isEnabled = false
                joinByLink(activity, dialog)
            }
        }
        cancel.setOnClickListener {
            if (mode == MODE_ADDED) leaveAndClose(activity, groupId)
            dialog.dismiss()
        }

        popInOnShow(dialog, view.findViewById(R.id.dialogHero))
        return dialog
    }

    override fun onStart() {
        super.onStart()
        fitMtcDialogWindow(dialog)
    }

    private fun showMeta(view: TextView, memberCount: Int?) {
        val parts = buildList {
            if (inviterName.isNotBlank()) add(getString(R.string.group_invite_by, inviterName))
            if (memberCount != null && memberCount > 0) {
                add(resources.getQuantityString(R.plurals.group_invite_member_count, memberCount, memberCount))
            }
        }
        view.text = parts.joinToString(" · ")
        view.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun confirmAdded(activity: FragmentActivity) {
        val context = activity.applicationContext
        GroupInvitesToAccept.remove(context, groupId)
        val text = description
        if (text.isNotEmpty()) {
            // The description is not part of Notify.GROUP: keep the one just read.
            App.instance!!.applicationScope.launch(Dispatchers.IO) {
                val dao = getPeerDao(context)
                dao.getPeer(groupId)?.let { dao.updatePeerProfile(groupId, it.name, text, it.picture) }
            }
        }
        if (activity !is ChatScreen) {
            activity.lifecycleScope.launch { openGroupChat(activity, groupId) }
        }
    }

    private fun joinByLink(activity: FragmentActivity, dialog: Dialog) {
        // The activity's scope: the join must finish even though the dialog is closing.
        activity.lifecycleScope.launch {
            val result = joinGroupByInvite(groupId)
            dialog.dismiss()
            when (result) {
                GroupJoinResult.JOINED, GroupJoinResult.ALREADY_MEMBER -> openGroupChat(activity, groupId)
                GroupJoinResult.FULL -> showToast(activity.getString(R.string.group_invite_full), activity)
                GroupJoinResult.NOT_FOUND -> showToast(activity.getString(R.string.group_invite_gone), activity)
                GroupJoinResult.FAILED -> showToast(activity.getString(R.string.group_invite_failed), activity)
            }
        }
    }
}
