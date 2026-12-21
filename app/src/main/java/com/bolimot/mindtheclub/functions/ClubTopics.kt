package com.bolimot.mindtheclub.functions

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.bolimot.mindtheclub.R
import com.google.android.material.chip.Chip

/**
 * What a club is about, for Discover. The club stores only the id; each phone shows the name in
 * its own language.
 *
 * The same ids live in C:\mtcShared\functions\src\clubTopics.js, with the words search finds
 * them by: the function drops an id it does not know. To add a topic: there, here and in the 8
 * strings.xml. Never rename or reuse an id.
 */
object ClubTopics {
    /** Topics per club. The Firestore rules refuse more. */
    const val MAX = 3

    private val names = linkedMapOf(
        "sport" to R.string.club_topic_sport,
        "outdoors" to R.string.club_topic_outdoors,
        "music" to R.string.club_topic_music,
        "film" to R.string.club_topic_film,
        "books" to R.string.club_topic_books,
        "art" to R.string.club_topic_art,
        "photography" to R.string.club_topic_photography,
        "games" to R.string.club_topic_games,
        "food" to R.string.club_topic_food,
        "travel" to R.string.club_topic_travel,
        "animals" to R.string.club_topic_animals,
        "technology" to R.string.club_topic_technology,
        "science" to R.string.club_topic_science,
        "languages" to R.string.club_topic_languages,
        "work" to R.string.club_topic_work,
        "family" to R.string.club_topic_family,
        "wellbeing" to R.string.club_topic_wellbeing,
        "motors" to R.string.club_topic_motors,
        "local" to R.string.club_topic_local,
        "other" to R.string.club_topic_other
    )

    /** Every id, in the order they are shown. */
    val ids: List<String> = names.keys.toList()

    /** The name in the phone's language; null for an id of a newer version. */
    fun name(context: Context, id: String): String? = names[id]?.let { context.getString(it) }

    /** The topics of a Firestore document, the known ones only. */
    fun from(value: Any?): List<String> =
        (value as? List<*>).orEmpty().filterIsInstance<String>().filter { it in names }.distinct().take(MAX)

    /** A chip for [parent], not added yet; its tag is [id]. */
    fun chip(parent: ViewGroup, id: String?, text: String): Chip =
        (LayoutInflater.from(parent.context).inflate(R.layout.club_topic_chip, parent, false) as Chip).apply {
            this.id = View.generateViewId()
            this.text = text
            tag = id
        }
}
