package com.bolimot.mindtheclub.fragments

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.paging.PagingData
import androidx.paging.filter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.adapters.PeersAdapter
import com.bolimot.mindtheclub.assistant.AiAssistant
import com.bolimot.mindtheclub.functions.Support
import com.bolimot.mindtheclub.chat.ChatScreen
import com.bolimot.mindtheclub.database.database.DatabaseProvider
import com.bolimot.mindtheclub.database.peer.Peer
import com.bolimot.mindtheclub.database.peer.PeerRepository
import com.bolimot.mindtheclub.dialogs.BlockPeerDialog
import com.bolimot.mindtheclub.functions.NoteToSelf
import com.bolimot.mindtheclub.functions.applyNavigationBarPadding
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getMessageRepository
import com.bolimot.mindtheclub.functions.guid
import com.bolimot.mindtheclub.functions.saveNewGroupAsPeer
import com.bolimot.mindtheclub.functions.showToast
import com.bolimot.mindtheclub.notifications.MessageReceivedNotification
import com.bolimot.mindtheclub.sending.notifyRemotePeer
import com.bolimot.mindtheclub.start.BaseActivity
import com.bolimot.mindtheclub.tools.Contact
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.NO_PICTURE
import com.bolimot.mindtheclub.tools.Notify
import com.bolimot.mindtheclub.viewModel.PeerViewModel
import com.bolimot.mindtheclub.viewModel.PeerViewModelFactory
import com.bolimot.mindtheclub.views.GroupMembersActivity
import com.bolimot.mindtheclub.views.PeerView
import com.bumptech.glide.Glide
import com.google.firebase.firestore.ktx.firestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import androidx.paging.LoadState
import com.bolimot.mindtheclub.views.InviteActivity
import com.bolimot.mindtheclub.views.AppTab

class PeersFragment : Fragment(), PeersAdapter.OnItemClickListener, BlockPeerDialog.BlockPeerListener {

    private lateinit var viewModel: PeerViewModel
    private lateinit var peersAdapter: PeersAdapter
    private lateinit var addContactButtonContainer: FrameLayout
    private lateinit var emptyState: View

    private var isTransparent = false
    private var clubbyRow: View? = null
    private var noteToSelfRow: View? = null
    private var supportShown = false

    override fun onItemClick(peer: Peer) {
        debugLine("onItemClick", "Peer clicked")

        if (peersAdapter.isAnyPeerSelected()) {
            if (canToggleSelection(peer)) {
                peersAdapter.toggleSelection(peer.userId)
                notifySelectionChanged()
            }
            return
        }

        if (peer.status == Contact.NEW) {
            val intent = Intent(requireContext(), PeerView::class.java).apply {
                putExtra("userId", peer.userId)
                putExtra("name", peer.name)
                putExtra("bio", getString(R.string.pending))
                putExtra("picture", peer.picture ?: "")
            }
            startActivity(intent)
            return
        }

        val intent = Intent(requireContext(), ChatScreen::class.java).apply {
            putExtra("userId", peer.userId)
            putExtra("name", peer.name)
            putExtra("bio", peer.bio)
            putExtra("picture", peer.picture)
        }
        startActivity(intent)
    }

    @SuppressLint("NotifyDataSetChanged")
    override fun onResume() {
        super.onResume()
        revertNavigationBarTransparency()

        isTransparent = false

        peersAdapter.notifyDataSetChanged()

        // The list filter reads the MTC team option only when paging data is emitted: after the
        // option changed in Options, reload so the row appears or disappears. Not
        // peersAdapter.refresh(): see PeerRepository.reloadPeers().
        val supportNowShown = Support.isVisible(requireContext())
        if (supportNowShown != supportShown) {
            supportShown = supportNowShown
            viewModel.reloadPeers()
        }

        refreshPinnedRows()

        syncGroupPictures()
    }

