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
 * "Join this group?": a group invite link opened with the app already installed. Join writes
 * this user into the group (joinGroupByInvite) and opens its chat; Not now does nothing.
 *
 * Whoever installed the app through a link is not asked: see AppTab.consumePendingGroupInvite.
 * Nor is a user a contact adds to a group (Notify.GROUP): they are in at once, as originally
 * designed, and can leave from the group screen.
 */
class GroupInviteDialog : DialogFragment() {

    companion object {
        const val TAG = "GroupInviteDialog"

        private const val ARG_GROUP_ID = "groupId"
        private const val ARG_GROUP_NAME = "groupName"
        private const val ARG_INVITER = "inviter"

        /** ChatScreen extra: the group was joined just now through an install link, by this inviter. */
        const val EXTRA_JOINED_BY_INVITE = "joinedByInvite"

        fun forLink(invite: GroupInvite) =
            GroupInviteDialog().apply {
                arguments = Bundle().apply {
                    putString(ARG_GROUP_ID, invite.groupId)
                    putString(ARG_GROUP_NAME, invite.groupName)
                    putString(ARG_INVITER, invite.inviterName)
                }
            }

        /** One invite dialog at a time. */
        fun show(activity: FragmentActivity, dialog: GroupInviteDialog) {
            val fm = activity.supportFragmentManager
            if (fm.isStateSaved || fm.findFragmentByTag(TAG) != null) return
            dialog.show(fm, TAG)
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

    private val groupId by lazy { arguments?.getString(ARG_GROUP_ID).orEmpty() }
    private val inviterName by lazy { arguments?.getString(ARG_INVITER).orEmpty() }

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
            confirm.isEnabled = false
            cancel.isEnabled = false
            joinByLink(activity, dialog)
        }
        cancel.setOnClickListener { dialog.dismiss() }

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
