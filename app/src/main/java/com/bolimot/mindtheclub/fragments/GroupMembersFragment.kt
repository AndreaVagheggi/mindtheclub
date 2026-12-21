package com.bolimot.mindtheclub.fragments

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.adapters.MembersAdapter
import com.bolimot.mindtheclub.contactAcquisition.MemberProfileExchange
import com.bolimot.mindtheclub.dataModels.ReceivedRequest
import com.bolimot.mindtheclub.dialogs.dialogInitialOf
import com.bolimot.mindtheclub.dialogs.fitMtcDialogWindow
import com.bolimot.mindtheclub.dialogs.popInOnShow
import com.bolimot.mindtheclub.database.database.DatabaseProvider
import com.bolimot.mindtheclub.database.peer.PeerRepository
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.resizeBitmap
import com.bolimot.mindtheclub.functions.showToast
import com.bolimot.mindtheclub.sending.notifyRemotePeer
import com.bolimot.mindtheclub.tools.NO_PICTURE
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.Notify
import com.bolimot.mindtheclub.viewModel.PeerViewModel
import com.bolimot.mindtheclub.viewModel.PeerViewModelFactory
import com.bolimot.mindtheclub.views.GroupMembersActivity
import com.bolimot.mindtheclub.views.ImagesTab
import com.bolimot.mindtheclub.views.PeerView
import com.bumptech.glide.Glide
import com.google.android.material.divider.MaterialDividerItemDecoration
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import com.bolimot.mindtheclub.views.ProfilePictureViewActivity

class GroupMembersFragment(private val groupId: String) : Fragment(), MembersAdapter.OnItemClickListener {

    private lateinit var viewModel: PeerViewModel
    private lateinit var membersAdapter: MembersAdapter
    private val db = FirebaseFirestore.getInstance()
    private val localUserId = MySelf.userId()

    private var currentMemberUserIds: List<String> = emptyList()
    private var groupName: String = ""
    private var isAdmin = false
    private var currentPictureUrl: String? = null

    /**
     * Whoever created the group. Untouchable by design: any admin can promote others, but nobody
     * can remove the founder, which keeps a family group one mis-tap away from an accidental coup
     * with no way back.
     */
    private var founderUserId: String? = null

    /** Current roles, userId to "admin" / "member", refreshed by the snapshot listener. */
    private var currentRoles: Map<String, String> = emptyMap()

    private lateinit var groupPic: ShapeableImageView
    private lateinit var groupPicContainer: View
    private lateinit var groupPicEditIcon: View
    private lateinit var groupNameEditText: TextInputEditText
    private lateinit var groupNameInputLayout: TextInputLayout
    private lateinit var groupDescriptionEditText: TextInputEditText
    private lateinit var groupDescriptionInputLayout: TextInputLayout
    private lateinit var membersLabel: View
    private lateinit var groupHeaderPanel: View
    private lateinit var membersCard: View
    private lateinit var membersCount: TextView

    /** The description as last read from the group document. */
    private var groupDescription: String = ""

