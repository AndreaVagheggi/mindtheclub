package com.bolimot.mindtheclub.dialogs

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
import com.bolimot.mindtheclub.functions.ClubInvite
import com.bolimot.mindtheclub.functions.ClubJoinResult
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.joinClubByLink
import com.bolimot.mindtheclub.functions.readClubInfo
import com.bolimot.mindtheclub.functions.reportClub
import com.bolimot.mindtheclub.functions.showToast
import com.bolimot.mindtheclub.views.AppTab
import com.bumptech.glide.Glide
import kotlinx.coroutines.launch

/**
 * "Join this club?", for a club link opened with the app already installed. Same layout as the
 * group invite (group_invite_dialog.xml), with the club's texts. Join adds the club the way a
 * scanned QR code does and shows the Clubs tab; Not now does nothing.
 *
 * Whoever installed the app through a club link is not asked: see AppTab.consumePendingClubInvite.
 */
class ClubInviteDialog : DialogFragment() {

    companion object {
        const val TAG = "ClubInviteDialog"

        private const val ARG_CLUB_ID = "clubId"
        private const val ARG_CLUB_NAME = "clubName"

        /** One invite dialog at a time. */
        fun show(activity: FragmentActivity, invite: ClubInvite) {
            val fm = activity.supportFragmentManager
            if (fm.isStateSaved || fm.findFragmentByTag(TAG) != null) return
            ClubInviteDialog().apply {
                arguments = Bundle().apply {
                    putString(ARG_CLUB_ID, invite.clubId)
                    putString(ARG_CLUB_NAME, invite.clubName)
                }
            }.show(fm, TAG)
        }

        /**
         * After a join, by link, by install or from a club card in a chat: the Clubs tab, where
         * the new card appears. From any other screen the main screen is brought up on it, as
         * after a scanned club code.
         */
        fun showJoinResult(activity: FragmentActivity, result: ClubJoinResult) {
            when (result) {
                ClubJoinResult.JOINED -> (activity as? AppTab)?.openClubsTab()
                    ?: activity.startActivity(Intent(activity, AppTab::class.java).apply {
                        putExtra(AppTab.EXTRA_OPEN_CLUBS, true)
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    })
                ClubJoinResult.NOT_FOUND -> showToast(activity.getString(R.string.club_not_found), activity)
                ClubJoinResult.FAILED -> showToast(activity.getString(R.string.club_join_failed), activity)
            }
        }
    }

    private val clubId by lazy { arguments?.getString(ARG_CLUB_ID).orEmpty() }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val activity = requireActivity()
        val view = activity.layoutInflater.inflate(R.layout.group_invite_dialog, null, false)
        val dialog = AlertDialog.Builder(activity).setView(view).create()

        view.findViewById<TextView>(R.id.inviteChip).setText(R.string.club_invite_label)
        view.findViewById<TextView>(R.id.invitePrivacy).setText(R.string.club_invite_privacy)

        val nameView = view.findViewById<TextView>(R.id.groupInviteName)
        val descriptionView = view.findViewById<TextView>(R.id.groupInviteDescription)
        val metaView = view.findViewById<TextView>(R.id.groupInviteMeta)
        val picView = view.findViewById<ImageView>(R.id.groupInvitePic)
        picView.setImageResource(R.drawable.club_no_picture)

        nameView.text = arguments?.getString(ARG_CLUB_NAME).orEmpty()

        // Picture, description and size come from the club itself, the link only names it.
        lifecycleScope.launch {
            val info = try {
                readClubInfo(clubId)
            } catch (e: Exception) {
                debugLine(TAG, "Club info not readable: ${e.message}")
                null
            } ?: return@launch
            if (info.name.isNotEmpty()) nameView.text = info.name
            descriptionView.text = info.description
            descriptionView.visibility = if (info.description.isEmpty()) View.GONE else View.VISIBLE
            val count = info.memberCount
            if (count != null && count > 0) {
                metaView.text = resources.getQuantityString(R.plurals.group_invite_member_count, count, count)
                metaView.visibility = View.VISIBLE
            }
            if (info.picture.isNotEmpty()) {
                Glide.with(this@ClubInviteDialog).load(info.picture)
                    .placeholder(R.drawable.club_no_picture)
                    .error(R.drawable.club_no_picture)
                    .into(picView)
            }
        }

        val confirm = view.findViewById<TextView>(R.id.dialogConfirm)
        val cancel = view.findViewById<View>(R.id.dialogCancel)
        confirm.setText(R.string.club_invite_join)

        confirm.setOnClickListener {
            confirm.isEnabled = false
            cancel.isEnabled = false
            // The activity's scope: the join must finish even though the dialog is closing.
            activity.lifecycleScope.launch {
                val result = joinClubByLink(clubId)
                dialog.dismiss()
                showJoinResult(activity, result)
            }
        }
        cancel.setOnClickListener { dialog.dismiss() }

        // Google Play asks for a way to report what users publish. One tap, no second question:
        // a single report changes nothing, it takes several phones (reviewClubReport).
        view.findViewById<View>(R.id.inviteReportRow).visibility = View.VISIBLE
        val report = view.findViewById<View>(R.id.inviteReport)
        report.setOnClickListener {
            report.isEnabled = false
            activity.lifecycleScope.launch {
                val sent = reportClub(clubId)
                showToast(
                    activity.getString(if (sent) R.string.club_reported else R.string.club_report_failed),
                    activity
                )
                if (sent) dialog.dismiss() else report.isEnabled = true
            }
        }

        popInOnShow(dialog, view.findViewById(R.id.dialogHero))
        return dialog
    }

    override fun onStart() {
        super.onStart()
        fitMtcDialogWindow(dialog)
    }
}
