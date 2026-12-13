package com.bolimot.mindtheclub.views

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.ScrollView
import androidx.core.view.children
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.bolimot.mindtheclub.R

/**
 * The motion shared by the onboarding screens: a sideways slide between screens, the content
 * arriving one piece after another, the slow float of the welcome illustration and one haptic.
 *
 * Nothing here holds the user back: buttons work from the first frame, and with animations
 * turned off in the system settings every screen simply shows its final state.
 */
object OnboardingMotion {

    private const val STEP_MS = 80L
    private const val ENTER_MS = 450L
    private const val RISE_DP = 14f
    private const val FLOAT_DP = 6f
    private const val FLOAT_MS = 1600L

    /** Fast start, soft landing, a hint of overshoot. */
    val ease = PathInterpolator(0.2f, 0.9f, 0.25f, 1.12f)

    /** False when the user turned animations off (developer options or accessibility). */
    fun enabled(): Boolean = ValueAnimator.areAnimatorsEnabled()

    /**
     * Shared-axis slide for the screen being opened: it comes in from the right while the
     * previous one leaves to the left. Call in onCreate, after setContentView.
     */
    fun slideIn(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_OPEN, R.anim.onboarding_enter, R.anim.onboarding_exit
            )
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_CLOSE, R.anim.onboarding_pop_enter, R.anim.onboarding_pop_exit
            )
        } else {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(R.anim.onboarding_enter, R.anim.onboarding_exit)
        }
    }

    /**
     * The screen's content in reading order: the content of its scroll view in place of the
     * scroll view itself, then everything else. [skip] leaves out views with their own entrance.
     */
    fun contentOf(root: ViewGroup, vararg skip: View): List<View> {
        val views = mutableListOf<View>()
        for (child in root.children) {
            if (child is NestedScrollView || child is ScrollView) {
                val content = (child as ViewGroup).getChildAt(0)
                if (content is ViewGroup) views.addAll(content.children) else if (content != null) views.add(content)
            } else {
                views.add(child)
            }
        }
        return views.filter { it !in skip && it.visibility == View.VISIBLE }
    }

    /**
     * Each view rises a little and fades in, [STEP_MS] after the previous one. The start state is
     * set now, before the first frame, so nothing flashes. Returns when the last one lands.
     */
    fun stagger(views: List<View>, startDelay: Long = 60L): Long {
        if (!enabled() || views.isEmpty()) return 0L
        val rise = RISE_DP * views[0].resources.displayMetrics.density
        views.forEachIndexed { i, view ->
            view.alpha = 0f
            view.translationY = rise
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(startDelay + i * STEP_MS)
                .setDuration(ENTER_MS)
                .setInterpolator(ease)
                .start()
        }
        return startDelay + (views.size - 1) * STEP_MS + ENTER_MS
    }

    /**
     * A slow up and down float, as if breathing. Runs only while the screen is visible, so a
     * screen left in the back stack costs nothing.
     */
    fun breathe(view: View, owner: LifecycleOwner, startDelay: Long) {
        if (!enabled()) return
        val lift = -FLOAT_DP * view.resources.displayMetrics.density
        val float = ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, 0f, lift).apply {
            duration = FLOAT_MS
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            this.startDelay = startDelay
        }
        owner.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                if (float.isStarted) float.resume() else float.start()
            }

            override fun onStop(owner: LifecycleOwner) {
                float.pause()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                float.cancel()
            }
        })
    }

    /** One short, light confirmation; follows the user's system haptics setting. */
    fun confirmHaptic(view: View) {
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        view.performHapticFeedback(effect)
    }
}
