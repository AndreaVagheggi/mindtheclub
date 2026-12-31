package com.bolimot.mindtheclub.customViews

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.adapters.EmojiAdapter
import com.bolimot.mindtheclub.adapters.EmojiItem
import com.bolimot.mindtheclub.tools.EmojiCategory
import com.bolimot.mindtheclub.tools.RecentEmojis

/** Every emoji, under the title of its category, with a bar at the bottom that jumps to one. */
class EmojiPickerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private class Section(
        val title: Int,
        val icon: Int,
        val emojis: List<String>,
        val large: Boolean = false
    )

    private val recyclerView: RecyclerView
    private val categoryBar: LinearLayout

    init {
        orientation = VERTICAL
        LayoutInflater.from(context).inflate(R.layout.view_emoji_picker, this, true)
        recyclerView = findViewById(R.id.recyclerViewEmojis)
        recyclerView.setHasFixedSize(true)
        categoryBar = findViewById(R.id.emojiCategories)
    }

    /** Fills the list from the top, the latest recent ones included. */
    fun load(onEmojiSelected: (String) -> Unit) {
        val sections = buildSections()
        val items = mutableListOf<EmojiItem>()
        val titlePositions = sections.map { section ->
            val position = items.size
            items += EmojiItem.Title(section.title)
            section.emojis.mapTo(items) { EmojiItem.Emoji(it, section.large) }
            position
        }

        val emojiAdapter = EmojiAdapter(items) { emoji ->
            RecentEmojis.add(context, emoji)
            onEmojiSelected(emoji)
        }
        val grid = GridLayoutManager(context, EmojiAdapter.SPANS)
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = emojiAdapter.spanSize(position)
        }.apply {
            isSpanIndexCacheEnabled = true
            isSpanGroupIndexCacheEnabled = true
        }
        recyclerView.layoutManager = grid
        recyclerView.adapter = emojiAdapter

        val buttons = buildCategoryBar(sections) { index ->
            recyclerView.stopScroll()
            grid.scrollToPositionWithOffset(titlePositions[index], 0)
        }

        // Also called after the first layout and after a jump, so the bar always follows the list.
        recyclerView.clearOnScrollListeners()
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val first = grid.findFirstVisibleItemPosition()
                if (first == RecyclerView.NO_POSITION) return
                val current = titlePositions.indexOfLast { it <= first }
                buttons.forEachIndexed { index, button -> button.isSelected = index == current }
            }
        })
    }

    private fun buildSections(): List<Section> {
        val recent = RecentEmojis.get(context)
        val categories = EmojiCategory.entries.map {
            Section(it.title, it.icon, it.emojis, large = it == EmojiCategory.MTC)
        }
        return if (recent.isEmpty()) categories
        else listOf(Section(R.string.emoji_recent, R.drawable.ic_emoji_recent, recent)) + categories
    }

    private fun buildCategoryBar(sections: List<Section>, onClick: (Int) -> Unit): List<View> {
        categoryBar.removeAllViews()
        return sections.mapIndexed { index, section ->
            val button = LayoutInflater.from(context).inflate(R.layout.item_emoji_category, categoryBar, false)
            button.findViewById<ImageView>(R.id.emojiCategoryIcon).setImageResource(section.icon)
            button.contentDescription = context.getString(section.title)
            button.setOnClickListener { onClick(index) }
            categoryBar.addView(button)
            button
        }
    }
}
