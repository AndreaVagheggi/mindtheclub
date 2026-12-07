package com.bolimot.mindtheclub.dialogs

import android.animation.ValueAnimator
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator

/*
 * Shared behaviour of the MTC confirmation dialogs (NewPeerDialog, DeletePeerDialog).
 * Their look lives in the MtcDialog styles (themes.xml); the layout root is a
 * MaterialCardView that draws the whole dialog.
 */

/**
 * Call from DialogFragment.onStart, after the window exists. The card draws the rounded
 * dialog, so the window itself is transparent. Width follows Material 3: 24dp from the
 * screen edges, at most 400dp.
 */
fun fitMtcDialogWindow(dialog: Dialog?) {
    val window = dialog?.window ?: return
    window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    val metrics = dialog.context.resources.displayMetrics
    val margin = (24 * metrics.density).toInt()
    val maxWidth = (400 * metrics.density).toInt()
    val width = (metrics.widthPixels - 2 * margin).coerceAtMost(maxWidth)
    window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
}

/** First letter of the name, emoji and accented letters included. */
fun dialogInitialOf(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return ""
    return trimmed.substring(0, trimmed.offsetByCodePoints(0, 1)).uppercase()
}

/**
 * The avatar pops in as the dialog appears. The start state is set now, before the first
 * frame, so it never flashes at full size. Nothing moves when animations are off.
 */
fun popInOnShow(dialog: Dialog, hero: View) {
    if (!ValueAnimator.areAnimatorsEnabled()) return
    hero.scaleX = 0.6f
    hero.scaleY = 0.6f
    hero.alpha = 0f
    dialog.setOnShowListener {
        hero.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setStartDelay(80)
            .setDuration(420)
            .setInterpolator(OvershootInterpolator(2f))
            .start()
    }
}
