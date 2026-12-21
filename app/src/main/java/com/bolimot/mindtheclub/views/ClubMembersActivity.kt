package com.bolimot.mindtheclub.views

import android.os.Bundle
import android.view.MenuItem
import androidx.appcompat.widget.Toolbar
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.fragments.ClubMembersFragment
import com.bolimot.mindtheclub.start.BaseActivity

/** Hosts a club's member list. Separate from GroupMembersActivity, which is the group screen. */
class ClubMembersActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val clubId = intent.getStringExtra("clubId")
        if (clubId.isNullOrEmpty()) {
            finish()
            return
        }

        setContentView(R.layout.activity_members)

        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)

        val clubName = intent.getStringExtra("clubName")
        if (clubName.isNullOrEmpty()) {
            supportActionBar?.title = getString(R.string.club_members)
        } else {
            supportActionBar?.title = clubName
            supportActionBar?.subtitle = getString(R.string.club_members)
        }
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, ClubMembersFragment.newInstance(clubId))
                .commit()
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }
}
