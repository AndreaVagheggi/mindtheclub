package com.bolimot.mindtheclub.views

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.assistant.AiAssistant
import com.bolimot.mindtheclub.billing.BillingManager
import com.bolimot.mindtheclub.billing.SubscriptionCopy
import com.bolimot.mindtheclub.billing.TrialManager
import com.bolimot.mindtheclub.chat.SelectPeersForForward
import com.bolimot.mindtheclub.contactAcquisition.acquiringNewContact
import com.bolimot.mindtheclub.contactAcquisition.autoAcceptRequestDocument
import com.bolimot.mindtheclub.contactAcquisition.isAutoInviteEnabled
import com.bolimot.mindtheclub.contactAcquisition.isClubRequest
import com.bolimot.mindtheclub.fragments.ClubsFragment
import com.bolimot.mindtheclub.notifications.showNewContactRequestNotification
import com.bolimot.mindtheclub.fragments.PeersFragment
import com.bolimot.mindtheclub.dialogs.DeletePeerDialog
import com.bolimot.mindtheclub.functions.deleteGroupNow
import com.bolimot.mindtheclub.functions.isGroupAdmin
import com.bolimot.mindtheclub.functions.leaveGroupNow
import com.bolimot.mindtheclub.functions.showDeleteGroupDialog
import com.bolimot.mindtheclub.functions.showLeaveGroupDialog
import com.bolimot.mindtheclub.database.peer.Peer
import com.bolimot.mindtheclub.fragments.SearchResultsFragment
import com.bolimot.mindtheclub.functions.NOTIF_BANNER_SNOOZE_MS
import com.bolimot.mindtheclub.functions.NoteToSelf
import com.bolimot.mindtheclub.functions.BackupHealth
import com.bolimot.mindtheclub.functions.PREF_NOTIF_BANNER_SNOOZE_UNTIL
import com.bolimot.mindtheclub.functions.PREF_PENDING_INVITE_SEED
import com.bolimot.mindtheclub.functions.GroupJoinResult
import com.bolimot.mindtheclub.functions.hasPendingGroupInvite
import com.bolimot.mindtheclub.functions.joinGroupByInvite
import com.bolimot.mindtheclub.functions.showToast
import com.bolimot.mindtheclub.functions.stashGroupInvite
import com.bolimot.mindtheclub.functions.takePendingGroupInvite
import com.bolimot.mindtheclub.functions.ClubJoinResult
import com.bolimot.mindtheclub.functions.joinClubByLink
import com.bolimot.mindtheclub.functions.stashClubInvite
import com.bolimot.mindtheclub.functions.takePendingClubInvite
import com.bolimot.mindtheclub.dialogs.ClubInviteDialog
import com.bolimot.mindtheclub.dialogs.GroupInviteDialog
import com.bolimot.mindtheclub.dialogs.showMtcMessageDialog
import com.bolimot.mindtheclub.functions.areNotificationsEnabled
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getBlockedUserRepository
import com.bolimot.mindtheclub.functions.getClubViewModel
import com.bolimot.mindtheclub.functions.getPeerDao
import com.bolimot.mindtheclub.functions.getPeerViewModel
import com.bolimot.mindtheclub.functions.getPreference
import com.bolimot.mindtheclub.functions.openNotificationSettings
import com.bolimot.mindtheclub.functions.parseQRCode
import com.bolimot.mindtheclub.functions.setPreference
import com.bolimot.mindtheclub.functions.wakeUpPhone
import com.bolimot.mindtheclub.receiving.DataSyncService
import com.bolimot.mindtheclub.sharing.incomingSharedContent
import com.bolimot.mindtheclub.start.App
import com.bolimot.mindtheclub.start.BaseActivity
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.Share
import com.bolimot.mindtheclub.viewModel.PeerViewModel
import com.bolimot.mindtheclub.voip.ManagedTelecom
import com.bolimot.mindtheclub.functions.Support
import com.bolimot.mindtheclub.functions.openWebsitePage
import com.bolimot.mindtheclub.voip.isCallInProgress
import com.bolimot.mindtheclub.webrtc.ConnectionManager
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.badge.BadgeDrawable
import com.google.android.material.badge.BadgeUtils
import com.google.android.material.badge.ExperimentalBadgeUtils
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.bolimot.mindtheclub.sharing.WebPreviewCache
import com.bolimot.mindtheclub.functions.extractUrl
import com.bolimot.mindtheclub.tools.Type

class AppTab : BaseActivity(), DeletePeerDialog.DeletePeerListener {

    private lateinit var peerViewModel: PeerViewModel
    private lateinit var toolbar: MaterialToolbar

    private var newContactBadge: BadgeDrawable? = null
    private var firestoreListener: ListenerRegistration? = null
    private var requestCount: Int = 0
    private var remoteUserId: String? = null
    private var sharing: String? = null
    private var uri: String? = null
    private var shareType: String? = null
    private var text: String? = null
    private var startedForCallOnly: Boolean = false
    private var isFirstLoad: Boolean = true
    private var isSearchOpen = false

