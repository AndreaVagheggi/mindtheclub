package com.bolimot.mindtheclub.views

import android.animation.TimeAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.graphics.PathParser
import androidx.core.graphics.withSave
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * The little postman pigeon that greets on the first onboarding screen. [welcome] plays his
 * entrance: he grows into place, hops twice and waves while a short shower of confetti falls
 * around him. After that he only breathes, blinks and waves now and then.
 *
 * Without [welcome] (screen recreated) he is already in place. With animations turned off in the
 * system settings he is a still picture. Time passes only while the view is visible.
 */
class OnboardingPostmanView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private companion object {
        // The box the scene is drawn in, in dp, and where the figure's centre sits in it. The
        // room above and beside him is for the confetti.
        const val BOX_WIDTH = 264f
        const val BOX_HEIGHT = 236f
        const val CENTRE_Y = 124f

        // The figure is drawn on a 240 x 232 grid and shown 176 dp wide.
        const val FIGURE_SCALE = 176f / 240f
        const val FIGURE_CX = 120f
        const val FIGURE_CY = 116f
        const val FEET_Y = 222f

        // All times in ms from the start of the entrance. The lead lets the screen open first.
        const val LEAD = 350f
        const val HALO_FADE = 250f
        const val ENTER = 750f
        const val FULL_SIZE_AT = 254f // where ENTER_EASE first reaches 1, before its overshoot
        const val HOP_FROM = 700f
        const val HOP = 1100f
        const val HOPS = 2
        const val BREATHE_FROM = 2900f
        const val BREATHE = 3200f
        const val WAVE_FROM = 500f
        const val WAVE = 5200f
        const val BLINK = 4600f
        const val CONFETTI_END = 5900f
        const val SETTLED = 6000f

        // A slow first frame must not swallow the entrance.
        const val MAX_FRAME = 50L

        const val CONFETTI_COUNT = 46

        val ENTER_EASE = PathInterpolator(0.2f, 0.9f, 0.3f, 1.35f)
        val EASE = PathInterpolator(0.42f, 0f, 0.58f, 1f)

        val HOP_AT = floatArrayOf(0f, 0.18f, 0.48f, 0.80f, 1f)
        val HOP_SCALE_X = floatArrayOf(1f, 1.05f, 0.97f, 1.04f, 1f)
        val HOP_SCALE_Y = floatArrayOf(1f, 0.94f, 1.04f, 0.96f, 1f)
        val HOP_RISE = floatArrayOf(0f, 0f, -13f, 0f, 0f)
        val WAVE_AT = floatArrayOf(0f, 0.07f, 0.15f, 0.23f, 0.31f, 0.39f, 0.47f, 0.56f, 1f)
        val WAVE_ANGLE = floatArrayOf(0f, 20f, -13f, 20f, -13f, 18f, -7f, 0f, 0f)
        val BLINK_AT = floatArrayOf(0f, 0.94f, 0.97f, 1f)
        val BLINK_SCALE = floatArrayOf(1f, 1f, 0.08f, 1f)

