package com.bolimot.mindtheclub.contactAcquisition

import android.app.Dialog
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import androidx.fragment.app.DialogFragment
import androidx.work.BackoffPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.database.peer.Peer
import com.bolimot.mindtheclub.dialogs.dialogInitialOf
import com.bolimot.mindtheclub.dialogs.fitMtcDialogWindow
import com.bolimot.mindtheclub.dialogs.popInOnShow
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.tools.Contact
import com.bolimot.mindtheclub.tools.NO_PICTURE
import com.bolimot.mindtheclub.works.AcquireContactWorker
import java.util.concurrent.TimeUnit

class NewPeerDialog : DialogFragment() {
    private val peer: Peer? by lazy {
        val args = arguments ?: return@lazy null
        val userId = args.getString(ARG_USER_ID) ?: return@lazy null
        val name = args.getString(ARG_NAME) ?: ""
        val bio = args.getString(ARG_BIO)

        Peer(0, userId, "", name, bio, null, Contact.NEW, "")
    }

    private val fingerprint: String? by lazy { arguments?.getString(ARG_FINGERPRINT) }

    private val finishOnAccept: Boolean by lazy { arguments?.getBoolean(ARG_FINISH_ON_ACCEPT, true) ?: true }

    private val resultKey: String? by lazy { arguments?.getString(ARG_RESULT_KEY) }

    private val club: Boolean by lazy { arguments?.getBoolean(ARG_CLUB, false) ?: false }

    private val picture: String? by lazy { arguments?.getString(ARG_PICTURE) }

    companion object {
        private const val ARG_USER_ID = "userId"
        private const val ARG_NAME = "name"
        private const val ARG_BIO = "bio"
        private const val ARG_FINGERPRINT = "fingerprint"
        private const val ARG_FINISH_ON_ACCEPT = "finishOnAccept"
        private const val ARG_RESULT_KEY = "resultKey"
        private const val ARG_CLUB = "club"
        private const val ARG_PICTURE = "picture"

        // Opt-in fragment result: hosts that pass this key as resultKey are told when the user
        // accepted, so they can react (leave the chat for the contact list). Hosts that pass no
        // key are not notified at all.
        const val RESULT_CONTACT_ACCEPTED = "newPeerAccepted"

        fun newInstance(
            userId: String,
            name: String,
            bio: String?,
            fingerprint: String? = null,
            finishOnAccept: Boolean = true,
            resultKey: String? = null,
            club: Boolean = false,
            picture: String? = null
        ): NewPeerDialog {
            return NewPeerDialog().apply {
                arguments = Bundle().apply {
                    putString(ARG_USER_ID, userId)
                    putString(ARG_NAME, name)
                    putString(ARG_BIO, bio)
                    putString(ARG_FINGERPRINT, fingerprint)
                    putBoolean(ARG_FINISH_ON_ACCEPT, finishOnAccept)
                    putString(ARG_RESULT_KEY, resultKey)
                    putBoolean(ARG_CLUB, club)
                    putString(ARG_PICTURE, picture)
                }
            }
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val peer = peer
        if (peer == null) {
            dismiss()
            return super.onCreateDialog(savedInstanceState)
        }

        val fragmentActivity = requireActivity()
        val builder = AlertDialog.Builder(fragmentActivity)
        val inflater = fragmentActivity.layoutInflater

        val view = inflater.inflate(R.layout.new_peer_dialog, null, false)
        builder.setView(view)

        val displayName = peer.name.trim()
        view.findViewById<TextView>(R.id.name).text = displayName
        view.findViewById<TextView>(R.id.dialogInitial).text = dialogInitialOf(displayName)
        // A picture already on this phone (a fellow group member's), otherwise the initial.
        val picture = picture
        if (!picture.isNullOrBlank() && picture != NO_PICTURE) {
            val pictureView = view.findViewById<ImageView>(R.id.peerPic)
            pictureView.setImageURI(picture.toUri())
            if (pictureView.drawable != null) pictureView.visibility = View.VISIBLE
        }
        view.findViewById<TextView>(R.id.addMessage).text =
            getString(R.string.new_peer_message, displayName)

        // The bio is optional: without one the line is removed, not left blank.
        val bio = peer.bio?.trim().orEmpty()
        view.findViewById<TextView>(R.id.bio).apply {
            text = bio
            visibility = if (bio.isEmpty()) View.GONE else View.VISIBLE
        }

        val dialog = builder.create()

        view.findViewById<View>(R.id.dialogConfirm).setOnClickListener {
            debugLine("NewPeerDialog", "Acquiring new peer")

            val inputData = workDataOf(
                "userId" to peer.userId,
                "name" to peer.name,
                "bio" to peer.bio,
                "fingerprint" to fingerprint,
                "club" to club,
            )

            val workRequest = OneTimeWorkRequestBuilder<AcquireContactWorker>()
                .setInputData(inputData)
                .setBackoffCriteria(
                    BackoffPolicy.LINEAR,
                    10, TimeUnit.SECONDS
                ).build()

            WorkManager.getInstance(fragmentActivity.applicationContext)
                .enqueue(workRequest)

            // Notify the host before dismissing, while the fragment is still
            // attached to its manager.
            resultKey?.let { key ->
                parentFragmentManager.setFragmentResult(key, Bundle())
            }

            dialog.dismiss()

            // Share or deep link flow: the activity was opened just for this handoff, so
            // finishing returns the user where they came from. Deferred invite flow (install
            // referrer): the host is the main screen, and finishing would close the whole app
            // right when the profile exchange with the inviter is about to start, quindi si
            // resta aperti.
            if (finishOnAccept) {
                fragmentActivity.finish()
            }
        }
        view.findViewById<View>(R.id.dialogCancel).setOnClickListener {
            dialog.dismiss()
        }

        popInOnShow(dialog, view.findViewById(R.id.dialogHero))

        return dialog
    }

    override fun onStart() {
        super.onStart()
        fitMtcDialogWindow(dialog)
    }
}
