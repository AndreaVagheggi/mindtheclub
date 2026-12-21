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
import com.bolimot.mindtheclub.functions.getBlockedUserRepository
import com.bolimot.mindtheclub.functions.getPeerViewModel
import com.bolimot.mindtheclub.tools.NO_PICTURE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BlockPeerDialog : DialogFragment() {

    private var listener: BlockPeerListener? = null

    companion object {
        private const val ARG_USER_ID = "userId"
        private const val ARG_NAME = "name"
        private const val ARG_PICTURE = "picture"

        fun newInstance(userId: String, name: String?, picture: String?): BlockPeerDialog {
            val args = Bundle().apply {
                putString(ARG_USER_ID, userId)
                putString(ARG_NAME, name)
                putString(ARG_PICTURE, picture)
            }
            return BlockPeerDialog().apply { arguments = args }
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val userId = arguments?.getString(ARG_USER_ID) ?: ""
        val name = arguments?.getString(ARG_NAME) ?: ""
        val picture = arguments?.getString(ARG_PICTURE)

        val view = requireActivity().layoutInflater.inflate(R.layout.block_peer_dialog, null, false)
        val dialog = AlertDialog.Builder(requireActivity()).setView(view).create()

        view.findViewById<TextView>(R.id.name).text = name
        // The peer's picture when there is a usable one, otherwise the initial.
        view.findViewById<TextView>(R.id.dialogInitial).text = dialogInitialOf(name)
        if (!picture.isNullOrBlank() && picture != NO_PICTURE) {
            val pictureView = view.findViewById<ImageView>(R.id.peerPic)
            pictureView.setImageURI(picture.toUri())
            if (pictureView.drawable != null) pictureView.visibility = View.VISIBLE
        }

        view.findViewById<View>(R.id.dialogConfirm).setOnClickListener {
            val callback = listener
            // Taken now: the dialog is already detached by the time the coroutine needs it.
            val appContext = requireContext().applicationContext
            requireActivity().lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    getBlockedUserRepository(appContext).blockUser(userId, name)
                    getPeerViewModel().blockPeer(userId)
                }
                callback?.onPeerBlocked()
            }
            dialog.dismiss()
        }
        view.findViewById<View>(R.id.dialogCancel).setOnClickListener { dialog.dismiss() }

        popInOnShow(dialog, view.findViewById(R.id.dialogHero))
        return dialog
    }

    override fun onStart() {
        super.onStart()
        fitMtcDialogWindow(dialog)
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        listener = context as? BlockPeerListener
    }

    override fun onDetach() {
        super.onDetach()
        listener = null
    }

    interface BlockPeerListener {
        fun onPeerBlocked()
    }
}
