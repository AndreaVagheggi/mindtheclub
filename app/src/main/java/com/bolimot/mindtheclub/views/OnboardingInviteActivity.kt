package com.bolimot.mindtheclub.views

import android.animation.ValueAnimator
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.core.app.TaskStackBuilder
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.crypto.KeyManager
import com.bolimot.mindtheclub.dialogs.dialogInitialOf
import com.bolimot.mindtheclub.functions.getPreference
import com.bolimot.mindtheclub.functions.showToast
import com.bolimot.mindtheclub.start.BaseActivity
import com.bolimot.mindtheclub.tools.MySelf
import com.bumptech.glide.Glide
import com.google.android.material.card.MaterialCardView
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Onboarding step 4, the last one: encourage inviting friends.
 *
 * Inviting is the pivotal step, senza peer l'app non serve a niente. The "Invite" button is
 * identical to the one in [MyProfile] (same payload, same [InviteActivity]). "Skip for now" is a
 * low key text link, since nobody can be forced to invite someone right away. Either choice opens
 * the app; onboarding will not run again because the name was saved on the first screen.
 */
class OnboardingInviteActivity : BaseActivity(), SensorEventListener {

    private companion object {
        const val FLY_MS = 1000L
        const val PATTERN_MS = 1400L
        const val SHEEN_MS = 1100L
        const val MAX_TILT_DEG = 8f
        const val TILT_PER_MS2 = 2.5f
        const val TILT_SMOOTHING = 0.12f
    }

    private lateinit var card: MaterialCardView
    private lateinit var pattern: KeyPatternView
    private lateinit var sheen: View
    private var patternAnimator: ValueAnimator? = null
    private var landed = false

