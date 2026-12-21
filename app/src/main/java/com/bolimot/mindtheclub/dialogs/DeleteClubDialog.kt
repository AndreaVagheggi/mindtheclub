package com.bolimot.mindtheclub.dialogs

import android.app.Dialog
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getClubViewModel
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Confirmation before deleting a club (owner) or leaving it (member). Same MtcDialog look as the
 * group one (group_exit_dialog.xml): the club's picture or initial, a chip saying what is about
 * to happen, the club name and the consequence.
 */
class DeleteClubDialog : DialogFragment() {
    private lateinit var clubId: String
    private var name: String = ""
    private var picture: String? = null
    private var owner: Boolean = true

    companion object {
        private const val ARG_CLUB_ID = "clubId"
        private const val ARG_CLUB_NAME = "name"
        private const val ARG_PICTURE = "picture"
        private const val ARG_OWNER = "owner"

        /** [owner] false: the same dialog asks to leave the club, which is what deleteClub does then. */
        fun newInstance(clubId: String, name: String, owner: Boolean = true, picture: String? = null): DeleteClubDialog {
            val args = Bundle().apply {
                putString(ARG_CLUB_ID, clubId)
                putString(ARG_CLUB_NAME, name)
                putString(ARG_PICTURE, picture)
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
        picture = arguments?.getString(ARG_PICTURE)
        owner = arguments?.getBoolean(ARG_OWNER, true) ?: true
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val activity = requireActivity()
        val view = activity.layoutInflater.inflate(R.layout.group_exit_dialog, null, false)
        val dialog = AlertDialog.Builder(activity).setView(view).create()

        val title = name.trim()
        view.findViewById<TextView>(R.id.groupName).text = title
        view.findViewById<TextView>(R.id.dialogInitial).text = dialogInitialOf(title)
        showPicture(view.findViewById(R.id.groupPic))

        view.findViewById<ImageView>(R.id.exitBadge)
            .setImageResource(if (owner) R.drawable.delete else R.drawable.ic_logout)
        view.findViewById<ImageView>(R.id.exitInfoIcon)
            .setImageResource(if (owner) R.drawable.delete else R.drawable.info)
        view.findViewById<TextView>(R.id.exitChip)
            .setText(if (owner) R.string.delete_club else R.string.leave_club)
        view.findViewById<TextView>(R.id.exitWarning)
            .setText(if (owner) R.string.delete_club_confirm else R.string.leave_club_confirm)

        val confirm = view.findViewById<TextView>(R.id.dialogConfirm)
        confirm.setText(if (owner) R.string.delete else R.string.leave)
        confirm.setOnClickListener { confirmed() }
        view.findViewById<View>(R.id.dialogCancel).setOnClickListener { dismiss() }

        popInOnShow(dialog, view.findViewById(R.id.dialogHero))
        return dialog
    }

    override fun onStart() {
        super.onStart()
        fitMtcDialogWindow(dialog)
    }

    /** The club picture is a Storage URL: shown only once it has loaded, the initial stays otherwise. */
    private fun showPicture(pictureView: ImageView) {
        val url = picture?.takeIf { it.isNotBlank() } ?: return
        Glide.with(this)
            .load(url)
            .listener(object : RequestListener<Drawable> {
                override fun onLoadFailed(
                    e: GlideException?, model: Any?, target: Target<Drawable>, isFirstResource: Boolean
                ): Boolean = false

                override fun onResourceReady(
                    resource: Drawable, model: Any, target: Target<Drawable>,
                    dataSource: DataSource, isFirstResource: Boolean
                ): Boolean {
                    pictureView.visibility = View.VISIBLE
                    return false
                }
            })
            .into(pictureView)
    }

    private fun confirmed() {
        // Captured BEFORE the dialog dismisses and detaches: it stays valid inside the coroutine.
        val activity = requireActivity()
        val callback = activity as? DeleteClubListener
        dismiss()

        activity.lifecycleScope.launch {
            debugLine("DeleteClubDialog", if (owner) "Deleting club" else "Leaving club")
            val success = withContext(Dispatchers.IO) {
                getClubViewModel().deleteClub(clubId)
            }
            if (success) callback?.onClubDeleted()
        }
    }

    interface DeleteClubListener {
        fun onClubDeleted()
    }
}
