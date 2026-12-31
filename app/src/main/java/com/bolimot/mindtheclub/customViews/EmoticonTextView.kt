package com.bolimot.mindtheclub.customViews

import android.content.Context
import android.util.AttributeSet
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.tools.MtcEmoticon
import com.google.android.material.textview.MaterialTextView

/**
 * The text of a message, or a preview of it: shows MindTheClub's own emoticons among the words.
 * [getText] still holds their codes.
 */
class EmoticonTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.textViewStyle
) : MaterialTextView(context, attrs, defStyleAttr) {

    private var scale = MtcEmoticon.TEXT_SCALE
    private var hasOurs = false
    private var switching = false

    init {
        val values = context.obtainStyledAttributes(attrs, R.styleable.EmoticonTextView, defStyleAttr, 0)
        scale = values.getFloat(R.styleable.EmoticonTextView_emoticonScale, scale)
        values.recycle()
    }

    override fun setText(text: CharSequence?, type: BufferType?) {
        if (switching) {
            super.setText(text, type)
            return
        }
        val ours = MtcEmoticon.isIn(text)
        if (ours != hasOurs) {
            hasOurs = ours
            // EmojiCompat would draw the standard emoji of the code. Changing this sets the old
            // text again, which must go straight through.
            switching = true
            isEmojiCompatEnabled = !ours
            switching = false
        }
        super.setText(if (ours && text != null) MtcEmoticon.overlay(context, text, scale) else text, type)
    }
}
