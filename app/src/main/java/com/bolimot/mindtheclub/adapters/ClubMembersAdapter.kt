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
import com.bumptech.glide.Glide

/** One member of a club, as its member document shows it. [contact]: already in my contacts. */
data class ClubMember(
    val userId: String,
    val name: String,
    val bio: String,
    val picture: String?,
    val contact: Boolean
)

/** A club's member list (ClubMembersFragment). Not the group member list, which is MembersAdapter. */
class ClubMembersAdapter(
    private val onAdd: (ClubMember) -> Unit,
    private val onOpen: (ClubMember) -> Unit
): ListAdapter<ClubMember, ClubMembersAdapter.ViewHolder>(DIFF_CALLBACK) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.club_member_item, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val member = getItem(position)

        holder.name.text = member.name
        holder.bio.text = member.bio
        holder.bio.visibility = if (member.bio.isEmpty()) View.GONE else View.VISIBLE

        if (!member.picture.isNullOrEmpty()) {
            Glide.with(holder.itemView.context)
                .load(member.picture)
                .placeholder(R.drawable.peer)
                .error(R.drawable.peer)
                .into(holder.image)
        } else {
            Glide.with(holder.itemView.context).clear(holder.image)
            holder.image.setImageResource(R.drawable.peer)
        }

        // A contact, or a request already sent: nothing more to offer.
        holder.add.visibility = if (member.contact) View.INVISIBLE else View.VISIBLE
        holder.add.setOnClickListener { onAdd(member) }
        // A contact opens its detail screen, as in the group member list; anyone else is offered
        // the contact request, as the button does.
        holder.itemView.setOnClickListener { if (member.contact) onOpen(member) else onAdd(member) }
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(R.id.memberImage)
        val name: TextView = view.findViewById(R.id.memberName)
        val bio: TextView = view.findViewById(R.id.memberBio)
        val add: ImageView = view.findViewById(R.id.memberAdd)
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<ClubMember>() {
            override fun areItemsTheSame(oldItem: ClubMember, newItem: ClubMember): Boolean =
                oldItem.userId == newItem.userId

            override fun areContentsTheSame(oldItem: ClubMember, newItem: ClubMember): Boolean =
                oldItem == newItem
        }
    }
}
