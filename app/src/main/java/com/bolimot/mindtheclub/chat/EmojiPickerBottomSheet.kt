package com.bolimot.mindtheclub.chat

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.customViews.EmojiPickerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment

/**
 * The emoji of a reaction: one tap chooses it and closes.
 *
 * [onEmojiSelected] is null only when the system rebuilds the sheet after killing the app: the
 * message it was opened for is gone, so the sheet closes.
 */
class EmojiPickerBottomSheet(
    private val onEmojiSelected: ((String) -> Unit)? = null
) : BottomSheetDialogFragment() {

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val view = inflater.inflate(R.layout.bottom_sheet_emoji_picker, container, false)
        // A fixed height keeps the category bar on screen, whatever the list is showing.
        view.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (resources.displayMetrics.heightPixels * SHEET_HEIGHT).toInt()
        )
        return view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val onSelected = onEmojiSelected
        if (onSelected == null) {
            dismiss()
            return
        }
        view.findViewById<EmojiPickerView>(R.id.emojiPicker).load { emoji ->
            onSelected(emoji)
            dismiss()
        }
    }

    override fun onStart() {
        super.onStart()
        // Open or closed, nothing in between: half open would hide the category bar.
        (dialog as? BottomSheetDialog)?.behavior?.apply {
            peekHeight = resources.displayMetrics.heightPixels
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    companion object {
        private const val SHEET_HEIGHT = 0.6f
    }
}
