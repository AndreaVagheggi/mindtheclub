package com.bolimot.mindtheclub.fragments

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.adapters.ClubMember
import com.bolimot.mindtheclub.adapters.ClubMembersAdapter
import com.bolimot.mindtheclub.contactAcquisition.acquiringNewContact
import com.bolimot.mindtheclub.crypto.KeyManager
import com.bolimot.mindtheclub.functions.applyNavigationBarPadding
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getPeerDao
import com.bolimot.mindtheclub.functions.showToast
import com.bolimot.mindtheclub.tools.Contact
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.views.PeerView
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * The members of one club, read live from clubs/{clubId}/members. They are not contacts: the
 * user can send any of them a contact request, which the member always sees on the New contact
 * requests screen (never auto-accepted, see isClubRequest).
 */
class ClubMembersFragment : Fragment() {
    private val tag = "ClubMembersFragment"

    private lateinit var adapter: ClubMembersAdapter
    private lateinit var emptyView: TextView
    private var listener: ListenerRegistration? = null
    private var buildJob: Job? = null
    private var lastDocs: List<DocumentSnapshot> = emptyList()
    private var loaded = false
    private var pendingUserId: String? = null

    /** Requests sent from this screen, shown as done before the contact row exists. */
    private val requested = mutableSetOf<String>()

    private val clubId: String by lazy { arguments?.getString(ARG_CLUB_ID).orEmpty() }

    companion object {
        private const val ARG_CLUB_ID = "clubId"
        private const val RESULT_KEY = "clubMemberRequested"

        fun newInstance(clubId: String): ClubMembersFragment =
            ClubMembersFragment().apply {
                arguments = Bundle().apply { putString(ARG_CLUB_ID, clubId) }
            }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.club_members_fragment, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        emptyView = view.findViewById(R.id.clubMembersEmpty)
        adapter = ClubMembersAdapter(
            onAdd = { member -> addMember(member) },
            onOpen = { member -> openMember(member) }
        )

        view.findViewById<RecyclerView>(R.id.clubMemberList).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@ClubMembersFragment.adapter
            applyNavigationBarPadding()
        }

        // NewPeerDialog reports the user's yes here: that member's button goes away.
        requireActivity().supportFragmentManager.setFragmentResultListener(RESULT_KEY, viewLifecycleOwner) { _, _ ->
            pendingUserId?.let { requested.add(it) }
            pendingUserId = null
            rebuild()
        }

        if (clubId.isEmpty()) return

        listener = FirebaseFirestore.getInstance()
            .collection("clubs").document(clubId)
            .collection("members")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    debugLine(tag, "Listen failed for club $clubId: ${error.message}")
                    return@addSnapshotListener
                }
                lastDocs = snapshot?.documents.orEmpty()
                loaded = true
                rebuild()
            }
    }

    override fun onResume() {
        super.onResume()
        // A request accepted or a contact removed meanwhile changes who can be added.
        rebuild()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        listener?.remove()
        listener = null
    }

    private fun rebuild() {
        val docs = lastDocs
        val myUserId = MySelf.userId()
        val context = context ?: return
        if (view == null) return

        buildJob?.cancel()
        buildJob = viewLifecycleOwner.lifecycleScope.launch {
            val peerDao = getPeerDao(context)
            val members = docs.filter { it.id != myUserId }.map { doc ->
                ClubMember(
                    userId = doc.id,
                    name = doc.getString("name").orEmpty(),
                    bio = doc.getString("bio").orEmpty(),
                    picture = doc.getString("picture"),
                    contact = doc.id in requested || peerDao.exist(doc.id)
                )
            }.sortedBy { it.name.lowercase() }

            adapter.submitList(members)
            emptyView.visibility = if (loaded && members.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    /**
     * The detail screen of a member who is already a contact, from this phone's own contact row
     * (local picture, the name and bio the contact sent), as the group member list opens it.
     * A request still waiting opens it as the contact list does, with "Remove" for the request.
     * A request sent a moment ago whose row is not written yet opens nothing.
     */
    private fun openMember(member: ClubMember) {
        val context = context ?: return

        viewLifecycleOwner.lifecycleScope.launch {
            val peer = getPeerDao(context).getPeer(member.userId) ?: return@launch
            val pending = peer.status == Contact.NEW
            startActivity(Intent(context, PeerView::class.java).apply {
                putExtra("userId", peer.userId)
                putExtra("name", peer.name)
                putExtra("bio", if (pending) getString(R.string.pending) else peer.bio)
                putExtra("picture", peer.picture ?: "")
                if (!pending) putExtra("fromChat", true)
            })
        }
    }

    /**
     * A club member is a stranger: no QR code, no invite link, no mutual contact vouches for
     * their key. The key is taken from users/{id}, which since open item 2 step 3a nobody can
     * replace without proving they hold the old one, and from here the normal acquisition runs.
     */
    private fun addMember(member: ClubMember) {
        val context = context ?: return

        viewLifecycleOwner.lifecycleScope.launch {
            if (getPeerDao(context).exist(member.userId)) {
                showToast(getString(R.string.existing_contact), context)
                rebuild()
                return@launch
            }

            val publicKey = try {
                FirebaseFirestore.getInstance()
                    .collection("users").document(member.userId)
                    .get().await()
                    .getString("publicKey")
            } catch (e: Exception) {
                debugLine(tag, "Cannot read the key of ${member.userId}: ${e.message}")
                null
            }

            if (publicKey.isNullOrEmpty()) {
                showToast(getString(R.string.club_member_not_ready), context)
                return@launch
            }

            pendingUserId = member.userId
            acquiringNewContact(
                userId = member.userId,
                name = member.name,
                bio = member.bio,
                fingerprint = KeyManager.fingerprintOf(publicKey),
                context = context,
                supportFragmentManager = requireActivity().supportFragmentManager,
                finishOnAccept = false,
                resultKey = RESULT_KEY,
                club = true
            )
        }
    }
}
