package com.bolimot.mindtheclub.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.bolimot.mindtheclub.R
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The pattern on the membership card: four closed rosettes whose petals, depth and rotation come
 * from a hash of the user's public key fingerprint, so every member's card looks different.
 *
 * Decoration, not a verification tool: people cannot reliably tell such pictures apart, so it is
 * never shown as proof of identity. [progress] (0 to 1) draws the rings one after another.
 */
class KeyPatternView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private companion object {
        const val RINGS = 4
        const val STEPS = 160
        const val RING_OFFSET = 0.15f
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * resources.displayMetrics.density
        strokeJoin = Paint.Join.ROUND
        color = ContextCompat.getColor(context, R.color.member_card_accent)
    }
    private val rings = mutableListOf<PathMeasure>()
    private val segment = Path()
    private var seed = ByteArray(32) { (it * 37 + 11).toByte() }

    var progress = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Any stable text unique to the user: the public key fingerprint. */
    fun setSeed(text: String) {
        seed = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        rebuild()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuild()
    }

    private fun byteAt(i: Int): Int = seed[i % seed.size].toInt() and 0xFF

    private fun rebuild() {
        rings.clear()
        if (width == 0 || height == 0) return
        val cx = width / 2f
        val cy = height / 2f
        val max = min(cx, cy) - paint.strokeWidth
        for (r in 0 until RINGS) {
            val petals = 5 + byteAt(r * 4) % 6
            val base = max * (0.25f + 0.19f * r)
            val amp = max * (0.05f + byteAt(r * 4 + 1) / 255f * 0.08f)
            val phase = byteAt(r * 4 + 2) / 255f * 2f * PI.toFloat()
            val harmonic = petals + 1 + byteAt(r * 4 + 3) % 3
            val path = Path()
            for (k in 0..STEPS) {
                val t = k.toFloat() / STEPS * 2f * PI.toFloat()
                val radius = base + amp * sin(petals * t + phase) + amp * 0.35f * sin(harmonic * t)
                val x = cx + radius * cos(t)
                val y = cy + radius * sin(t)
                if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            rings.add(PathMeasure(path, true))
        }
    }

    override fun onDraw(canvas: Canvas) {
        val span = 1f + RING_OFFSET * (rings.size - 1)
        rings.forEachIndexed { i, measure ->
            val local = (progress * span - RING_OFFSET * i).coerceIn(0f, 1f)
            if (local <= 0f) return@forEachIndexed
            segment.reset()
            measure.getSegment(0f, measure.length * local, segment, true)
            canvas.drawPath(segment, paint)
        }
    }
}