    /**
     * Clubby and Note-to-myself are pinned above the scrollable list, so their rows are bound by
     * hand (mirroring PeersActiveViewHolder): avatar, name, last message, badge. The divider shows
     * while either row is visible.
     */
    private fun refreshPinnedRows() {
        val clubby = clubbyRow
        val noteRow = noteToSelfRow
        val divider = view?.findViewById<View>(R.id.clubbyDivider)
        if (clubby == null && noteRow == null) return

        viewLifecycleOwner.lifecycleScope.launch {
            val clubbyPeer = viewModel.getPeer(AiAssistant.USER_ID)?.takeIf {
                !it.privateId.startsWith("blocked") && AiAssistant.isVisible(requireContext())
            }
            val notePeer = viewModel.getPeer(NoteToSelf.USER_ID)?.takeIf {
                !it.privateId.startsWith("blocked") && NoteToSelf.isVisible(requireContext())
            }

            clubby?.let { bindPinnedRow(it, clubbyPeer, highlightName = true) }
            noteRow?.let { bindPinnedRow(it, notePeer, highlightName = false) }

            divider?.visibility =
                if (clubbyPeer != null || notePeer != null) View.VISIBLE else View.GONE
        }
    }

    private suspend fun bindPinnedRow(row: View, peer: Peer?, highlightName: Boolean) {
        if (peer == null) {
            row.visibility = View.GONE
            return
        }
        row.visibility = View.VISIBLE

        val nameView = row.findViewById<TextView>(R.id.name)
        nameView.text = peer.name
        if (highlightName) {
            nameView.setTextColor(ContextCompat.getColor(requireContext(), R.color.assistant_name))
        }

        val imageView = row.findViewById<ImageView>(R.id.peerImage)
        val pictureUri = peer.picture?.takeIf { it.isNotEmpty() && it != NO_PICTURE }
        if (pictureUri != null) {
            val file = java.io.File(pictureUri.toUri().path ?: "")
            val signature = com.bumptech.glide.signature.ObjectKey(file.lastModified())
            Glide.with(this@PeersFragment)
                .load(pictureUri)
                .signature(signature)
                .placeholder(imageView.drawable)
                .error(R.drawable.peer)
                .into(imageView)
        } else {
            Glide.with(this@PeersFragment).load(R.drawable.peer).into(imageView)
        }

        val lastMessageData = withContext(Dispatchers.IO) {
            getMessageRepository(requireContext()).getLastMessageData(peer.userId)
        }
        row.findViewById<TextView>(R.id.lastMessage).text = lastMessageData?.first
        row.findViewById<TextView>(R.id.lastMessageDate).text = lastMessageData?.second

        val unreadCount = MessageReceivedNotification.getUnreadCount(requireContext(), peer.userId)
        val badge = row.findViewById<TextView>(R.id.unreadBadge)
        if (unreadCount > 0) {
            badge.text = if (unreadCount > 99) "99+" else unreadCount.toString()
            badge.visibility = View.VISIBLE
        } else {
            badge.visibility = View.GONE
        }

        row.setOnClickListener {
            // Direct open: never part of multi-select / group creation.
            val intent = Intent(requireContext(), ChatScreen::class.java).apply {
                putExtra("userId", peer.userId)
                putExtra("name", peer.name)
                putExtra("bio", peer.bio)
                putExtra("picture", peer.picture)
            }
            startActivity(intent)
        }
    }

    private fun syncGroupPictures() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val groups = viewModel.getGroupPeersWithoutPicture()
                if (groups.isEmpty()) return@launch

                val db = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                for (group in groups) {
                    try {
                        val snapshot = db.collection("groups").document(group.userId).get().await()
                        val pictureUrl = snapshot.getString("picture")
                        if (!pictureUrl.isNullOrEmpty()) {
                            viewModel.updatePeerPicture(group.userId, pictureUrl)
                        }
                    } catch (e: Exception) {
                        debugLine("PeersFragment", "Error syncing group picture for ${group.userId}: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                debugLine("PeersFragment", "Error syncing group pictures: ${e.message}")
            }
        }
    }

    override fun onItemLongClick(peer: Peer): Boolean {
        debugLine("onItemLongClick", "Peer long clicked")
        if (!canToggleSelection(peer)) return false

        peersAdapter.toggleSelection(peer.userId)
        if (peersAdapter.isAnyPeerSelected()) {
            debugLine("onItemLongClick", "Peers selected")
        } else {
            debugLine("onItemLongClick", "No peer selected")
        }
        notifySelectionChanged()
        return true
    }