        val PLUMAGE_LIGHT = Color.parseColor("#DFE6FB")
        val PLUMAGE = Color.parseColor("#A7B6E3")
        val PLUMAGE_DARK = Color.parseColor("#7485C0")
        val WING = Color.parseColor("#7F90CB")
        val TAIL = Color.parseColor("#6D7DBA")
        val HALO = Color.parseColor("#E8EAFB")
        val SHADOW = Color.parseColor("#2A3A4D")
        val LEGS = Color.parseColor("#F08A3C")
        val BAG = Color.parseColor("#7D8894")
        val CHEEK = Color.parseColor("#FF7F96")
        val INK = Color.parseColor("#2B2F3A")
        val CONFETTI = intArrayOf(
            Color.parseColor("#FF5D73"), Color.parseColor("#FFC531"), Color.parseColor("#2FC39B"),
            Color.parseColor("#35A8F5"), Color.parseColor("#A26BEA"), Color.parseColor("#FF914D"),
        )
    }

    private class Part(val path: Path, val paint: Paint)

    private class Piece(
        val color: Int,
        val round: Boolean,
        val size: Float,
        val angle: Float,
        val spin: Float,
        val start: Float,
        val life: Float,
        val x: Float,
        val y: Float,
        val speed: Float,
        val sway: Float,
        val swayRate: Float,
    )

    /** Called once per [welcome], on the frame where he reaches his full size. */
    var onFullSize: (() -> Unit)? = null

    private var elapsed = SETTLED

    private val clock = TimeAnimator().apply {
        setTimeListener { _, _, delta ->
            val before = elapsed
            elapsed += min(delta, MAX_FRAME)
            if (before < FULL_SIZE_AT && elapsed >= FULL_SIZE_AT) onFullSize?.invoke()
            invalidate()
        }
    }

    private val haloPaint = fillPaint(HALO)
    private val shadowPaint = fillPaint(SHADOW)
    private val piecePaint = fillPaint(Color.BLACK)

    private val behind = listOf(
        stroke("M100 200V213", LEGS, 9f),
        stroke("M140 200V213", LEGS, 9f),
        stroke("M88 217H110", LEGS, 9f),
        stroke("M130 217H152", LEGS, 9f),
        fill("M40 170C22 176 14 192 14 200C34 206 56 200 66 188Z", TAIL),
    )

    private val wavingWing = fill(
        "M176 156C186 128 198 96 220 74C230 84 232 98 228 108C236 112 234 126 226 130" +
            "C228 142 210 158 192 166Z",
        WING,
    )

    private val front = buildList {
        add(
            Part(
                path("M120 46C170 46 198 92 198 142C198 188 166 206 120 206C74 206 42 188 42 142C42 92 70 46 120 46Z"),
                fillPaint(Color.WHITE).apply {
                    shader = RadialGradient(
                        98f, 87.5f, 134f,
                        intArrayOf(PLUMAGE_LIGHT, PLUMAGE, PLUMAGE_DARK),
                        floatArrayOf(0f, 0.52f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                },
            )
        )
        add(oval(120f, 176f, 52f, 30f, Color.WHITE, 0.85f))
        add(fill("M58 122C40 138 40 168 56 182C70 172 74 142 58 122Z", WING))

        // The bag: strap, then the envelope.
        add(stroke("M50 126Q92 178 150 180", BAG, 7f, Paint.Cap.BUTT))
        val bag = Matrix().apply {
            setRotate(-8f)
            postTranslate(152f, 180f)
        }
        val envelope = Path().apply { addRoundRect(-26f, -18f, 26f, 18f, 9f, 9f, Path.Direction.CW) }
        add(Part(envelope.apply { transform(bag) }, fillPaint(Color.WHITE)))
        add(Part(envelope, strokePaint(BAG, 4f)))
        add(stroke("M-23 -13L0 4L23 -13", BAG, 4f, matrix = bag))

        // Light on the head, cheeks, beak.
        add(oval(80f, 80f, 18f, 9f, Color.WHITE, 0.6f, Matrix().apply { setRotate(-42f, 80f, 80f) }))
        add(oval(70f, 126f, 11f, 7f, CHEEK, 0.5f))
        add(oval(170f, 126f, 11f, 7f, CHEEK, 0.5f))
        add(fill("M106 120Q120 111 134 120Q130 130 120 131Q110 130 106 120Z", Color.parseColor("#FFA64D")))
        add(fill("M110 128Q120 134 130 128Q128 142 120 143Q112 142 110 128Z", Color.parseColor("#E87F2A")))

        // The cap: crown, band, visor, badge.
        val cap = Matrix().apply { setRotate(-7f, 120f, 60f) }
        val badge = Matrix(cap).apply { preTranslate(120f, 36f) }
        add(fill("M72 62C66 34 88 18 120 18C152 18 174 34 168 62Z", Color.parseColor("#48617F"), cap))
        add(fill("M73 52Q120 40 167 52L168 68Q120 56 72 68Z", Color.parseColor("#34495F"), cap))
        add(fill("M80 66Q120 53 160 66Q158 82 120 78Q82 82 80 66Z", Color.parseColor("#26384A"), cap))
        add(
            Part(
                Path().apply {
                    addRoundRect(-13f, -9f, 13f, 9f, 4.5f, 4.5f, Path.Direction.CW)
                    transform(badge)
                },
                fillPaint(Color.parseColor("#FFD257")),
            )
        )
        add(stroke("M-11 -6L0 2L11 -6", Color.parseColor("#B8860B"), 2.5f, Paint.Cap.BUTT, badge))
    }

    // One eye, drawn around 0,0 so that it closes on its own centre.
    private val eye = listOf(
        oval(0f, 0f, 9.9f, 12.65f, INK),
        oval(3.3f, -4.95f, 3.96f, 3.96f, Color.WHITE),
        oval(-3.3f, 4.95f, 1.87f, 1.87f, Color.WHITE, 0.8f),
    )

    private val confetti = List(CONFETTI_COUNT) { i ->
        // Two dice, so most of it falls close to him and little at the sides.
        val side = Random.nextFloat() + Random.nextFloat() - 1f
        Piece(
            color = CONFETTI[i % CONFETTI.size],
            round = i % 4 == 3,
            size = 4f + Random.nextFloat() * 3f,
            angle = Random.nextFloat() * 360f,
            spin = (Random.nextFloat() - 0.5f) * 240f,
            start = 200f + Random.nextFloat() * 2700f,
            life = 2.5f + Random.nextFloat() * 0.4f,
            x = side * 98f,
            y = -(122f - abs(side) * 34f),
            speed = 62f + Random.nextFloat() * 34f,
            sway = 5f + Random.nextFloat() * 7f,
            swayRate = 1.4f + Random.nextFloat() * 1.6f,
        )
    }

    /** Plays the entrance from the start. Does nothing when animations are turned off. */
    fun welcome() {
        if (!OnboardingMotion.enabled()) return
        elapsed = -LEAD
        invalidate()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && OnboardingMotion.enabled()) clock.start() else clock.cancel()
    }

    override fun onDetachedFromWindow() {
        clock.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        // Read here: inside withSave, width and height would be the canvas's, not this view's.
        val unit = min(width / BOX_WIDTH, height / BOX_HEIGHT)
        val centreX = width / 2f
        val centreY = (height - BOX_HEIGHT * unit) / 2f + CENTRE_Y * unit
        canvas.withSave {
            translate(centreX, centreY)
            scale(unit, unit)

            haloPaint.alpha = alphaOf((elapsed + LEAD) / HALO_FADE)
            drawCircle(0f, (122f - FIGURE_CY) * FIGURE_SCALE, 106f * FIGURE_SCALE, haloPaint)

            if (elapsed > 0f && elapsed < CONFETTI_END) drawConfetti(this)
            if (elapsed > 0f) {
                scale(FIGURE_SCALE, FIGURE_SCALE)
                translate(-FIGURE_CX, -FIGURE_CY)
                drawPostman(this)
            }
        }
    }

    private fun drawConfetti(canvas: Canvas) {
        for (piece in confetti) {
            val t = (elapsed - piece.start) / 1000f
            if (t < 0f || t > piece.life) continue
            val x = piece.x + sin(t * piece.swayRate + piece.angle) * piece.sway
            val y = piece.y + piece.speed * t
            // Fades in, fades out at the end of its life and always before the title below.
            val alpha = minOf(t / 0.2f, (piece.life - t) / 0.6f, (112f - y) / 26f)
            if (alpha <= 0f) continue
            piecePaint.color = piece.color
            piecePaint.alpha = alphaOf(alpha)
            canvas.withSave {
                translate(x, y)
                rotate(piece.angle + piece.spin * t)
                if (piece.round) {
                    drawCircle(0f, 0f, piece.size * 0.55f, piecePaint)
                } else {
                    // Seen edge-on and flat in turn, like paper tumbling.
                    scale(1f, 0.35f + 0.65f * abs(cos(t * 4f + piece.angle)))
                    drawRect(
                        -piece.size / 2f, -piece.size * 0.85f, piece.size / 2f, piece.size * 0.85f, piecePaint
                    )
                }
            }
        }
    }

    private fun drawPostman(canvas: Canvas) {
        val enter = ENTER_EASE.getInterpolation((elapsed / ENTER).coerceIn(0f, 1f))
        val visible = ENTER_EASE.getInterpolation((elapsed / (ENTER * 0.45f)).coerceIn(0f, 1f))

        shadowPaint.alpha = alphaOf(visible * 0.13f)
        canvas.drawOval(46f, 215f, 194f, 229f, shadowPaint)

        var scaleX = 0.45f + 0.55f * enter
        var scaleY = scaleX
        var shiftY = 46f * (1f - enter)
        val hops = (elapsed - HOP_FROM) / HOP
        if (hops >= 0f && hops < HOPS) {
            val at = hops % 1f
            scaleX *= along(at, HOP_AT, HOP_SCALE_X)
            scaleY *= along(at, HOP_AT, HOP_SCALE_Y)
            shiftY += along(at, HOP_AT, HOP_RISE)
        }
        if (elapsed > BREATHE_FROM && clock.isStarted) {
            val at = (elapsed - BREATHE_FROM) / BREATHE % 1f
            val breath = EASE.getInterpolation(1f - abs(at * 2f - 1f))
            scaleX *= 1f + 0.012f * breath
            scaleY *= 1f - 0.015f * breath
        }

        canvas.withSave {
            translate(FIGURE_CX, FEET_Y + shiftY)
            scale(scaleX, scaleY)
            translate(-FIGURE_CX, -FEET_Y)
            if (visible < 1f) {
                saveLayerAlpha(0f, 0f, 240f, 232f, alphaOf(visible))
            } else {
                save()
            }

            behind.forEach { drawPath(it.path, it.paint) }
            withSave {
                rotate(if (elapsed > WAVE_FROM) along((elapsed - WAVE_FROM) / WAVE % 1f, WAVE_AT, WAVE_ANGLE) else 0f, 186f, 140f)
                drawPath(wavingWing.path, wavingWing.paint)
            }
            front.forEach { drawPath(it.path, it.paint) }

            val open = along(elapsed / BLINK % 1f, BLINK_AT, BLINK_SCALE)
            drawEye(this, 87f, open)
            drawEye(this, 153f, open)
            restore()
        }
    }

    private fun drawEye(canvas: Canvas, x: Float, open: Float) {
        canvas.withSave {
            translate(x, 107f)
            scale(1f, open)
            eye.forEach { drawPath(it.path, it.paint) }
        }
    }

    /** The value at [at] (0..1) on a curve that passes through [values] at the times in [stops]. */
    private fun along(at: Float, stops: FloatArray, values: FloatArray): Float {
        for (i in 1 until stops.size) {
            if (at <= stops[i]) {
                val part = EASE.getInterpolation((at - stops[i - 1]) / (stops[i] - stops[i - 1]))
                return values[i - 1] + (values[i] - values[i - 1]) * part
            }
        }
        return values.last()
    }

    private fun alphaOf(fraction: Float): Int = (fraction.coerceIn(0f, 1f) * 255f).toInt()

    private fun path(data: String, matrix: Matrix? = null): Path =
        PathParser.createPathFromPathData(data).apply { matrix?.let { transform(it) } }

    private fun fill(data: String, color: Int, matrix: Matrix? = null) =
        Part(path(data, matrix), fillPaint(color))

    private fun stroke(
        data: String,
        color: Int,
        width: Float,
        cap: Paint.Cap = Paint.Cap.ROUND,
        matrix: Matrix? = null,
    ) = Part(path(data, matrix), strokePaint(color, width, cap))

    private fun oval(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        color: Int,
        opacity: Float = 1f,
        matrix: Matrix? = null,
    ) = Part(
        Path().apply {
            addOval(cx - rx, cy - ry, cx + rx, cy + ry, Path.Direction.CW)
            matrix?.let { transform(it) }
        },
        fillPaint(color).apply { alpha = alphaOf(opacity) },
    )

    private fun fillPaint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    private fun strokePaint(color: Int, width: Float, cap: Paint.Cap = Paint.Cap.ROUND) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = width
            strokeCap = cap
            strokeJoin = Paint.Join.ROUND
        }
}
