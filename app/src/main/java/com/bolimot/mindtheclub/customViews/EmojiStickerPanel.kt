package com.bolimot.mindtheclub.customViews

import android.content.Context
import android.os.SystemClock
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.tools.MtcSticker
import com.bumptech.glide.Glide

/**
 * Emojis and stickers under the message field, in the place of the keyboard and as tall as it was.
 *
 * It gives way to the keyboard: whatever part of its height the keyboard takes, it gives up in the
 * same layout pass, so the message field stays still when one replaces the other. For this it must
 * be told of every change through [onKeyboardHeight].
 */
class EmojiStickerPanel @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    var isOpen = false
        private set

    private lateinit var field: EditText
    private var onSticker: (MtcSticker) -> Unit = {}
    private var onOpenChanged: (Boolean) -> Unit = {}

    private var openHeight = 0
    private var keyboardHeight = 0
    private var lastStickerAt = 0L

    private val picker: EmojiPickerView
    private val stickers: RecyclerView
    private val emojiTab: View
    private val stickerTab: View
    private val backspace: View

    init {
        orientation = VERTICAL
        isClickable = true // a tap between two emojis must not reach the chat
        visibility = GONE
        LayoutInflater.from(context).inflate(R.layout.view_emoji_sticker_panel, this, true)
        picker = findViewById(R.id.panelEmojis)
        stickers = findViewById(R.id.panelStickers)
        emojiTab = findViewById(R.id.panelEmojiTab)
        stickerTab = findViewById(R.id.panelStickerTab)
        backspace = findViewById(R.id.panelBackspace)

        emojiTab.setOnClickListener { showStickers(false) }
        stickerTab.setOnClickListener { showStickers(true) }
        backspace.setOnClickListener { deleteOne() }
        backspace.setOnLongClickListener {
            it.post(object : Runnable {
                override fun run() {
                    if (!backspace.isPressed) return
                    deleteOne()
                    backspace.postDelayed(this, DELETE_EVERY)
                }
            })
            true
        }
        showStickers(false)
    }

    /** [onSticker] null: emojis only. */
    fun setup(field: EditText, onSticker: ((MtcSticker) -> Unit)?, onOpenChanged: (Boolean) -> Unit) {
        this.field = field
        this.onOpenChanged = onOpenChanged
        if (onSticker == null) {
            findViewById<View>(R.id.panelTabs).visibility = INVISIBLE
        } else {
            this.onSticker = onSticker
        }
    }

    /** The caller hides the keyboard. */
    fun open() {
        if (isOpen) return
        val density = resources.displayMetrics.density
        val saved = prefs().getInt(KEY_HEIGHT, (DEFAULT_HEIGHT * density).toInt())
        val highest = (resources.displayMetrics.heightPixels * MAX_SCREEN_PART).toInt()
        openHeight = saved.coerceAtLeast((MIN_HEIGHT * density).toInt()).coerceAtMost(highest)

        picker.load(::insert)
        if (stickers.adapter == null) {
            stickers.layoutManager = GridLayoutManager(context, STICKER_COLUMNS)
            stickers.adapter = StickerAdapter()
        }
        isOpen = true
        visibility = VISIBLE
        requestLayout()
        onOpenChanged(true)
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        visibility = GONE
        onOpenChanged(false)
    }

    /** [height] is what the keyboard takes from the screen above the navigation bar, 0 if hidden. */
    fun onKeyboardHeight(height: Int) {
        if (height == keyboardHeight) return
        val appeared = keyboardHeight == 0
        keyboardHeight = height
        if (height > MIN_HEIGHT * resources.displayMetrics.density) {
            prefs().edit().putInt(KEY_HEIGHT, height).apply()
        }
        if (appeared) close() else if (isOpen) requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = if (isOpen) (openHeight - keyboardHeight).coerceAtLeast(0) else 0
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
    }

    private fun showStickers(show: Boolean) {
        picker.visibility = if (show) GONE else VISIBLE
        stickers.visibility = if (show) VISIBLE else GONE
        backspace.visibility = if (show) INVISIBLE else VISIBLE
        emojiTab.isSelected = !show
        stickerTab.isSelected = show
    }

    private fun insert(emoji: String) {
        val text = field.text ?: return
        // The word being typed is finished: the keyboard must not go back to it later.
        field.clearComposingText()
        caretToEndIfNone()
        val start = minOf(field.selectionStart, field.selectionEnd)
        val end = maxOf(field.selectionStart, field.selectionEnd)
        text.replace(start, end, emoji)
        field.setSelection((start + emoji.length).coerceAtMost(text.length))
    }

    /** As the key of the keyboard: Android knows how many characters an emoji is made of. */
    private fun deleteOne() {
        if (field.text.isNullOrEmpty()) return
        caretToEndIfNone()
        field.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
        field.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
    }

    private fun caretToEndIfNone() {
        if (field.selectionStart < 0 || field.selectionEnd < 0) field.setSelection(field.length())
    }

    private fun prefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private inner class StickerAdapter : RecyclerView.Adapter<StickerHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = StickerHolder(
            LayoutInflater.from(parent.context).inflate(R.layout.item_sticker, parent, false) as ImageView
        )

        override fun onBindViewHolder(holder: StickerHolder, position: Int) {
            val sticker = MtcSticker.entries[position]
            Glide.with(holder.image).load(sticker.drawable).into(holder.image)
            holder.image.contentDescription = sticker.emoji
            holder.image.setOnClickListener {
                // One tap sends and the panel stays open: a double tap must not send it twice.
                val now = SystemClock.elapsedRealtime()
                if (now - lastStickerAt > DOUBLE_TAP) {
                    lastStickerAt = now
                    onSticker(sticker)
                }
            }
        }

        override fun getItemCount(): Int = MtcSticker.entries.size
    }

    private class StickerHolder(val image: ImageView) : RecyclerView.ViewHolder(image)

    companion object {
        private const val PREFS = "emoji_sticker_panel"
        private const val KEY_HEIGHT = "keyboardHeight"
        private const val DEFAULT_HEIGHT = 290 // dp, until the keyboard has been seen once
        private const val MIN_HEIGHT = 240 // dp
        private const val MAX_SCREEN_PART = 0.55f
        private const val STICKER_COLUMNS = 4
        private const val DELETE_EVERY = 70L
        private const val DOUBLE_TAP = 600L
    }
}
