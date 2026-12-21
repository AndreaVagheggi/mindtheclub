package com.bolimot.mindtheclub.fragments

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.adapters.ClubItem
import com.bolimot.mindtheclub.adapters.ClubsAdapter
import com.bolimot.mindtheclub.adapters.DiscoverClub
import com.bolimot.mindtheclub.chat.SelectPeersForForward
import com.bolimot.mindtheclub.dialogs.ClubInviteDialog
import com.bolimot.mindtheclub.functions.ClubInvite
import com.google.android.material.button.MaterialButtonToggleGroup
import com.bolimot.mindtheclub.database.club.ClubRepository
import com.bolimot.mindtheclub.database.database.DatabaseProvider
import com.bolimot.mindtheclub.functions.applyNavigationBarPadding
import com.bolimot.mindtheclub.functions.buildClubLink
import com.bolimot.mindtheclub.dialogs.DeleteClubDialog
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.generateQRCode
import com.bolimot.mindtheclub.functions.saveBitmap
import com.bolimot.mindtheclub.functions.sendClubCard
import com.bolimot.mindtheclub.functions.shareClubInvite
import com.bolimot.mindtheclub.start.App
import com.bolimot.mindtheclub.viewModel.ClubViewModel
import com.bolimot.mindtheclub.viewModel.ClubViewModelFactory
import com.bolimot.mindtheclub.views.AddClub
import com.bolimot.mindtheclub.views.ClubMembersActivity
import com.bolimot.mindtheclub.views.EditClub
import com.bolimot.mindtheclub.views.ScanClubQRCode
import com.bolimot.mindtheclub.views.ShowQRCode
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Clubs tab: the clubs this phone created or joined. The list of ids is local (Room), the
 * name, description and picture are read live from Firestore.
 *
 * One listener per club document: the Firestore rules allow reading a club by id, never a query
 * on the collection, so the old whereIn listener would be refused.
 */
class ClubsFragment : Fragment(), ClubsAdapter.OnItemClickListener {
    private val tag = "ClubsFragment"

    private lateinit var viewModel: ClubViewModel
    private lateinit var clubsAdapter: ClubsAdapter
    private lateinit var fabMain: View
    private lateinit var fabOptionCreate: ExtendedFloatingActionButton
    private lateinit var fabOptionScan: ExtendedFloatingActionButton
    private var fabMenuOpen = false

    private val db = FirebaseFirestore.getInstance()
    private val listeners = mutableMapOf<String, ListenerRegistration>()
    private val remoteItems = mutableMapOf<String, ClubItem>()
    private var localIds: List<String> = emptyList()
    private val verifying = mutableSetOf<String>()

    /** Clubs created on this phone, from Room. */
    private var ownedIds: Set<String> = emptySet()

    /** Member counts read so far, and the clubs being counted right now. */
    private val memberCounts = mutableMapOf<String, Int>()
    private val counting = mutableSetOf<String>()

    /** The Discover segment (ClubDiscover); null until the view exists. */
    private var discover: ClubDiscover? = null

    /** "What a club is", shown in My clubs while it has no club; null until the view exists. */
    private var emptyView: View? = null
    private var discovering = false
    /** False until Room has answered: an unread list is not an empty one. */
    private var clubsRead = false

    /** The card opens the club page: name, description and picture, editable by the owner. */
    override fun onItemClick(clubItem: ClubItem) {
        closeFabMenu()
        val intent = Intent(requireContext(), EditClub::class.java).apply {
            putExtra("clubId", clubItem.clubId)
        }
        startActivity(intent)
    }

    override fun onMembersClick(clubItem: ClubItem) {
        closeFabMenu()
        val intent = Intent(requireContext(), ClubMembersActivity::class.java).apply {
            putExtra("clubId", clubItem.clubId)
            putExtra("clubName", clubItem.name)
        }
        startActivity(intent)
    }