    /** The Clubs tab is in front: contacts hidden, search hidden. */
    private var clubsTabShown = false

    /** The contact list shows its welcome screen: no contacts at all. */
    private var noContacts = false

    /** Clubs on this phone, -1 until the database first answers. */
    private var clubCount = -1

    private var searchResultsFragment: SearchResultsFragment? = null

    companion object {
        var fcmSending: Boolean = false

        // Once per process, i.e. once per app start: the notice below must not reappear on
        // every return to this screen.
        private var noPushNoticeShown: Boolean = false

        private const val FEEDBACK_PROMPT_SHOWN_KEY = "feedbackPromptShown"
        private const val FEEDBACK_AFTER_DAYS = 10L

        private const val STATE_CLUBS_TAB = "clubsTabShown"
        private const val PAGE_CONTACTS = 0
        private const val PAGE_CLUBS = 1

        /** Brings the main screen up on the Clubs page: a club was just joined by its QR code. */
        const val EXTRA_OPEN_CLUBS = "openClubs"
    }

    private fun getParameters(i: Intent){
        uri = i.getStringExtra("uri")
        shareType = i.getStringExtra("shareType")
        sharing = i.getStringExtra("sharing")
        text = i.getStringExtra("text")
        startedForCallOnly = i.getBooleanExtra("callOnly", false)
    }

    /** The one active contact selected in the list, or null: decides which toolbar menu shows. */
    private var selectedContact: Peer? = null
    private var contactToForward: String? = null