    private val getImageResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val imageUri = result.data?.data ?: return@registerForActivityResult
            lifecycleScope.launch {
                uploadGroupPicture(imageUri)
            }
        }
    }

    override fun onItemClick(request: ReceivedRequest) {
        debugLine("GroupMembers", "Member clicked: ${request.userId}")

        // The "You" row is there to show the whole group: no profile to open, not selectable.
        if (request.userId == localUserId) return

        if (membersAdapter.isAnyPeerSelected()) {
            membersAdapter.toggleSelection(request.userId)
            return
        }

        val intent = Intent(requireContext(), PeerView::class.java).apply {
            putExtra("userId", request.userId)
            putExtra("name", request.name)
            putExtra("bio", request.bio)
            putExtra("picture", request.picture)
            putExtra("fromChat", true)
            // Lets PeerView offer "Request contact" for a member who is not a contact.
            putExtra("groupId", groupId)
        }
        startActivity(intent)
    }

    override fun onItemLongClick(request: ReceivedRequest): Boolean {
        debugLine("GroupMembers", "Member long clicked")
        if (request.userId == localUserId) return false
        membersAdapter.toggleSelection(request.userId)
        return true
    }

    override fun onBlockClick(request: ReceivedRequest) {}
    override fun onRejectClick(request: ReceivedRequest) {}
    override fun onAcceptClick(request: ReceivedRequest) {}

    override fun isAnyPeerSelected(): Boolean {
        return membersAdapter.isAnyPeerSelected()
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.members_fragment, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        membersAdapter = MembersAdapter(this, false)

        groupPic = view.findViewById(R.id.groupPic)
        groupPicContainer = view.findViewById(R.id.groupPicContainer)
        groupPicEditIcon = view.findViewById(R.id.groupPicEditIcon)
        groupNameEditText = view.findViewById(R.id.groupNameEditText)
        groupNameInputLayout = view.findViewById(R.id.groupNameInputLayout)
        groupDescriptionEditText = view.findViewById(R.id.groupDescriptionEditText)
        groupDescriptionInputLayout = view.findViewById(R.id.groupDescriptionInputLayout)
        membersLabel = view.findViewById(R.id.membersLabel)
        groupHeaderPanel = view.findViewById(R.id.groupHeaderPanel)
        membersCard = view.findViewById(R.id.membersCard)
        membersCount = view.findViewById(R.id.membersCount)

        view.findViewById<RecyclerView>(R.id.contactList).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = membersAdapter
            // Thin lines between rows, starting under the name as in Material lists.
            addItemDecoration(
                MaterialDividerItemDecoration(context, LinearLayoutManager.VERTICAL).apply {
                    dividerColor = ContextCompat.getColor(context, R.color.dialog_chip_off_bg)
                    dividerInsetStart = (68 * resources.displayMetrics.density).toInt()
                    isLastItemDecorated = false
                }
            )
        }

        val peerRepository = PeerRepository(DatabaseProvider.provideDatabase(requireContext()).peerDao())
        val factory = PeerViewModelFactory(requireActivity().application, peerRepository)
        viewModel = ViewModelProvider(this, factory)[PeerViewModel::class.java]

        groupPicContainer.setOnClickListener {
            val uri = currentPictureUrl
            if (!uri.isNullOrEmpty()) {
                val viewIntent = Intent(requireContext(), ProfilePictureViewActivity::class.java).apply {
                    putExtra("pictureUri", uri)
                    putExtra("title", groupName)
                }
                startActivity(viewIntent)
            }
        }

        groupPicEditIcon.setOnClickListener {
            val intent = Intent(requireContext(), ImagesTab::class.java)
            getImageResult.launch(intent)
        }

        groupNameEditText.imeOptions = EditorInfo.IME_ACTION_DONE
        groupNameEditText.maxLines = 1

        groupNameEditText.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                val newName = v.text.toString().trim()
                if (newName.isNotEmpty() && newName != groupName) {
                    saveGroupName(newName)
                }
                val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(v.windowToken, 0)
                view.findViewById<View>(R.id.membersContent)?.requestFocus()
                true
            } else {
                false
            }
        }

        // Wraps over several lines but keeps a Done key, like the name: Done saves.
        groupDescriptionEditText.imeOptions = EditorInfo.IME_ACTION_DONE
        groupDescriptionEditText.setRawInputType(
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        )
        groupDescriptionEditText.setHorizontallyScrolling(false)
        groupDescriptionEditText.maxLines = 4
        groupDescriptionEditText.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveGroupDescriptionIfChanged()
                val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(v.windowToken, 0)
                view.findViewById<View>(R.id.membersContent)?.requestFocus()
                true
            } else {
                false
            }
        }
        groupDescriptionEditText.setOnFocusChangeListener { _, hasFocus ->
            groupDescriptionInputLayout.isCounterEnabled = hasFocus
            if (!hasFocus) saveGroupDescriptionIfChanged()
        }
        // The counters only matter while typing.
        groupNameEditText.setOnFocusChangeListener { _, hasFocus ->
            groupNameInputLayout.isCounterEnabled = hasFocus
        }

        setupFirestoreListener()

        // A member profile that lands while the list is open replaces "Member" in place.
        viewLifecycleOwner.lifecycleScope.launch {
            MemberProfileExchange.changes(requireContext().applicationContext).drop(1).collect {
                showMembers()
            }
        }
    }

    private fun setupFirestoreListener() {
        if (localUserId == null) {
            debugLine("GroupMembers", "Local user ID is null.")
            return
        }

        val groupRef = db.collection("groups").document(groupId)

        groupRef.addSnapshotListener { snapshot, error ->
            if (error != null) {
                debugLine("GroupMembers", "Listen failed: $error")
                return@addSnapshotListener
            }

            if (snapshot != null && snapshot.exists()) {
                groupName = snapshot.getString("name") ?: ""

                // Load group picture from Firestore URL
                val pictureUrl = snapshot.getString("picture")
                currentPictureUrl = pictureUrl

                if (!pictureUrl.isNullOrEmpty() && isAdded) {
                    Glide.with(this)
                        .load(pictureUrl)
                        .placeholder(R.drawable.group_placeholder)
                        .error(R.drawable.group_placeholder)
                        .into(groupPic)
                }

                @Suppress("UNCHECKED_CAST")
                val membersMap = snapshot.get("members") as? Map<String, String> ?: return@addSnapshotListener

                // Determine admin status and show/hide edit controls
                isAdmin = membersMap[localUserId] == "admin"
                currentRoles = membersMap
                founderUserId = snapshot.getString("createdBy")
                showHeader()

                groupNameEditText.setText(groupName)
                groupNameEditText.isEnabled = isAdmin

                // A rename by the admin reaches nobody else: save it on the local group row
                // too, so the chat list and the chat title follow (as the description does).
                val nameFromDoc = groupName.trim()
                if (nameFromDoc.isNotEmpty()) {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val local = viewModel.getPeer(groupId)
                        if (local != null && local.name != nameFromDoc) {
                            viewModel.updatePeerName(groupId, nameFromDoc)
                            debugLine("GroupMembers", "Group renamed, local name updated")
                        }
                    }
                }
                showUnderline(groupNameInputLayout, isAdmin)
                groupPicEditIcon.visibility = if (isAdmin) View.VISIBLE else View.GONE

                val description = snapshot.getString("description").orEmpty()
                if (description != groupDescription) {
                    groupDescription = description
                    // Kept on the local group row too (Peer.bio), for the screens that read it.
                    lifecycleScope.launch(Dispatchers.IO) {
                        viewModel.getPeer(groupId)?.let {
                            viewModel.updatePeerProfile(groupId, it.name, description, it.picture)
                        }
                    }
                }
                // Never overwrite what an admin is typing.
                if (!groupDescriptionEditText.hasFocus()) {
                    groupDescriptionEditText.setText(description)
                }
                groupDescriptionEditText.isEnabled = isAdmin
                showUnderline(groupDescriptionInputLayout, isAdmin)
                groupDescriptionInputLayout.visibility =
                    if (isAdmin || description.isNotEmpty()) View.VISIBLE else View.GONE
                (activity as? GroupMembersActivity)?.onGroupLoaded(groupName, isAdmin)

                val memberUserIds = membersMap.keys.filter { it != localUserId }
                currentMemberUserIds = memberUserIds
                membersCount.text = membersMap.size.toString()

                debugLine("GroupMembers", "Found ${memberUserIds.size} members (excluding self)")

                lifecycleScope.launch {
                    showMembers()

                    // Update local Peer with latest picture URL from Firestore
                    if (!pictureUrl.isNullOrEmpty()) {
                        withContext(Dispatchers.IO) {
                            viewModel.updatePeerPicture(groupId, pictureUrl)
                        }
                    }
                }
            } else {
                debugLine("GroupMembers", "Group document does not exist.")
                membersAdapter.submitList(emptyList())
            }
        }
    }

    /**
     * Builds the list from the last snapshot. A contact shows as such; a non contact shows their
     * member profile, asked for in the background when missing, and "Member" until it arrives.
     */
    private suspend fun showMembers() {
        val context = context?.applicationContext ?: return
        val fallbackName = getString(R.string.member)
        val youLabel = getString(R.string.you)
        val roles = currentRoles
        val others = withContext(Dispatchers.IO) {
            currentMemberUserIds.map { userId ->
                val identity = MemberProfileExchange.resolve(context, userId, groupId)
                ReceivedRequest(
                    userId = userId,
                    name = identity.displayName ?: fallbackName,
                    bio = identity.bio,
                    picture = identity.picture,
                    role = roles[userId]
                )
            }
        }
        // This user first, as "You", so the list shows the whole group. MySelf holds the
        // picture: we are not one of our own contacts.
        val me = localUserId?.let { myId ->
            ReceivedRequest(
                userId = myId,
                name = youLabel,
                picture = MySelf.pictureUri()?.takeIf { it.isNotEmpty() && it != NO_PICTURE },
                role = roles[myId]
            )
        }
        if (isAdded) membersAdapter.submitList(listOfNotNull(me) + others)
    }

    private fun showHeader() {
        groupHeaderPanel.visibility = View.VISIBLE
        membersLabel.visibility = View.VISIBLE
        membersCard.visibility = View.VISIBLE
    }

    /** The underline says "you can edit this": the admin gets it, a member sees plain text,
     *  like the name and bio on the contact screen. */
    private fun showUnderline(field: TextInputLayout, editable: Boolean) {
        val density = resources.displayMetrics.density
        field.boxStrokeWidth = if (editable) (1 * density).toInt() else 0
        field.boxStrokeWidthFocused = if (editable) (2 * density).toInt() else 0
    }

    private suspend fun uploadGroupPicture(imageUri: android.net.Uri) {
        withContext(Dispatchers.IO) {
            try {
                val inputStream = requireContext().contentResolver.openInputStream(imageUri)
                val bitmap = BitmapFactory.decodeStream(inputStream)
                inputStream?.close()

                if (bitmap == null) {
                    debugLine("GroupMembers", "Failed to decode image")
                    return@withContext
                }

                val resized = resizeBitmap(bitmap)
                val baos = ByteArrayOutputStream()
                resized.compress(Bitmap.CompressFormat.JPEG, 80, baos)
                val data = baos.toByteArray()

                val storageRef = FirebaseStorage.getInstance().reference
                val pictureRef = storageRef.child("group_pictures/${groupId}.jpg")

                pictureRef.putBytes(data).await()
                val downloadUrl = pictureRef.downloadUrl.await().toString()

                debugLine("GroupMembers", "Group picture uploaded: $downloadUrl")

                // Save URL to Firestore group document
                db.collection("groups").document(groupId)
                    .update("picture", downloadUrl)
                    .await()

                // Update local Peer picture
                viewModel.updatePeerPicture(groupId, downloadUrl)

                debugLine("GroupMembers", "Group picture URL saved to Firestore and local DB")

                // Glide refresh happens automatically via the snapshot listener

            } catch (e: Exception) {
                debugLine("GroupMembers", "Error uploading group picture: ${e.message}")
            }
        }
    }

    private fun saveGroupName(newName: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                db.collection("groups").document(groupId)
                    .update("name", newName)
                    .await()

                viewModel.updatePeerName(groupId, newName)

                groupName = newName

                withContext(Dispatchers.Main) {
                    (activity as? GroupMembersActivity)?.updateToolbarTitle(newName)
                }

                debugLine("GroupMembers", "Group name updated to: $newName")
            } catch (e: Exception) {
                debugLine("GroupMembers", "Error updating group name: ${e.message}")
            }
        }
    }

    private fun saveGroupDescriptionIfChanged() {
        if (!isAdmin) return
        val newDescription = groupDescriptionEditText.text.toString().trim()
        if (newDescription == groupDescription) return
        groupDescription = newDescription

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                db.collection("groups").document(groupId)
                    .update("description", newDescription)
                    .await()
                viewModel.getPeer(groupId)?.let {
                    viewModel.updatePeerProfile(groupId, it.name, newDescription, it.picture)
                }
                debugLine("GroupMembers", "Group description updated")
            } catch (e: Exception) {
                debugLine("GroupMembers", "Error updating group description: ${e.message}")
            }
        }
    }

    fun getCurrentMemberUserIds(): List<String> {
        return currentMemberUserIds
    }

    fun getSelectedMemberUserIds(): List<String> {
        return membersAdapter.getSelectedPeersUserId()
    }

    fun addMembers(userIds: List<String>) {
        val currentTotal = currentMemberUserIds.size + 1
        val newTotal = currentTotal + userIds.size
        if (newTotal > 63) {
            showToast(getString(R.string.group_member_limit_exceeded, 63), requireContext())
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val groupRef = db.collection("groups").document(groupId)
                val updates = hashMapOf<String, Any>()
                userIds.forEach { userId ->
                    updates["members.$userId"] = "member"
                }
                groupRef.update(updates).await()

                debugLine("GroupMembers", "Added ${userIds.size} members to group $groupId")

                userIds.forEach { userId ->
                    notifyRemotePeer(userId, groupId, Notify.GROUP, groupName)
                }
            } catch (e: Exception) {
                debugLine("GroupMembers", "Error adding members: ${e.message}")
            }
        }
    }

    /**
     * The Admin button, after a confirmation (showAdminDialog):
     *  - any selected member who is not an admin becomes one;
     *  - when everyone selected is already an admin, the group's creator can take the rights
     *    back. Nobody else can: an admin cannot demote another admin, and the creator, who is
     *    never selectable (the "You" row), always stays an admin.
     */
    fun changeAdminRights(userIds: List<String>) {
        val toPromote = userIds.filter { currentRoles[it] != "admin" }
        if (toPromote.isNotEmpty()) {
            showAdminDialog(toPromote, promote = true)
            return
        }

        val founder = founderUserId
        val toDemote = userIds.filter { it != founder }
        if (founder == null || founder != localUserId || toDemote.isEmpty()) {
            showToast(getString(R.string.group_admin_only_creator), requireContext())
            membersAdapter.clearSelection()
            return
        }
        showAdminDialog(toDemote, promote = false)
    }

    /**
     * The MtcDialog confirmation, in the neutral colours of group_admin_dialog.xml: the member's
     * picture or initial (the first one's, when several are selected), what is about to happen,
     * their names and what it means. Cancel leaves the selection as it is.
     */
    private fun showAdminDialog(userIds: List<String>, promote: Boolean) {
        val activity = activity ?: return
        val rows = membersAdapter.currentList.filterNotNull().associateBy { it.userId }
        val names = userIds.map { rows[it]?.name ?: getString(R.string.member) }
        val first = rows[userIds.first()]

        val view = layoutInflater.inflate(R.layout.group_admin_dialog, null, false)
        val dialog = androidx.appcompat.app.AlertDialog.Builder(activity).setView(view).create()

        view.findViewById<TextView>(R.id.dialogInitial).text = dialogInitialOf(names.first())
        val picture = first?.picture
        if (!picture.isNullOrBlank() && picture != NO_PICTURE) {
            val pictureView = view.findViewById<ShapeableImageView>(R.id.adminPic)
            try {
                pictureView.setImageURI(picture.toUri())
            } catch (e: Exception) {
                debugLine("GroupMembers", "Admin dialog picture not readable: ${e.message}")
            }
            if (pictureView.drawable != null) pictureView.visibility = View.VISIBLE
        }

        val action = if (promote) R.string.group_admin_make else R.string.group_admin_remove
        view.findViewById<TextView>(R.id.adminChip).setText(action)
        view.findViewById<TextView>(R.id.adminNames).text = names.joinToString(", ")
        view.findViewById<TextView>(R.id.adminInfo).setText(
            if (promote) R.string.group_admin_make_info else R.string.group_admin_remove_info
        )

        val confirm = view.findViewById<TextView>(R.id.dialogConfirm)
        confirm.setText(action)
        confirm.setOnClickListener {
            dialog.dismiss()
            writeRoles(userIds, if (promote) "admin" else "member")
        }
        view.findViewById<View>(R.id.dialogCancel).setOnClickListener { dialog.dismiss() }

        popInOnShow(dialog, view.findViewById(R.id.dialogHero))
        dialog.show()
        fitMtcDialogWindow(dialog)
    }

    /**
     * The role map on the group document carries one value per member ("admin" / "member"), so
     * granting or taking back admin rights is the same single field write addMembers does with
     * a different value. A promoted member becomes a full admin, able to promote others in turn.
     */
    private fun writeRoles(userIds: List<String>, role: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val groupRef = db.collection("groups").document(groupId)
                val updates = hashMapOf<String, Any>()
                userIds.forEach { userId ->
                    updates["members.$userId"] = role
                }
                groupRef.update(updates).await()

                debugLine("GroupMembers", "Set ${userIds.size} member(s) to $role in group $groupId")
            } catch (e: Exception) {
                debugLine("GroupMembers", "Error setting role $role: ${e.message}")
            }

            withContext(Dispatchers.Main) {
                membersAdapter.clearSelection()
            }
        }
    }

    fun removeMembers(userIds: List<String>) {
        // The founder is never removable, by anyone, including other admins.
        val founder = founderUserId
        val removable = if (founder != null) userIds.filter { it != founder } else userIds
        if (removable.size != userIds.size) {
            showToast(getString(R.string.founder_not_removable), requireContext())
        }
        if (removable.isEmpty()) {
            membersAdapter.clearSelection()
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val groupRef = db.collection("groups").document(groupId)
                val updates = hashMapOf<String, Any>()
                removable.forEach { userId ->
                    updates["members.$userId"] = FieldValue.delete()
                }
                groupRef.update(updates).await()

                debugLine("GroupMembers", "Removed ${removable.size} members from group $groupId")

                // removable, not userIds: a filtered-out founder was never
                // removed and must not be told that they were.
                removable.forEach { userId ->
                    notifyRemotePeer(userId, groupId, Notify.GROUP_REMOVED, groupName)
                }
            } catch (e: Exception) {
                debugLine("GroupMembers", "Error removing members: ${e.message}")
            }

            withContext(Dispatchers.Main) {
                membersAdapter.clearSelection()
            }
        }
    }
}