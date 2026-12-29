package com.bolimot.mindtheclub.adapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.emoji2.text.EmojiCompat
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.tools.MtcEmoticon

/** An item of the emoji picker: the title of a category or one emoji under it, [Emoji.large] or not. */
sealed interface EmojiItem {
    data class Title(@StringRes val text: Int) : EmojiItem
    data class Emoji(val value: String, val large: Boolean = false) : EmojiItem
}

class EmojiAdapter(
    private val items: List<EmojiItem>,
    private val onEmojiClick: (String) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    /** How many of the [SPANS] of a row the item takes: 8 emojis a row, or 6 large ones. */
    fun spanSize(position: Int): Int = when (getItemViewType(position)) {
        R.layout.item_emoji_title -> SPANS
        R.layout.item_emoji_large -> SPANS / 6
        else -> SPANS / 8
    }

    override fun getItemViewType(position: Int): Int = when (val item = items[position]) {
        is EmojiItem.Title -> R.layout.item_emoji_title
        is EmojiItem.Emoji -> if (item.large) R.layout.item_emoji_large else R.layout.item_emoji
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(viewType, parent, false)
        return if (viewType == R.layout.item_emoji_title) TitleViewHolder(view) else EmojiViewHolder(view)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is EmojiItem.Title -> (holder as TitleViewHolder).bind(item.text)
            is EmojiItem.Emoji -> (holder as EmojiViewHolder).bind(item)
        }
    }

    override fun getItemCount(): Int = items.size

    private class TitleViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvTitle: TextView = itemView.findViewById(R.id.tvEmojiTitle)

        fun bind(@StringRes text: Int) = tvTitle.setText(text)
    }

    private inner class EmojiViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvEmoji: TextView = itemView.findViewById(R.id.tvEmoji)

        fun bind(item: EmojiItem.Emoji) {
            val emoji = item.value
            val scale = if (item.large) LARGE_SCALE else SMALL_SCALE
            val drawn = MtcEmoticon.draw(itemView.context, emoji, scale)
            val isOurs = drawn !== emoji
            tvEmoji.text = if (isOurs) drawn else EmojiCompat.get().process(emoji)
            tvEmoji.contentDescription = if (isOurs) MtcEmoticon.plain(emoji) else null
            itemView.setOnClickListener {
                onEmojiClick(emoji)
            }
        }
    }

    companion object {
        const val SPANS = 24

        // Our own drawings over the 28dp text of the cells: 46dp in their category, 36dp among the
        // recent ones, where the columns are narrower.
        private const val LARGE_SCALE = 46f / 28f
        private const val SMALL_SCALE = 36f / 28f
    }
}
