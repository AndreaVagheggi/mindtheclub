package com.bolimot.mindtheclub.views

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.assistant.AiAssistant
import com.bolimot.mindtheclub.chat.ChatScreen
import com.bolimot.mindtheclub.database.peer.Peer
import com.bolimot.mindtheclub.functions.GROUP_MAX_MEMBERS
import com.bolimot.mindtheclub.functions.NoteToSelf
import com.bolimot.mindtheclub.functions.Support
import com.bolimot.mindtheclub.functions.createGroupNow
import com.bolimot.mindtheclub.functions.getPeerDao
import com.bolimot.mindtheclub.functions.shareGroupInvite
import com.bolimot.mindtheclub.functions.showToast
import com.bolimot.mindtheclub.start.BaseActivity
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.NO_PICTURE
import com.bumptech.glide.Glide
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Collator

/**
 * New group: picture, name and description, then the contacts to invite.
 *
 *  - Nobody selected (or no contacts at all): "Create and invite" creates the group with this
 *    user alone and opens the share sheet with its invite link, for WhatsApp groups, mailing
 *    lists and so on.
 *  - Contacts selected: they are written into the group and told as always (Notify.GROUP); an
 *    updated phone asks them to confirm. The invite link stays available on the group screen.
 *
 * Either way the user lands in the new group's chat.
 *
 * Extra [EXTRA_PRESELECTED]: userIds selected on the main screen when the menu was opened.
 */
class CreateGroupActivity : BaseActivity() {

    companion object {
        const val EXTRA_PRESELECTED = "preselected"
    }

    private lateinit var nameEdit: EditText
    private lateinit var descriptionEdit: EditText
    private lateinit var groupPic: ImageView
    private lateinit var createButton: MaterialButton
    private lateinit var selectedCount: TextView
    private lateinit var chips: RecyclerView

    private var pictureUri: Uri? = null
    private var contacts: List<Peer> = emptyList()

    /** Selection in the order it was made, which is the order of the strip. */
    private val selected = LinkedHashSet<String>()
    private var creating = false

    private val contactsAdapter = ContactsAdapter()
    private val chipsAdapter = ChipsAdapter()

