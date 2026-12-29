package com.bolimot.mindtheclub.chat

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.adapters.EmojiAdapter
import com.bolimot.mindtheclub.adapters.EmojiItem
import com.bolimot.mindtheclub.tools.EmojiCategory
import com.bolimot.mindtheclub.tools.RecentEmojis
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment

/**
 * Every emoji, under the title of its category, with a bar at the bottom that jumps to one.
 *
 * [onEmojiSelected] is null only when the system rebuilds the sheet after killing the app: the
 * message it was opened for is gone, so the sheet closes.
 */
class EmojiPickerBottomSheet(
    private val onEmojiSelected: ((String) -> Unit)? = null
) : BottomSheetDialogFragment() {

    private class Section(
        val title: Int,
        val icon: Int,
        val emojis: List<String>,
        val large: Boolean = false
    )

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

        val sections = buildSections()
        val items = mutableListOf<EmojiItem>()
        val titlePositions = sections.map { section ->
            val position = items.size
            items += EmojiItem.Title(section.title)
            section.emojis.mapTo(items) { EmojiItem.Emoji(it, section.large) }
            position
        }

        val emojiAdapter = EmojiAdapter(items) { emoji ->
            RecentEmojis.add(requireContext(), emoji)
            onSelected(emoji)
            dismiss()
        }
        val grid = GridLayoutManager(context, EmojiAdapter.SPANS)
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = emojiAdapter.spanSize(position)
        }.apply {
            isSpanIndexCacheEnabled = true
            isSpanGroupIndexCacheEnabled = true
        }

        val recyclerView = view.findViewById<RecyclerView>(R.id.recyclerViewEmojis)
        recyclerView.setHasFixedSize(true)
        recyclerView.layoutManager = grid
        recyclerView.adapter = emojiAdapter

        val buttons = buildCategoryBar(view.findViewById(R.id.emojiCategories), sections) { index ->
            recyclerView.stopScroll()
            grid.scrollToPositionWithOffset(titlePositions[index], 0)
        }

        // Also called after the first layout and after a jump, so the bar always follows the list.
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val first = grid.findFirstVisibleItemPosition()
                if (first == RecyclerView.NO_POSITION) return
                val current = titlePositions.indexOfLast { it <= first }
                buttons.forEachIndexed { index, button -> button.isSelected = index == current }
            }
        })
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

    private fun buildSections(): List<Section> {
        val recent = RecentEmojis.get(requireContext())
        val categories = EmojiCategory.entries.map {
            Section(it.title, it.icon, it.emojis, large = it == EmojiCategory.MTC)
        }
        return if (recent.isEmpty()) categories
        else listOf(Section(R.string.emoji_recent, R.drawable.ic_emoji_recent, recent)) + categories
    }

    private fun buildCategoryBar(
        bar: LinearLayout,
        sections: List<Section>,
        onClick: (Int) -> Unit
    ): List<View> = sections.mapIndexed { index, section ->
        val button = layoutInflater.inflate(R.layout.item_emoji_category, bar, false)
        button.findViewById<ImageView>(R.id.emojiCategoryIcon).setImageResource(section.icon)
        button.contentDescription = getString(section.title)
        button.setOnClickListener { onClick(index) }
        bar.addView(button)
        button
    }

    companion object {
        private const val SHEET_HEIGHT = 0.6f
    }
}
