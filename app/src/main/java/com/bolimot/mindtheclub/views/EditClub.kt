package com.bolimot.mindtheclub.views

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.database.club.ClubRepository
import com.bolimot.mindtheclub.database.database.DatabaseProvider
import com.bolimot.mindtheclub.dialogs.DeleteClubDialog
import com.bolimot.mindtheclub.functions.ClubTopics
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.imeIsVisible
import com.bolimot.mindtheclub.functions.saveBitmapFromUri
import com.bolimot.mindtheclub.functions.showToast
import com.bolimot.mindtheclub.start.App
import com.bolimot.mindtheclub.start.BaseActivity
import com.bolimot.mindtheclub.viewModel.ClubViewModel
import com.bolimot.mindtheclub.viewModel.ClubViewModelFactory
import com.bumptech.glide.Glide
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * One club. Its owner edits name, description and picture and can delete it; a member sees it
 * read only and can leave it. Sharing and the member list are on the club's card in the Clubs tab.
 */
class EditClub : BaseActivity(), DeleteClubDialog.DeleteClubListener {
    private lateinit var profilePic: ImageView
    private lateinit var profilePicContainer: FrameLayout
    private lateinit var rootView: View
    private lateinit var nameEditText: TextInputEditText
    private lateinit var bioEditText: TextInputEditText
    private lateinit var bottomNavigationView: BottomNavigationView
    private lateinit var viewModel: ClubViewModel

    private val tag = "EditClub"

    private var clubId: String = ""
    private var currentRemotePictureUrl: String? = null
    private var picture: String? = null
    private var owner: Boolean = false

    /** "Show in Discover" as the club document says; written back only once it has been read. */
    private lateinit var discoverSwitch: SwitchMaterial
    private var discoverLoaded = false
    private var discoverInitial = false

    /** The topics, read and written back together with the switch. */
    private lateinit var topicPicker: ClubTopicPicker
    private var topicsInitial: List<String> = emptyList()

    private val originalBackgrounds = mutableMapOf<View, android.graphics.drawable.Drawable?>()
    private val originalKeyListeners = mutableMapOf<View, android.text.method.KeyListener?>()

    private val getImageResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val imageUri: Uri? = result.data?.data