    private val pickImage =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val uri = result.data?.data ?: return@registerForActivityResult
            pictureUri = uri
            Glide.with(this).load(uri).centerCrop().into(groupPic)
            findViewById<View?>(R.id.groupPicHint)?.visibility = View.INVISIBLE
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.create_group)

        val toolbar: MaterialToolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.title = getString(R.string.new_group)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        createButton = findViewById(R.id.createGroupButton)
        selectedCount = findViewById(R.id.createGroupSelectedCount)
        chips = findViewById(R.id.createGroupChips)
        chips.adapter = chipsAdapter
        findViewById<RecyclerView>(R.id.createGroupContacts).adapter = contactsAdapter

        intent.getStringArrayListExtra(EXTRA_PRESELECTED)?.let { selected.addAll(it) }

        lifecycleScope.launch {
            contacts = loadContacts()
            selected.retainAll(contacts.map { it.userId }.toSet())
            bindForm(compact = contacts.isNotEmpty())
            findViewById<View>(R.id.createGroupContactsHeader).visibility =
                if (contacts.isEmpty()) View.GONE else View.VISIBLE
            contactsAdapter.notifyDataSetChanged()
            onSelectionChanged()
        }

        createButton.setOnClickListener { create() }
        hideButtonBarWithKeyboard()
    }

    private suspend fun loadContacts(): List<Peer> = withContext(Dispatchers.IO) {
        val me = MySelf.userId()
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        getPeerDao(applicationContext).getActiveNonGroupPeers()
            .filter {
                it.userId != me && !AiAssistant.isAssistant(it.userId) &&
                    !Support.isSupport(it.userId) && !NoteToSelf.isNoteToSelf(it.userId)
            }
            .sortedWith { a, b -> collator.compare(a.name, b.name) }
    }

    /**
     * The My profile layout, in a plain scroll view, when there is nobody to list; the compact
     * one above the contacts otherwise.
     */
    private fun bindForm(compact: Boolean) {
        findViewById<View>(R.id.createGroupListMode).visibility = if (compact) View.VISIBLE else View.GONE
        findViewById<View>(R.id.createGroupFullScroll).visibility = if (compact) View.GONE else View.VISIBLE
        val container = findViewById<FrameLayout>(if (compact) R.id.createGroupForm else R.id.createGroupFormFull)
        container.removeAllViews()
        val layout = if (compact) R.layout.create_group_form_compact else R.layout.create_group_form_full
        LayoutInflater.from(this).inflate(layout, container, true)

        nameEdit = container.findViewById(R.id.groupNameEdit)
        descriptionEdit = container.findViewById(R.id.groupDescriptionEdit)
        groupPic = container.findViewById(R.id.groupPic)

        val openPicker = View.OnClickListener {
            pickImage.launch(Intent(this, ImagesTab::class.java))
        }
        groupPic.setOnClickListener(openPicker)
        container.findViewById<View>(R.id.groupPicEdit).setOnClickListener(openPicker)

        nameEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = updateButton()
        })
    }

    /**
     * While the keyboard is open the button bar and the contacts section step aside, so the
     * fields being typed in keep the room (the form, no longer fixed in height, then scrolls
     * to the focused field); both come back when the keyboard closes. Measured from the
     * visible window frame, which works the same on every API level and with or without
     * edge-to-edge.
     */
    private fun hideButtonBarWithKeyboard() {
        val content = findViewById<View>(android.R.id.content)
        val buttonBar = findViewById<View>(R.id.createGroupButtonBar)
        val contactsSection = findViewById<View>(R.id.createGroupContactsSection)
        val frame = Rect()
        content.viewTreeObserver.addOnGlobalLayoutListener {
            content.getWindowVisibleDisplayFrame(frame)
            val windowHeight = content.rootView.height
            val keyboardOpen = windowHeight - frame.bottom > windowHeight * 0.15f
            val target = if (keyboardOpen) View.GONE else View.VISIBLE
            if (buttonBar.visibility != target) buttonBar.visibility = target
            if (contactsSection.visibility != target) contactsSection.visibility = target
        }
    }

    private fun toggle(userId: String) {
        if (creating) return
        if (!selected.remove(userId)) {
            if (selected.size + 1 >= GROUP_MAX_MEMBERS) {
                showToast(getString(R.string.group_member_limit_exceeded, GROUP_MAX_MEMBERS), this)
                return
            }
            selected.add(userId)
        }
        onSelectionChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun onSelectionChanged() {
        contactsAdapter.notifyDataSetChanged()
        chipsAdapter.items = contacts.associateBy { it.userId }.let { byId ->
            selected.mapNotNull { byId[it] }
        }
        chipsAdapter.notifyDataSetChanged()
        chips.visibility = if (selected.isEmpty()) View.GONE else View.VISIBLE
        selectedCount.text =
            if (selected.isEmpty()) "" else getString(R.string.create_group_selected, selected.size)
        updateButton()
    }

    private fun updateButton() {
        if (!::nameEdit.isInitialized) return
        createButton.isEnabled = !creating && nameEdit.text.toString().isNotBlank()
        createButton.text = when {
            creating -> getString(R.string.create_group_creating)
            selected.isEmpty() -> getString(R.string.create_group_and_invite)
            else -> getString(R.string.create_group_and_invite_n, selected.size)
        }
        createButton.setIconResource(if (selected.isEmpty()) R.drawable.share else R.drawable.send)
    }

    private fun create() {
        val name = nameEdit.text.toString().trim()
        if (name.isEmpty() || creating) return
        val description = descriptionEdit.text.toString().trim()
        val members = selected.toList()

        creating = true
        updateButton()

        lifecycleScope.launch {
            val groupId = createGroupNow(applicationContext, name, description, pictureUri, members)
            if (groupId == null) {
                creating = false
                updateButton()
                showToast(getString(R.string.create_group_failed), this@CreateGroupActivity)
                return@launch
            }

            val picture = withContext(Dispatchers.IO) {
                getPeerDao(applicationContext).getPeer(groupId)?.picture.orEmpty()
            }
            startActivity(Intent(this@CreateGroupActivity, ChatScreen::class.java).apply {
                putExtra("userId", groupId)
                putExtra("name", name)
                putExtra("bio", description)
                putExtra("picture", picture)
            })
            // Nobody invited from the contacts: the link is the way in, so straight to the
            // share sheet, which opens over the new chat.
            if (members.isEmpty()) {
                shareGroupInvite(this@CreateGroupActivity, groupId, name)
            }
            finish()
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    /** The contact's own picture when this phone has it, otherwise the coloured initial. */
    private fun bindAvatar(view: ImageView, peer: Peer) {
        val initial = BitmapDrawable(resources, letterAvatar(peer.name))
        val picture = peer.picture
        val path = picture?.takeIf { it.isNotEmpty() && it != NO_PICTURE }?.toUri()?.path
        if (path != null && File(path).exists()) {
            val signature = com.bumptech.glide.signature.ObjectKey(File(path).lastModified())
            Glide.with(view).load(picture).signature(signature).centerCrop()
                .placeholder(initial).error(initial).into(view)
        } else {
            Glide.with(view).clear(view)
            view.setImageDrawable(initial)
        }
    }

    private inner class ContactsAdapter : RecyclerView.Adapter<ContactsAdapter.Holder>() {
        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val pic: ImageView = view.findViewById(R.id.groupContactPic)
            val name: TextView = view.findViewById(R.id.groupContactName)
            val check: CheckBox = view.findViewById(R.id.groupContactCheck)
        }

        override fun getItemCount() = contacts.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
            LayoutInflater.from(parent.context).inflate(R.layout.item_group_contact, parent, false)
        )

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val peer = contacts[position]
            val isSelected = peer.userId in selected
            holder.name.text = peer.name
            holder.check.isChecked = isSelected
            bindAvatar(holder.pic, peer)
            holder.itemView.isSelected = isSelected
            holder.itemView.contentDescription = peer.name
            holder.itemView.setOnClickListener { toggle(peer.userId) }
        }
    }

    private inner class ChipsAdapter : RecyclerView.Adapter<ChipsAdapter.Holder>() {
        var items: List<Peer> = emptyList()

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val pic: ImageView = view.findViewById(R.id.groupChipPic)
            val name: TextView = view.findViewById(R.id.groupChipName)
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
            LayoutInflater.from(parent.context).inflate(R.layout.item_group_chip, parent, false)
        )

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val peer = items[position]
            holder.name.text = peer.name
            bindAvatar(holder.pic, peer)
            holder.itemView.contentDescription =
                getString(R.string.create_group_remove_cd, peer.name)
            holder.itemView.setOnClickListener { toggle(peer.userId) }
        }
    }
}
