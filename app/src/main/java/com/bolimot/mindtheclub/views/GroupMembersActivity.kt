package com.bolimot.mindtheclub.views

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.chat.ChatScreen
import com.bolimot.mindtheclub.chat.SelectPeersForGroup
import com.bolimot.mindtheclub.dialogs.DeletePeerDialog
import com.bolimot.mindtheclub.fragments.GroupMembersFragment
import com.bolimot.mindtheclub.functions.buildGroupInviteLink
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.deleteGroupNow
import com.bolimot.mindtheclub.functions.generateQRCode
import com.bolimot.mindtheclub.functions.isGroupAdmin
import com.bolimot.mindtheclub.functions.leaveGroupNow
import com.bolimot.mindtheclub.functions.saveBitmap
import com.bolimot.mindtheclub.functions.shareGroupInvite
import com.bolimot.mindtheclub.functions.showDeleteGroupDialog
import com.bolimot.mindtheclub.functions.showLeaveGroupDialog
import com.bolimot.mindtheclub.start.BaseActivity
import com.bolimot.mindtheclub.tools.MySelf
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GroupMembersActivity : BaseActivity(), DeletePeerDialog.DeletePeerListener {

    private lateinit var groupId: String
    private lateinit var bottomNavigationView: BottomNavigationView
    private var groupMembersFragment: GroupMembersFragment? = null
    private var isAdmin = false

    private val addMembersResult =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val selectedPeers: List<String> =
                    result.data?.getStringArrayListExtra("selectedPeers")
                        ?: return@registerForActivityResult

                debugLine("GroupMembersActivity", "Adding ${selectedPeers.size} members")
                groupMembersFragment?.addMembers(selectedPeers)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        groupId = intent.getStringExtra("userId") ?: return
        val groupName = intent.getStringExtra("name") ?: "Group Members"

        setContentView(R.layout.activity_group_members)

        val toolbar = findViewById<androidx.appcompat.widget.Toolbar?>(R.id.toolbar)
        setSupportActionBar(toolbar)

        supportActionBar?.title = groupName
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        bottomNavigationView = findViewById(R.id.bottom_navigation)

        if (savedInstanceState == null) {
            groupMembersFragment = GroupMembersFragment(groupId)
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, groupMembersFragment!!)
                .commit()
        }

        checkAdminStatus()
    }

    private fun checkAdminStatus() {
        lifecycleScope.launch {
            val admin = isGroupAdmin(groupId)

            isAdmin = admin
            if (isAdmin) {
                bottomNavigationView.visibility = View.VISIBLE
                setupBottomNavigation()
            } else {
                bottomNavigationView.menu.clear()
                bottomNavigationView.inflateMenu(R.menu.group_leave_bottom_menu)
                bottomNavigationView.visibility = View.VISIBLE
                setupLeaveGroupNavigation()
            }
        }
    }

    private fun setupBottomNavigation() {
        bottomNavigationView.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.add_member -> {
                    launchAddMembers()
                    true
                }

                R.id.remove_member -> {
                    removeSelectedMembers()
                    true
                }

                R.id.make_admin -> {
                    promoteSelectedMembers()
                    true
                }

                R.id.delete_group -> {
                    confirmDeleteGroup()
                    true
                }

                else -> false
            }
        }
    }

    private fun setupLeaveGroupNavigation() {
        bottomNavigationView.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.leave_group -> {
                    confirmLeaveGroup()
                    true
                }
                else -> false
            }
        }
    }

    private fun confirmLeaveGroup() {
        showLeaveGroupDialog(this, groupId) { leaveGroup() }
    }

    private fun leaveGroup() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                leaveGroupNow(applicationContext, groupId)

                withContext(Dispatchers.Main) {
                    ChatScreen.shouldFinish = true
                    setResult(RESULT_OK)
                    finish()
                }
            } catch (e: Exception) {
                debugLine("GroupMembersActivity", "Error leaving group: ${e.message}")
            }
        }
    }

    private fun launchAddMembers() {
        val currentMemberIds = groupMembersFragment?.getCurrentMemberUserIds() ?: emptyList()
        val allExcluded = ArrayList(currentMemberIds)
        MySelf.userId()?.let { allExcluded.add(it) }

        val intent = Intent(this, SelectPeersForGroup::class.java).apply {
            putStringArrayListExtra("excludedUserIds", allExcluded)
        }
        addMembersResult.launch(intent)
    }

    private fun removeSelectedMembers() {
        val selectedIds = groupMembersFragment?.getSelectedMemberUserIds() ?: emptyList()
        if (selectedIds.isEmpty()) {
            debugLine("GroupMembersActivity", "No members selected for removal")
            return
        }
        groupMembersFragment?.removeMembers(selectedIds)
    }

    private fun promoteSelectedMembers() {
        val selectedIds = groupMembersFragment?.getSelectedMemberUserIds() ?: emptyList()
        if (selectedIds.isEmpty()) {
            debugLine("GroupMembersActivity", "No members selected for promotion")
            return
        }
        groupMembersFragment?.changeAdminRights(selectedIds)
    }

    private fun confirmDeleteGroup() {
        showDeleteGroupDialog(this, groupId) { deleteGroup() }
    }

    private fun deleteGroup() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (!deleteGroupNow(applicationContext, groupId)) {
                    // Already gone from Firestore: as before, just close.
                    withContext(Dispatchers.Main) { finish() }
                    return@launch
                }

                withContext(Dispatchers.Main) {
                    ChatScreen.shouldFinish = true
                    setResult(RESULT_OK)
                    finish()
                }
            } catch (e: Exception) {
                debugLine("GroupMembersActivity", "Error deleting group: ${e.message}")
            }
        }
    }

    /** Name and role as the group document says right now (GroupMembersFragment's listener). */
    private var liveGroupName: String? = null
    private var canShareLink = false

    fun onGroupLoaded(groupName: String, admin: Boolean) {
        liveGroupName = groupName
        if (canShareLink != admin) {
            canShareLink = admin
            invalidateOptionsMenu()
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.group_members_toolbar, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        // Admins hand out the invite link, as in the other messengers, and its QR code.
        menu.findItem(R.id.share_invite_link)?.isVisible = canShareLink
        menu.findItem(R.id.show_group_qr)?.isVisible = canShareLink
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        if (item.itemId == R.id.share_invite_link) {
            val name = liveGroupName ?: supportActionBar?.title?.toString().orEmpty()
            shareGroupInvite(this, groupId, name)
            return true
        }
        if (item.itemId == R.id.show_group_qr) {
            showGroupQrCode(liveGroupName ?: supportActionBar?.title?.toString().orEmpty())
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    /**
     * The invite as a QR code, for showing face to face. It holds the same link the share button
     * sends, so a phone camera opens the app or the Play Store, and the MindTheClub scanners join
     * the group straight away (parseScannedInvite).
     */
    private fun showGroupQrCode(name: String) {
        lifecycleScope.launch {
            val link = buildGroupInviteLink(groupId, name, MySelf.name()?.trim().orEmpty())
            val qrCode = withContext(Dispatchers.Default) {
                saveBitmap(generateQRCode(link, applicationContext), "groupQRCode.jpg", 100)
            } ?: return@launch
            startActivity(Intent(this@GroupMembersActivity, ShowQRCode::class.java).apply {
                putExtra("qrCode", qrCode.toString())
                putExtra("title", name)
            })
        }
    }

    fun updateToolbarTitle(newTitle: String) {
        supportActionBar?.title = newTitle
    }

    override fun onPeerDeleted() {
        setResult(RESULT_OK)
        finish()
    }
}