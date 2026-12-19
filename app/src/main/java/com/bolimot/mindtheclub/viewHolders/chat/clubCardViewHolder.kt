package com.bolimot.mindtheclub.viewHolders.chat

import android.graphics.Color
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.adapters.MessagesAdapter
import com.bolimot.mindtheclub.database.message.Message
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.formatDate
import com.bolimot.mindtheclub.functions.formatMessageTime
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.viewHolders.openReactionsOnClick
import com.bumptech.glide.Glide

/**
 * A club shared with a contact (SubType.CLUB on a Type.WEB message, see sendClubCard): picture,
 * name and description as the contact card shows a person, with "See club details" and, on a
 * received card, "Join club". The club travels as a link preview, so the fields are a link
 * preview's: nameAttached is the club name, textAttached its description, replyId its picture,
 * text the club link.
 */
class ClubCardViewHolder(itemView: View, private val listener: MessagesAdapter.OnItemClickListener) : RecyclerView.ViewHolder(itemView) {
    private lateinit var status: TextView
    private lateinit var reaction: TextView
    private lateinit var selectableView: View

    fun bind(message: Message?, displayDateHeader: Boolean, isSelected: Boolean) {
        try {
            message?.let {
                itemView.findViewById<TextView>(R.id.clubName).text = it.nameAttached
                val descriptionView = itemView.findViewById<TextView>(R.id.clubDescription)
                descriptionView.text = it.textAttached
                descriptionView.visibility = if (it.textAttached.isNullOrEmpty()) View.GONE else View.VISIBLE

                val currentMessage = it
                itemView.findViewById<View>(R.id.viewClub).setOnClickListener {
                    listener.onViewClubClick(currentMessage)
                }
                // Only on a received card: the sender is already in the club.
                itemView.findViewById<View>(R.id.joinClub)?.setOnClickListener {
                    listener.onJoinClubClick(currentMessage)
                }

                val image = itemView.findViewById<ImageView>(R.id.clubPicture)
                Glide.with(itemView.context)
                    .load(it.replyId?.takeIf { url -> url.isNotBlank() })
                    .placeholder(R.drawable.club_no_picture)
                    .error(R.drawable.club_no_picture)
                    .into(image)

                reaction = itemView.findViewById(R.id.emoji)
                reaction.openReactionsOnClick(it.messageId)
                reaction.text = it.reaction
                reaction.visibility = if (it.reaction.isNullOrEmpty()) View.GONE else View.VISIBLE

                itemView.findViewById<TextView>(R.id.time_stamp).text = formatMessageTime(it)
                // Never forwarded (a forward is an ordinary link) and never a reply: the
                // attached fields hold the club's name and description, not a quote.
                itemView.findViewById<TextView>(R.id.forwarded).visibility = View.GONE
                itemView.findViewById<View>(R.id.insert).visibility = View.GONE
                itemView.findViewById<TextView>(R.id.message).visibility = View.GONE

                status = itemView.findViewById(R.id.status)
                selectableView = itemView.findViewById(R.id.selectable_area)

                if (it.fromUserId == MySelf.userId()) {
                    status.text = it.status
                    status.visibility = View.VISIBLE
                } else {
                    status.visibility = View.GONE
                }
            }

            itemView.setOnClickListener {
                message?.let {
                    if (listener.isAnyMessageSelected()) {
                        listener.onItemLongClick(it, selectableView, displayDateHeader)
                    } else {
                        listener.onItemClick(it)
                    }
                }
            }

            itemView.setOnLongClickListener {
                message?.let { it1 -> listener.onItemLongClick(it1, selectableView, displayDateHeader) } ?: false
            }

            if (displayDateHeader) {
                itemView.findViewById<View>(R.id.date_header).visibility = View.VISIBLE
                if (message != null) {
                    itemView.findViewById<TextView>(R.id.dateTextView).text = formatDate(message.date)
                }
            } else {
                itemView.findViewById<View>(R.id.date_header).visibility = View.GONE
            }

            val selectedColor = ContextCompat.getColor(itemView.context, R.color.mtc_transparent)
            itemView.findViewById<View>(R.id.selectable_area)
                .setBackgroundColor(if (isSelected) selectedColor else Color.TRANSPARENT)

        } catch (ex: Exception) {
            debugLine("ClubCardViewHolder", "Exception: ${ex.message}")
        }
    }

    fun updateStatus(newStatus: String) {
        itemView.findViewById<TextView>(R.id.status).text = newStatus
    }

    fun updateReaction(emoji: String?) {
        val reactionView = itemView.findViewById<TextView>(R.id.emoji) ?: return
        reactionView.text = emoji
        reactionView.visibility = if (emoji.isNullOrEmpty()) View.GONE else View.VISIBLE
    }
}
