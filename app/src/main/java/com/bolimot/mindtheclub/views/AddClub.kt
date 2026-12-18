package com.bolimot.mindtheclub.views

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.database.club.Club
import com.bolimot.mindtheclub.database.club.ClubRepository
import com.bolimot.mindtheclub.database.database.DatabaseProvider
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.guid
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** New club: the local row first, then picture, club document and own member document. */
class AddClub : BaseActivity() {
    private lateinit var profilePic: ImageView
    private lateinit var profilePicContainer: FrameLayout
    private lateinit var rootView: View

    private val tag = "AddClub"

    private val clubId: String = guid()
    private var picture: String? = null

    private val getImageResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val imageUri: Uri? = result.data?.data

            imageUri?.let {
                val fileName = "${System.currentTimeMillis()}_club_pic.jpg"
                saveBitmapFromUri(it, fileName, 50, 400)?.let { saved -> picture = saved.toString() }

                Glide.with(this)
                    .load(it)
                    .centerCrop()
                    .into(profilePic)

                // The "add a photo" slot is gone: the pencil now says the picture can change.
                findViewById<ImageView>(R.id.imageEditIcon).visibility = View.VISIBLE
            }
        }
        profilePicContainer.isClickable = true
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
        setContentView(R.layout.add_club)

        profilePic = findViewById(R.id.profilePic)
        profilePicContainer = findViewById(R.id.profilePicContainer)
        rootView = findViewById(R.id.nestedContainer)

        val clubRepository = ClubRepository(DatabaseProvider.provideDatabase(this).clubDao())
        val factory = ClubViewModelFactory(application, clubRepository)
        val viewModel = ViewModelProvider(this, factory)[ClubViewModel::class.java]

        val bottomNavigationView = findViewById<BottomNavigationView>(R.id.bottom_navigation)
        val toolbar: MaterialToolbar = findViewById(R.id.toolbar)
        val nameEditText: TextInputEditText = findViewById(R.id.nameEditText)
        val bioEditText: TextInputEditText = findViewById(R.id.bioEditText)

        val discoverSwitch: SwitchMaterial = findViewById(R.id.discoverSwitch)
        val topicPicker = ClubTopicPicker(findViewById(R.id.topicsSection), discoverSwitch)

        bottomNavigationView.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.add_club -> {
                    val name = nameEditText.text.toString().trim()
                    val description = bioEditText.text.toString().trim()

                    if (name.isEmpty()) {
                        nameEditText.requestFocus()
                        return@setOnItemSelectedListener false
                    }

                    val newClub = Club(uid = 0, clubId = clubId, owner = true)
                    val chosenPicture = picture
                    val discover = discoverSwitch.isChecked
                    val topics = if (discover) topicPicker.selected else emptyList()

                    // Outlives this screen: the list shows the club as "creating" meanwhile.
                    App.instance!!.applicationScope.launch(Dispatchers.IO) {
                        debugLine(tag, "Creating club $clubId")
                        if (viewModel.addNewClub(newClub, name, description, chosenPicture, discover, topics)) {
                            debugLine(tag, "Club $clubId created")
                        } else {
                            debugLine(tag, "Club $clubId creation failed, rolled back")
                            showToast(App.context().getString(R.string.club_create_failed), App.context())
                        }
                    }

                    finish()
                    false
                }
                R.id.cancel_club -> {
                    finish()
                    false
                }
                else -> false
            }
        }

        rootView.viewTreeObserver.addOnGlobalLayoutListener {
            bottomNavigationView.visibility = if (imeIsVisible(rootView)) View.INVISIBLE else View.VISIBLE
        }

        nameEditText.imeOptions = EditorInfo.IME_ACTION_DONE
        nameEditText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        nameEditText.maxLines = 1

        bioEditText.imeOptions = EditorInfo.IME_ACTION_DONE
        bioEditText.setRawInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        bioEditText.maxLines = 5

        bioEditText.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(v.windowToken, 0)
                rootView.requestFocus()
                true
            } else {
                false
            }
        }

        setSupportActionBar(toolbar)
        supportActionBar?.title = getString(R.string.new_club)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        })

        profilePicContainer.setOnClickListener {
            it.isClickable = false
            getImageResult.launch(Intent(this, ImagesTab::class.java))
        }

        nameEditText.requestFocus()
        nameEditText.postDelayed({
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(nameEditText, InputMethodManager.SHOW_IMPLICIT)
        }, 200)
    }

    override fun onResume() {
        super.onResume()
        profilePicContainer.isClickable = true
    }
}
