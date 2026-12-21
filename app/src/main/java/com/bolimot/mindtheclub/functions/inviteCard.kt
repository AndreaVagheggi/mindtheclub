package com.bolimot.mindtheclub.functions

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.ContextCompat
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.start.App
import com.bumptech.glide.Glide
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/*
 * The preview card of a club link, the picture Facebook, WhatsApp, Telegram and the others show
 * under the link: the club picture, its name, description and size.
 *
 * Clubs only, by the owner's decision of 14 Dec 2026: a club is public, made to meet new people,
 * so its link is meant for social posts. A group is private, for people one already knows, so
 * its link keeps the generic card and nothing about the group goes on a public address.
 *
 * Social apps build that card from the page's og: tags, read by a crawler that runs no script,
 * and the /join and /club pages are static files. So the phone draws the card when the link is
 * shared, uploads it as cards/<k>.jpg (public, write once, see storage.rules in C:\mtcShared)
 * and adds &k=<k> to the link. The mtc-invite worker on www.mindtheclub.com/club puts that
 * picture and the name into the og: tags; the /club page shows the same picture.
 *
 * Nothing here can stop a share: no network, a slow upload or any error and the link goes out
 * without k, which is today's generic card. The QR code never carries k (it opens the page, not
 * a social post). A new card per share: Facebook keeps a card per link, so a later share shows
 * the club as it is then.
 */

private const val TAG = "InviteCard"

private const val CARD_W = 1200
private const val CARD_H = 630
private const val CARD_TIMEOUT_MS = 8_000L
private const val CARD_MAX_BYTES = 450 * 1024

/** One share at a time: a second tap while a card is being made is ignored. */
private val cardInProgress = AtomicBoolean(false)

private class CardData(
    val name: String,
    val description: String,
    val picture: Bitmap?,
    val memberCount: Int?
)

/**
 * Makes the card of [clubId], then calls [share] on the main thread with its k, or with null when
 * no card could be made in time. Returns at once; [share] runs later, even if the screen that
 * asked has closed meanwhile.
 */
internal fun withClubCard(
    context: Context,
    clubId: String,
    fallbackName: String,
    share: (Context, String?) -> Unit
) {
    if (!cardInProgress.compareAndSet(false, true)) return
    val appContext = context.applicationContext
    App.instance!!.applicationScope.launch(Dispatchers.Main) {
        try {
            val cardId = withTimeoutOrNull(CARD_TIMEOUT_MS) {
                makeAndUploadCard(appContext, clubId, fallbackName)
            }
            if (cardId == null) debugLine(TAG, "No card for $clubId, sharing the plain link")
            val target = (context as? Activity)?.takeUnless { it.isFinishing || it.isDestroyed }
                ?: appContext
            share(target, cardId)
        } catch (e: Exception) {
            debugLine(TAG, "Share of $clubId failed: ${e.message}")
        } finally {
            cardInProgress.set(false)
        }
    }
}

/** The k of the uploaded card, or null when anything failed. */
private suspend fun makeAndUploadCard(
    context: Context,
    clubId: String,
    fallbackName: String
): String? = withContext(Dispatchers.IO) {
    try {
        val data = readClubInfo(clubId)?.let {
            CardData(
                it.name.ifBlank { fallbackName }, it.description,
                loadPicture(context, it.picture), it.memberCount
            )
        } ?: return@withContext null

        val bytes = withContext(Dispatchers.Default) {
            val card = drawClubCard(context, data)
            var quality = 85
            var out: ByteArray
            do {
                val baos = ByteArrayOutputStream()
                card.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                out = baos.toByteArray()
                quality -= 15
            } while (out.size > CARD_MAX_BYTES && quality >= 40)
            card.recycle()
            out
        }
        if (bytes.size > CARD_MAX_BYTES) return@withContext null

        val cardId = UUID.randomUUID().toString().replace("-", "")
        val metadata = StorageMetadata.Builder()
            .setContentType("image/jpeg")
            .setCacheControl("public, max-age=31536000, immutable")
            .build()
        FirebaseStorage.getInstance().reference.child("cards/$cardId.jpg")
            .putBytes(bytes, metadata).await()
        debugLine(TAG, "Card $cardId uploaded for $clubId, ${bytes.size} bytes")
        cardId
    } catch (e: Exception) {
        debugLine(TAG, "Card of $clubId not made: ${e.message}")
        null
    }
}

private fun loadPicture(context: Context, url: String): Bitmap? {
    if (url.isBlank()) return null
    return try {
        // Its own limit: a blocking get() is not interrupted by the coroutine timeout.
        Glide.with(context).asBitmap().load(url).submit(CARD_W, CARD_H).get(4, TimeUnit.SECONDS)
    } catch (e: Exception) {
        debugLine(TAG, "Picture not loaded: ${e.message}")
        null
    }
}

// ---- Drawing ---------------------------------------------------------------------------------

