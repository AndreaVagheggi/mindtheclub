package com.bolimot.mindtheclub.views

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.assistant.AiAssistant
import com.bolimot.mindtheclub.contactAcquisition.MemberCard
import com.bolimot.mindtheclub.database.database.DatabaseProvider
import com.bolimot.mindtheclub.database.peer.PeerRepository
import com.bolimot.mindtheclub.dialogs.BlockPeerDialog
import com.bolimot.mindtheclub.dialogs.DeletePeerDialog
import com.bolimot.mindtheclub.dialogs.fitMtcDialogWindow
import com.bolimot.mindtheclub.dialogs.popInOnShow
import com.bolimot.mindtheclub.functions.CallPermission
import com.bolimot.mindtheclub.functions.IpPrivacy
import com.bolimot.mindtheclub.start.App
import com.bolimot.mindtheclub.webrtc.ConnectionManager
import com.bolimot.mindtheclub.functions.NoteToSelf
import com.bolimot.mindtheclub.functions.Support
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getPeerViewModel
import com.bolimot.mindtheclub.functions.loadBitmap
import com.bolimot.mindtheclub.start.BaseActivity
import com.bolimot.mindtheclub.tools.Contact
import com.bolimot.mindtheclub.tools.MySelf
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class PeerView : BaseActivity() , DeletePeerDialog.DeletePeerListener, BlockPeerDialog.BlockPeerListener{
    private lateinit var profilePic: ImageView
    private lateinit var profilePicContainer: FrameLayout
    private lateinit var rootView: View

    override fun onCreate(savedInstanceState: Bundle?) {

        val picture: Bitmap?

        super.onCreate(savedInstanceState)
        setContentView(R.layout.peer_view)

        val pictureString = intent?.getStringExtra("picture")?.toUri()
        val userId= intent?.getStringExtra("userId") ?: return

        if (userId.startsWith("group")) {
            val intent = Intent(this, GroupMembersActivity::class.java).apply {
                putExtra("userId", userId)
                putExtra("name", intent?.getStringExtra("name"))
            }
            startActivity(intent)
            finish()
            return
        }

        val name= intent?.getStringExtra("name")
        val bio= intent?.getStringExtra("bio")
        val fromChat = intent?.getBooleanExtra("fromChat", false) ?: false


        picture = if(pictureString != null) {
            if (!userId.startsWith("group")) {
                loadBitmap(pictureString, this)
            } else {
                null
            }
        } else {
            null
        }

        profilePic = findViewById(R.id.profilePic)
        profilePicContainer = findViewById(R.id.profilePicContainer)
        rootView = findViewById(R.id.nestedContainer)

        val fab = findViewById<View>(R.id.remove_pending)
        val bottomNavigationView = findViewById<BottomNavigationView>(R.id.bottom_navigation)
        val toolbar: MaterialToolbar = findViewById(R.id.toolbar)
        val nameView: TextView = findViewById(R.id.name)
        val bioView: TextView = findViewById(R.id.bio)

        picture?.let{
            profilePic.setImageBitmap(picture)
        }

        profilePicContainer.setOnClickListener {
            if (pictureString != null) {
                val viewIntent = Intent(this, ProfilePictureViewActivity::class.java).apply {
                    putExtra("pictureUri", pictureString.toString())
                    putExtra("title", name ?: "")
                }
                startActivity(viewIntent)
            }
        }

        if(bio == getString(R.string.pending)) {
            fab.visibility = View.VISIBLE
            bottomNavigationView.visibility = View.GONE
        } else {
            fab.visibility = View.GONE
            bottomNavigationView.visibility = View.VISIBLE
        }

        // The MTC team is never deleted, only hidden through its option in Options: a contact
        // deleted on this side only would leave a new request unanswered by the support phone.
        if (Support.isSupport(userId)) {
            fab.visibility = View.GONE
            bottomNavigationView.menu.findItem(R.id.delete)?.isVisible = false
        }

        fab.setOnClickListener {
            lifecycleScope.launch {
                try {
                    val localUserId = MySelf.userId() ?: return@launch

                    withContext(Dispatchers.IO) {
                        FirebaseFirestore.getInstance()
                            .collection("users").document(userId)
                            .collection("requests").document(localUserId)
                            .delete()
                            .await()

                        try {
                            FirebaseStorage.getInstance().reference
                                .child("profile_pictures/${localUserId}_${userId}.jpg")
                                .delete()
                                .await()
                        } catch (e: Exception) {
                            debugLine("PeerView", "Picture cleanup failed (may not exist): ${e.message}")
                        }

                        val peerDao = DatabaseProvider.provideDatabase(this@PeerView).peerDao()
                        PeerRepository(peerDao).deletePeerByUserId(userId)
                    }

                    setResult(RESULT_OK)
                    finish()
                } catch (e: Exception) {
                    debugLine("PeerView", "Error removing pending peer: ${e.message}")
                }
            }
        }

        nameView.text = name
        bioView.text = bio

        setUpCallsSwitch(userId)

        // Opened from a group's member list for a member who is not a contact: offer to request
        // the contact here too, through a group admin exactly as from the chat (see MemberCard).
        val groupId = intent?.getStringExtra("groupId")
        if (groupId != null) {
            val requestContact = findViewById<View>(R.id.request_contact)
            lifecycleScope.launch {
                val isContact = DatabaseProvider.provideDatabase(applicationContext)
                    .peerDao().getPeer(userId) != null
                if (isContact || userId == MySelf.userId()) return@launch
                requestContact.visibility = View.VISIBLE
                requestContact.setOnClickListener {
                    requestContact.isEnabled = false
                    lifecycleScope.launch {
                        val text = when (val outcome = MemberCard.request(applicationContext, groupId, userId)) {
                            is MemberCard.Outcome.Asked -> getString(R.string.member_card_asked, outcome.adminName)
                            MemberCard.Outcome.NoAdminContact -> getString(R.string.member_card_no_admin)
                            MemberCard.Outcome.Failed -> getString(R.string.member_card_failed)
                        }
                        requestContact.isEnabled = true
                        if (isFinishing || isDestroyed) return@launch
                        AlertDialog.Builder(this@PeerView)
                            .setMessage(text)
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    }
                }
            }
        }

        if(!fromChat) {
            bottomNavigationView.setOnItemSelectedListener { item ->
                when (item.itemId) {
                    R.id.delete -> {

                        val dialog = DeletePeerDialog.newInstance(
                            userId,
                            name,
                            bio,
                            pictureString.toString()
                        )
                        dialog.show(supportFragmentManager, "deletePeer")
                        true
                    }

                    R.id.block -> {
                        val dialog = BlockPeerDialog.newInstance(
                            userId,
                            name,
                            pictureString?.toString()
                        )
                        dialog.show(supportFragmentManager, "blockPeer")
                        true
                    }

                    else -> false
                }
            }
        } else {
            bottomNavigationView.visibility = View.GONE
        }

        setSupportActionBar(toolbar)

        supportActionBar?.title = name
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val callback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        }

        onBackPressedDispatcher.addCallback(this, callback)
    }

    /**
     * "Audio and video calls" with this contact (CallPermission). Only for an active contact:
     * not a pending one, not a group member who is not a contact, not Clubby, the MTC team or
     * the note to self, which have no calls at all. A change is told to the contact at once, in
     * our profile, so its phone hides its call buttons too.
     */
    private fun setUpCallsSwitch(userId: String) {
        if (Support.isSupport(userId) || NoteToSelf.isNoteToSelf(userId) ||
            AiAssistant.isAssistant(userId) || userId == MySelf.userId()) return

        lifecycleScope.launch {
            val peer = withContext(Dispatchers.IO) {
                DatabaseProvider.provideDatabase(applicationContext).peerDao().getPeer(userId)
            }
            if (peer?.status != Contact.ACTIVE || isFinishing || isDestroyed) return@launch

            val switch = findViewById<SwitchMaterial>(R.id.callsSwitch)
            switch.isChecked = CallPermission.isAllowedByMe(userId)
            switch.setOnCheckedChangeListener { _, checked ->
                if (checked == CallPermission.isAllowedByMe(userId)) return@setOnCheckedChangeListener
                CallPermission.setAllowedByMe(userId, checked)
                getPeerViewModel().sendMyProfileToRemotePeer(userId)
            }
            setUpHelp(R.id.callsHelpIcon, switch, R.drawable.phone,
                R.string.peer_calls, R.string.peer_calls_help, R.string.peer_calls_help_note)
            findViewById<View>(R.id.callsRow).visibility = View.VISIBLE

            if (IpPrivacy.available) setUpHideIpSwitch(userId)
        }
    }

    /**
     * "Hide my IP" with this contact, TEST ONLY (IpPrivacy): shown in log builds only. A change
     * closes a data connection already open with the contact, so the next message starts with
     * the new setting; a call in progress is left alone and the setting applies to the next one.
     */
    private fun setUpHideIpSwitch(userId: String) {
        val switch = findViewById<SwitchMaterial>(R.id.hideIpSwitch)
        switch.isChecked = IpPrivacy.isHiddenFrom(userId)
        switch.setOnCheckedChangeListener { _, checked ->
            if (checked == IpPrivacy.isHiddenFrom(userId)) return@setOnCheckedChangeListener
            IpPrivacy.setHiddenFrom(userId, checked)
            App.instance!!.applicationScope.launch(Dispatchers.IO) {
                val connections = ConnectionManager.instance
                if (connections.hasLiveConnection(userId) && !connections.hasLiveCallConnection(userId)) {
                    debugLine("IpPrivacy", "Closing the open connection with $userId to apply the change")
                    try {
                        connections.webRTCCleanUp(userId)
                    } catch (e: Exception) {
                        debugLine("IpPrivacy", "Close failed: ${e.message}")
                    }
                }
            }
        }
        setUpHelp(R.id.hideIpHelpIcon, switch, R.drawable.ic_visibility_off,
            R.string.peer_hide_ip, R.string.peer_hide_ip_help, R.string.peer_hide_ip_help_note)
        findViewById<View>(R.id.hideIpRow).visibility = View.VISIBLE
    }

    /** The "?" beside a switch: the same help as the Options switches (options_help_dialog). */
    private fun setUpHelp(helpIconId: Int, switch: SwitchMaterial, iconRes: Int, titleRes: Int, bodyRes: Int, noteRes: Int) {
        findViewById<ImageView>(helpIconId).setOnClickListener {
            val view = layoutInflater.inflate(R.layout.options_help_dialog, null, false)
            val dialog = AlertDialog.Builder(this).setView(view).create()
            val on = switch.isChecked

            view.findViewById<ImageView>(R.id.helpIcon).apply {
                setImageResource(iconRes)
                ImageViewCompat.setImageTintList(
                    this, ColorStateList.valueOf(ContextCompat.getColor(context, R.color.dialog_chip_fg))
                )
            }
            view.findViewById<TextView>(R.id.helpState).apply {
                setText(if (on) R.string.help_state_on else R.string.help_state_off)
                ViewCompat.setBackgroundTintList(
                    this,
                    ColorStateList.valueOf(
                        ContextCompat.getColor(context, if (on) R.color.dialog_chip_bg else R.color.dialog_chip_off_bg)
                    )
                )
                setTextColor(
                    ContextCompat.getColor(context, if (on) R.color.dialog_chip_fg else R.color.empty_state_supporting)
                )
            }
            view.findViewById<TextView>(R.id.helpTitle).setText(titleRes)
            view.findViewById<TextView>(R.id.helpBody).setText(bodyRes)
            view.findViewById<ImageView>(R.id.helpNoteIcon).setImageResource(R.drawable.info)
            view.findViewById<TextView>(R.id.helpNote).setText(noteRes)

            view.findViewById<MaterialButton>(R.id.helpClose).setOnClickListener { dialog.dismiss() }
            view.findViewById<MaterialButton>(R.id.helpToggle).apply {
                setText(if (on) R.string.help_turn_off else R.string.help_turn_on)
                setOnClickListener {
                    dialog.dismiss()
                    switch.toggle()
                }
            }

            popInOnShow(dialog, view.findViewById(R.id.helpHero))
            dialog.show()
            fitMtcDialogWindow(dialog)
        }
    }

    override fun onPeerBlocked() {
        setResult(RESULT_OK)
        finish()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> {
                finish()
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onPeerDeleted() {
        setResult(RESULT_OK)
        finish()
    }
}