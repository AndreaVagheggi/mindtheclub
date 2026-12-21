package com.bolimot.mindtheclub.adapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.functions.ClubTopics
import com.bumptech.glide.Glide

/** One club of clubDirectory, as Discover shows it. [joined]: already on this phone. */
data class DiscoverClub(
    val clubId: String,
    val name: String,
    val description: String,
    val picture: String?,
    val memberCount: Int,
    val keywords: List<String>,
    /** Ids of ClubTopics. */
    val topics: List<String> = emptyList(),
    val joined: Boolean = false
)

/** The Discover list (ClubDiscover). Row and Join button both call [onOpen]. */
class DiscoverClubsAdapter(
    private val onOpen: (DiscoverClub) -> Unit
) : ListAdapter<DiscoverClub, DiscoverClubsAdapter.ViewHolder>(DIFF_CALLBACK) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.discover_club_item, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val club = getItem(position)
        val context = holder.itemView.context

        holder.name.text = club.name
        holder.description.text = club.description
        holder.description.visibility = if (club.description.isEmpty()) View.GONE else View.VISIBLE
        val members = context.resources.getQuantityString(
            R.plurals.group_invite_member_count, club.memberCount, club.memberCount
        )
        val topics = club.topics.mapNotNull { ClubTopics.name(context, it) }.joinToString(", ")
        holder.members.text = if (topics.isEmpty()) members else "$topics \u00B7 $members"

        if (!club.picture.isNullOrEmpty()) {
            Glide.with(context).load(club.picture)
                .placeholder(R.drawable.club_no_picture)
                .error(R.drawable.club_no_picture)
                .centerCrop()
                .into(holder.picture)
        } else {
            Glide.with(context).clear(holder.picture)
            holder.picture.setImageResource(R.drawable.club_no_picture)
        }

        holder.join.visibility = if (club.joined) View.GONE else View.VISIBLE
        holder.joined.visibility = if (club.joined) View.VISIBLE else View.GONE
        holder.join.setOnClickListener { onOpen(club) }
        holder.itemView.setOnClickListener { onOpen(club) }
        holder.itemView.contentDescription = club.name
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val picture: ImageView = view.findViewById(R.id.discoverPic)
        val name: TextView = view.findViewById(R.id.discoverName)
        val description: TextView = view.findViewById(R.id.discoverDescription)
        val members: TextView = view.findViewById(R.id.discoverMembers)
        val join: View = view.findViewById(R.id.discoverJoin)
        val joined: View = view.findViewById(R.id.discoverJoined)
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<DiscoverClub>() {
            override fun areItemsTheSame(oldItem: DiscoverClub, newItem: DiscoverClub): Boolean =
                oldItem.clubId == newItem.clubId

            override fun areContentsTheSame(oldItem: DiscoverClub, newItem: DiscoverClub): Boolean =
                oldItem == newItem
        }
    }
}