    /**
     * Who may join or leave the current selection. Selecting contacts builds a group, so the
     * MTC team never enters it (relay load) and a group never sits next to contacts: a group is
     * selectable only on its own, and while it is selected only that same group can be tapped
     * again, to deselect it.
     */
    private fun canToggleSelection(peer: Peer): Boolean {
        if (Support.isSupport(peer.userId)) return false
        val selected = peersAdapter.getSelectedPeersUserId()
        if (selected.isEmpty()) return true
        val groupSelected = selected.any { it.startsWith("group") }
        return if (groupSelected) peer.userId in selected else !peer.userId.startsWith("group")
    }

    /**
     * Lets AppTab swap its toolbar for exactly ONE selection: delete and forward for an active
     * contact, leave or delete for a group, the normal menu otherwise. Two or more selected
     * means a group is being built, and a contact still pending keeps its own removal path in
     * its profile.
     */
    private fun notifySelectionChanged() {
        val ids = peersAdapter.getSelectedPeersUserId()
        val single = if (ids.size == 1) {
            peersAdapter.snapshot().items
                .firstOrNull { it.userId == ids[0] }
                ?.takeIf { it.userId.startsWith("group") || it.status == Contact.ACTIVE }
        } else {
            null
        }
        (activity as? AppTab)?.onSingleSelection(single)
    }

    fun hasSelection(): Boolean = ::peersAdapter.isInitialized && peersAdapter.isAnyPeerSelected()

    override fun onDestroyView() {
        // The selection dies with this view (search, fragment replaced): the toolbar must not
        // keep offering delete and forward for it.
        (activity as? AppTab)?.onSingleSelection(null)
        super.onDestroyView()
    }

    fun clearSelection() {
        if (!hasSelection()) return
        peersAdapter.removeSelection()
        notifySelectionChanged()
    }

    override fun onBlockClick(peer: Peer) {
        val dialog = BlockPeerDialog.newInstance(
            peer.userId,
            peer.name,
            peer.picture
        )
        dialog.show(childFragmentManager, "blockPeer")
    }

    override fun onRejectClick(peer: Peer) {
        viewModel.deletePeer(peer)
    }

    override fun onPeerBlocked() { }

    override fun onAcceptClick(peer: Peer) {
        lifecycleScope.launch {
            if (viewModel.setStatusToActive(peer.userId)) {
                viewModel.sendMyProfileToRemotePeer(peer.userId)
            } else {
                debugLine("onAcceptClick", "Failed to set status to active")
            }
        }
    }

    override fun isAnyPeerSelected(): Boolean {
        return peersAdapter.isAnyPeerSelected()
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.peers_fragment, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        peersAdapter = PeersAdapter(requireContext(), this, false, viewLifecycleOwner)

        val recyclerView = view.findViewById<RecyclerView>(R.id.contactList).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = peersAdapter
            clipToPadding = false
        }

        addContactButtonContainer = view.findViewById(R.id.fab_container)
        val addGroupButton = view.findViewById<ImageButton>(R.id.fab_add_group)

        recyclerView.applyNavigationBarPadding()

        val extraPadding = (40 * resources.displayMetrics.density).toInt()
        recyclerView.setPadding(
            recyclerView.paddingLeft,
            recyclerView.paddingTop,
            recyclerView.paddingRight,
            extraPadding
        )
        recyclerView.applyNavigationBarPadding()

        addGroupButton.setOnClickListener {
            val selected = peersAdapter.getSelectedPeersUserId()
            if (selected.size < 2) {
                showToast(getString(R.string.select_group), requireContext())
            } else {
                showGroupCreationDialog(selected)
            }
        }

        val peerRepository = PeerRepository(DatabaseProvider.provideDatabase(requireContext()).peerDao())
        val factory = PeerViewModelFactory(requireActivity().application, peerRepository)
        viewModel = ViewModelProvider(this, factory)[PeerViewModel::class.java]

        clubbyRow = view.findViewById(R.id.clubbyRow)
        noteToSelfRow = view.findViewById(R.id.noteToSelfRow)

        val appContext = requireContext().applicationContext
        supportShown = Support.isVisible(appContext)
        lifecycleScope.launch {
            viewModel.peers
                .collectLatest { pagingData: PagingData<Peer> ->
                    // Clubby and Note-to-myself live in the pinned rows above the list, not in it.
                    // The MTC team is a normal row, hidden while its option is off.
                    peersAdapter.submitData(pagingData.filter {
                        !AiAssistant.isAssistant(it.userId) && !NoteToSelf.isNoteToSelf(it.userId)
                                && (!Support.isSupport(it.userId) || Support.isVisible(appContext))
                    })
                }
        }