    override fun onShareClick(clubItem: ClubItem) {
        closeFabMenu()
        shareClubInvite(requireContext(), clubItem.clubId, clubItem.name)
    }

    /**
     * The club link as a QR code, for showing face to face: a phone camera opens the app or the
     * Play Store, and the MindTheClub scanners join straight away (parseScannedInvite).
     */
    private fun showClubQrCode(clubItem: ClubItem) {
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val link = buildClubLink(clubItem.clubId, clubItem.name)
            val qrCode = withContext(Dispatchers.Default) {
                saveBitmap(generateQRCode(link, context), "clubQRCode.jpg", 100)
            } ?: return@launch
            startActivity(Intent(requireContext(), ShowQRCode::class.java).apply {
                putExtra("qrCode", qrCode.toString())
                putExtra("title", clubItem.name)
            })
        }
    }

    /** The club waiting for the contact picker's answer, see [shareWithContactsResult]. */
    private var clubToShare: ClubItem? = null

    /** The contacts picked for "Share with a contact": each gets the club card (sendClubCard). */
    private val shareWithContactsResult =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val club = clubToShare
            clubToShare = null
            if (result.resultCode != Activity.RESULT_OK || club == null) return@registerForActivityResult
            val selected = result.data?.getStringArrayListExtra("selectedPeers")
            if (selected.isNullOrEmpty()) return@registerForActivityResult
            // The application's scope: the sends must finish even if this tab goes away.
            (requireActivity().application as App).applicationScope.launch {
                sendClubCard(selected, club.clubId, club.name, club.description, club.picture)
            }
        }

    /** The same contact picker as sharing a contact: contacts only, no groups, AI or notes. */
    private fun shareClubWithContacts(clubItem: ClubItem) {
        clubToShare = clubItem
        shareWithContactsResult.launch(Intent(requireContext(), SelectPeersForForward::class.java).apply {
            putExtra("contactShareMode", true)
        })
    }

    /** The rarer actions: the QR code and sharing with a contact for everyone, edit and delete for the owner, leave for a member. */
    override fun onMoreClick(clubItem: ClubItem, anchor: View) {
        closeFabMenu()
        val popup = PopupMenu(requireContext(), anchor)
        popup.menu.add(0, MENU_SHOW_QR, 0, R.string.show_qr_code)
        popup.menu.add(0, MENU_SHARE_CONTACT, 1, R.string.club_share_with_contact)
        if (clubItem.owner) {
            popup.menu.add(0, MENU_EDIT, 2, R.string.edit_club)
            popup.menu.add(0, MENU_DELETE, 3, R.string.delete_club)
        } else {
            popup.menu.add(0, MENU_LEAVE, 2, R.string.leave_club)
        }
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_SHOW_QR -> showClubQrCode(clubItem)
                MENU_SHARE_CONTACT -> shareClubWithContacts(clubItem)
                MENU_EDIT -> onItemClick(clubItem)
                MENU_DELETE, MENU_LEAVE ->
                    DeleteClubDialog.newInstance(clubItem.clubId, clubItem.name, clubItem.owner, clubItem.picture)
                        .show(parentFragmentManager, "DeleteClubDialog")
            }
            true
        }
        popup.show()
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.clubs_fragment, container, false)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val fabContainer = view.findViewById<View>(R.id.fab_container)
        fabMain = view.findViewById(R.id.fab_main)
        fabOptionCreate = view.findViewById(R.id.fab_option_create)
        fabOptionScan = view.findViewById(R.id.fab_option_scan)

        fabMain.setOnClickListener { if (fabMenuOpen) closeFabMenu() else openFabMenu() }

        fabOptionCreate.setOnClickListener {
            closeFabMenu()
            startActivity(Intent(requireContext(), AddClub::class.java))
        }

        fabOptionScan.setOnClickListener {
            closeFabMenu()
            startActivity(Intent(requireContext(), ScanClubQRCode::class.java))
        }

        clubsAdapter = ClubsAdapter(this)

        val recyclerView = view.findViewById<RecyclerView>(R.id.clubList).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = clubsAdapter
        }

        // A line under the switch while cards are scrolled beneath it.
        val listDivider = view.findViewById<View>(R.id.clubListDivider)
        fun updateListDivider() {
            val show = !discovering && recyclerView.canScrollVertically(-1)
            listDivider.visibility = if (show) View.VISIBLE else View.INVISIBLE
        }
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = updateListDivider()
        })

        val emptyText = view.findViewById<View>(R.id.clubsEmpty)
        emptyView = emptyText

        listOf(recyclerView, emptyText).forEach { page ->
            page.setOnTouchListener { _, event ->
                if (fabMenuOpen && event.action == MotionEvent.ACTION_DOWN) closeFabMenu()
                false
            }
            page.applyNavigationBarPadding()
        }

        // The screen is edge to edge: keep the button above the navigation bar.
        val fabBaseMargin = (fabContainer.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin
        ViewCompat.setOnApplyWindowInsetsListener(fabContainer) { v, insets ->
            val navBar = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            v.updateLayoutParams<ViewGroup.MarginLayoutParams> { bottomMargin = fabBaseMargin + navBar.bottom }
            insets
        }
        // A page of AppTab's ViewPager2 is attached after the window handed out its insets: ask
        // again on attach, when the request can reach the window.
        ViewCompat.requestApplyInsets(view)
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = ViewCompat.requestApplyInsets(v)
            override fun onViewDetachedFromWindow(v: View) {}
        })

        val clubRepository = ClubRepository(DatabaseProvider.provideDatabase(requireContext()).clubDao())
        val factory = ClubViewModelFactory(requireActivity().application, clubRepository)
        viewModel = ViewModelProvider(this, factory)[ClubViewModel::class.java]

        discover = ClubDiscover(view, viewLifecycleOwner.lifecycleScope) { club -> openDiscovered(club) }

        // My clubs | Discover: the same tab, two lists. The add button belongs to My clubs.
        val modeToggle = view.findViewById<MaterialButtonToggleGroup>(R.id.clubsModeToggle)
        val discoverContainer = view.findViewById<View>(R.id.discoverContainer)
        modeToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            discovering = checkedId == R.id.clubsModeDiscover
            closeFabMenu()
            recyclerView.visibility = if (discovering) View.GONE else View.VISIBLE
            fabContainer.visibility = if (discovering) View.GONE else View.VISIBLE
            discoverContainer.visibility = if (discovering) View.VISIBLE else View.GONE
            updateListDivider()
            updateEmptyView()
            if (discovering) discover?.show()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.localClubs.collectLatest { clubs ->
                ownedIds = clubs.filter { it.owner }.map { it.clubId }.toSet()
                syncListeners(clubs.map { it.clubId })
                discover?.setJoined(clubs.map { it.clubId }.toSet())
            }
        }
    }

    /**
     * A club tapped in Discover: one already on this phone opens like its card in My clubs; any
     * other gets the same "Join this club?" dialog as a club link, with "Report club" in it.
     */
    private fun openDiscovered(club: DiscoverClub) {
        if (club.joined) {
            onItemClick(ClubItem(club.clubId, club.name, club.description, club.picture))
            return
        }
        val activity = activity ?: return
        ClubInviteDialog.show(activity, ClubInvite(club.clubId, club.name, fromInstall = false))
    }

    override fun onDestroyView() {
        super.onDestroyView()
        listeners.values.forEach { it.remove() }
        listeners.clear()
        remoteItems.clear()
        counting.clear()
        discover = null
        emptyView = null
        // The next view starts on My clubs, its list unread.
        discovering = false
        clubsRead = false
    }

    override fun onResume() {
        super.onResume()
        // Members join and leave without touching the club document: count again whenever the
        // page comes back into view. One read per club.
        remoteItems.keys.toList().forEach { refreshMemberCount(it) }
    }

    override fun onPause() {
        super.onPause()
        closeFabMenu()
    }

    private fun refreshMemberCount(clubId: String) {
        if (view == null || !counting.add(clubId)) return
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val count = viewModel.countMembers(clubId) ?: return@launch
                if (memberCounts[clubId] != count) {
                    memberCounts[clubId] = count
                    publish()
                }
            } finally {
                counting.remove(clubId)
            }
        }
    }

    private fun updateEmptyView() {
        val show = clubsRead && !discovering && localIds.isEmpty()
        emptyView?.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun syncListeners(ids: List<String>) {
        localIds = ids
        clubsRead = true
        updateEmptyView()

        (listeners.keys - ids.toSet()).forEach { id ->
            listeners.remove(id)?.remove()
            remoteItems.remove(id)
            memberCounts.remove(id)
        }

        ids.filter { it !in listeners }.forEach { id ->
            listeners[id] = db.collection("clubs").document(id).addSnapshotListener { doc, error ->
                if (error != null) {
                    debugLine(tag, "Listen failed for club $id: ${error.message}")
                    return@addSnapshotListener
                }
                if (doc == null) return@addSnapshotListener

                if (doc.exists()) {
                    val firstRead = id !in remoteItems
                    remoteItems[id] = ClubItem(
                        clubId = id,
                        name = doc.getString("name") ?: "",
                        description = doc.getString("description") ?: "",
                        picture = doc.getString("picture")
                    )
                    // Counted once the club exists, so a club still being created is not 0.
                    if (firstRead) refreshMemberCount(id)
                } else {
                    remoteItems.remove(id)
                    // Only the server can say a club is gone; the cache may just not have it yet.
                    if (!doc.metadata.isFromCache) verifyClubStatus(id)
                }
                publish()
            }
        }

        publish()
    }

    /** Local order and ownership, remote content and count; a club not read yet shows as loading. */
    private fun publish() {
        val list = localIds.map { id ->
            remoteItems[id]?.copy(owner = id in ownedIds, memberCount = memberCounts[id])
                ?: ClubItem(id, "", "", null, isLoading = true)
        }
        clubsAdapter.submitList(list)
    }

    /**
     * The server says this club does not exist. The owner's own club is still being created
     * (addNewClub rolls the local row back if that fails); any other club was deleted by its
     * owner, so it leaves this list too.
     */
    private fun verifyClubStatus(clubId: String) {
        if (!verifying.add(clubId)) return

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (!viewModel.checkOwnership(clubId)) {
                    debugLine(tag, "Club $clubId no longer exists, removing it")
                    viewModel.deleteClubByClubId(clubId)
                }
            } finally {
                verifying.remove(clubId)
            }
        }
    }

    private companion object {
        const val MENU_EDIT = 1
        const val MENU_DELETE = 2
        const val MENU_LEAVE = 3
        const val MENU_SHOW_QR = 4
        const val MENU_SHARE_CONTACT = 5
    }

    fun isFabMenuOpen(): Boolean = fabMenuOpen

    private fun openFabMenu() {
        fabMenuOpen = true
        fabMain.animate().rotation(135f).setDuration(300).start()
        listOf(fabOptionCreate, fabOptionScan).forEach { option ->
            option.visibility = View.VISIBLE
            option.alpha = 0f
            option.translationY = 50f
            option.animate().alpha(1f).translationY(0f).setDuration(300).start()
        }
    }

    fun closeFabMenu() {
        if (!fabMenuOpen || view == null) return
        fabMenuOpen = false
        fabMain.animate().rotation(0f).setDuration(300).start()
        listOf(fabOptionCreate, fabOptionScan).forEach { option ->
            option.animate().alpha(0f).translationY(50f).setDuration(300)
                .withEndAction { option.visibility = View.GONE }.start()
        }
    }
}
