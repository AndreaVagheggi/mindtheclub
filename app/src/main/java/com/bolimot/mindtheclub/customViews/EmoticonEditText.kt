package com.bolimot.mindtheclub.customViews

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatEditText
import com.bolimot.mindtheclub.tools.MtcEmoticon

/**
 * A text field that shows MindTheClub's own emoticons while writing. Its text holds their codes,
 * so it can be sent as it is.
 */
open class EmoticonEditText @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.editTextStyle
) : AppCompatEditText(context, attrs, defStyleAttr) {

    init {
        addTextChangedListener(object : TextWatcher {
            private var refreshing = false

            // Here and not in onTextChanged, where EmojiCompat is still adding its own emojis.
            override fun afterTextChanged(s: Editable?) {
                if (s == null || refreshing) return
                refreshing = true
                MtcEmoticon.refresh(this@EmoticonEditText.context, s, MtcEmoticon.TEXT_SCALE)
                refreshing = false
            }

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
    }
}
