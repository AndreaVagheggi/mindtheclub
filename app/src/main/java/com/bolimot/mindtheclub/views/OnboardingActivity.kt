package com.bolimot.mindtheclub.views

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.constraintlayout.widget.ConstraintLayout
import com.bolimot.mindtheclub.BuildConfig
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.functions.getPreference
import com.bolimot.mindtheclub.functions.setPreference
import com.bolimot.mindtheclub.start.BaseActivity
import com.bolimot.mindtheclub.tools.MySelf
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.textfield.TextInputEditText

class OnboardingActivity : BaseActivity() {

    companion object {
        /**
         * DEBUG ONLY, flip to true to replay the whole onboarding on every launch (and stop the
         * permissions and battery screens auto-skipping), so they can be iterated without
         * reinstalling or clearing data. Effective only in debug and staging builds:
         * [forcedForTesting] also gates on BuildConfig.ENABLE_DEBUG_TOOLS, so leaving it true can
         * never affect a release. Rimettila a false quando hai finito.
         */
        private const val FORCE_ONBOARDING_FOR_TESTING = false

        /** True only when the debug force flag is on AND this is a debug build. */
        fun forcedForTesting(): Boolean =
            BuildConfig.ENABLE_DEBUG_TOOLS && FORCE_ONBOARDING_FOR_TESTING

        private const val EXTRA_REPLAY = "replay"
        private const val POP_VOLUME = 0.35f

        // Set each time this screen is created, so a normal first run is never a replay.
        private var replaying = false

        /**
         * "Play onboarding" in the Options menu: only in the test build, the one that has both the
         * debug tools and payments off. A production build has neither.
         */
        fun canReplay(): Boolean = BuildConfig.ENABLE_DEBUG_TOOLS && BuildConfig.NO_PAY

        /** Runs the onboarding again on a phone that is already set up. */
        fun replayIntent(context: Context): Intent =
            Intent(context, OnboardingActivity::class.java).putExtra(EXTRA_REPLAY, true)

        /** Permissions and battery screens show even when there is nothing left to ask. */
        fun showEveryStep(): Boolean = forcedForTesting() || (canReplay() && replaying)

        /**
         * Onboarding runs only when no user name has been set yet. The name is the one thing the
         * app cannot work without, so its absence means this is a first run. Once a name exists
         * the app starts normally. (It is saved on the first screen, which cannot be passed
         * without entering one.)
         */
        fun shouldRun(context: Context): Boolean {
            if (forcedForTesting()) return true
            return getPreference(MySelf.NAME_KEY, context).isNullOrEmpty()
        }
    }

    private lateinit var container: View
    private lateinit var nameEditText: TextInputEditText
    private lateinit var nextButton: ExtendedFloatingActionButton

    private var keyboardOpen = false

    private var popPool: SoundPool? = null
    private var popId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        replaying = canReplay() && intent.getBooleanExtra(EXTRA_REPLAY, false)
        setContentView(R.layout.activity_onboarding)

        container = findViewById(R.id.container)
        nameEditText = findViewById(R.id.nameEditText)
        nextButton = findViewById(R.id.nextButton)

        // The postman has his own entrance; title, text and field arrive one after another.
        if (savedInstanceState == null) {
            val postman = findViewById<OnboardingPostmanView>(R.id.postman)
            OnboardingMotion.stagger(OnboardingMotion.contentOf(container as ViewGroup, postman))
            loadPop()
            postman.onFullSize = { playPop() }
            postman.welcome()
        }

        // Pre-fill in case the user comes back to this screen.
        nameEditText.setText(getPreference(MySelf.NAME_KEY, this))
        refreshNextVisibility()

        // Hide "Next" while the soft keyboard is open. Measuring the visible frame works across
        // API 26-35, edge to edge insets or not.
        container.viewTreeObserver.addOnGlobalLayoutListener {
            val visible = Rect()
            container.getWindowVisibleDisplayFrame(visible)
            val rootHeight = container.rootView.height
            val open = (rootHeight - visible.bottom) > rootHeight * 0.15
            if (open != keyboardOpen) {
                keyboardOpen = open
                refreshNextVisibility()
            }
        }

        nameEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val name = s?.toString().orEmpty().trim()
                // Save the name as soon as one is defined. A replay left halfway must not erase
                // the name of a phone that is already set up.
                if (name.isNotEmpty() || !replaying) {
                    setPreference(MySelf.NAME_KEY, name, this@OnboardingActivity)
                }
                refreshNextVisibility()
            }
        })

        nameEditText.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(v.windowToken, 0)
                findViewById<ConstraintLayout>(R.id.container).requestFocus()
                true
            } else {
                false
            }
        }

        nextButton.setOnClickListener {
            setPreference(MySelf.NAME_KEY, nameEditText.text?.toString().orEmpty().trim(), this)
            // Onboarding step 2: optional profile picture and bio.
            startActivity(Intent(this, OnboardingProfileActivity::class.java))
        }
    }

    override fun onDestroy() {
        popPool?.release()
        popPool = null
        super.onDestroy()
    }

    private fun loadPop() {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        popPool = SoundPool.Builder().setMaxStreams(1).setAudioAttributes(attributes).build().also {
            popId = it.load(this, R.raw.onboarding_pop, 1)
        }
    }

    /** One soft "pop" as the postman appears, never on a phone set to silent or vibrate. */
    private fun playPop() {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        if (audio.ringerMode == AudioManager.RINGER_MODE_NORMAL) {
            popPool?.play(popId, POP_VOLUME, POP_VOLUME, 1, 0, 1f)
        }
    }

    /** "Next" shows only when a name is set and the keyboard is closed. */
    private fun refreshNextVisibility() {
        val hasName = nameEditText.text?.toString().orEmpty().isNotBlank()
        nextButton.visibility = if (hasName && !keyboardOpen) View.VISIBLE else View.GONE
    }
}
