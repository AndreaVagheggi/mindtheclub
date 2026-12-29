package com.bolimot.mindtheclub.customViews

import android.content.Context
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatTextView
import com.bolimot.mindtheclub.tools.MtcEmoticon

/** Text that may hold MindTheClub's own emoticons: shows their drawings. Used by the reaction pills. */
class EmojiTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.textViewStyle
) : AppCompatTextView(context, attrs, defStyleAttr) {

    override fun setText(text: CharSequence?, type: BufferType?) {
        val drawn = MtcEmoticon.draw(context, text)
        super.setText(drawn, type)
        contentDescription = if (drawn === text || text == null) null else MtcEmoticon.plain(text)
    }
}
