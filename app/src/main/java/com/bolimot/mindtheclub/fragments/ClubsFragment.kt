package com.bolimot.mindtheclub.fragments

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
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
import com.bolimot.mindtheclub.database.club.ClubRepository
import com.bolimot.mindtheclub.database.database.DatabaseProvider
import com.bolimot.mindtheclub.functions.applyNavigationBarPadding
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.viewModel.ClubViewModel
import com.bolimot.mindtheclub.viewModel.ClubViewModelFactory
import com.bolimot.mindtheclub.views.AddClub
import com.bolimot.mindtheclub.views.EditClub
import com.bolimot.mindtheclub.views.ScanClubQRCode
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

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

    override fun onItemClick(clubItem: ClubItem) {
        closeFabMenu()
        val intent = Intent(requireContext(), EditClub::class.java).apply {
            putExtra("clubId", clubItem.clubId)
        }
        startActivity(intent)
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

        recyclerView.setOnTouchListener { _, event ->
            if (fabMenuOpen && event.action == MotionEvent.ACTION_DOWN) closeFabMenu()
            false
        }

        recyclerView.applyNavigationBarPadding()

        // The screen is edge to edge: keep the button above the navigation bar.
        val fabBaseMargin = (fabContainer.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin
        ViewCompat.setOnApplyWindowInsetsListener(fabContainer) { v, insets ->
            val navBar = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            v.updateLayoutParams<ViewGroup.MarginLayoutParams> { bottomMargin = fabBaseMargin + navBar.bottom }
            insets
        }
        ViewCompat.requestApplyInsets(fabContainer)

        val clubRepository = ClubRepository(DatabaseProvider.provideDatabase(requireContext()).clubDao())
        val factory = ClubViewModelFactory(requireActivity().application, clubRepository)
        viewModel = ViewModelProvider(this, factory)[ClubViewModel::class.java]

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.localClubIds.collectLatest { ids -> syncListeners(ids) }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        listeners.values.forEach { it.remove() }
        listeners.clear()
        remoteItems.clear()
    }

    override fun onPause() {
        super.onPause()
        closeFabMenu()
    }

    private fun syncListeners(ids: List<String>) {
        localIds = ids

        (listeners.keys - ids.toSet()).forEach { id ->
            listeners.remove(id)?.remove()
            remoteItems.remove(id)
        }

        ids.filter { it !in listeners }.forEach { id ->
            listeners[id] = db.collection("clubs").document(id).addSnapshotListener { doc, error ->
                if (error != null) {
                    debugLine(tag, "Listen failed for club $id: ${error.message}")
                    return@addSnapshotListener
                }
                if (doc == null) return@addSnapshotListener

                if (doc.exists()) {
                    remoteItems[id] = ClubItem(
                        clubId = id,
                        name = doc.getString("name") ?: "",
                        description = doc.getString("description") ?: "",
                        picture = doc.getString("picture")
                    )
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

    /** Local order, remote content; a club not read yet shows as loading. */
    private fun publish() {
        val list = localIds.map { id ->
            remoteItems[id] ?: ClubItem(id, "", "", null, isLoading = true)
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
