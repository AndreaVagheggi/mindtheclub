package com.bolimot.mindtheclub.views

import android.graphics.Rect
import android.view.View
import android.widget.TextView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.functions.ClubTopics
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.switchmaterial.SwitchMaterial

/**
 * "Topics: choose up to 3" in New Club and Edit Club (club_topics_section). Shown while
 * [discoverSwitch] is on: a club out of Discover needs none. With [ClubTopics.MAX] chosen the
 * others are greyed out until one is removed.
 */
class ClubTopicPicker(private val section: View, private val discoverSwitch: SwitchMaterial) {
    private val count: TextView = section.findViewById(R.id.topicsCount)
    private val chips: List<Chip>

    /** False for a member, who sees neither the switch nor the topics (EditClub). */
    var editable: Boolean = true
        set(value) {
            field = value
            showSection()
        }

    /** The chosen ids, in the order the topics are shown. */
    val selected: List<String>
        get() = chips.filter { it.isChecked }.map { it.tag as String }

    init {
        val group: ChipGroup = section.findViewById(R.id.topicsGroup)
        chips = ClubTopics.ids.map { id ->
            ClubTopics.chip(group, id, ClubTopics.name(group.context, id).orEmpty()).also { chip ->
                group.addView(chip)
                chip.setOnCheckedChangeListener { _, _ -> refresh() }
            }
        }
        refresh()

        showSection()
        discoverSwitch.setOnCheckedChangeListener { button, isChecked ->
            showSection()
            // Switched on by hand: the topics appear below the fold, bring them into view.
            if (isChecked && button.isPressed) section.post {
                section.requestRectangleOnScreen(Rect(0, 0, section.width, section.height))
            }
        }
    }

    fun select(ids: List<String>) {
        chips.forEach { it.isChecked = it.tag in ids }
    }

    private fun showSection() {
        section.visibility = if (editable && discoverSwitch.isChecked) View.VISIBLE else View.GONE
    }

    private fun refresh() {
        val chosen = chips.count { it.isChecked }
        chips.forEach { it.isEnabled = it.isChecked || chosen < ClubTopics.MAX }
        count.text = count.context.getString(R.string.club_topics_count, chosen, ClubTopics.MAX)
    }
}
