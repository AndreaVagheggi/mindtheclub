package com.bolimot.mindtheclub.fragments

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.Interpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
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
import com.bolimot.mindtheclub.functions.DisappearingSweep
import com.bolimot.mindtheclub.chat.ChatScreen
import com.bolimot.mindtheclub.database.database.DatabaseProvider
import com.bolimot.mindtheclub.database.peer.Peer
import com.bolimot.mindtheclub.database.peer.PeerRepository
import com.bolimot.mindtheclub.dialogs.BlockPeerDialog
import com.bolimot.mindtheclub.functions.NoteToSelf
import com.bolimot.mindtheclub.functions.applyNavigationBarPadding
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getMessageRepository
import com.bolimot.mindtheclub.functions.showToast
import com.bolimot.mindtheclub.notifications.MessageReceivedNotification
import com.bolimot.mindtheclub.start.BaseActivity
import com.bolimot.mindtheclub.tools.Contact
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.NO_PICTURE
import com.bolimot.mindtheclub.viewModel.PeerViewModel
import com.bolimot.mindtheclub.viewModel.PeerViewModelFactory
import com.bolimot.mindtheclub.views.PeerView
import com.bumptech.glide.Glide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import androidx.paging.LoadState
import com.bolimot.mindtheclub.views.InviteActivity
import com.bolimot.mindtheclub.views.CreateGroupActivity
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
    private var welcomeShown = true
    private val driftAnimators = mutableListOf<Animator>()
    private var pendingEntrance: ViewTreeObserver.OnWindowFocusChangeListener? = null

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
        updateDrift()

        syncGroupPictures()

        // Disappearing messages: a chat preview must not show a message past its deadline. The
        // rows are redrawn only when something actually expired.
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            if (DisappearingSweep.sweep(appContext) > 0 && isAdded) {
                peersAdapter.notifyDataSetChanged()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        stopDrift()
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

            setWelcomeVisible(clubbyPeer == null && notePeer == null)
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
        view?.let { cancelPendingEntrance(it) }
        stopDrift()
        fabMorphAnimator?.cancel()
        fabMorphAnimator = null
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
        setUpFabMenu(view)

        recyclerView.applyNavigationBarPadding()

        val extraPadding = (40 * resources.displayMetrics.density).toInt()
        recyclerView.setPadding(
            recyclerView.paddingLeft,
            recyclerView.paddingTop,
            recyclerView.paddingRight,
            extraPadding
        )
        recyclerView.applyNavigationBarPadding()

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

        view.findViewById<View>(R.id.emptyCreateGroup).setOnClickListener { openCreateGroup() }
        // AppTab moves to the Clubs tab by itself once the new club is saved.
        view.findViewById<View>(R.id.emptyCreateClub).setOnClickListener {
            startActivity(android.content.Intent(requireContext(), com.bolimot.mindtheclub.views.AddClub::class.java))
        }

        view.findViewById<View>(R.id.emptySupport).apply {
            // The support phone itself: there is no team to add.
            if (Support.isMe()) visibility = View.GONE
            setOnClickListener { openSupportChat() }
        }

        lifecycleScope.launch {
            peersAdapter.loadStateFlow.collectLatest { loadStates ->
                // The pinned pseudo peers are filtered out of the adapter, so an empty adapter
                // means no real contacts. Shown only once the source has really answered: the
                // adapter's very first state is NotLoading with zero items, before the database
                // was read, and a reload after any peer change passes through Loading. Deciding
                // there would flash the empty state at every start and replay its entrance.
                when {
                    peersAdapter.itemCount > 0 -> showEmptyState(false)
                    loadStates.refresh is LoadState.NotLoading &&
                            loadStates.append.endOfPaginationReached -> showEmptyState(true)
                }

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

        // A page of AppTab's ViewPager2 is attached after the window handed out its insets:
        // ask again, or the navigation bar padding above is never applied.
        androidx.core.view.ViewCompat.requestApplyInsets(view)
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = androidx.core.view.ViewCompat.requestApplyInsets(v)
            override fun onViewDetachedFromWindow(v: View) {}
        })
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

    private fun dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    /**
     * The empty state takes the place of the FAB menu, whose actions it lists itself. It
     * animates only when it appears, not on every load state the adapter emits.
     */
    private fun showEmptyState(show: Boolean) {
        (activity as? com.bolimot.mindtheclub.views.AppTab)?.onNoContacts(show)
        if (show) closeFabMenu(animate = false)
        addContactButtonContainer.visibility = if (show) View.GONE else View.VISIBLE
        val target = if (show) View.VISIBLE else View.GONE
        if (emptyState.visibility == target) return
        emptyState.visibility = target
        if (show) playEntrance()
        updateDrift()
    }

    /**
     * The welcome header greets a user who has not done anything yet. Once Clubby or Note to
     * myself is pinned the user is already in, and the header would only push the actions down.
     */
    private fun setWelcomeVisible(show: Boolean) {
        val root = view ?: return
        welcomeShown = show
        root.findViewById<View>(R.id.welcomeHeader).visibility = if (show) View.VISIBLE else View.GONE
        val actions = root.findViewById<View>(R.id.emptyActions)
        val params = actions.layoutParams as ViewGroup.MarginLayoutParams
        // Overlapping the header's curve, or simply below the pinned rows.
        val top = dpToPx(if (show) -48 else 24)
        if (params.topMargin != top) {
            params.topMargin = top
            actions.layoutParams = params
        }
        updateDrift()
    }

    private val entranceIds = listOf(
        R.id.welcomeHeader, R.id.emptyStateTitle, R.id.emptyStateBody, R.id.emptyAddFriend,
        R.id.emptyCreateGroup, R.id.emptyCreateClub, R.id.emptySupport
    )
    private val entranceIconIds =
        listOf(R.id.emptyCreateGroupIcon, R.id.emptyCreateClubIcon, R.id.emptySupportIcon)

    /**
     * Entrance of the empty state. It waits for the window to have focus, i.e. for the screen to
     * be really on display: started earlier, it would play behind the activity transition (the
     * first test showed nothing). Skipped when the user turned animations off.
     */
    private fun playEntrance() {
        val root = view ?: return
        cancelPendingEntrance(root)
        val parts = entranceIds.map { root.findViewById<View>(it) }
        val icons = entranceIconIds.map { root.findViewById<View>(it) }

        if (!ValueAnimator.areAnimatorsEnabled()) {
            (parts + icons).forEach {
                it.animate().cancel()
                it.alpha = 1f
                it.translationY = 0f
                it.scaleX = 1f
                it.scaleY = 1f
            }
            return
        }

        // Hidden until the entrance runs, so nothing shows in its final place first.
        parts.forEach {
            it.animate().cancel()
            it.alpha = 0f
        }
        if (root.hasWindowFocus()) {
            runEntrance(root)
            return
        }
        val listener = object : ViewTreeObserver.OnWindowFocusChangeListener {
            override fun onWindowFocusChanged(hasFocus: Boolean) {
                if (!hasFocus) return
                cancelPendingEntrance(root)
                runEntrance(root)
            }
        }
        pendingEntrance = listener
        root.viewTreeObserver.addOnWindowFocusChangeListener(listener)
    }

    private fun cancelPendingEntrance(root: View) {
        pendingEntrance?.let { root.viewTreeObserver.removeOnWindowFocusChangeListener(it) }
        pendingEntrance = null
    }

    /** Header fades in, texts rise, the card and the rows spring up one after another, and the
     *  icon tiles pop. About one second in all. */
    private fun runEntrance(root: View) {
        // Material 3 "emphasized decelerate" easing, for elements entering the screen.
        val enter = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
        val spring = OvershootInterpolator(1.4f)
        val pop = OvershootInterpolator(2.5f)

        fun rise(id: Int, delay: Long, distanceDp: Int, interpolator: Interpolator) {
            root.findViewById<View>(id).apply {
                alpha = 0f
                translationY = dpToPx(distanceDp).toFloat()
                animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(delay)
                    .setDuration(550L)
                    .setInterpolator(interpolator)
                    .start()
            }
        }

        root.findViewById<View>(R.id.welcomeHeader).apply {
            alpha = 0f
            animate().alpha(1f).setStartDelay(0L).setDuration(300L).setInterpolator(enter).start()
        }
        rise(R.id.emptyStateTitle, 80L, 24, enter)
        rise(R.id.emptyStateBody, 140L, 24, enter)
        rise(R.id.emptyAddFriend, 220L, 48, spring)
        listOf(R.id.emptyCreateGroup, R.id.emptyCreateClub, R.id.emptySupport)
            .forEachIndexed { index, id -> rise(id, 300L + 70L * index, 48, spring) }
        entranceIconIds.forEachIndexed { index, id ->
            root.findViewById<View>(id).apply {
                scaleX = 0.4f
                scaleY = 0.4f
                animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay(420L + 70L * index)
                    .setDuration(450L)
                    .setInterpolator(pop)
                    .start()
            }
        }
    }

    /** Slow float of the header shapes, only while the header is on screen and this fragment
     *  is resumed, so it costs nothing anywhere else. */
    private fun updateDrift() {
        val root = view ?: return
        val run = isResumed && emptyState.visibility == View.VISIBLE && welcomeShown &&
                ValueAnimator.areAnimatorsEnabled()
        if (!run) {
            stopDrift()
            return
        }
        if (driftAnimators.isNotEmpty()) return
        listOf(
            Triple(R.id.welcomeDecoSquare, 7000L, 10),
            Triple(R.id.welcomeDecoCircle, 9000L, -12),
            Triple(R.id.welcomeDecoPill, 8000L, 8)
        ).forEach { (id, period, distanceDp) ->
            driftAnimators += ObjectAnimator.ofFloat(
                root.findViewById<View>(id), View.TRANSLATION_Y, 0f, dpToPx(distanceDp).toFloat()
            ).apply {
                duration = period
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
        }
    }

    private fun stopDrift() {
        driftAnimators.forEach { it.cancel() }
        driftAnimators.clear()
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

    // ---------------------------------------------------------------- FAB menu

    private var fabMenuOpen = false

    /** 0 = closed FAB ("add people" icon, rounded square), 1 = close button (cross, circle). */
    private var fabMorph = 0f
    private var fabMorphAnimator: ValueAnimator? = null
    private var fabBackground: GradientDrawable? = null

    // Material 3 motion: emphasized, emphasized decelerate (enter), emphasized accelerate (exit).
    private val fabEmphasized = PathInterpolator(0.2f, 0f, 0f, 1f)
    private val fabEnter = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    private val fabExit = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)

    /**
     * The FAB opens two actions above it, Invite a friend and Create a group (Material 3 "FAB
     * menu"): no dimming, the FAB turns into the menu's close button and the actions grow out
     * of its top trailing corner. Contacts selected in the list when the menu opens start out
     * selected on the New group screen.
     */
    private fun setUpFabMenu(root: View) {
        fabMorphAnimator?.cancel()
        fabMorphAnimator = null
        // The background is shared with other screens' FABs: mutate it before changing its corners.
        fabBackground = root.findViewById<View>(R.id.fab_container).background?.mutate() as? GradientDrawable
        fabMorph = 0f
        fabMenuOpen = false

        root.findViewById<View>(R.id.fab_main).setOnClickListener {
            if (fabMenuOpen) closeFabMenu() else openFabMenu()
        }
        root.findViewById<View>(R.id.fab_scrim).setOnClickListener { closeFabMenu() }
        root.findViewById<View>(R.id.fab_invite_friend).setOnClickListener {
            closeFabMenu(animate = false)
            openInvite()
        }
        root.findViewById<View>(R.id.fab_create_group).setOnClickListener {
            closeFabMenu(animate = false)
            openCreateGroup()
        }

        // Each action scales from its corner nearest the FAB: bottom end (left end in RTL).
        val menu = root.findViewById<ViewGroup>(R.id.fab_menu)
        for (i in 0 until menu.childCount) {
            menu.getChildAt(i).addOnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
                v.pivotX = if (v.layoutDirection == View.LAYOUT_DIRECTION_RTL) 0f else (right - left).toFloat()
                v.pivotY = (bottom - top).toFloat()
            }
        }
    }

    fun isFabMenuOpen(): Boolean = fabMenuOpen

    private fun openFabMenu() {
        val root = view ?: return
        fabMenuOpen = true
        val menu = root.findViewById<ViewGroup>(R.id.fab_menu)
        root.findViewById<View>(R.id.fab_main).contentDescription = getString(R.string.fab_menu_close)
        root.findViewById<View>(R.id.fab_scrim).visibility = View.VISIBLE
        menu.visibility = View.VISIBLE

        if (!ValueAnimator.areAnimatorsEnabled()) {
            setFabMorph(root, 1f)
            return
        }
        animateFabMorph(root, 1f, 300L, fabEmphasized)

        // The action nearest the FAB (the last child) comes out first.
        val count = menu.childCount
        for (i in 0 until count) {
            val item = menu.getChildAt(i)
            item.animate().cancel()
            item.alpha = 0f
            item.scaleX = 0.6f
            item.scaleY = 0.6f
            item.translationY = dpToPx(24).toFloat()
            item.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setStartDelay(((count - 1 - i) * 40).toLong())
                .setDuration(300)
                .setInterpolator(fabEnter)
                .start()
        }
    }

    fun closeFabMenu(animate: Boolean = true) {
        val root = view ?: return
        if (!fabMenuOpen) return
        fabMenuOpen = false
        val menu = root.findViewById<ViewGroup>(R.id.fab_menu)
        root.findViewById<View>(R.id.fab_main).contentDescription = getString(R.string.fab_menu_open)
        root.findViewById<View>(R.id.fab_scrim).visibility = View.GONE

        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            fabMorphAnimator?.cancel()
            setFabMorph(root, 0f)
            menu.visibility = View.GONE
            for (i in 0 until menu.childCount) resetFabMenuItem(menu.getChildAt(i))
            return
        }
        animateFabMorph(root, 0f, 250L, fabEmphasized)

        // Back into the FAB, all together; the menu goes away when the first one is done.
        for (i in 0 until menu.childCount) {
            val item = menu.getChildAt(i)
            item.animate().cancel()
            val animator = item.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f)
                .translationY(dpToPx(12).toFloat())
                .setStartDelay(0)
                .setDuration(150)
                .setInterpolator(fabExit)
            if (i == 0) animator.withEndAction {
                menu.visibility = View.GONE
                for (j in 0 until menu.childCount) resetFabMenuItem(menu.getChildAt(j))
            }
            animator.start()
        }
    }

    private fun resetFabMenuItem(item: View) {
        item.animate().cancel()
        item.alpha = 1f
        item.scaleX = 1f
        item.scaleY = 1f
        item.translationY = 0f
    }

    private fun animateFabMorph(root: View, target: Float, duration: Long, interpolator: Interpolator) {
        fabMorphAnimator?.cancel()
        fabMorphAnimator = ValueAnimator.ofFloat(fabMorph, target).apply {
            this.duration = duration
            this.interpolator = interpolator
            addUpdateListener { setFabMorph(root, it.animatedValue as Float) }
            start()
        }
    }

    /**
     * The closed icon turns while it fades out, the cross turns in from the other side, and the
     * square corners (16dp) round into a circle (28dp on the 56dp FAB).
     */
    private fun setFabMorph(root: View, progress: Float) {
        fabMorph = progress
        root.findViewById<View>(R.id.fab_icon_add).apply {
            alpha = 1f - progress
            rotation = 90f * progress
        }
        root.findViewById<View>(R.id.fab_icon_close).apply {
            alpha = progress
            rotation = -90f * (1f - progress)
        }
        fabBackground?.let { bg ->
            val density = root.resources.displayMetrics.density
            bg.cornerRadius = (16f + 12f * progress) * density
            root.findViewById<View>(R.id.fab_container).invalidateOutline()
        }
    }

    private fun openCreateGroup() {
        val selected = if (::peersAdapter.isInitialized) peersAdapter.getSelectedPeersUserId() else emptyList()
        clearSelection()
        startActivity(Intent(requireContext(), CreateGroupActivity::class.java).apply {
            putStringArrayListExtra(CreateGroupActivity.EXTRA_PRESELECTED, ArrayList(selected))
        })
    }
}
