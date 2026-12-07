package com.bolimot.mindtheclub.views

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import androidx.core.net.toUri
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.functions.debugLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.text.Normalizer

fun letterAvatar(name: String): Bitmap {
    val size = 120
    val bitmap = createBitmap(size, size)
    val canvas = Canvas(bitmap)

    val letter = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "#"

    val palette = intArrayOf(
        0xFFE57373.toInt(), 0xFFBA68C8.toInt(), 0xFF64B5F6.toInt(),
        0xFF4DB6AC.toInt(), 0xFF81C784.toInt(), 0xFFFFB74D.toInt(),
        0xFFA1887F.toInt(), 0xFF90A4AE.toInt(), 0xFF7986CB.toInt(),
        0xFF4FC3F7.toInt()
    )
    val color = palette[(name.hashCode() and 0x7FFFFFFF) % palette.size]

    val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    canvas.drawCircle(size / 2f, size / 2f, size / 2f, circlePaint)

    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = Color.WHITE
        textSize = size * 0.5f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }
    val yPos = size / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
    canvas.drawText(letter, size / 2f, yPos, textPaint)

    return bitmap
}

/**
 * One phone number of one address book contact: the invite screen shows one row per
 * number, so a contact saved twice (Google account and SIM) or with two numbers is no
 * longer two identical names. [key] is the number with formatting removed, used to drop
 * the same number appearing under several contacts.
 */
data class InviteEntry(
    val key: String,
    val name: String,
    val number: String,
    val label: String,
    val photoUri: String?,
    val showLabel: Boolean
)

private class RawInviteEntry(val key: String, val name: String, val number: String, val label: String, val photoUri: String?)

suspend fun loadInviteEntries(context: Context): List<InviteEntry> = withContext(Dispatchers.IO) {
    val raws = mutableListOf<RawInviteEntry>()
    val seen = mutableSetOf<String>()
    val projection = arrayOf(
        Phone.DISPLAY_NAME_PRIMARY,
        Phone.NUMBER,
        Phone.NORMALIZED_NUMBER,
        Phone.TYPE,
        Phone.LABEL,
        Phone.PHOTO_THUMBNAIL_URI
    )

    context.contentResolver.query(Phone.CONTENT_URI, projection, null, null, null)?.use { c ->
        val nameIdx = c.getColumnIndexOrThrow(Phone.DISPLAY_NAME_PRIMARY)
        val numIdx = c.getColumnIndexOrThrow(Phone.NUMBER)
        val normIdx = c.getColumnIndexOrThrow(Phone.NORMALIZED_NUMBER)
        val typeIdx = c.getColumnIndexOrThrow(Phone.TYPE)
        val labelIdx = c.getColumnIndexOrThrow(Phone.LABEL)
        val photoIdx = c.getColumnIndexOrThrow(Phone.PHOTO_THUMBNAIL_URI)
        while (c.moveToNext()) {
            val name = c.getString(nameIdx)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val number = c.getString(numIdx)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val key = c.getString(normIdx)?.takeIf { it.isNotEmpty() }
                ?: number.filterIndexed { i, ch -> ch.isDigit() || (i == 0 && ch == '+') }
            if (key.isEmpty() || !seen.add(key)) continue
            val label = Phone.getTypeLabel(context.resources, c.getInt(typeIdx), c.getString(labelIdx)).toString()
            raws.add(RawInviteEntry(key, name, number, label, c.getString(photoIdx)))
        }
    }

    // The number type is shown only where it tells two rows of the same name apart.
    val perName = raws.groupingBy { it.name.lowercase() }.eachCount()
    val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
    raws.sortedWith { a, b -> collator.compare(a.name, b.name) }
        .map { InviteEntry(it.key, it.name, it.number, it.label, it.photoUri, (perName[it.name.lowercase()] ?: 0) > 1) }
}

/** Letter under which a name is listed: accents removed (É goes with E), "#" for the rest. */
fun inviteSectionOf(name: String): String {
    val first = name.firstOrNull() ?: return "#"
    val base = Normalizer.normalize(first.toString(), Normalizer.Form.NFD).first()
    return if (base.isLetter()) base.uppercaseChar().toString() else "#"
}

sealed class InviteItem {
    data class Section(val letter: String) : InviteItem()
    data class Row(val entry: InviteEntry, val first: Boolean, val last: Boolean) : InviteItem()
}