    private var sensorManager: SensorManager? = null
    private var tiltSensor: Sensor? = null
    private var baseX = Float.NaN
    private var baseY = Float.NaN
    private var smoothX = 0f
    private var smoothY = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_onboarding_invite)
        OnboardingMotion.slideIn(this)

        card = findViewById(R.id.memberCard)
        pattern = findViewById(R.id.memberCardPattern)
        sheen = findViewById(R.id.memberCardSheen)
        // 3D turns without a fisheye look, and the sheen kept inside the rounded corners.
        card.cameraDistance = 8000f * resources.displayMetrics.density
        card.clipToOutline = true
        fillCard()

        if (savedInstanceState == null && OnboardingMotion.enabled()) {
            // The card first, then the text and the buttons under it.
            OnboardingMotion.stagger(
                OnboardingMotion.contentOf(findViewById<ViewGroup>(R.id.container), card),
                startDelay = 700L,
            )
            flyCardIn()
        } else {
            landed = true
        }
        // A tap on the card skips its entrance.
        card.setOnClickListener { if (!landed) skipIntro() }

        findViewById<ExtendedFloatingActionButton>(R.id.inviteButton).setOnClickListener {
            // Same behaviour as MyProfile's "Invite a friend" button.
            val name = MySelf.name()?.trim() ?: ""
            val userId = MySelf.userId() ?: ""
            val bio = MySelf.bio()?.trim() ?: ""

            if (listOf(name, userId).any { it.isEmpty() }) {
                showToast("No profile to share", this)
                return@setOnClickListener
            }

            val fingerprint = KeyManager.getMyPublicKeyFingerprint() ?: ""
            val payload = "mtc;$name;$userId;$bio;$fingerprint"

            // Open the app with the invite screen on top, so Back returns to the app
            // (not to onboarding).
            val appTabIntent = Intent(this, AppTab::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            val inviteIntent = Intent(this, InviteActivity::class.java).putExtra("payload", payload)

            TaskStackBuilder.create(this).apply {
                addNextIntentWithParentStack(appTabIntent)
                addNextIntent(inviteIntent)
                startActivities()
            }
            finish()
        }

        findViewById<View>(R.id.skipText).setOnClickListener {
            finishOnboarding()
        }
    }

    override fun onResume() {
        super.onResume()
        startTilt()
    }

    override fun onPause() {
        sensorManager?.unregisterListener(this)
        super.onPause()
    }

    /** Name, picture or initial, the month joined, and the pattern from the user's own key. */
    private fun fillCard() {
        val name = getPreference(MySelf.NAME_KEY, this).orEmpty().trim()
        findViewById<TextView>(R.id.memberCardName).text = name
        findViewById<TextView>(R.id.memberCardInitial).text = dialogInitialOf(name)

        val pictureMini = getPreference(MySelf.PICTURE_KEY_MINI, this)
            ?: getPreference(MySelf.PICTURE_KEY, this)
        if (!pictureMini.isNullOrEmpty()) {
            val pic = findViewById<ImageView>(R.id.memberCardPic)
            pic.visibility = View.VISIBLE
            Glide.with(this).load(pictureMini.toUri()).into(pic)
        }

        val locale = Locale.getDefault()
        val month = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "MMMMyyyy"), locale)
            .format(Date())
        findViewById<TextView>(R.id.memberCardSince).text =
            getString(R.string.onboarding_member_since, month)

        // The key lives in the Android Keystore: read it off the main thread.
        lifecycleScope.launch {
            val seed = withContext(Dispatchers.IO) {
                KeyManager.getMyPublicKeyFingerprint() ?: MySelf.userId()
            }
            seed?.let { pattern.setSeed(it) }
        }
    }

    /**
     * The card flies up from below, tilted back, and lands flat with a slight overshoot. On
     * landing: one light haptic, the key pattern draws itself, a sheen sweeps across.
     */
    private fun flyCardIn() {
        val density = resources.displayMetrics.density
        card.alpha = 0f
        card.translationY = 190f * density
        card.rotationX = 55f
        card.rotation = -8f
        card.scaleX = 0.6f
        card.scaleY = 0.6f
        pattern.progress = 0f

        card.animate()
            .alpha(1f)
            .translationY(0f)
            .rotationX(0f)
            .rotation(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setStartDelay(150L)
            .setDuration(FLY_MS)
            .setInterpolator(OnboardingMotion.ease)
            .withEndAction { onCardLanded() }
            .start()
    }

    private fun onCardLanded() {
        if (landed || isFinishing) return
        landed = true
        OnboardingMotion.confirmHaptic(card)

        patternAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = PATTERN_MS
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { pattern.progress = it.animatedValue as Float }
            start()
        }

        sheen.post {
            val from = -sheen.width * 2f
            val to = card.width + sheen.width.toFloat()
            sheen.translationX = from
            sheen.visibility = View.VISIBLE
            sheen.animate()
                .translationX(to)
                .setStartDelay(300L)
                .setDuration(SHEEN_MS)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction { sheen.visibility = View.INVISIBLE }
                .start()
        }
        startTilt()
    }

    /** Straight to the final state: the card in place, the pattern complete. */
    private fun skipIntro() {
        card.animate().cancel()
        card.alpha = 1f
        card.translationY = 0f
        card.rotationX = 0f
        card.rotation = 0f
        card.scaleX = 1f
        card.scaleY = 1f
        patternAnimator?.cancel()
        pattern.progress = 1f
        landed = true
        startTilt()
    }

    /**
     * The card follows the phone's tilt a little, like a real card catching the light. Only once
     * it has landed, only while the screen is visible, and never with animations turned off.
     */
    private fun startTilt() {
        if (!landed || !OnboardingMotion.enabled()) return
        if (sensorManager == null) {
            sensorManager = getSystemService(SENSOR_SERVICE) as? SensorManager
            tiltSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        }
        val sensor = tiltSensor ?: return
        baseX = Float.NaN
        baseY = Float.NaN
        sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val x = event.values[0]
        val y = event.values[1]
        if (baseX.isNaN()) {
            // The way the phone is held right now is "flat" for the card.
            baseX = x
            baseY = y
            smoothX = x
            smoothY = y
            return
        }
        smoothX += (x - smoothX) * TILT_SMOOTHING
        smoothY += (y - smoothY) * TILT_SMOOTHING
        card.rotationY = ((baseX - smoothX) * TILT_PER_MS2).coerceIn(-MAX_TILT_DEG, MAX_TILT_DEG)
        card.rotationX = ((smoothY - baseY) * TILT_PER_MS2).coerceIn(-MAX_TILT_DEG, MAX_TILT_DEG)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun finishOnboarding() {
        startActivity(Intent(this, AppTab::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }
}
