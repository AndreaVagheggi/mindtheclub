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

/** A row of the emoji picker: the title of a category or one emoji under it. */
sealed interface EmojiItem {
    data class Title(@StringRes val text: Int) : EmojiItem
    data class Emoji(val value: String) : EmojiItem
}

class EmojiAdapter(
    private val items: List<EmojiItem>,
    private val onEmojiClick: (String) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    fun isTitle(position: Int): Boolean = items[position] is EmojiItem.Title

    override fun getItemViewType(position: Int): Int =
        if (isTitle(position)) R.layout.item_emoji_title else R.layout.item_emoji

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(viewType, parent, false)
        return if (viewType == R.layout.item_emoji_title) TitleViewHolder(view) else EmojiViewHolder(view)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is EmojiItem.Title -> (holder as TitleViewHolder).bind(item.text)
            is EmojiItem.Emoji -> (holder as EmojiViewHolder).bind(item.value)
        }
    }

    override fun getItemCount(): Int = items.size

    private class TitleViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvTitle: TextView = itemView.findViewById(R.id.tvEmojiTitle)

        fun bind(@StringRes text: Int) = tvTitle.setText(text)
    }

    private inner class EmojiViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvEmoji: TextView = itemView.findViewById(R.id.tvEmoji)

        fun bind(emoji: String) {
            val drawn = MtcEmoticon.draw(itemView.context, emoji)
            val isOurs = drawn !== emoji
            tvEmoji.text = if (isOurs) drawn else EmojiCompat.get().process(emoji)
            tvEmoji.contentDescription = if (isOurs) MtcEmoticon.plain(emoji) else null
            itemView.setOnClickListener {
                onEmojiClick(emoji)
            }
        }
    }
}