/** Letter headings, each followed by its rows grouped into one rounded card. */
fun buildInviteItems(entries: List<InviteEntry>): List<InviteItem> {
    val items = mutableListOf<InviteItem>()
    val groups = entries.groupBy { inviteSectionOf(it.name) }
    // groupBy keeps first-seen order, which is the sorted order of the names.
    for ((letter, rows) in groups) {
        items.add(InviteItem.Section(letter))
        rows.forEachIndexed { i, entry ->
            items.add(InviteItem.Row(entry, first = i == 0, last = i == rows.lastIndex))
        }
    }
    return items
}

class InviteContactsAdapter(private val onInvite: (InviteEntry) -> Unit) :
    ListAdapter<InviteItem, RecyclerView.ViewHolder>(DIFF) {

    companion object {
        private const val TYPE_SECTION = 0
        private const val TYPE_ROW = 1

        private val DIFF = object : DiffUtil.ItemCallback<InviteItem>() {
            override fun areItemsTheSame(a: InviteItem, b: InviteItem) = when {
                a is InviteItem.Section && b is InviteItem.Section -> a.letter == b.letter
                a is InviteItem.Row && b is InviteItem.Row -> a.entry.key == b.entry.key
                else -> false
            }
            override fun areContentsTheSame(a: InviteItem, b: InviteItem) = a == b
        }
    }

    class SectionVH(view: View) : RecyclerView.ViewHolder(view) {
        val letter: TextView = view as TextView
    }

    class RowVH(view: View) : RecyclerView.ViewHolder(view) {
        val photo: ImageView = view.findViewById(R.id.contactPhoto)
        val name: TextView = view.findViewById(R.id.contactName)
        val number: TextView = view.findViewById(R.id.contactNumber)
        val invite: View = view.findViewById(R.id.contactInvite)
    }

    override fun getItemViewType(position: Int) =
        if (getItem(position) is InviteItem.Section) TYPE_SECTION else TYPE_ROW

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_SECTION) {
            SectionVH(inflater.inflate(R.layout.item_invite_section, parent, false))
        } else {
            RowVH(inflater.inflate(R.layout.item_invite_contact, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is InviteItem.Section -> (holder as SectionVH).letter.text = item.letter
            is InviteItem.Row -> bindRow(holder as RowVH, item)
        }
    }

    private fun bindRow(holder: RowVH, item: InviteItem.Row) {
        val entry = item.entry
        val ctx = holder.itemView.context

        holder.name.text = entry.name
        holder.number.text =
            if (entry.showLabel) ctx.getString(R.string.invite_number_with_label, entry.label, entry.number)
            else entry.number

        holder.itemView.background = rowBackground(ctx, item.first, item.last)

        var photoSet = false
        if (entry.photoUri != null) {
            try {
                ctx.contentResolver.openInputStream(entry.photoUri.toUri()).use { stream ->
                    val bmp = BitmapFactory.decodeStream(stream)
                    if (bmp != null) {
                        val rounded = RoundedBitmapDrawableFactory.create(ctx.resources, bmp)
                        rounded.isCircular = true
                        holder.photo.setImageDrawable(rounded)
                        photoSet = true
                    }
                }
            } catch (e: Exception) {
                debugLine("InviteContactsAdapter", "OnBind $e")
            }
        }
        if (!photoSet) {
            holder.photo.setImageBitmap(letterAvatar(entry.name))
        }

        holder.invite.contentDescription = ctx.getString(R.string.invite_row_button_cd, entry.name)
        holder.itemView.setOnClickListener { onInvite(entry) }
        holder.invite.setOnClickListener { onInvite(entry) }
    }

    // Grouped list: large outer corners on the first and last row of each letter, small
    // inner ones, like the rows of the empty contact list.
    private fun rowBackground(ctx: Context, first: Boolean, last: Boolean): RippleDrawable {
        val density = ctx.resources.displayMetrics.density
        val big = 20 * density
        val small = 6 * density
        val top = if (first) big else small
        val bottom = if (last) big else small
        val radii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
        val shape = GradientDrawable().apply {
            cornerRadii = radii
            setColor(ContextCompat.getColor(ctx, R.color.empty_state_row))
        }
        val mask = GradientDrawable().apply {
            cornerRadii = radii
            setColor(Color.WHITE)
        }
        val ripple = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.invite_row_ripple))
        return RippleDrawable(ripple, shape, mask)
    }
}
