package com.bolimot.mindtheclub.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.bolimot.mindtheclub.R

/**
 * The thin ring that draws itself around the avatar on "Make it yours". [progress] goes from 0
 * (nothing) to 1 (a full circle, starting at the top, clockwise). Decorative only.
 */
class OnboardingRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val stroke = 3f * resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.accent)
    }
    private val oval = RectF()

    var progress = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        if (progress <= 0f) return
        val inset = stroke / 2f
        oval.set(inset, inset, width - inset, height - inset)
        canvas.drawArc(oval, -90f, 360f * progress, false, paint)
    }
}
