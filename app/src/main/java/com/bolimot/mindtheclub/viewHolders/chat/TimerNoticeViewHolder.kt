package com.bolimot.mindtheclub.viewHolders.chat

import android.graphics.Color
import android.view.View
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.adapters.MessagesAdapter
import com.bolimot.mindtheclub.database.message.Message
import com.bolimot.mindtheclub.functions.DisappearingTimer
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.formatDate

/**
 * A disappearing messages change line (SubType.TIMER), in 1:1 and group chats alike. The text is
 * built here in this phone's language from the value in the message; the sentence the sender
 * wrote in [Message.text] is only for older versions.
 *
 * Behaves like the missed call line: tap and long press only take part in selection.
 */
class TimerNoticeViewHolder(
    itemView: View,
    private val listener: MessagesAdapter.OnItemClickListener
) : RecyclerView.ViewHolder(itemView) {

    /** [senderName] null means the change is mine. */
    fun bind(message: Message, displayDateHeader: Boolean, isSelected: Boolean, senderName: String?) {
        try {
            val selectableView = itemView.findViewById<View>(R.id.selectable_area)
            itemView.findViewById<TextView>(R.id.message).text =
                DisappearingTimer.noticeText(itemView.context, message, senderName)

            itemView.setOnClickListener {
                if (listener.isAnyMessageSelected()) {
                    listener.onItemLongClick(message, selectableView, displayDateHeader)
                }
            }
            itemView.setOnLongClickListener {
                listener.onItemLongClick(message, selectableView, displayDateHeader)
            }

            val dateHeader = itemView.findViewById<View>(R.id.date_header)
            if (displayDateHeader) {
                dateHeader.visibility = View.VISIBLE
                itemView.findViewById<TextView>(R.id.dateTextView).text = formatDate(message.date)
            } else {
                dateHeader.visibility = View.GONE
            }

            val selectedColor = ContextCompat.getColor(itemView.context, R.color.mtc_transparent)
            selectableView.setBackgroundColor(if (isSelected) selectedColor else Color.TRANSPARENT)
        } catch (ex: Exception) {
            debugLine("TimerNoticeViewHolder", "bind failed: ${ex.message}")
        }
    }
}
