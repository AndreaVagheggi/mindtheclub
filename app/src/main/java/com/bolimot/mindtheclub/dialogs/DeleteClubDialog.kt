package com.bolimot.mindtheclub.dialogs

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getClubViewModel
import com.bolimot.mindtheclub.viewModel.ClubViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DeleteClubDialog : DialogFragment() {
    private lateinit var clubId: String
    private lateinit var viewModel: ClubViewModel
    private var listener: DeleteClubListener? = null
    private var name: String = ""
    private var owner: Boolean = true

    companion object {
        private const val ARG_CLUB_ID = "clubId"
        private const val ARG_CLUB_NAME = "name"
        private const val ARG_OWNER = "owner"

        /** [owner] false: the same dialog asks to leave the club, which is what deleteClub does then. */
        fun newInstance(clubId: String, name: String, owner: Boolean = true): DeleteClubDialog {
            val args = Bundle().apply {
                putString(ARG_CLUB_ID, clubId)
                putString(ARG_CLUB_NAME, name)
                putBoolean(ARG_OWNER, owner)
            }
            return DeleteClubDialog().apply {
                arguments = args
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        clubId = arguments?.getString(ARG_CLUB_ID)!!
        name = arguments?.getString(ARG_CLUB_NAME) ?: ""
        owner = arguments?.getBoolean(ARG_OWNER, true) ?: true

        viewModel = getClubViewModel()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return activity?.let { fragmentActivity ->

            val builder = AlertDialog.Builder(fragmentActivity)
            val inflater = requireActivity().layoutInflater
            val view = inflater.inflate(R.layout.delete_club_dialog, null, false)

            val nameView = view.findViewById<TextView>(R.id.name)
            nameView.text = name
            if (!owner) {
                view.findViewById<TextView>(R.id.addNewContact).text = getString(R.string.leave_club)
                view.findViewById<TextView>(R.id.addMessage).text = getString(R.string.leave_club_message)
            }

            builder.setView(view)

            builder.setPositiveButton(R.string.yes) { dialog, _ ->
                // Capture the listener locally BEFORE the dialog dismisses and detaches: this
                // reference stays valid inside the coroutine even if 'listener' goes null.
                val callback = activity as? DeleteClubListener

                requireActivity().lifecycleScope.launch {
                    debugLine("DeleteClubDialog", "User has pressed yes")

                    val success = withContext(Dispatchers.IO) {
                        debugLine("DeleteClubDialog", "Deleting club")
                        viewModel.deleteClub(clubId)
                    }

                    debugLine("DeleteClubDialog", "Calling onClubDeleted")

                    // Use the local 'callback', NOT the class property 'listener'
                    if (success) {
                        callback?.onClubDeleted()
                    }

                    // Make sure the dialog is dismissed, if auto-dismiss has not done it
                    if (this@DeleteClubDialog.isVisible) {
                        dialog.dismiss()
                    }
                }
            }

            builder.setNegativeButton(R.string.no) { dialog, _ ->
                dialog.dismiss()
            }

            val dialog = builder.create()

            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(android.graphics.Color.RED)
            }

            dialog
        } ?: throw IllegalStateException("Activity cannot be null")
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        listener = context as? DeleteClubListener
    }
    override fun onDetach() {
        super.onDetach()
        listener = null
    }
    interface DeleteClubListener {
        fun onClubDeleted()
    }
}

