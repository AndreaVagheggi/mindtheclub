package com.bolimot.mindtheclub.viewHolders.peers

import android.graphics.Color
import android.view.View
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.adapters.MembersAdapter
import com.bolimot.mindtheclub.dataModels.ReceivedRequest

/** A row of the group screen's members card (member_item.xml). */
class MembersViewHolder(itemView: View, private val listener: MembersAdapter.OnItemClickListener, private val forwardScreen: Boolean = false) : MemberBaseViewHolder(itemView, listener) {
    fun bind(request: ReceivedRequest?, isSelected: Boolean) {
        baseBind(request)

        if (request != null) {
            // The bio as second line, the row shrinks to one line without it. Set both ways:
            // the view holder is recycled.
            val bioView = itemView.findViewById<TextView>(R.id.lastMessage)
            bioView.text = request.bio
            bioView.visibility = if (request.bio.isNullOrBlank()) View.GONE else View.VISIBLE

            // Set BOTH ways on every bind: this view holder is recycled, and
            // leaving the badge alone for a plain member would inherit the
            // "Admin" label from whichever row previously used this view.
            itemView.findViewById<TextView>(R.id.roleBadge).visibility =
                if (request.role == "admin") View.VISIBLE else View.GONE

            val selectedColor = ContextCompat.getColor(itemView.context, R.color.mtc_transparent)
            itemView.setBackgroundColor(if (isSelected) selectedColor else Color.TRANSPARENT)

            if(forwardScreen) {
                itemView.setOnClickListener {
                    request.let { it1 -> listener.onItemClick(it1) }
                }

                itemView.setOnLongClickListener {
                    request.let { it1 -> listener.onItemLongClick(it1) }
                }
            }
        }
    }
}