private val BAND = Color.parseColor("#2C2C2A")
private val BAND_TEXT = Color.parseColor("#D3D1C7")
private val BAND_MUTED = Color.parseColor("#B4B2A9")
private val NO_PICTURE = Color.parseColor("#607D8B")

/** The landscape club picture across the whole card, the text on a solid band at the bottom. */
private fun drawClubCard(context: Context, data: CardData): Bitmap {
    val bitmap = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val bandH = 200
    val pad = 44f

    canvas.drawColor(NO_PICTURE)
    if (data.picture != null) {
        drawCenterCrop(canvas, data.picture, Rect(0, 0, CARD_W, CARD_H))
    } else {
        ContextCompat.getDrawable(context, R.drawable.club_no_picture)?.let {
            it.setBounds(0, 0, CARD_W, CARD_H - bandH)
            it.draw(canvas)
        }
    }

    drawPill(
        canvas, context.getString(R.string.club_invite_label),
        Color.parseColor("#E1F5EE"), Color.parseColor("#0F6E56"),
        right = CARD_W - pad, top = 32f
    )

    val bandTop = (CARD_H - bandH).toFloat()
    canvas.drawRect(0f, bandTop, CARD_W.toFloat(), CARD_H.toFloat(), fill(BAND))

    // Right column: members on top, the MindTheClub mark at the bottom.
    val rightW = 300f
    val rightX = CARD_W - pad
    data.memberCount?.let { count ->
        val members = context.resources.getQuantityString(
            R.plurals.group_invite_member_count, count, count
        )
        val p = text(30f, BAND_TEXT).apply { textAlign = Paint.Align.RIGHT }
        canvas.drawText(members, rightX, bandTop + pad + 30f, p)
    }
    drawBrand(context, canvas, rightX, CARD_H - 40f, BAND_MUTED, alignRight = true)

    val textW = (CARD_W - pad - rightW - pad - 24f).toInt()
    val name = layout(data.name, text(54f, Color.WHITE, bold = true), textW, 1)
    val desc = if (data.description.isBlank()) null
    else layout(data.description, text(30f, BAND_TEXT), textW, 2)

    val blockH = name.height + (desc?.let { 10 + it.height } ?: 0)
    var y = bandTop + (bandH - blockH) / 2f
    drawLayout(canvas, name, pad, y)
    y += name.height + 10
    desc?.let { drawLayout(canvas, it, pad, y) }
    return bitmap
}

/** The MindTheClub mark and name, with its baseline at [baseline]. */
private fun drawBrand(
    context: Context,
    canvas: Canvas,
    x: Float,
    baseline: Float,
    color: Int,
    alignRight: Boolean
) {
    val label = "MindTheClub"
    val paint = text(28f, color)
    val labelW = paint.measureText(label)
    val logo = 44
    val gap = 12f
    val startX = if (alignRight) x - labelW - gap - logo else x
    ContextCompat.getDrawable(context, R.drawable.mtc_logo_icon)?.let {
        val top = (baseline - 34f).toInt()
        it.setBounds(startX.toInt(), top, startX.toInt() + logo, top + logo)
        it.draw(canvas)
    }
    canvas.drawText(label, startX + logo + gap, baseline, paint)
}

/** A rounded label; anchored by [left] or by [right]. Returns its height. */
private fun drawPill(
    canvas: Canvas,
    label: String,
    background: Int,
    foreground: Int,
    left: Float? = null,
    right: Float? = null,
    top: Float
): Float {
    val paint = text(26f, foreground, bold = true)
    val padX = 20f
    val h = 48f
    val w = paint.measureText(label) + padX * 2
    val x = left ?: ((right ?: w) - w)
    canvas.drawRoundRect(RectF(x, top, x + w, top + h), h / 2, h / 2, fill(background))
    val fm = paint.fontMetrics
    canvas.drawText(label, x + padX, top + h / 2 - (fm.ascent + fm.descent) / 2, paint)
    return h
}

private fun drawCenterCrop(canvas: Canvas, picture: Bitmap, dst: Rect) {
    val scale = maxOf(dst.width() / picture.width.toFloat(), dst.height() / picture.height.toFloat())
    val srcW = (dst.width() / scale).toInt()
    val srcH = (dst.height() / scale).toInt()
    val srcX = (picture.width - srcW) / 2
    val srcY = (picture.height - srcH) / 2
    val src = Rect(srcX, srcY, srcX + srcW, srcY + srcH)
    canvas.drawBitmap(picture, src, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
}

private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

private fun text(size: Float, color: Int, bold: Boolean = false) =
    TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.NORMAL)
        else Typeface.create("sans-serif", Typeface.NORMAL)
    }

private fun layout(text: String, paint: TextPaint, width: Int, maxLines: Int): StaticLayout =
    StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setIncludePad(false)
        .setMaxLines(maxLines)
        .setEllipsize(TextUtils.TruncateAt.END)
        .build()

private fun drawLayout(canvas: Canvas, layout: StaticLayout, x: Float, y: Float) {
    canvas.save()
    canvas.translate(x, y)
    layout.draw(canvas)
    canvas.restore()
}