        emptyState = view.findViewById(R.id.emptyState)
        emptyState.applyNavigationBarPadding()

        view.findViewById<View>(R.id.emptyAddFriend).setOnClickListener { openInvite() }

        // Not built yet: the group invite sent through other apps, and clubs.
        view.findViewById<View>(R.id.emptyCreateGroup).setOnClickListener {
            showToast(getString(R.string.coming_soon), requireContext())
        }
        view.findViewById<View>(R.id.emptyCreateClub).setOnClickListener {
            showToast(getString(R.string.coming_soon), requireContext())
        }

        view.findViewById<View>(R.id.emptySupport).apply {
            // The support phone itself: there is no team to add.
            if (Support.isMe()) visibility = View.GONE
            setOnClickListener { openSupportChat() }
        }

        lifecycleScope.launch {
            peersAdapter.loadStateFlow.collectLatest { loadStates ->
                // The pinned pseudo peers are filtered out of the adapter, so an empty adapter
                // means no real contacts, exactly when the empty state should show.
                val isEmpty = loadStates.refresh is LoadState.NotLoading && peersAdapter.itemCount == 0
                showEmptyState(isEmpty)

                // Peer table changes (a new message bumps lastMessageAt) land here too: keep the
                // pinned rows' previews in sync.
                refreshPinnedRows()
            }
        }

        addContactButtonContainer.scaleX = 1f
        addContactButtonContainer.scaleY = 1f

        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                super.onScrolled(recyclerView, dx, dy)

