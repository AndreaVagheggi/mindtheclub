package com.bolimot.mindtheclub.views

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.functions.buildInviteLink
import com.bolimot.mindtheclub.functions.parseQRCode
import com.bolimot.mindtheclub.functions.shareMyProfile
import com.bolimot.mindtheclub.start.BaseActivity
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.launch

class InviteActivity : BaseActivity() {

    private lateinit var contactsRecyclerView: RecyclerView
    private lateinit var contactsAdapter: InviteContactsAdapter
    private lateinit var contactsHeader: View
    private lateinit var noResults: View
    private lateinit var search: EditText
    private lateinit var searchClear: View
    private var payload: String = ""
    private var allEntries: List<InviteEntry> = emptyList()

    private val requestContactsPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) loadContacts()
            else Toast.makeText(this, getString(R.string.contacts_permission_needed), Toast.LENGTH_LONG).show()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.invite_screen)

        payload = intent.getStringExtra("payload") ?: ""

        val toolbar: MaterialToolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.title = getString(R.string.invite_friends)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        // The decorative shapes stay inside the header's rounded bottom edge.
        findViewById<View>(R.id.inviteHero).clipToOutline = true

        contactsHeader = findViewById(R.id.inviteContactsHeader)
        noResults = findViewById(R.id.inviteNoResults)
        search = findViewById(R.id.inviteSearch)
        searchClear = findViewById(R.id.inviteSearchClear)

        contactsAdapter = InviteContactsAdapter { entry -> openSmsComposer(entry.number) }
        contactsRecyclerView = findViewById(R.id.contactsRecyclerView)
        contactsRecyclerView.layoutManager = LinearLayoutManager(this)
        contactsRecyclerView.adapter = contactsAdapter

        findViewById<View>(R.id.inviteShareCard).setOnClickListener {
            lifecycleScope.launch {
                shareMyProfile(payload, this@InviteActivity)
            }
        }

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                searchClear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                showEntries()
            }
        })
        searchClear.setOnClickListener { search.text.clear() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { finish() }
        })

        ensureContactsAndLoad()
    }

    private fun ensureContactsAndLoad() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
            == PackageManager.PERMISSION_GRANTED) {
            loadContacts()
        } else {
            requestContactsPermission.launch(Manifest.permission.READ_CONTACTS)
        }
    }

    private fun loadContacts() {
        lifecycleScope.launch {
            allEntries = loadInviteEntries(this@InviteActivity)
            // Without phone contacts (none saved, or none with a number) only the share
            // card is shown: no empty search box over an empty list.
            contactsHeader.visibility = if (allEntries.isEmpty()) View.GONE else View.VISIBLE
            showEntries()
        }
    }

    // Filters by name, or by digits when the search contains a number.
    private fun showEntries() {
        val query = search.text.toString().trim()
        val digits = query.filter { it.isDigit() }
        val shown = if (query.isEmpty()) allEntries else allEntries.filter { entry ->
            entry.name.contains(query, ignoreCase = true) ||
                (digits.isNotEmpty() && entry.number.filter { it.isDigit() }.contains(digits))
        }
        noResults.visibility =
            if (allEntries.isNotEmpty() && shown.isEmpty()) View.VISIBLE else View.GONE
        contactsAdapter.submitList(buildInviteItems(shown))
    }

    private fun openSmsComposer(number: String) {
        val link = parseQRCode(payload)?.let { qr ->
            buildInviteLink(qr.name, qr.userId, qr.bio, qr.fingerprint)
        } ?: ""
        val body = getString(R.string.share_message) + "\n\n" + link

        val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)).apply {
            putExtra("sms_body", body)
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.no_sms_app), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> { finish(); return true }
        }
        return super.onOptionsItemSelected(item)
    }
}
