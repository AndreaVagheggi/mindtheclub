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

    private var compact = false
    private var normalTop = 0
    private var normalBottom = 0

    override fun setText(text: CharSequence?, type: BufferType?) {
        val drawn = MtcEmoticon.draw(context, text)
        super.setText(drawn, type)
        val ours = drawn !== text
        contentDescription = if (ours && text != null) MtcEmoticon.plain(text) else null
        setCompact(ours)
    }

    /** The drawings are taller than text: less padding, so the pill covers no more of the bubble. */
    private fun setCompact(value: Boolean) {
        if (value == compact) return
        compact = value
        if (value) {
            normalTop = paddingTop
            normalBottom = paddingBottom
            val small = resources.displayMetrics.density.toInt()
            setPaddingRelative(paddingStart, small, paddingEnd, small)
        } else {
            setPaddingRelative(paddingStart, normalTop, paddingEnd, normalBottom)
        }
    }
}
