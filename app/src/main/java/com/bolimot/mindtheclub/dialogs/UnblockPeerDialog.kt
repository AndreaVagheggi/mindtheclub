package com.bolimot.mindtheclub.dialogs

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.functions.getBlockedUserRepository
import com.bolimot.mindtheclub.functions.getPeerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class UnblockPeerDialog : DialogFragment() {

    private var listener: UnblockPeerListener? = null

    companion object {
        private const val ARG_USER_ID = "userId"
        private const val ARG_NAME = "name"

        fun newInstance(userId: String, name: String): UnblockPeerDialog {
            val args = Bundle().apply {
                putString(ARG_USER_ID, userId)
                putString(ARG_NAME, name)
            }
            return UnblockPeerDialog().apply { arguments = args }
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val userId = arguments?.getString(ARG_USER_ID) ?: ""
        val name = arguments?.getString(ARG_NAME) ?: ""

        val view = requireActivity().layoutInflater.inflate(R.layout.unblock_peer_dialog, null, false)
        val dialog = AlertDialog.Builder(requireActivity()).setView(view).create()

        view.findViewById<TextView>(R.id.name).text = name
        view.findViewById<TextView>(R.id.dialogInitial).text = dialogInitialOf(name)

        view.findViewById<View>(R.id.dialogConfirm).setOnClickListener {
            val callback = listener
            // Taken now: the dialog is already detached by the time the coroutine needs it.
            val appContext = requireContext().applicationContext
            requireActivity().lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    getBlockedUserRepository(appContext).unblockUser(userId)
                    getPeerViewModel().unblockPeer(userId)
                }
                callback?.onPeerUnblocked()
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
        listener = context as? UnblockPeerListener
    }

    override fun onDetach() {
        super.onDetach()
        listener = null
    }

    interface UnblockPeerListener {
        fun onPeerUnblocked()
    }
}