            imageUri?.let {
                val fileName = "${System.currentTimeMillis()}_club_pic.jpg"
                saveBitmapFromUri(it, fileName, 100, 400)?.let { saved -> picture = saved.toString() }

                Glide.with(this)
                    .load(it)
                    .centerCrop()
                    .into(profilePic)
                refreshPictureSlot()
            }
        }
        profilePicContainer.isClickable = owner
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        clubId = intent.getStringExtra("clubId") ?: ""
        if (clubId.isEmpty()) {
            debugLine(tag, "Club ID is empty.")
            finish()
            return
        }

        setContentView(R.layout.edit_club)

        val clubRepository = ClubRepository(DatabaseProvider.provideDatabase(this).clubDao())
        val factory = ClubViewModelFactory(application, clubRepository)
        viewModel = ViewModelProvider(this, factory)[ClubViewModel::class.java]

        profilePic = findViewById(R.id.profilePic)
        profilePicContainer = findViewById(R.id.profilePicContainer)
        rootView = findViewById(R.id.nestedContainer)
        nameEditText = findViewById(R.id.nameEditText)
        bioEditText = findViewById(R.id.bioEditText)
        bottomNavigationView = findViewById(R.id.bottom_navigation)
        discoverSwitch = findViewById(R.id.discoverSwitch)
        topicPicker = ClubTopicPicker(findViewById(R.id.topicsSection), discoverSwitch)
        val toolbar: MaterialToolbar = findViewById(R.id.toolbar)

        setupInputFields()

        // Read only until the ownership check answers: a member must never get an editable form.
        setupReadOnlyMode()
        profilePicContainer.isClickable = false
        profilePicContainer.setOnClickListener {
            if (!owner) return@setOnClickListener
            it.isClickable = false
            getImageResult.launch(Intent(this@EditClub, ImagesTab::class.java))
        }

        lifecycleScope.launch {
            owner = viewModel.checkOwnership(clubId)
            if (owner) setupOwnerMode()
        }

        loadClubDataFromFirestore()

        bottomNavigationView.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.save_club -> {
                    if (!owner) return@setOnItemSelectedListener false

                    val name = nameEditText.text.toString().trim()
                    val description = bioEditText.text.toString().trim()

                    if (name.isEmpty()) {
                        nameEditText.requestFocus()
                        return@setOnItemSelectedListener false
                    }

                    val chosenPicture = picture
                    // Only a change is written: saving name or description never touches it.
                    val discover = discoverSwitch.isChecked
                        .takeIf { discoverLoaded && it != discoverInitial }
                    val topics = topicPicker.selected
                        .takeIf { discoverLoaded && it.toSet() != topicsInitial.toSet() }
                    App.instance!!.applicationScope.launch(Dispatchers.IO) {
                        if (viewModel.modifyClub(clubId, name, description, chosenPicture, discover, topics)) {
                            debugLine(tag, "Club $clubId saved")
                        } else {
                            debugLine(tag, "Club $clubId save failed")
                            showToast(App.context().getString(R.string.club_save_failed), App.context())
                        }
                    }

                    finish()
                    false
                }
                R.id.delete_club -> {
                    val name = nameEditText.text.toString().trim()
                    DeleteClubDialog.newInstance(clubId, name, owner, picture ?: currentRemotePictureUrl)
                        .show(supportFragmentManager, "DeleteClubDialog")
                    false
                }
                else -> false
            }
        }

        rootView.viewTreeObserver.addOnGlobalLayoutListener {
            bottomNavigationView.visibility = if (imeIsVisible(rootView)) View.INVISIBLE else View.VISIBLE
        }

        setSupportActionBar(toolbar)
        supportActionBar?.title = getString(R.string.edit_club)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        })
    }

    /** A member: name and description as labels, no save, and delete becomes leave. */
    private fun setupReadOnlyMode() {
        bottomNavigationView.menu.findItem(R.id.save_club).isVisible = false
        bottomNavigationView.menu.findItem(R.id.delete_club).title = getString(R.string.leave_club)
        findViewById<View>(R.id.discoverRow).visibility = View.GONE
        topicPicker.editable = false

        refreshPictureSlot()

        listOf(nameEditText, bioEditText).forEach { field ->
            if (field !in originalBackgrounds) {
                originalBackgrounds[field] = field.background
                originalKeyListeners[field] = field.keyListener
            }
            field.isFocusable = false
            field.isFocusableInTouchMode = false
            field.isCursorVisible = false
            field.keyListener = null
            field.setBackgroundColor(Color.TRANSPARENT)
        }
    }

    /**
     * No picture: the standard "add a photo" slot for the owner, a plain one for a member. With a
     * picture, the owner gets the pencil to change it. Ownership and the club document arrive in
     * either order, so both call this.
     */
    private fun refreshPictureSlot() {
        val hasPicture = picture != null || !currentRemotePictureUrl.isNullOrEmpty()
        if (!hasPicture) {
            profilePic.setImageResource(if (owner) R.drawable.club_add_picture else R.drawable.club_no_picture)
        }
        findViewById<ImageView>(R.id.imageEditIcon).visibility =
            if (owner && hasPicture) View.VISIBLE else View.GONE
    }

    /** The owner: the same screen, editable. */
    private fun setupOwnerMode() {
        bottomNavigationView.menu.findItem(R.id.save_club).isVisible = true
        bottomNavigationView.menu.findItem(R.id.delete_club).title = getString(R.string.delete)
        findViewById<View>(R.id.discoverRow).visibility = View.VISIBLE
        topicPicker.editable = true

        refreshPictureSlot()
        profilePicContainer.isClickable = true

        listOf(nameEditText, bioEditText).forEach { field ->
            field.keyListener = originalKeyListeners[field]
            field.isFocusable = true
            field.isFocusableInTouchMode = true
            field.isCursorVisible = true
            field.background = originalBackgrounds[field]
        }
    }

    private fun setupInputFields() {
        nameEditText.imeOptions = EditorInfo.IME_ACTION_DONE
        nameEditText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        nameEditText.maxLines = 1

        bioEditText.imeOptions = EditorInfo.IME_ACTION_DONE
        bioEditText.setRawInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        bioEditText.maxLines = 5

        bioEditText.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(v.windowToken, 0)
                rootView.requestFocus()
                true
            } else {
                false
            }
        }
    }

    private fun loadClubDataFromFirestore() {
        FirebaseFirestore.getInstance().collection("clubs").document(clubId).get()
            .addOnSuccessListener { document ->
                if (isFinishing || isDestroyed) return@addOnSuccessListener

                if (document != null && document.exists()) {
                    nameEditText.setText(document.getString("name") ?: "")
                    bioEditText.setText(document.getString("description") ?: "")
                    currentRemotePictureUrl = document.getString("picture")

                    discoverInitial = document.getBoolean("discover") == true
                    discoverSwitch.isChecked = discoverInitial
                    topicsInitial = ClubTopics.from(document.get("topics"))
                    topicPicker.select(topicsInitial)
                    discoverLoaded = true
                    // Held after reports (Cloud Function reviewClubReport): the choice stays,
                    // but the club is out of Discover until the review.
                    if (document.get("discoverHold") != null) {
                        findViewById<TextView>(R.id.discoverSubtitle).apply {
                            setText(R.string.club_discover_held)
                            setTextColor(ContextCompat.getColor(this@EditClub, R.color.dialog_danger))
                        }
                    }

                    // The URL carries a version (&v=), so a new picture is a new cache key.
                    if (!currentRemotePictureUrl.isNullOrEmpty()) {
                        Glide.with(this)
                            .load(currentRemotePictureUrl)
                            .placeholder(R.drawable.club_no_picture)
                            .error(R.drawable.club_no_picture)
                            .centerCrop()
                            .into(profilePic)
                    }
                    refreshPictureSlot()
                } else {
                    debugLine(tag, "Club $clubId not found")
                    showToast(getString(R.string.club_not_found), this)
                    finish()
                }
            }
            .addOnFailureListener {
                debugLine(tag, "Error loading club $clubId: ${it.message}")
            }
    }

    override fun onResume() {
        super.onResume()
        if (owner) profilePicContainer.isClickable = true
    }

    override fun onClubDeleted() {
        debugLine(tag, "Club $clubId deleted or left")
        setResult(RESULT_OK)
        finish()
    }
}
