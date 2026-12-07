package com.bolimot.mindtheclub.dialogs

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.database.peer.Peer
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getPeerViewModel
import com.bolimot.mindtheclub.viewModel.PeerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DeletePeerDialog : DialogFragment() {

    private lateinit var peer: Peer
    private lateinit var viewModel: PeerViewModel
    private var listener: DeletePeerListener? = null

    companion object {
        private const val ARG_USER_ID = "userId"
        private const val ARG_NAME = "name"
        private const val ARG_BIO = "bio"
        private const val ARG_PIC = "picture"

        fun newInstance(userId: String, name: String?, bio: String?, picture: String?): DeletePeerDialog {
            val args = Bundle().apply {
                putString(ARG_USER_ID, userId)
                putString(ARG_NAME, name)
                putString(ARG_BIO, bio)
                putString(ARG_PIC, picture)
            }
            return DeletePeerDialog().apply {
                arguments = args
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val userId = arguments?.getString(ARG_USER_ID)
        val name = arguments?.getString(ARG_NAME).orEmpty()
        val bio = arguments?.getString(ARG_BIO)
        val picture = arguments?.getString(ARG_PIC)

        // Name goes in the name field (it used to land in token, so the dialog showed no name).
        peer = Peer(0, userId!!, "", name, bio, picture, "", "")
        viewModel = getPeerViewModel()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return activity?.let { fragmentActivity ->

            val builder = AlertDialog.Builder(fragmentActivity)
            val inflater = requireActivity().layoutInflater
            val view = inflater.inflate(R.layout.delete_peer_dialog, null, false)
            builder.setView(view)

            val isGroup = peer.userId.startsWith("group")
            val displayName = peer.name.trim()

            view.findViewById<TextView>(R.id.name).text = displayName
            view.findViewById<TextView>(R.id.deleteChip).setText(
                if (isGroup) R.string.delete_group else R.string.delete_contact
            )
            // Deleting removes the chat's messages and their files from this phone
            // (MessageRepository.deleteRemotePeerMessages): say so before it happens.
            view.findViewById<TextView>(R.id.deleteWarning).text =
                if (isGroup) getString(R.string.delete_group_warning)
                else getString(R.string.delete_peer_warning, displayName)

            // The peer's picture when there is a usable one, otherwise the initial.
            view.findViewById<TextView>(R.id.dialogInitial).text = dialogInitialOf(displayName)
            val pictureView = view.findViewById<ImageView>(R.id.peerPic)
            val picture = peer.picture
            if (!picture.isNullOrBlank()) {
                pictureView.setImageURI(picture.toUri())
                if (pictureView.drawable != null) pictureView.visibility = View.VISIBLE
            }

            val dialog = builder.create()

            view.findViewById<View>(R.id.dialogConfirm).setOnClickListener {
                val callback = listener

                requireActivity().lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        viewModel.deletePeerByUserId(peer.userId)

                        if (isGroup) {
                            debugLine("DeletePeerDialog", "Deleting group: ${peer.name}")
                            viewModel.deleteGroup(peer.userId)
                        }
                    }
                    callback?.onPeerDeleted()
                }
                dialog.dismiss()
            }

            view.findViewById<View>(R.id.dialogCancel).setOnClickListener {
                dialog.dismiss()
            }

            popInOnShow(dialog, view.findViewById(R.id.dialogHero))

            dialog
        } ?: throw IllegalStateException("Activity cannot be null")
    }

    override fun onStart() {
        super.onStart()
        fitMtcDialogWindow(dialog)
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        listener = context as? DeletePeerListener
    }
    override fun onDetach() {
        super.onDetach()
        listener = null
    }
    interface DeletePeerListener {
        fun onPeerDeleted()
    }
}
