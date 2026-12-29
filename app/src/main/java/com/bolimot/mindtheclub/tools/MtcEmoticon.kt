package com.bolimot.mindtheclub.tools

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ReplacementSpan
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import com.bolimot.mindtheclub.R
import kotlin.math.roundToInt

private const val TAG_BASE = 0xE0000
private const val TAG_END = 0xE007F

// Outside the enum: its companion does not exist yet while the entries are being created.
private fun tag(name: String): String = buildString {
    name.forEach { appendCodePoint(TAG_BASE + it.code) }
    appendCodePoint(TAG_END)
}

/**
 * MindTheClub's own emoticons: the postman pigeon's faces.
 *
 * A reaction travels as plain text, so each one is a [code]: a standard emoji followed by an
 * invisible Unicode tag, the way the flag of Scotland is a black flag plus a tag. A phone that
 * knows the code shows the drawing, any other is left with the standard emoji.
 *
 * The codes are stored in chats and backups: never change or reuse the emoji or the [number] of
 * an entry, only add new ones.
 */
enum class MtcEmoticon(private val emoji: String, number: Int, @DrawableRes private val drawable: Int) {
    HAPPY("\uD83D\uDE0A", 1, R.drawable.emoticon_mtc_happy),
    LAUGH("\uD83D\uDE02", 2, R.drawable.emoticon_mtc_laugh),
    LOVE("\uD83D\uDE0D", 3, R.drawable.emoticon_mtc_love),
    WINK("\uD83D\uDE09", 4, R.drawable.emoticon_mtc_wink),
    KISS("\uD83D\uDE18", 5, R.drawable.emoticon_mtc_kiss),
    SURPRISED("\uD83D\uDE2E", 6, R.drawable.emoticon_mtc_surprised),
    SAD("\uD83D\uDE22", 7, R.drawable.emoticon_mtc_sad),
    CRY("\uD83D\uDE2D", 8, R.drawable.emoticon_mtc_cry),
    ANGRY("\uD83D\uDE21", 9, R.drawable.emoticon_mtc_angry),
    THINKING("\uD83E\uDD14", 10, R.drawable.emoticon_mtc_thinking),
    SLEEPY("\uD83D\uDE34", 11, R.drawable.emoticon_mtc_sleepy),
    PARTY("\uD83E\uDD73", 12, R.drawable.emoticon_mtc_party);

    val code: String = emoji + tag("mtc" + number.toString().padStart(2, '0'))

    companion object {
        private const val DRAWN = "\uFFFC"

        // Side of a drawing over the size of the text around it: 28dp in the 15sp reaction pill.
        // A face with a cap needs more room than a standard emoji to be read.
        private const val SCALE = 28f / 15f

        /**
         * [text] with the drawings in place of their codes, or [text] itself if it has none. Each
         * drawing is [scale] times the text size.
         */
        fun draw(context: Context, text: CharSequence?, scale: Float = SCALE): CharSequence? {
            if (text.isNullOrEmpty()) return text
            var result: SpannableStringBuilder? = null
            for (emoticon in entries) {
                var at = (result ?: text).indexOf(emoticon.code)
                while (at >= 0) {
                    val drawable = ContextCompat.getDrawable(context, emoticon.drawable) ?: break
                    val builder = result ?: SpannableStringBuilder(text).also { result = it }
                    builder.replace(at, at + emoticon.code.length, DRAWN)
                    builder.setSpan(DrawingSpan(drawable, scale), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    at = builder.indexOf(emoticon.code, at + 1)
                }
            }
            return result ?: text
        }

        /** [text] with the standard emojis in place of the codes: what TalkBack reads. */
        fun plain(text: CharSequence): String =
            entries.fold(text.toString()) { plain, emoticon -> plain.replace(emoticon.code, emoticon.emoji) }
    }

    /** Centred on the line of text it sits in, which grows to hold it. */
    private class DrawingSpan(
        private val drawable: Drawable,
        private val scale: Float
    ) : ReplacementSpan() {

        override fun getSize(
            paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?
        ): Int {
            val side = side(paint)
            if (fm != null) {
                paint.getFontMetricsInt(fm)
                val above = above(paint, side)
                fm.ascent = minOf(fm.ascent, above)
                fm.top = fm.ascent
                fm.descent = maxOf(fm.descent, above + side)
                fm.bottom = fm.descent
            }
            return side
        }

        override fun draw(
            canvas: Canvas, text: CharSequence?, start: Int, end: Int,
            x: Float, top: Int, y: Int, bottom: Int, paint: Paint
        ) {
            val side = side(paint)
            canvas.save()
            canvas.translate(x, (y + above(paint, side)).toFloat())
            drawable.setBounds(0, 0, side, side)
            drawable.draw(canvas)
            canvas.restore()
        }

        private fun side(paint: Paint): Int = (paint.textSize * scale).roundToInt()

        /** Top of the drawing from the baseline. */
        private fun above(paint: Paint, side: Int): Int =
            paint.fontMetricsInt.let { (it.ascent + it.descent - side) / 2 }
    }
}
