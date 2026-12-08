package com.bolimot.mindtheclub.viewHolders.clubs

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.graphics.Typeface
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.adapters.ClubItem
import com.bolimot.mindtheclub.adapters.ClubsAdapter
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions

/** One club card (club_item.xml). */
class ClubViewHolder(itemView: View, private val listener: ClubsAdapter.OnItemClickListener) : RecyclerView.ViewHolder(itemView) {

    private val imageView: ImageView = itemView.findViewById(R.id.clubImage)
    private val nameView: TextView = itemView.findViewById(R.id.name)
    private val descView: TextView = itemView.findViewById(R.id.description)
    private val metaRow: View = itemView.findViewById(R.id.metaRow)
    private val ownerChip: View = itemView.findViewById(R.id.ownerChip)
    private val memberCountView: TextView = itemView.findViewById(R.id.memberCount)
    private val actionRow: View = itemView.findViewById(R.id.actionRow)
    private val membersButton: View = itemView.findViewById(R.id.membersButton)
    private val shareButton: View = itemView.findViewById(R.id.shareButton)
    private val moreButton: View = itemView.findViewById(R.id.moreButton)

    private val density = itemView.resources.displayMetrics.density

    private val flashAnimator = ObjectAnimator.ofFloat(imageView, "alpha", 1f, 0.5f, 1f).apply {
        duration = 800
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
    }

    /** A club with a picture shows it large; without one the plain icon needs less room. */
    private fun setImageHeight(dp: Int) {
        val px = (dp * density).toInt()
        if (imageView.layoutParams.height != px) {
            imageView.layoutParams = imageView.layoutParams.apply { height = px }
        }
    }

    fun bind(clubItem: ClubItem?) {
        if (clubItem == null) return

        // Reset first: a recycled card must not keep the blink or the italic of another one.
        flashAnimator.cancel()
        imageView.alpha = 1f
        imageView.clearAnimation()
        nameView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        descView.setTypeface(null, Typeface.NORMAL)

        if (clubItem.isLoading) {
            // Being created, or not read yet: no actions until the club exists.
            nameView.text = itemView.context.getString(R.string.creating_club)
            descView.text = itemView.context.getString(R.string.adding_club)
            nameView.setTypeface(Typeface.create("sans-serif-medium", Typeface.ITALIC))
            descView.setTypeface(null, Typeface.ITALIC)

            flashAnimator.start()

            Glide.with(itemView.context).clear(imageView)
            setImageHeight(NO_PICTURE_HEIGHT_DP)
            imageView.setImageResource(R.drawable.club_no_picture)

            metaRow.visibility = View.GONE
            actionRow.visibility = View.GONE
            itemView.setOnClickListener(null)
            itemView.isClickable = false
            return
        }

        nameView.text = clubItem.name
        descView.text = clubItem.description
        descView.visibility = if (clubItem.description.isBlank()) View.GONE else View.VISIBLE

        if (!clubItem.picture.isNullOrEmpty()) {
            setImageHeight(PICTURE_HEIGHT_DP)
            Glide.with(itemView.context)
                .load(clubItem.picture)
                .transition(DrawableTransitionOptions.withCrossFade())
                .placeholder(R.drawable.club_no_picture)
                .error(R.drawable.club_no_picture)
                .into(imageView)
        } else {
            Glide.with(itemView.context).clear(imageView)
            setImageHeight(NO_PICTURE_HEIGHT_DP)
            imageView.setImageResource(R.drawable.club_no_picture)
        }

        ownerChip.visibility = if (clubItem.owner) View.VISIBLE else View.GONE
        val count = clubItem.memberCount
        if (count != null) {
            memberCountView.text = itemView.resources.getQuantityString(
                R.plurals.group_invite_member_count, count, count
            )
            memberCountView.visibility = View.VISIBLE
        } else {
            memberCountView.visibility = View.GONE
        }
        metaRow.visibility =
            if (clubItem.owner || count != null) View.VISIBLE else View.GONE

        actionRow.visibility = View.VISIBLE
        itemView.isClickable = true
        itemView.setOnClickListener { listener.onItemClick(clubItem) }
        membersButton.setOnClickListener { listener.onMembersClick(clubItem) }
        shareButton.setOnClickListener { listener.onShareClick(clubItem) }
        moreButton.setOnClickListener { listener.onMoreClick(clubItem, it) }
    }

    private companion object {
        const val PICTURE_HEIGHT_DP = 180
        const val NO_PICTURE_HEIGHT_DP = 112
    }
}