                if (dy > 0 && !isTransparent) {
                    makeNavigationBarTransparent()
                    isTransparent = true
                }
                else if (dy < 0 && isTransparent) {
                    revertNavigationBarTransparency()
                    isTransparent = false
                }
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                super.onScrollStateChanged(recyclerView, newState)

                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    revertNavigationBarTransparency()
                    isTransparent = false
                }
            }
        })
    }

    private fun createNewGroup(selectedIds: List<String>, groupName: String) {
        val totalMembers = selectedIds.size + 1 // including self (admin)
        if (totalMembers > 63) {
            showToast(getString(R.string.group_member_limit_exceeded, 63), requireContext())
            peersAdapter.removeSelection()
            notifySelectionChanged()
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            val gId = "group${guid()}"
            val db = com.google.firebase.ktx.Firebase.firestore
            val currentUserId = MySelf.userId() ?: return@launch
            val membersMap = selectedIds.associateWith { "member" }.toMutableMap()

            membersMap[currentUserId] = "admin"

            val groupData = hashMapOf(
                "groupId" to gId,
                "createdBy" to currentUserId,
                "createdAt" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
                "members" to membersMap,
                "name" to groupName
            )

            try {
                db.collection("groups")
                    .document(gId)
                    .set(groupData)
                    .await()

                debugLine("createNewGroup", "Success: Structured Group $gId created.")

                if (saveNewGroupAsPeer(gId, groupName)) {
                    sendNewGroupToMembers(gId, groupName, selectedIds)
                }

            } catch (e: Exception) {
                debugLine("createNewGroup", "Error creating group: ${e.message}")
                e.printStackTrace()
            }

            withContext(Dispatchers.Main) {
                peersAdapter.removeSelection()
                notifySelectionChanged()

                val intent = Intent(requireContext(), GroupMembersActivity::class.java).apply {
                    putExtra("userId", gId)
                    putExtra("name", groupName)
                }
                startActivity(intent)
            }
        }
    }

    private fun sendNewGroupToMembers(gId: String, groupName: String, selectedIds: List<String>) {
        selectedIds.forEach { userId ->
            notifyRemotePeer(userId, gId, Notify.GROUP, groupName)
        }
    }

    private fun openInvite() {
        val name = MySelf.name()?.trim() ?: ""
        val userId = MySelf.userId() ?: ""
        val bio = MySelf.bio()?.trim() ?: ""

        if (listOf(name, userId).any { it.isEmpty() }) {
            showToast("No profile to share", requireContext())
            return
        }

        val fingerprint = com.bolimot.mindtheclub.crypto.KeyManager.getMyPublicKeyFingerprint() ?: ""
        val payload = "mtc;$name;$userId;$bio;$fingerprint"
        startActivity(Intent(requireContext(), InviteActivity::class.java).putExtra("payload", payload))
    }

    /**
     * The empty state takes the place of the group button, which needs contacts to select. It
     * animates only when it appears, not on every load state the adapter emits.
     */
    private fun showEmptyState(show: Boolean) {
        addContactButtonContainer.visibility = if (show) View.GONE else View.VISIBLE
        val target = if (show) View.VISIBLE else View.GONE
        if (emptyState.visibility == target) return
        emptyState.visibility = target
        if (show) animateEmptyStateIn()
    }

    /** Staggered rise of the empty state, skipped when the user turned animations off. */
    private fun animateEmptyStateIn() {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val root = view ?: return
        val rise = 24 * resources.displayMetrics.density
        // Material 3 "emphasized decelerate" easing, for elements entering the screen.
        val emphasizedDecelerate = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
        listOf(
            R.id.emptyStateTitle, R.id.emptyStateBody, R.id.emptyAddFriend,
            R.id.emptyCreateGroup, R.id.emptyCreateClub, R.id.emptySupport
        ).forEachIndexed { index, id ->
            root.findViewById<View>(id).apply {
                alpha = 0f
                translationY = rise
                animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(index * 50L)
                    .setDuration(400L)
                    .setInterpolator(emphasizedDecelerate)
                    .start()
            }
        }
    }

    /**
     * Same paths as the Options switch: the first time, the disclosure and the contact request;
     * already known but hidden, show it again and re-send the request in case the support phone
     * lost us. Connected: open the chat.
     */
    private fun openSupportChat() {
        val activity = requireActivity()
        viewLifecycleOwner.lifecycleScope.launch {
            val peer = Support.getPeer(activity)
            if (peer == null) {
                Support.confirmAndConnect(activity) { added ->
                    if (added && isAdded) {
                        showToast(getString(R.string.support_connecting), activity)
                        showSupportInList()
                    }
                }
                return@launch
            }

            Support.setVisible(activity, true)
            Support.resendContactRequest(activity)
            showSupportInList()

            if (peer.status == Contact.ACTIVE) {
                startActivity(Intent(activity, ChatScreen::class.java).apply {
                    putExtra("userId", peer.userId)
                    putExtra("name", peer.name)
                    putExtra("bio", peer.bio)
                    putExtra("picture", peer.picture)
                })
            } else {
                showToast(getString(R.string.support_connecting), activity)
            }
        }
    }

    /** The list reads the MTC team option only when paging data is emitted, and no onResume
     *  follows a dialog: reload so the team row appears now. */
    private fun showSupportInList() {
        supportShown = true
        viewModel.reloadPeers()
    }

    private fun revertNavigationBarTransparency() {
        (activity as? BaseActivity)?.setNavigationBarColor(R.color.mtc_opaque)
    }

    private fun makeNavigationBarTransparent() {
        (activity as? BaseActivity)?.setNavigationBarColor(R.color.white_transparent)
    }

    private fun showGroupCreationDialog(selectedIds: List<String>) {
        val dialogView = LayoutInflater.from(requireContext())
            .inflate(R.layout.dialog_create_group, null)

        val editText = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.groupNameEditText)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
            .setTitle("New Group")
            .setView(dialogView)
            .setPositiveButton("Create", null)
            .setNegativeButton("Cancel") { dialog, _ ->
                peersAdapter.removeSelection()
                notifySelectionChanged()
                dialog.dismiss()
            }
            .setOnCancelListener {
                peersAdapter.removeSelection()
                notifySelectionChanged()
            }
            .create()

        dialog.show()

        val createButton = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
        createButton.setTextColor(android.graphics.Color.RED)

        createButton.setOnClickListener {
            val groupName = editText.text.toString().trim()
            if (groupName.isNotEmpty()) {
                createNewGroup(selectedIds, groupName)
                dialog.dismiss()
            } else {
                dialogView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.groupNameInputLayout)
                    .error = "Name cannot be empty"
            }
        }
    }
}
