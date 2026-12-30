package com.bolimot.mindtheclub.chat

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.tools.MtcSticker
import com.bumptech.glide.Glide
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment

/**
 * MindTheClub's stickers: one tap sends.
 *
 * [onStickerSelected] is null only when the system rebuilds the sheet after killing the app, and
 * then the sheet closes.
 */
class StickerPickerBottomSheet(
    private val onStickerSelected: ((MtcSticker) -> Unit)? = null
) : BottomSheetDialogFragment() {

    private var selected = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.bottom_sheet_sticker_picker, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val onSelected = onStickerSelected
        if (onSelected == null) {
            dismiss()
            return
        }

        val recyclerView = view.findViewById<RecyclerView>(R.id.recyclerViewStickers)
        recyclerView.layoutManager = GridLayoutManager(context, COLUMNS)
        recyclerView.adapter = StickerAdapter { sticker ->
            // A double tap must not send it twice.
            if (!selected) {
                selected = true
                onSelected(sticker)
                dismiss()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (dialog as? BottomSheetDialog)?.behavior?.apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    private class StickerAdapter(
        private val onClick: (MtcSticker) -> Unit
    ) : RecyclerView.Adapter<StickerViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = StickerViewHolder(
            LayoutInflater.from(parent.context).inflate(R.layout.item_sticker, parent, false) as ImageView
        )

        override fun onBindViewHolder(holder: StickerViewHolder, position: Int) {
            val sticker = MtcSticker.entries[position]
            Glide.with(holder.image).load(sticker.drawable).into(holder.image)
            holder.image.contentDescription = sticker.emoji
            holder.image.setOnClickListener { onClick(sticker) }
        }

        override fun getItemCount(): Int = MtcSticker.entries.size
    }

    private class StickerViewHolder(val image: ImageView) : RecyclerView.ViewHolder(image)

    companion object {
        private const val COLUMNS = 4
    }
}
