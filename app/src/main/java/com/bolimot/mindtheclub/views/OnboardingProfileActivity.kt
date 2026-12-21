package com.bolimot.mindtheclub.views

import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.dialogs.dialogInitialOf
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getPreference
import com.bolimot.mindtheclub.functions.saveBitmapFromUri
import com.bolimot.mindtheclub.functions.setPreference
import com.bolimot.mindtheclub.start.BaseActivity
import com.bolimot.mindtheclub.tools.MySelf
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Onboarding step 2: optional profile picture and bio.
 *
 * The picker and bio field behave exactly like the ones in [MyProfile]: same image flow
 * ([ImagesTab] -> save -> preferences) and the same bio preference. Both optional, so "Next" is
 * always enabled, only hidden while the keyboard is open. Flow: name -> this -> permissions.
 */
class OnboardingProfileActivity : BaseActivity() {

    private lateinit var container: View
    private lateinit var profilePic: ShapeableImageView
    private lateinit var imageEditIcon: ImageView
    private lateinit var profileInitial: TextView
    private lateinit var profileRing: OnboardingRingView
    private lateinit var bioEditText: TextInputEditText
    private lateinit var nextButton: ExtendedFloatingActionButton

    private var keyboardOpen = false

    // A picture was picked on this screen. Its save runs in the background, so the preference
    // can still be empty when onResume runs right after the picker closes: this keeps the
    // initial from covering the new picture meanwhile.
    private var pictureChosen = false

    private val getImageResult =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val imageUri: Uri? = result.data?.data

                imageUri?.let { uri ->
                    pictureChosen = true
                    showInitial(false)
                    // Show the pick right away; Glide decodes off the main thread.
                    Glide.with(this)
                        .load(uri)
                        .into(profilePic)

                    val fileName = "${System.currentTimeMillis()}_pic.jpg"
                    lifecycleScope.launch(Dispatchers.IO) {
                        // NonCancellable: the picture must be persisted even if the user taps
                        // "Next" while the save is still running.
                        val newUri = withContext(NonCancellable) {
                            val saved = saveBitmapFromUri(uri, fileName, 100)
                            val savedMini = saveBitmapFromUri(uri, "mini_$fileName", 100, 200)

                            if (saved != null && savedMini != null) {
                                setPreference(MySelf.PICTURE_KEY, saved.toString(), this@OnboardingProfileActivity)
                                setPreference(MySelf.PICTURE_KEY_MINI, savedMini.toString(), this@OnboardingProfileActivity)
                            }
                            saved
                        }

                        // onResume may have reloaded the previous picture meanwhile: put the
                        // freshly saved one back once it is on disk.
                        withContext(Dispatchers.Main) {
                            if (newUri != null && !isDestroyed) {
                                Glide.with(this@OnboardingProfileActivity)
                                    .load(newUri)
                                    .signature(ObjectKey(System.currentTimeMillis()))
                                    .into(profilePic)
                            }
                        }
                    }
                }

                imageEditIcon.isClickable = true
            } else {
                debugLine("OnboardingProfile", "RESULT_CANCELED")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_onboarding_profile)

        container = findViewById(R.id.container)
        profilePic = findViewById(R.id.profilePic)
        imageEditIcon = findViewById(R.id.imageEditIcon)
        bioEditText = findViewById(R.id.bioEditText)
        nextButton = findViewById(R.id.nextButton)
        profileInitial = findViewById(R.id.profileInitial)
        profileRing = findViewById(R.id.profileRing)

        // The name typed on screen 1 already shows here, as the avatar's initial.
        profileInitial.text = dialogInitialOf(getPreference(MySelf.NAME_KEY, this).orEmpty())

        OnboardingMotion.slideIn(this)
        if (savedInstanceState == null) {
            OnboardingMotion.stagger(OnboardingMotion.contentOf(container as ViewGroup))
            playAvatarIntro()
        }

        // Hide "Next" while the soft keyboard is open (same approach as screen 1).
        container.viewTreeObserver.addOnGlobalLayoutListener {
            val visible = Rect()
            container.getWindowVisibleDisplayFrame(visible)
            val rootHeight = container.rootView.height
            val open = (rootHeight - visible.bottom) > rootHeight * 0.15
            if (open != keyboardOpen) {
                keyboardOpen = open
                nextButton.visibility = if (keyboardOpen) View.GONE else View.VISIBLE
            }
        }

        // Enter on the soft keyboard dismisses the bio edit (same as MyProfile) instead of
        // inserting a new line.
        bioEditText.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(v.windowToken, 0)
                saveBio()
                container.requestFocus()
                true
            } else {
                false
            }
        }

        imageEditIcon.setOnClickListener {
            it.isClickable = false
            getImageResult.launch(Intent(this, ImagesTab::class.java))
        }

        profilePic.setOnClickListener {
            val uriString = getPreference(MySelf.PICTURE_KEY, this)
            if (!uriString.isNullOrEmpty()) {
                val intent = Intent(this, ProfilePictureViewActivity::class.java).apply {
                    putExtra("pictureUri", uriString)
                    putExtra("title", getPreference(MySelf.NAME_KEY, this@OnboardingProfileActivity) ?: "")
                }
                startActivity(intent)
            }
        }

        nextButton.setOnClickListener {
            saveBio()
            // Onboarding step 3: the permission-priming screen.
            startActivity(Intent(this, OnboardingPermissionsActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()

        bioEditText.setText(getPreference("myBio", this))

        getPreference(MySelf.PICTURE_KEY, this)?.let {
            Glide.with(this)
                .load(it.toUri())
                .signature(ObjectKey(System.currentTimeMillis()))
                .into(profilePic)
        }
        showInitial(!pictureChosen && getPreference(MySelf.PICTURE_KEY, this).isNullOrEmpty())

        imageEditIcon.isClickable = true
    }

    /** The initial covers the grey placeholder until a picture is chosen. */
    private fun showInitial(show: Boolean) {
        profileInitial.visibility =
            if (show && profileInitial.text.isNotEmpty()) View.VISIBLE else View.GONE
    }

    /** The initial pops in and the ring draws itself around the avatar, once. */
    private fun playAvatarIntro() {
        if (!OnboardingMotion.enabled()) return
        profileInitial.scaleX = 0f
        profileInitial.scaleY = 0f
        profileInitial.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setStartDelay(350L)
            .setDuration(550L)
            .setInterpolator(OvershootInterpolator(1.6f))
            .start()

        profileRing.progress = 0f
        ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 450L
            duration = 1000L
            interpolator = DecelerateInterpolator()
            addUpdateListener { profileRing.progress = it.animatedValue as Float }
            start()
        }
    }

    override fun onPause() {
        // Persist the bio on any exit path (optional field).
        saveBio()
        super.onPause()
    }

    private fun saveBio() {
        setPreference("myBio", bioEditText.text.toString().trim(), this)
    }
}