    private val forwardContactResult =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val contactUserId = contactToForward
            contactToForward = null
            if (result.resultCode == RESULT_OK && contactUserId != null) {
                val recipients = result.data?.getStringArrayListExtra("selectedPeers")
                if (!recipients.isNullOrEmpty()) {
                    // Same call as forwarding a contact card from a chat.
                    peerViewModel.forwardContact(contactUserId, recipients)
                }
            }
            peersFragment()?.clearSelection()
        }

    /** The one group selected in the list, or null. Its item shows once the admin check is in. */
    private var selectedGroup: Peer? = null
    private var selectedGroupChecked = false
    private var selectedGroupAdmin = false

    /** Called by PeersFragment on every selection change: one contact, one group, or null. */
    fun onSingleSelection(peer: Peer?) {
        val group = peer?.takeIf { it.userId.startsWith("group") }
        val contact = peer?.takeIf { !it.userId.startsWith("group") }
        val changed = contact?.userId != selectedContact?.userId || group?.userId != selectedGroup?.userId
        selectedContact = contact
        selectedGroup = group
        if (!changed) return

        selectedGroupChecked = false
        selectedGroupAdmin = false
        invalidateOptionsMenu()

        // Leave or delete depends on being an admin, which only Firestore knows, as in the group
        // screen. Offline the check says no, and "leave" is the safe answer then.
        group?.let { g ->
            lifecycleScope.launch {
                val admin = isGroupAdmin(g.userId)
                if (selectedGroup?.userId != g.userId) return@launch
                selectedGroupAdmin = admin
                selectedGroupChecked = true
                invalidateOptionsMenu()
            }
        }
    }

    /** Leaves or deletes the selected group with the group screen's own functions. */
    private fun runGroupExit(groupId: String, admin: Boolean) {
        lifecycleScope.launch {
            try {
                if (admin) deleteGroupNow(applicationContext, groupId)
                else leaveGroupNow(applicationContext, groupId)
            } catch (e: Exception) {
                debugLine("AppTab", "Group ${if (admin) "delete" else "leave"} failed for $groupId: ${e.message}")
            }
            // No ChatScreen.shouldFinish here: no chat is open, and the flag would close the next
            // one the user opens.
            peersFragment()?.clearSelection()
        }
    }

    // FragmentStateAdapter tags its fragments "f" + item id, and the ids are the positions.
    private fun peersFragment(): PeersFragment? =
        supportFragmentManager.findFragmentByTag("f$PAGE_CONTACTS") as? PeersFragment

    private fun clubsFragment(): ClubsFragment? =
        supportFragmentManager.findFragmentByTag("f$PAGE_CLUBS") as? ClubsFragment

    private fun tabPager(): ViewPager2 = findViewById(R.id.tabPager)

    /** The two pages of the main screen. */
    private class HomePagerAdapter(activity: FragmentActivity) : FragmentStateAdapter(activity) {
        override fun getItemCount() = 2
        override fun createFragment(position: Int): Fragment =
            if (position == PAGE_CLUBS) ClubsFragment() else PeersFragment()
    }

    /**
     * Contacts | Clubs, the standard way: a ViewPager2 swiped sideways, its TabLayout kept in step
     * by TabLayoutMediator. Both pages stay alive, so neither reloads when the user swipes back.
     */
    private fun setupClubsTab(savedInstanceState: Bundle?) {
        val tabLayout = findViewById<TabLayout>(R.id.tabLayout)
        val pager = tabPager()
        pager.adapter = HomePagerAdapter(this)
        pager.offscreenPageLimit = 1
        TabLayoutMediator(tabLayout, pager) { tab, position ->
            tab.setText(if (position == PAGE_CLUBS) R.string.clubs else R.string.contacts)
        }.attach()

        val restoreClubs = savedInstanceState?.getBoolean(STATE_CLUBS_TAB) == true
        if (restoreClubs) pager.setCurrentItem(PAGE_CLUBS, false)
        showClubsTab(restoreClubs)

        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                if ((position == PAGE_CLUBS) != clubsTabShown) showClubsTab(position == PAGE_CLUBS)
            }
        })

        lifecycleScope.launch {
            getClubViewModel().localClubIds.collect { ids ->
                val before = clubCount
                clubCount = ids.size
                updateTabsVisibility()
                // The first club, made from the welcome screen: show it where it lives.
                if (before == 0 && clubCount > 0 && noContacts) openClubsTab()
            }
        }
    }

    /** Called by PeersFragment when its welcome screen (no contacts) appears or goes away. */
    fun onNoContacts(none: Boolean) {
        if (noContacts == none) return
        noContacts = none
        updateTabsVisibility()
    }

    /**
     * No contacts and no clubs: the welcome screen already offers "Create a club", and the tabs
     * would only lead to two empty pages. Shown while the clubs are not known yet, so a phone
     * with contacts never sees them jump in.
     */
    private fun updateTabsVisibility() {
        val show = !noContacts || clubCount != 0
        findViewById<TabLayout>(R.id.tabLayout).visibility = if (show) View.VISIBLE else View.GONE
        // No tabs, no swiping either: the welcome screen is the only page.
        val pager = tabPager()
        pager.isUserInputEnabled = show
        if (!show && clubsTabShown) pager.setCurrentItem(PAGE_CONTACTS, false)
    }

    private fun showClubsTab(show: Boolean) {
        if (show) {
            // Nothing of the contact list may stay active behind the clubs.
            if (isSearchOpen) closeSearch(findViewById(R.id.searchEditText))
            peersFragment()?.let { contacts ->
                if (contacts.isFabMenuOpen()) contacts.closeFabMenu(animate = false)
                if (contacts.hasSelection()) contacts.clearSelection()
            }
        } else {
            clubsFragment()?.closeFabMenu()
        }

        clubsTabShown = show
        invalidateOptionsMenu()
    }

    /** Moves to the Clubs page, as after the first club is made from the welcome screen. */
    fun openClubsTab() {
        tabPager().currentItem = PAGE_CLUBS
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_CLUBS_TAB, clubsTabShown)
    }

    override fun onPeerDeleted() {
        peersFragment()?.clearSelection()
    }

    private val getPeersResult =
    registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val selectedPeers: List<String> = result.data?.getStringArrayListExtra("selectedPeers") ?: return@registerForActivityResult

            incomingSharedContent(shareType, uri, text, selectedPeers, this)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        wakeUpPhone()

        super.onCreate(savedInstanceState)

        getParameters(intent)

        debugLine("AppTab", "onCreate")

        WindowCompat.setDecorFitsSystemWindows(window, false)

        CoroutineScope(Dispatchers.IO).launch {
            AiAssistant.ensureSeeded(this@AppTab)
            NoteToSelf.ensureSeeded(this@AppTab)
            remoteUserId = getPeerDao(this@AppTab).getFirstPeer()?.userId
        }

        peerViewModel = getPeerViewModel()

        setContentView(R.layout.app_tab)

        val rootView = findViewById<View>(R.id.rootLayout)
        val appBarLayout = findViewById<View>(R.id.appBarLayout)

        val searchEditText = findViewById<EditText>(R.id.searchEditText)

        searchEditText.setCompoundDrawablesRelativeWithIntrinsicBounds(
            ContextCompat.getDrawable(this, R.drawable.ic_search)?.mutate(),
            null, null, null
        )

        searchEditText.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val clearIcon = if (s.isNullOrEmpty()) null
                else ContextCompat.getDrawable(this@AppTab, R.drawable.ic_clear)
                searchEditText.setCompoundDrawablesRelativeWithIntrinsicBounds(
                    ContextCompat.getDrawable(this@AppTab, R.drawable.ic_search)?.mutate(),
                    null, clearIcon, null
                )

                val query = s?.toString().orEmpty()
                if (query.isNotEmpty()) {
                    showSearchResults(query)
                } else {
                    hideSearchResults()
                }
            }
        })

        searchEditText.setOnTouchListener { v, event ->
            if (event.action == android.view.MotionEvent.ACTION_UP) {
                val clearDrawable = searchEditText.compoundDrawablesRelative[2]
                if (clearDrawable != null) {
                    val clearButtonStart = searchEditText.width - searchEditText.paddingEnd - clearDrawable.intrinsicWidth
                    if (event.x >= clearButtonStart) {
                        searchEditText.text.clear()
                        // Non chiudere la search, just clear the text
                        v.performClick()
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }

        searchEditText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.hideSoftInputFromWindow(searchEditText.windowToken, 0)
                true
            } else false
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootView) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())

            appBarLayout.setPadding(appBarLayout.paddingLeft, systemBars.top, appBarLayout.paddingRight, appBarLayout.paddingBottom)
            view.setPadding(view.paddingLeft, 0, view.paddingRight, 0)

            insets
        }

        toolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)

        supportActionBar?.title = getString(R.string.app_name)

        // The contact list and the clubs are created by the pager's adapter.
        setupClubsTab(savedInstanceState)

        val callback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // On the Clubs tab back closes its menu, then returns to the contacts.
                if (clubsTabShown) {
                    val clubs = clubsFragment()
                    if (clubs != null && clubs.isFabMenuOpen()) {
                        clubs.closeFabMenu()
                    } else {
                        tabPager().currentItem = PAGE_CONTACTS
                    }
                    return
                }
                // Like WhatsApp: back first drops a selection, only then leaves the app.
                val fragment = peersFragment()
                if (fragment != null && fragment.isFabMenuOpen()) {
                    fragment.closeFabMenu()
                    return
                }
                if (fragment != null && fragment.hasSelection()) {
                    fragment.clearSelection()
                    return
                }
                moveTaskToBack(true)
            }
        }

        onBackPressedDispatcher.addCallback(this, callback)
        setupRequestsListener()

        intent?.getStringExtra("sharing")?.let { _ ->
            lifecycleScope.launch {
                handleSendIntent(intent)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        firestoreListener?.remove()
    }

    override fun onResume() {
        super.onResume()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .cancel(DataSyncService.NOTIFICATION_ID)
        debugLine("AppTab", "isClosing = ${ConnectionManager.instance.isClosing}, startedForCallOnly = $startedForCallOnly")
        if(ConnectionManager.instance.isClosing && startedForCallOnly){
            if (ManagedTelecom.pendingCallFlow.value != null || isCallInProgress()) {
                debugLine("AppTab", "Close skipped: a call is pending or in progress.")
                startedForCallOnly = false
                return
            }
            lifecycleScope.launch {
                if (!fcmSending) {
                    debugLine("AppTab", "fcmSending is false, closing immediately.")
                    finishAndRemoveTask()
                } else {
                    debugLine("AppTab", "fcmSending is true, waiting up to 5 seconds for it to become false...")

                    withTimeoutOrNull(5000L) {
                        while (fcmSending) {
                            delay(100)
                        }
                    }

                    if (ManagedTelecom.pendingCallFlow.value != null || isCallInProgress()) {
                        debugLine("AppTab", "Wait finished, but a call is pending or in progress. Not closing.")
                        startedForCallOnly = false
                        return@launch
                    }

                    debugLine("AppTab", "Wait finished or timed out. Closing now.")
                    finishAndRemoveTask()
                }
            }
            return
        }

        if (!startedForCallOnly) {
            // Read before maybeConsumePendingInvite clears it: that dialog opens asynchronously.
            // Both always run: a group invite and a friend invite can be waiting together.
            val groupInvitePending = consumePendingGroupInvite()
            // A club link waits for the next resume while a group invite is on screen.
            val clubInvitePending = !groupInvitePending && consumePendingClubInvite()
            val invitePending = groupInvitePending || clubInvitePending ||
                    !getPreference(PREF_PENDING_INVITE_SEED, this).isNullOrEmpty()
            maybeConsumePendingInvite()

            // Keeps the cached entitlement fresh (a purchase made on another device). The
            // access gate itself lives in BaseActivity, so notification -> ChatScreen cannot
            // bypass it.
            BillingManager.refreshPurchases()
            // Licence bought outside Play: renewals picked up at most once a day.
            lifecycleScope.launch { com.bolimot.mindtheclub.billing.LicenseManager.refresh(this@AppTab) }
            // A code that arrived through the /license link: straight to the screen that activates it.
            val licencePending = com.bolimot.mindtheclub.billing.LicenseManager.hasPendingCode(this)
            if (licencePending) {
                startActivity(Intent(this, SubscriptionActivity::class.java))
            }
            val trialDialog = maybeShowTrialStartedDialog()
            val noPushDialog = maybeShowNoPushServicesNotice()
            if (!invitePending && !licencePending && !trialDialog && !noPushDialog) {
                maybeAskForFeedback()
            }
        }

        updateNotificationsBanner()
        updateTrialBanner()
        // No battery reminder here: the user is told once, in onboarding
        // (OnboardingBatteryActivity), and can find the help later in Options.
        updateBackupBanner()
    }

    /**
     * One time disclosure, shown the first time the user comes back here after the trial clock
     * started (it starts on a background thread when the first message is sent, so it cannot
     * show a dialog itself).
     */
    private fun maybeShowTrialStartedDialog(): Boolean {
        if (!TrialManager.consumeStartNotice(this)) return false
        showMtcMessageDialog(
            this,
            icon = R.drawable.mtc_logo_icon,
            tintIcon = false,
            title = getString(R.string.trial_started_title),
            message = SubscriptionCopy.trialStartedBody(this),
            confirmText = R.string.close
        )
        return true
    }

    /**
     * Asks for feedback once in the app's life, FEEDBACK_AFTER_DAYS after installation. Shown
     * once whatever the answer, even dismissed. Never on top of another dialog, never on the
     * expired-trial path (the gate comes first there), a call, a share or the support phone.
     */
    private fun maybeAskForFeedback() {
        if (getPreference(FEEDBACK_PROMPT_SHOWN_KEY, this) == "true") return
        if (Support.isMe() || !BillingManager.hasAccess(this)) return
        if (intent?.getStringExtra("sharing") != null) return
        if (ManagedTelecom.pendingCallFlow.value != null || isCallInProgress()) return
        if (supportFragmentManager.fragments.any { it is androidx.fragment.app.DialogFragment }) return

        val installedAt = try {
            packageManager.getPackageInfo(packageName, 0).firstInstallTime
        } catch (e: Exception) {
            return
        }
        val days = (System.currentTimeMillis() - installedAt) / (24L * 60 * 60 * 1000)
        if (days < FEEDBACK_AFTER_DAYS) return

        // Marked before showing: whatever happens next, it never comes back.
        setPreference(FEEDBACK_PROMPT_SHOWN_KEY, "true", this)
        debugLine("AppTab", "Feedback prompt shown, installed $days days ago")
        showMtcMessageDialog(
            this,
            icon = R.drawable.ic_sms_outline,
            title = getString(R.string.feedback_prompt_title),
            message = getString(R.string.feedback_prompt_body),
            confirmText = R.string.feedback_prompt_yes,
            onConfirm = { openWebsitePage(this, "contact.html") },
            cancelText = R.string.feedback_prompt_no
        )
    }

    /**
     * Neither Google Play Services nor microG (microG presents itself as Play Services): FCM
     * cannot deliver, so this phone never receives a message or a call. Since the Play installer
     * check was turned off (18 Sep 2026) such a phone can install the app from Aurora, and
     * nothing else would tell the user. Shown at every app start, never blocking.
     *
     * Updating or outdated Play Services are left alone on purpose: transient, FCM often works
     * anyway, and a Play user must never see this by mistake.
     */
    // mtcx: nothing to install any more, the app receives by itself. Said once to whoever came
    // from a distributor app (ntfy), which can now be removed; and since that app, not this one,
    // was the one kept out of battery saving, the way to that screen.
    // Returns true when shown, like the Play version: the feedback prompt never stacks on it.
    private fun maybeShowNoPushServicesNotice(): Boolean {
        if (noPushNoticeShown) return false
        if (!com.bolimot.mindtheclub.push.PushLines.consumeNotice(this)) return false

        noPushNoticeShown = true
        debugLine("AppTab", "Moved from a distributor app to our own push connection, telling the user")
        showMtcMessageDialog(
            this,
            icon = R.drawable.mtc_logo_icon,
            tintIcon = false,
            title = getString(R.string.push_builtin_title),
            message = getString(R.string.push_builtin_body),
            confirmText = R.string.onboarding_battery_open_settings,
            onConfirm = { startActivity(Intent(this, BatteryHelpActivity::class.java)) },
            cancelText = R.string.onboarding_battery_skip
        )
        return true
    }

    /** Countdown shown only in the last days of an unsubscribed trial. */
    private fun updateTrialBanner() {
        val banner = findViewById<View>(R.id.trialBanner) ?: return

        val daysLeft = TrialManager.daysLeft(this)
        val show = !BillingManager.hasSubscription(this) &&
                TrialManager.state(this) == TrialManager.State.ACTIVE &&
                daysLeft <= TrialManager.REMINDER_DAYS

        banner.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return

        findViewById<TextView>(R.id.trialBannerText).text = SubscriptionCopy.daysLeftText(this)

        val openPlans = View.OnClickListener {
            startActivity(Intent(this, SubscriptionActivity::class.java))
        }
        banner.setOnClickListener(openPlans)
        findViewById<View>(R.id.trialBannerAction).setOnClickListener(openPlans)
    }

    /**
     * Notifications off nudge: visible only while system notifications are disabled for the app
     * (an accidental deny during onboarding leaves the user silently missing every message and
     * nothing else in the app reveals it). Dismiss snoozes it for 30 days; it disappears on its
     * own the moment notifications are enabled.
     */
    private fun updateNotificationsBanner() {
        val banner = findViewById<View>(R.id.notificationsBanner) ?: return

        val snoozeUntil = getPreference(PREF_NOTIF_BANNER_SNOOZE_UNTIL, this)?.toLongOrNull() ?: 0L
        val show = !areNotificationsEnabled(this) && System.currentTimeMillis() > snoozeUntil

        banner.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return

        findViewById<View>(R.id.notifBannerFix).setOnClickListener {
            openNotificationSettings(this)
        }
        findViewById<View>(R.id.notifBannerDismiss).setOnClickListener {
            setPreference(
                PREF_NOTIF_BANNER_SNOOZE_UNTIL,
                (System.currentTimeMillis() + NOTIF_BANNER_SNOOZE_MS).toString(),
                this
            )
            banner.visibility = View.GONE
        }
    }

    /**
     * No recent backup nudge. Since automatic copies were switched off, the manual encrypted
     * backup is the only thing between a lost phone and a lost identity, and nobody can recover
     * it afterwards, so the app has to say so at least once. Shown a month after the last
     * backup, or a month after the user's first message if they never made one. Dismiss snoozes
     * it 30 days, making a backup resets it.
     */
    private fun updateBackupBanner() {
        val banner = findViewById<View>(R.id.backupBanner) ?: return

        val show = BackupHealth.shouldWarn(this)
        banner.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return

        findViewById<View>(R.id.backupBannerFix).setOnClickListener {
            banner.visibility = View.GONE
            startActivity(Intent(this, BackupRestoreActivity::class.java))
        }
        findViewById<View>(R.id.backupBannerDismiss).setOnClickListener {
            BackupHealth.snooze(this)
            banner.visibility = View.GONE
        }
    }

    /**
     * Deferred invite handoff: if the Play Install Referrer carried an inviter's profile (see
     * captureInstallReferrerOnce), show the normal "add this contact?" dialog once onboarding
     * is complete and the main screen is up. One shot, the stashed seed is cleared as soon as
     * it is consumed.
     */
    private fun maybeConsumePendingInvite() {
        // Don't collide with an invite arriving via the live deep link this same launch.
        if (intent?.getStringExtra("sharing") != null) return

        val seed = getPreference(PREF_PENDING_INVITE_SEED, this)
        if (seed.isNullOrEmpty()) return

        // Only after onboarding is complete (our own name exists).
        if (MySelf.name().isNullOrEmpty()) return

        // Consume once: clear before showing so it can never fire twice.
        setPreference(PREF_PENDING_INVITE_SEED, "", this)

        val qr = parseQRCode(seed) ?: return
        if (qr.userId.isEmpty() || qr.userId == MySelf.userId()) return

        lifecycleScope.launch {
            acquiringNewContact(
                qr.userId, qr.name, qr.bio, qr.fingerprint,
                this@AppTab, supportFragmentManager,
                // Host is the main screen: closing it here would kill the app right when the
                // profile exchange with the inviter needs to run.
                finishOnAccept = false
            )
        }
    }

    /**
     * Group invites, once onboarding is complete. Returns true when one is being handled, so no
     * other prompt opens on top of it.
     *
     *  - A link that came with the install: the person accepted by installing, so they join
     *    without being asked and land in the group chat, which says so and offers Leave.
     *  - A link opened with the app installed: GroupInviteDialog asks.
     *  - A group a contact added this user to, not confirmed yet: GroupInviteDialog asks.
     */
    /**
     * A club link, once onboarding is complete. Returns true when one is being handled.
     *
     *  - It came with the install: the person accepted by installing, so the club is joined
     *    without asking and the Clubs tab opens on it.
     *  - Opened with the app installed: ClubInviteDialog asks.
     */
    private fun consumePendingClubInvite(): Boolean {
        if (MySelf.name().isNullOrEmpty()) return false
        val invite = takePendingClubInvite(this) ?: return false
        if (!invite.fromInstall) {
            ClubInviteDialog.show(this, invite)
            return true
        }
        lifecycleScope.launch {
            val result = joinClubByLink(invite.clubId)
            // Offline or Firestore unreachable: kept, tried again at the next resume.
            if (result == ClubJoinResult.FAILED) stashClubInvite(this@AppTab, invite)
            else ClubInviteDialog.showJoinResult(this@AppTab, result)
        }
        return true
    }

    private fun consumePendingGroupInvite(): Boolean {
        if (MySelf.name().isNullOrEmpty()) return false

        if (hasPendingGroupInvite(this)) {
            val invite = takePendingGroupInvite(this) ?: return false
            if (!invite.fromInstall) {
                GroupInviteDialog.show(this, GroupInviteDialog.forLink(invite))
                return true
            }
            lifecycleScope.launch {
                when (joinGroupByInvite(invite.groupId)) {
                    GroupJoinResult.JOINED, GroupJoinResult.ALREADY_MEMBER ->
                        GroupInviteDialog.openGroupChat(this@AppTab, invite.groupId, invite.inviterName)
                    GroupJoinResult.FULL ->
                        showToast(getString(R.string.group_invite_full), this@AppTab)
                    GroupJoinResult.NOT_FOUND ->
                        showToast(getString(R.string.group_invite_gone), this@AppTab)
                    // Offline or Firestore unreachable: kept, tried again at the next resume.
                    GroupJoinResult.FAILED -> stashGroupInvite(this@AppTab, invite)
                }
            }
            return true
        }
        return false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        getParameters(intent)

        if (intent.getBooleanExtra(EXTRA_OPEN_CLUBS, false)) openClubsTab()

        debugLine("AppTab", "onCreate new Intent")

        sharing?.let { _ ->
            lifecycleScope.launch {
                handleSendIntent(intent)
            }
        }
    }

    private suspend fun handleSendIntent(intent: Intent) {
        val userId = intent.getStringExtra("userId")
        val name = intent.getStringExtra("name")
        val bio = intent.getStringExtra("bio")
        val fingerprint = intent.getStringExtra("fingerprint")
        val share = intent.getStringExtra("sharing")

        when(share){
            Share.PROFILE -> {
                if (!userId.isNullOrEmpty() && !name.isNullOrEmpty()) {
                    acquiringNewContact(userId, name, bio, fingerprint, this, supportFragmentManager)
                }
                return
            }
            Share.CONTENT -> {
                // Prefetch web metadata mentre l'utente sceglie il contatto
                if (shareType == Type.WEB && !text.isNullOrEmpty()) {
                    val url = extractUrl(text!!)
                    if (url != null) {
                        WebPreviewCache.prefetch(url, lifecycleScope)
                    }
                }

                val i = Intent(this, SelectPeersForForward::class.java)
                i.putExtra("excludedUserId", MySelf.userId())
                getPeersResult.launch(i)
                return
            }
            else -> {
                debugLine("handleSendIntent", "NULL Exception; uri = $uri, type = $shareType, text = $text")
            }
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_search -> {
                val searchEditText = findViewById<EditText>(R.id.searchEditText)
                if (isSearchOpen) {
                    closeSearch(searchEditText)
                } else {
                    openSearch(searchEditText)
                }
                return true
            }
            R.id.action_group_exit -> {
                // The same confirmations and the same operations as the group screen.
                selectedGroup?.let { group ->
                    val admin = selectedGroupAdmin
                    if (admin) {
                        showDeleteGroupDialog(this, group.userId) { runGroupExit(group.userId, true) }
                    } else {
                        showLeaveGroupDialog(this, group.userId) { runGroupExit(group.userId, false) }
                    }
                }
                return true
            }
            R.id.action_delete_contact -> {
                // The same dialog, and so the same deletion, as the contact's profile screen.
                selectedContact?.let { peer ->
                    DeletePeerDialog.newInstance(peer.userId, peer.name, peer.bio, peer.picture ?: "")
                        .show(supportFragmentManager, "deletePeer")
                }
                return true
            }
            R.id.action_forward_contact -> {
                // The same recipient picker as forwarding a contact card from a chat.
                selectedContact?.let { peer ->
                    contactToForward = peer.userId
                    val intent = Intent(this, SelectPeersForForward::class.java).apply {
                        putExtra("excludedUserId", peer.userId)
                        putExtra("contactShareMode", true)
                    }
                    forwardContactResult.launch(intent)
                }
                return true
            }
            R.id.action_options -> {
                val intent = Intent(this, OptionsActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                startActivity(intent)
                return true
            }
            R.id.action_new_contacts -> {
                val intent = Intent(this, NewPeersActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                setPreference("NewRequestNotificationShown", "false", this)

                val notificationManager = this.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                notificationManager.cancel(137)

                startActivity(intent)
                return true
            }
            android.R.id.home -> {
                return true
            }
        }

        return super.onOptionsItemSelected(item)
    }

    @androidx.annotation.OptIn(ExperimentalBadgeUtils::class)
    override fun onCreateOptionsMenu(menu: Menu?): Boolean {
        // Off every icon first: see detachNewContactBadge.
        detachNewContactBadge()

        if (selectedGroup != null) {
            // Empty until the admin check answers, so an admin is never offered "leave".
            if (selectedGroupChecked) {
                menuInflater.inflate(R.menu.main_group_selected, menu)
                menu?.findItem(R.id.action_group_exit)?.let { item ->
                    item.title = getString(if (selectedGroupAdmin) R.string.delete_group else R.string.leave_group)
                    item.icon?.setTint(android.graphics.Color.WHITE)
                }
            }
            return true
        }

        if (selectedContact != null) {
            menuInflater.inflate(R.menu.main_contact_selected, menu)
            menu?.findItem(R.id.action_delete_contact)?.icon?.setTint(android.graphics.Color.WHITE)
            menu?.findItem(R.id.action_forward_contact)?.icon?.setTint(android.graphics.Color.WHITE)
            return true
        }

        menuInflater.inflate(R.menu.main, menu)

        menu?.findItem(R.id.action_search)?.icon?.setTint(android.graphics.Color.WHITE)
        // Search looks through contacts and chats: not offered on the Clubs tab.
        menu?.findItem(R.id.action_search)?.isVisible = !clubsTabShown
        menu?.findItem(R.id.action_options)?.icon?.setTint(android.graphics.Color.WHITE)

        if (newContactBadge == null) {
            newContactBadge = BadgeDrawable.create(this)
        }

        BadgeUtils.attachBadgeDrawable(newContactBadge!!, toolbar, R.id.action_new_contacts)

        updateBadgeCount()

        return true
    }

    /**
     * The toolbar reuses its icon views when the menu is rebuilt. With search hidden (Clubs tab)
     * the add contact icon takes the first view, so after going back to Contacts the view that
     * carried the badge is the search icon, and the badge showed twice. Detaching by item id
     * cannot find that stale copy, so it comes off every action view. Posted: it runs after the
     * menu views are rebuilt and before the attach, which BadgeUtils posts as well.
     */
    @androidx.annotation.OptIn(ExperimentalBadgeUtils::class)
    private fun detachNewContactBadge() {
        val badge = newContactBadge ?: return
        toolbar.post {
            for (i in 0 until toolbar.childCount) {
                val menuView = toolbar.getChildAt(i) as? androidx.appcompat.widget.ActionMenuView ?: continue
                for (j in 0 until menuView.childCount) {
                    BadgeUtils.detachBadgeDrawable(badge, menuView.getChildAt(j))
                }
            }
        }
    }

    private fun setupRequestsListener() {
        val userId = MySelf.userId()
        if (userId.isNullOrEmpty()) return

        val db = FirebaseFirestore.getInstance()

        val requestsCollectionRef = db.collection("users").document(userId)
            .collection("requests")

        firestoreListener = requestsCollectionRef.addSnapshotListener { snapshot, error ->
            if (error != null) {
                return@addSnapshotListener
            }

            lifecycleScope.launch {
                val blockedRepo = getBlockedUserRepository(this@AppTab)
                val requests = snapshot?.documents.orEmpty().filter {
                    it.id != "received" && !blockedRepo.isBlocked(it.id)
                }

                // Auto invite mode: silently accept every incoming request instead of
                // surfacing it on the New contact requests screen. Accepted requests are
                // removed from Firestore, so the badge goes to 0. Club requests are the
                // exception: they always wait for the user, so only they are counted.
                val waiting = if (isAutoInviteEnabled(this@AppTab)) {
                    requests.filterNot { isClubRequest(it) }
                        .forEach { autoAcceptRequestDocument(it, this@AppTab) }
                    requests.filter { isClubRequest(it) }
                } else {
                    requests
                }

                val newCount = waiting.size

                if (!isFirstLoad && requestCount == 0 && newCount == 1) {
                    showNewRequestNotification()
                }

                requestCount = newCount
                isFirstLoad = false

                updateBadgeCount()
            }
        }
    }

    @androidx.annotation.OptIn(ExperimentalBadgeUtils::class)
    private fun updateBadgeCount() {
        val badge = newContactBadge ?: return

        if (requestCount > 0) {
            badge.isVisible = true
            badge.number = requestCount
        } else {
            badge.isVisible = false
            badge.clearNumber()
        }
    }

    private fun openSearch(searchEditText: EditText) {
        searchEditText.visibility = View.VISIBLE
        searchEditText.alpha = 0f
        searchEditText.translationY = -searchEditText.height.toFloat().coerceAtLeast(36f * resources.displayMetrics.density)

        searchEditText.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(250)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .setListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    searchEditText.requestFocus()
                    val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                    imm.showSoftInput(searchEditText, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }
            })
            .start()

        isSearchOpen = true
    }

    private fun closeSearch(searchEditText: EditText) {
        hideSearchResults()

        val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        imm.hideSoftInputFromWindow(searchEditText.windowToken, 0)

        searchEditText.animate()
            .alpha(0f)
            .translationY(-searchEditText.height.toFloat().coerceAtLeast(36f * resources.displayMetrics.density))
            .setDuration(200)
            .setInterpolator(android.view.animation.AccelerateInterpolator())
            .setListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    searchEditText.visibility = View.GONE
                    searchEditText.text.clear()
                    searchEditText.clearFocus()
                    searchEditText.translationY = 0f
                    searchEditText.alpha = 1f
                }
            })
            .start()

        isSearchOpen = false
    }

    private fun showNewRequestNotification() {
        showNewContactRequestNotification(App.context())
    }

    private fun showSearchResults(query: String) {
        val fragment = searchResultsFragment
            ?: (supportFragmentManager.findFragmentByTag("search_results") as? SearchResultsFragment)
                ?.also { searchResultsFragment = it }
            ?: SearchResultsFragment().also {
                searchResultsFragment = it
                supportFragmentManager.beginTransaction()
                    .add(R.id.searchContainer, it, "search_results")
                    .commit()
                // La transaction va eseguita prima di updateQuery
                supportFragmentManager.executePendingTransactions()
            }

        // The results take the place of the pages, which cannot be swiped meanwhile.
        tabPager().visibility = View.GONE
        findViewById<View>(R.id.searchContainer).visibility = View.VISIBLE

        fragment.updateQuery(query)
    }

    private fun hideSearchResults() {
        tabPager().visibility = View.VISIBLE
        findViewById<View>(R.id.searchContainer).visibility = View.GONE

        val searchFragment = searchResultsFragment ?: return

        supportFragmentManager.beginTransaction()
            .remove(searchFragment)
            .commit()
        searchResultsFragment = null
    }
}