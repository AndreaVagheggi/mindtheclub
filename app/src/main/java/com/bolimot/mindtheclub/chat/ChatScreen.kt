@file:Suppress("DEPRECATION")
package com.bolimot.mindtheclub.chat

import android.annotation.SuppressLint
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.text.util.Linkify
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.AlphaAnimation
import android.view.animation.Animation
import android.view.animation.LinearInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.Chronometer
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.menu.MenuBuilder
import androidx.cardview.widget.CardView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.view.ContentInfoCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.emoji2.bundled.BundledEmojiCompatConfig
import androidx.emoji2.text.EmojiCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.adapters.DateNavigatorAdapter
import com.bolimot.mindtheclub.adapters.MessagesAdapter
import com.bolimot.mindtheclub.adapters.TypingIndicatorAdapter
import com.bolimot.mindtheclub.contactAcquisition.MemberCard
import com.bolimot.mindtheclub.contactAcquisition.MemberProfileExchange
import com.bolimot.mindtheclub.contactAcquisition.NewPeerDialog
import com.bolimot.mindtheclub.contactAcquisition.acquiringNewContact
import com.bolimot.mindtheclub.crypto.KeyManager
import com.bolimot.mindtheclub.customViews.EmojiStickerPanel
import com.bolimot.mindtheclub.customViews.AccessibleImageButton
import com.bolimot.mindtheclub.customViews.CustomLinearLayoutManager
import com.bolimot.mindtheclub.customViews.MyCustomRecyclerView
import com.bolimot.mindtheclub.customViews.RichEditText
import com.bolimot.mindtheclub.customViews.SlideUpItemAnimator
import com.bolimot.mindtheclub.database.message.Message
import com.bolimot.mindtheclub.database.peer.Peer
import com.bolimot.mindtheclub.dialogs.ClubInviteDialog
import com.bolimot.mindtheclub.functions.ClubInvite
import com.bolimot.mindtheclub.functions.ClubJoinResult
import com.bolimot.mindtheclub.functions.getClubViewModel
import com.bolimot.mindtheclub.functions.joinClubByLink
import com.bolimot.mindtheclub.functions.parseClubInvite
import com.bolimot.mindtheclub.dialogs.GroupInviteDialog
import com.bolimot.mindtheclub.dialogs.dialogInitialOf
import com.bolimot.mindtheclub.dialogs.fitMtcDialogWindow
import com.bolimot.mindtheclub.dialogs.popInOnShow
import com.bolimot.mindtheclub.dialogs.showClubbyDisclosure
import com.bolimot.mindtheclub.dialogs.showMtcMessageDialog
import com.bolimot.mindtheclub.assistant.AiAssistant
import com.bolimot.mindtheclub.functions.buildMultiImagePreview
import com.bolimot.mindtheclub.functions.copyUri
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.DisappearingSweep
import com.bolimot.mindtheclub.functions.DisappearingTimer
import com.bolimot.mindtheclub.functions.emptyString
import com.bolimot.mindtheclub.functions.ensureCallPermissions
import com.bolimot.mindtheclub.functions.extractUrl
import com.bolimot.mindtheclub.functions.fetchWebsiteInfo
import com.bolimot.mindtheclub.functions.getFileDetailFromType
import com.bolimot.mindtheclub.functions.NoteToSelf
import com.bolimot.mindtheclub.functions.CallPermission
import com.bolimot.mindtheclub.functions.Support
import com.bolimot.mindtheclub.functions.PeerIdentityChange
import com.bolimot.mindtheclub.functions.getMessageRepository
import com.bolimot.mindtheclub.functions.getPeerViewModel
import com.bolimot.mindtheclub.functions.isGroupAdmin
import com.bolimot.mindtheclub.tools.NO_PICTURE
import com.bolimot.mindtheclub.functions.getPreference
import com.bolimot.mindtheclub.database.reaction.ReactionManager
import com.bolimot.mindtheclub.functions.guid
import com.bolimot.mindtheclub.functions.isFileType
import com.bolimot.mindtheclub.functions.makeContent
import android.content.ActivityNotFoundException
import android.webkit.MimeTypeMap
import com.bolimot.mindtheclub.functions.loadBitmap
import com.bolimot.mindtheclub.functions.safeUrl
import com.bolimot.mindtheclub.functions.SENT_IMAGE_QUALITY
import com.bolimot.mindtheclub.functions.saveBitmapFromUri
import com.bolimot.mindtheclub.functions.setPreference
import com.bolimot.mindtheclub.functions.showToast
import com.bolimot.mindtheclub.functions.startBlinkingAnimation
import com.bolimot.mindtheclub.functions.toImage
import com.bolimot.mindtheclub.functions.typeHasImageAttached
import com.bolimot.mindtheclub.functions.vectorToBitmap
import com.bolimot.mindtheclub.notifications.MessageReceivedNotification
import com.bolimot.mindtheclub.sending.cancelIncomingTransfer
import com.bolimot.mindtheclub.sending.cancelOutgoingSend
import com.bolimot.mindtheclub.sending.refuseIncomingGroupTransfer
import com.bolimot.mindtheclub.sending.forwardAudio
import com.bolimot.mindtheclub.sending.forwardText
import com.bolimot.mindtheclub.sending.forwardWeb
import com.bolimot.mindtheclub.sending.notifyGroupTyping
import com.bolimot.mindtheclub.sending.notifyRemotePeer
import com.bolimot.mindtheclub.sending.sendObject
import com.bolimot.mindtheclub.sending.sendReaction
import com.bolimot.mindtheclub.sending.sendText
import com.bolimot.mindtheclub.sharing.WebPreviewCache
import com.bolimot.mindtheclub.sharing.shareContent
import com.bolimot.mindtheclub.start.BaseActivity
import com.bolimot.mindtheclub.tools.Broadcast
import com.bolimot.mindtheclub.tools.MtcSticker
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.views.GroupCall
import com.bolimot.mindtheclub.voip.GroupCallService
import com.bolimot.mindtheclub.webrtc.group.GroupCallConfig
import com.bolimot.mindtheclub.webrtc.group.GroupCallManager
import com.bolimot.mindtheclub.tools.Notify
import com.bolimot.mindtheclub.tools.Status
import com.bolimot.mindtheclub.tools.SubType
import com.bolimot.mindtheclub.tools.Type
import com.bolimot.mindtheclub.viewModel.MessageViewModel
import com.bolimot.mindtheclub.viewModel.MessageViewModelFactory
import com.bolimot.mindtheclub.viewModel.ViewModelProviderHolder
import com.bolimot.mindtheclub.views.AppTab
import com.bolimot.mindtheclub.views.EditClub
import com.bolimot.mindtheclub.views.ImagesTab
import com.bolimot.mindtheclub.views.PeerView
import com.bolimot.mindtheclub.views.VideoTab
import com.bolimot.mindtheclub.voip.startCall
import com.bumptech.glide.Glide
import android.graphics.drawable.Drawable
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomappbar.BottomAppBar
import com.google.android.material.floatingactionbutton.FloatingActionButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.Timer
import java.util.TimerTask
import java.util.concurrent.Executors

@Suppress("PrivatePropertyName")
class ChatScreen : BaseActivity(), MessagesAdapter.OnItemClickListener {
    companion object {
        var shouldFinish = false
    }

    private lateinit var messagesAdapter: MessagesAdapter
    private lateinit var rootLayout: ConstraintLayout
    private lateinit var recyclerView: MyCustomRecyclerView
    private lateinit var chatLayoutBackground: LinearLayout
    private lateinit var lockingView: CardView
    private lateinit var editText: RichEditText
    private lateinit var attach: ImageButton
    private lateinit var emojiButton: ImageButton
    private lateinit var emojiPanel: EmojiStickerPanel
    private lateinit var camera: ImageButton
    private lateinit var recordingView: CardView
    private lateinit var microphone: AccessibleImageButton
    private lateinit var microphoneActive: AccessibleImageButton
    private lateinit var blinkAnimation: Animation
    private lateinit var sendButton: ImageButton
    private lateinit var cancelButton: ImageButton
    private lateinit var stopRecording: ImageButton
    private lateinit var rewind: ImageButton
    private lateinit var recordingImage: ImageView
    private lateinit var upIcon: ImageView
    private lateinit var gotoBottom: FloatingActionButton
    private lateinit var bottomAppBar: BottomAppBar
    private lateinit var remoteUserId: String
    private lateinit var name: String
    private lateinit var peerPicturePath: String
    private lateinit var replyId: String
    private lateinit var messageViewModel: MessageViewModel
    private lateinit var recordingChronometer: Chronometer
    private lateinit var executor: java.util.concurrent.ExecutorService
    private lateinit var filePickerLauncher: ActivityResultLauncher<Array<String>>
    private lateinit var bottomControlsContainer: LinearLayout
    private lateinit var attachImage: Button
    private lateinit var attachVideo: Button
    private lateinit var attachFile: Button
    private lateinit var attachContact: Button
    private lateinit var typingIndicatorAdapter: TypingIndicatorAdapter
    private lateinit var peerViewLauncher: ActivityResultLauncher<Intent>

    private var mediaRecorder: MediaRecorder? = null
    private var reactionBarView: View? = null
    private var audioFilePath: String? = null
    private var isToggledMenu = false
    private var isRecording = false
    private var isLocked = false
    private var forwardImages = false
    private var originalMenuRes = R.menu.chat
    private var toggledMenuRes: Int? = null
    private var nameAttached: String? = null
    private var textAttached: String? = null
    private var subType: String? = null
    private var type: String? = null
    private var textToForward: String? = null
    private var webUrl: String? = null
    private var nameToForward: String? = null
    private var messageToForward: Message? = null
    private var imageUrl: String = ""
    private var webTitle: String = ""
    private var webDescription: String = ""
    private var text: String = emptyString()
    private val handler = Handler(Looper.getMainLooper())
    private var lockToBottom = true
    private var keyboardIsVisible = false
    private var typingTimer: Timer? = null
    private var isCurrentlyTyping = false
    private val typingTimeoutMs = 2000L
    private var incomingMessage = false
    private var hideToolbarRunnable: Runnable? = null
    private var isToolbarVisible = false
    private val hideToolbarHandler = Handler(Looper.getMainLooper())
    private var isAtBottom = true
    private var initialLoadComplete = false
    private val TOOLBAR_HIDE_DELAY = 5000L
    private var peerPicture: Bitmap? = null
    private var dateNavigatorView: View? = null
    private var isSearchOpen = false
    private var targetMessageId: String? = null
    private val typingWatchdogRunnable = Runnable { typingIndicatorAdapter.stopTyping() }
    private val typingWatchdogMs = 8000L
    private var webPreviewDismissed = false
    private var pendingCaptionText: String? = null
    private var isAssistantChat = false

    private fun listenToRemoteCallEvents(){
        val intentFilter = IntentFilter()
        intentFilter.addAction(Broadcast.ACTION_START_TYPING)
        intentFilter.addAction(Broadcast.ACTION_STOP_TYPING)
        intentFilter.addAction(Broadcast.ACTION_FINISH_CALL)

        debugLine("ChatScreen", "Listening to remote call events")

        LocalBroadcastManager.getInstance(this).registerReceiver(
            remoteCallEventsReceiver,
            intentFilter
        )
    }

    private val remoteCallEventsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            debugLine("ChatScreen", "Call control received: ${intent.action}")

            val incomingUserId = intent.getStringExtra("userId")
            val incomingGroupId = intent.getStringExtra("chatGroupId")

            val isRelevant = if (remoteUserId.startsWith("group")) {
                !incomingGroupId.isNullOrEmpty() && incomingGroupId == remoteUserId
            } else {
                incomingUserId == remoteUserId
            }
            if (!isRelevant) return

            when (intent.action) {
                Broadcast.ACTION_START_TYPING -> {
                    handler.removeCallbacks(typingWatchdogRunnable)
                    handler.postDelayed(typingWatchdogRunnable, typingWatchdogMs)
                    // The insert MUST stay synchronous, before the scroll below, exactly
                    // like the old setTyping(true). The first identity version moved it
                    // inside the peer lookup coroutine: the smooth scroll ran first, the
                    // insert landed mid animation, and a ghost copy of an old bubble
                    // stayed painted over the list (12 Aug, Black's phone). Identity is
                    // resolved after and only retouches the row in place.
                    typingIndicatorAdapter.setTyping(incomingUserId)
                    if (remoteUserId.startsWith("group") && !incomingUserId.isNullOrEmpty()) {
                        lifecycleScope.launch {
                            val identity = MemberProfileExchange.resolve(
                                applicationContext, incomingUserId, remoteUserId
                            )
                            typingIndicatorAdapter.updateTyperIdentity(
                                incomingUserId,
                                identity.displayName,
                                identity.picture?.takeIf { it != NO_PICTURE }
                            )
                        }
                    }
                    if (!recyclerView.canScrollVertically(1)) {
                        recyclerView.smoothScrollToPosition(0)
                    } else {
                        // Reader is above the bottom: the bubble inserts below the
                        // viewport, invisibile (12 Aug log, typing at firstVisible=2).
                        // Light the FAB like a new message does, never steal the scroll.
                        setGotoBottomFAB(Status.HIGHLIGHT)
                    }
                }

                Broadcast.ACTION_STOP_TYPING -> {
                    handler.removeCallbacks(typingWatchdogRunnable)
                    typingIndicatorAdapter.stopTyping(incomingUserId)
                }

                Broadcast.ACTION_FINISH_CALL -> {
                    debugLine("ChatScreen", "Call finished, closing the App")
                    finishAndRemoveTask()
                }
            }
        }
    }

    override fun shouldApplyBottomInsetPadding(): Boolean {
        return true
    }

    /**
     * WhatsApp behaviour: the camera stays available while the composer is empty, keyboard
     * open or not. It steps aside only once the user starts typing.
     */
    private fun updateCameraVisibility() {
        if (isAssistantChat || isRecording) return

        camera.visibility = if (editText.text.isNullOrEmpty()) {
            ImageButton.VISIBLE
        } else {
            ImageButton.INVISIBLE
        }
    }

    override fun onImeVisibilityChanged(visible: Boolean) {
        if (visible) {
            keyboardIsVisible = true
        } else {
            keyboardIsVisible = false
            if (!isAssistantChat && editText.text.isNullOrEmpty()) {
                microphone.visibility = ImageButton.VISIBLE
            }
            editText.setRichContentEnabled(true)
        }
        updateCameraVisibility()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)

        if (::remoteUserId.isInitialized) {
            outState.putString("KEY_REMOTE_USER_ID", remoteUserId)
            outState.putString("KEY_NAME", name)
            outState.putString("KEY_PICTURE_PATH", peerPicturePath)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState != null) {
            remoteUserId = savedInstanceState.getString("KEY_REMOTE_USER_ID")
                ?: throw IllegalStateException("Activity restored without a remoteUserId.")
            name = savedInstanceState.getString("KEY_NAME")
                ?: throw IllegalStateException("Activity restored without a name.")
            peerPicturePath = savedInstanceState.getString("KEY_PICTURE_PATH") ?: ""

        } else {
            remoteUserId = intent?.getStringExtra("userId")
                ?: throw IllegalArgumentException("ChatScreen must be started with a 'userId' extra.")

            name = intent?.getStringExtra("name")
                ?: runBlocking(Dispatchers.IO) {
                    val userId = intent?.getStringExtra("userId") ?: ""
                    getPeerViewModel().getPeer(userId)?.name ?: ""
                }

            peerPicturePath = intent?.getStringExtra("picture")
                ?: runBlocking(Dispatchers.IO) {
                    getPeerViewModel().getPeer(remoteUserId)?.picture ?: ""
                }

            targetMessageId = intent?.getStringExtra("targetMessageId")
        }

        isAssistantChat = AiAssistant.isAssistant(remoteUserId)

        // The call buttons follow the "Audio and video calls" switch of both sides: rebuilt on
        // every change, and each time the chat comes back (from the contact screen, say).
        if (!remoteUserId.startsWith("group")) {
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    CallPermission.changes.collect { invalidateOptionsMenu() }
                }
            }
        }

        text = intent?.getStringExtra("text") ?: emptyString()
        val bio = intent?.getStringExtra("bio")

        peerPicture = if (remoteUserId.startsWith("group")) {
            vectorToBitmap(this, R.drawable.group_placeholder)
        } else if (peerPicturePath.isNotEmpty()) {
            loadBitmap(peerPicturePath.toUri(), this)
        } else {
            null
        }

        if (remoteUserId.startsWith("group")) {
            loadGroupPicture()
        }

        filePickerLauncher = registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri: Uri? ->
            uri?.let {
                handleSelectedFile(it)
            }
        }

        val messageRepository = getMessageRepository(this)

        val factory = MessageViewModelFactory(
            Application(),
            messageRepository,
            MySelf.userId()!!,
            remoteUserId
        )
        messageViewModel = ViewModelProvider(this, factory)[MessageViewModel::class.java]

        ViewModelProviderHolder.messageViewModel = messageViewModel

        // Disappearing messages: while this chat is on screen, a message goes the moment its
        // deadline passes, whatever WorkManager does in the background. Waits for the next
        // deadline of this chat, sweeps, and waits again (the sweep changes the table, the query
        // emits the following deadline). A chat with no deadline only listens.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                DisappearingSweep.observeNextExpiryForChat(applicationContext, remoteUserId)
                    .collectLatest { next ->
                        if (next == null) return@collectLatest
                        val wait = next - System.currentTimeMillis()
                        if (wait > 0) delay(wait)
                        DisappearingSweep.sweep(applicationContext)
                    }
            }
        }

        setContentView(R.layout.screen_chat)

        rootLayout = findViewById(R.id.root_layout)

        // Joined a moment ago through an install link: say so, with Leave.
        if (remoteUserId.startsWith("group")) {
            GroupInviteDialog.showJoinedNotice(this, rootLayout, remoteUserId, name)
        }

        val toolbar: MaterialToolbar = findViewById(R.id.toolbar)

        val searchContainer = findViewById<LinearLayout>(R.id.searchContainer)
        val searchEditText = findViewById<EditText>(R.id.searchEditText)
        val searchClose = findViewById<ImageButton>(R.id.searchClose)

        searchEditText.setCompoundDrawablesRelativeWithIntrinsicBounds(
            R.drawable.ic_search, 0, 0, 0
        )

        searchEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) {
                val clearIcon = if (s.isNullOrEmpty()) null
                else ContextCompat.getDrawable(this@ChatScreen, R.drawable.ic_clear)
                searchEditText.setCompoundDrawablesRelativeWithIntrinsicBounds(
                    ContextCompat.getDrawable(this@ChatScreen, R.drawable.ic_search),
                    null, clearIcon, null
                )
                messageViewModel.setSearchQuery(s?.toString().orEmpty())
            }
        })

        searchEditText.setOnTouchListener(object : View.OnTouchListener {
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                if (event.action == MotionEvent.ACTION_UP) {
                    val clearDrawable = searchEditText.compoundDrawablesRelative[2]
                    if (clearDrawable != null) {
                        val clearButtonStart = searchEditText.width - searchEditText.paddingEnd - clearDrawable.intrinsicWidth
                        if (event.x >= clearButtonStart) {
                            searchEditText.text.clear()
                            v.performClick()
                            return true
                        }
                    }
                }
                return false
            }
        })

        searchEditText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(searchEditText.windowToken, 0)
                true
            } else false
        }

        searchClose.setOnClickListener {
            closeSearch(searchContainer, searchEditText)
        }
        sendButton = findViewById(R.id.send)
        cancelButton = findViewById(R.id.cancel)
        stopRecording = findViewById(R.id.cancelRecording)
        rewind = findViewById(R.id.rewind)
        attach = findViewById(R.id.attach)
        emojiButton = findViewById(R.id.emojiButton)
        emojiPanel = findViewById(R.id.emojiPanel)
        camera = findViewById(R.id.camera)
        upIcon = findViewById(R.id.up)
        recordingImage = findViewById(R.id.recordingImage)
        gotoBottom = findViewById(R.id.gotoBottom)
        microphone = findViewById(R.id.microphone)
        microphoneActive = findViewById(R.id.microphone_active)
        editText = findViewById(R.id.editTextMessage)
        recyclerView = findViewById(R.id.recyclerView)
        bottomAppBar = findViewById(R.id.bottomAppBar)
        recordingView = findViewById(R.id.recordingView)
        chatLayoutBackground = findViewById(R.id.chat_layout_background)
        lockingView = findViewById(R.id.locking_view)
        recordingChronometer = findViewById(R.id.recordingChronometer)
        bottomControlsContainer = findViewById(R.id.bottom_controls_container)
        attachImage = findViewById(R.id.attach_image)
        attachVideo = findViewById(R.id.attach_video)
        attachFile = findViewById(R.id.attach_file)
        attachContact = findViewById(R.id.attach_contact)

        if (isAssistantChat) {
            // L'assistente capisce solo testo: no attachments, no voice notes.
            attach.visibility = ImageButton.GONE
            camera.visibility = ImageButton.GONE
            microphone.visibility = ImageButton.GONE
            showAssistantDisclosureIfNeeded()
        }

        val richContentListener = object : RichEditText.OnRichContentListener {
            override fun onRichContentInserted(content: ContentInfoCompat): ContentInfoCompat? {
                handlePasteContent(content)
                return null
            }
        }

        attachImage.setOnClickListener{
            cancelHideToolbarTimer()
            hideToolbarWithAnimation()

            // Typed text goes to the Send screen as caption
            pendingCaptionText = editText.text?.toString()?.takeIf { it.isNotBlank() }

            val intent = Intent(this, ImagesTab::class.java).apply {
                putExtra("multipleSelection", true)
            }
            getImageResult.launch(intent)
        }

        attachVideo.setOnClickListener{
            cancelHideToolbarTimer()
            hideToolbarWithAnimation()

            // Typed text goes to the Send screen as caption
            pendingCaptionText = editText.text?.toString()?.takeIf { it.isNotBlank() }

            val intent = Intent(this, VideoTab::class.java).apply {
                putExtra("multipleSelection", false)
            }
            getVideoResult.launch(intent)
        }

        attachFile.setOnClickListener{
            cancelHideToolbarTimer()
            hideToolbarWithAnimation()

            // Typed text goes to the Send screen as caption
            pendingCaptionText = editText.text?.toString()?.takeIf { it.isNotBlank() }

            showFilePicker()
        }

        attachContact.setOnClickListener {
            cancelHideToolbarTimer()
            hideToolbarWithAnimation()

            messageToForward = Message(0,"","","","","",0,"","","","",Type.CONTACT,"",0L,"","")

            val intent = Intent(this@ChatScreen, SelectPeersForForward::class.java)
            intent.putExtra("excludedUserId", remoteUserId)
            // Picking which contact to send: exclude groups + AI + note-to-self.
            intent.putExtra("contactShareMode", true)
            getPeersResult.launch(intent)
        }

        editText.setOnRichContentListener(richContentListener)

        editText.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                s?.getSpans(0, s.length, URLSpan::class.java)?.forEach { span ->
                    s.removeSpan(span)
                }

                s?.let {
                    Linkify.addLinks(it, Linkify.WEB_URLS)
                }

                editText.movementMethod = LinkMovementMethod.getInstance()

                s?.toString()?.let { text ->
                    if(webUrl == null && !webPreviewDismissed) {
                        webUrl = extractUrl(text)
                        if (webUrl != null) {
                            showPlaceholder()
                            CoroutineScope(Dispatchers.Main).launch {
                                imageUrl = ""
                                webTitle = ""
                                webDescription = ""
                                val websiteInfo = fetchWebsiteInfo(webUrl!!, this@ChatScreen)

                                imageUrl = websiteInfo.imageUrl
                                webTitle = websiteInfo.title
                                webDescription = websiteInfo.description

                                updateUI(webTitle, webDescription, imageUrl)
                            }
                        }
                    }

                    if (webPreviewDismissed && extractUrl(text) == null) {
                        webPreviewDismissed = false
                    }
                }
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (s.isNullOrEmpty()) {
                    sendButton.visibility = ImageButton.INVISIBLE
                    if (!isAssistantChat) microphone.visibility = ImageButton.VISIBLE

                    stopTyping()
                } else {
                    sendButton.visibility = ImageButton.VISIBLE
                    microphone.visibility = ImageButton.INVISIBLE

                    handleTypingState()
                }

                // attach stays visible, camera hides only once there is text (WhatsApp)
                updateCameraVisibility()
            }

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        })

        microphone.setOnTouchListener(micTouchListener)
        microphone.setOnClickListener { }

        stopRecording.setOnClickListener {
            cancelRecording()
        }

        blinkAnimation = AlphaAnimation(1.0f, 0.0f).apply {
            duration = 500
            interpolator = LinearInterpolator()
            repeatCount = Animation.INFINITE
            repeatMode = Animation.REVERSE
        }

        handleIncomingSharedText()

        if (Build.VERSION.SDK_INT < 35) {
            setKeyboardVisibilityListener(rootLayout) { isKeyboardVisible ->
                if (isKeyboardVisible) {
                    keyboardIsVisible = true

                } else {
                    keyboardIsVisible = false

                    if (!isAssistantChat && editText.text.isNullOrEmpty()) {
                        microphone.visibility = ImageButton.VISIBLE
                    }
                    editText.setRichContentEnabled(true)
                }
                updateCameraVisibility()
            }
        }

        val profilePic: ImageView = findViewById(R.id.profilePic)
        peerPicture?.let {
            profilePic.setImageBitmap(peerPicture)
        }

        findViewById<TextView>(R.id.name).text = name

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.appBarLayout)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            v.setPadding(v.paddingLeft, bars.top, v.paddingRight, v.paddingBottom)
            insets
        }

        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val chatBackground = ContextCompat.getDrawable(this, R.drawable.chat_background) as BitmapDrawable
        chatBackground.alpha = 20
        rootLayout.background = chatBackground

        peerViewLauncher =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                if (result.resultCode == RESULT_OK) {
                    finish()
                }
            }

        messagesAdapter = MessagesAdapter(this, this, messageRepository )

        // Bubbles of a non contact member show "Member" until their profile arrives: redraw them
        // when it does. drop(1) skips the value already there when the chat opens.
        if (remoteUserId.startsWith("group")) {
            lifecycleScope.launch {
                MemberProfileExchange.changes(applicationContext).drop(1).collect {
                    messagesAdapter.notifyItemRangeChanged(0, messagesAdapter.itemCount)
                }
            }
        }

        typingIndicatorAdapter = TypingIndicatorAdapter()

        recyclerView.apply {
            layoutManager = CustomLinearLayoutManager(this@ChatScreen).apply {
                stackFromEnd = false
                reverseLayout = true
            }
            adapter = ConcatAdapter(typingIndicatorAdapter, messagesAdapter)
            visibility = View.INVISIBLE
        }

        messagesAdapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) {
                if (!initialLoadComplete) return

                // The typer's message has landed: drop the typing bubble in this same layout
                // pass. Left to the sender's stopTyping, which arrives a moment later, the
                // message first slid in above the bubble pushing the chat up, then the bubble
                // vanished and the chat fell back down: the "flip" (Romy, 5 Nov 2026).
                if (positionStart == 0) {
                    messagesAdapter.peek(0)
                        ?.takeIf { it.fromUserId != MySelf.userId() }
                        ?.let { incoming ->
                            typingIndicatorAdapter.stopTyping(
                                incoming.originalSenderId?.takeIf { it.isNotEmpty() } ?: incoming.fromUserId
                            )
                        }
                }

                if (positionStart == 0 && isAtBottom) {
                    recyclerView.post {
                        recyclerView.smoothScrollToPosition(0)
                    }
                }
            }
        })

        recyclerView.itemAnimator = SlideUpItemAnimator()

        messagesAdapter.attachSwipeToReply(recyclerView)

        recyclerView.setOnTouchListener { view, _ ->
            lockToBottom = false
            recyclerView.setOnTouchListener(null)
            view.performClick()
            false
        }

        gotoBottom.setOnClickListener {
            scrollToBottom("gotoBottom FAB")
        }

        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val layoutManager = recyclerView.layoutManager as CustomLinearLayoutManager

                val firstVisiblePosition = layoutManager.findFirstVisibleItemPosition()
                if(lockToBottom && firstVisiblePosition != 0) {
                    recyclerView.scrollToPosition(0)
                }

                isAtBottom = !recyclerView.canScrollVertically(1)

                if(isAtBottom) {
                    setGotoBottomFAB(Status.INVISIBLE)
                } else {
                    if(dy < 0) setGotoBottomFAB(Status.VISIBLE)
                }
            }
        })

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (emojiPanel.isOpen) {
                    emojiPanel.close()
                    return
                }
                val intent = Intent(this@ChatScreen, AppTab::class.java)
                intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                startActivity(intent)
                finish()
            }
        })

        // A contact accepted from a shared card belongs to the contact list: leave the
        // chat and show it there, come fa back navigation.
        supportFragmentManager.setFragmentResultListener(
            NewPeerDialog.RESULT_CONTACT_ACCEPTED,
            this
        ) { _, _ ->
            val intent = Intent(this@ChatScreen, AppTab::class.java)
            intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            startActivity(intent)
            finish()
        }

        profilePic.setOnClickListener {
            val intent = Intent(this, PeerView::class.java).apply {
                putExtra("userId", remoteUserId)
                putExtra("name", name)
                putExtra("bio", bio)
                putExtra("picture", peerPicturePath)
            }

            peerViewLauncher.launch(intent)
        }

        sendButton.setOnClickListener {

            stopTyping()

            if (isRecording) {
                stopRecording()
                sendAudioFile()
                return@setOnClickListener
            }

            if (subType != SubType.REPLY) {
                replyId = ""
            }

            if (extractUrl(editText.text.toString()) != null) {
                type = Type.WEB
                replyId = imageUrl
                nameAttached = webTitle
                textAttached = webDescription
            } else {
                type = Type.TEXT
            }

            sendText(this,
                remoteUserId,
                editText,
                textAttached,
                nameAttached,
                subType,
                lifecycleScope,
                messageViewModel,
                replyId,
                type!!
            )

            textAttached = null
            nameAttached = null
            type = null
            subType = null
            replyId = ""
            webUrl = null

            findViewById<CardView>(R.id.chat_insert).visibility = View.GONE
            editText.setRichContentEnabled(true)
        }

        attach.setOnClickListener {
            if (isToolbarVisible) {
                hideToolbarWithAnimation()
                cancelHideToolbarTimer()
            } else {
                showToolbarWithAnimation()
                startHideToolbarTimer()
            }
        }

        setupEmojiPanel()

        camera.setOnClickListener {
            val intent = Intent(this, ChatCamera::class.java).apply {
                putExtra("userId", remoteUserId)
                putExtra("name", name)
                putExtra("peerPicturePath", peerPicturePath)
            }
            startActivity(intent)
        }

        lifecycleScope.launch {
            messageViewModel.messages.collectLatest { pagingData ->
                messagesAdapter.submitData(pagingData)
            }
        }

        lifecycleScope.launch {
            messagesAdapter.loadStateFlow
                .filter { it.refresh is androidx.paging.LoadState.NotLoading }
                .take(1)
                .collect {
                    recyclerView.post {
                        val lm = recyclerView.layoutManager as LinearLayoutManager
                        lm.scrollToPositionWithOffset(0, 0)
                        recyclerView.postDelayed({
                            recyclerView.visibility = View.VISIBLE
                            initialLoadComplete = true
                        }, 150)
                    }
                }
        }

        messageViewModel.getNewMessageOutEvent().observe(this) { message ->
            message?.let {
                isAtBottom = true
            }
        }

        messageViewModel.getNewMessageInEvent().observe(this) { message ->
            message?.let {
                incomingMessage = true
                lifecycleScope.launch {
                    debugLine("ChatScreen", "New message while chat open, Sending seen notification")
                    messageViewModel.sendSeenNotificationForUnseenMessages(remoteUserId = remoteUserId)
                }

                if (isAssistantChat) {
                    // The user just asked and is waiting. Typing indicator removal and
                    // reply insert land back to back here (unlike P2P, where FCM spaces
                    // them out), which can leave isAtBottom false and eat the auto-scroll.
                    isAtBottom = true
                    recyclerView.postDelayed({ scrollToBottom("assistant reply") }, 300)
                    return@let
                }

                if (recyclerView.canScrollVertically(1)) {
                    setGotoBottomFAB(Status.HIGHLIGHT)
                }
            }
        }

        messageViewModel.statusUpdate.observe(this) { (messageId, newStatus) ->
            messagesAdapter.updateMessageStatus(messageId, newStatus)
        }

        messageViewModel.reactionUpdate.observe(this) { (messageId, pill) ->
            messagesAdapter.updateMessageReaction(messageId, pill)
        }

        startHandleKeyboard()
        setupToolbarAutoHide()

        targetMessageId?.let { msgId ->
            lifecycleScope.launch {
                delay(600)
                scrollToTargetMessage(msgId)
            }
        }
    }

    private fun scrollToTargetMessage(messageId: String) {
        lockToBottom = false
        lifecycleScope.launch {
            val targetPosition = withContext(Dispatchers.IO) {
                messagesAdapter.getPositionByMessageId(messageId, remoteUserId, this@ChatScreen)
            }
            if (targetPosition != RecyclerView.NO_POSITION) {
                val lm = recyclerView.layoutManager as? LinearLayoutManager
                lm?.scrollToPositionWithOffset(targetPosition, recyclerView.height / 3)

                recyclerView.postDelayed({
                    val viewHolder = recyclerView.findViewHolderForAdapterPosition(targetPosition)
                    viewHolder?.itemView?.let { view ->
                        view.setBackgroundColor(
                            ContextCompat.getColor(this@ChatScreen, R.color.lightYellow)
                        )
                        view.postDelayed({
                            view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        }, 1500)
                    }
                }, 300)
            }
            targetMessageId = null
        }
    }

    private fun setGotoBottomFAB(status: String) {
        when (status) {
            Status.VISIBLE -> {
                gotoBottom.alpha = 0.4f
                gotoBottom.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.grey))
                gotoBottom.visibility = View.VISIBLE
            }
            Status.HIGHLIGHT -> {
                gotoBottom.alpha = 1f
                gotoBottom.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.white))
                gotoBottom.visibility = View.VISIBLE
            }
            Status.INVISIBLE -> gotoBottom.visibility = View.GONE
        }
    }

    private fun handleTypingState() {
        typingTimer?.cancel()

        if (!isCurrentlyTyping) {
            sendTypingNotification()
            isCurrentlyTyping = true
        }

        typingTimer = Timer().apply {
            schedule(object : TimerTask() {
                override fun run() {
                    runOnUiThread {
                        stopTyping()
                    }
                }
            }, typingTimeoutMs)
        }
    }

    private fun sendTypingNotification() {
        lifecycleScope.launch {
            if (remoteUserId.startsWith("group")) {
                notifyGroupTyping(remoteUserId, Notify.TYPING)
            } else {
                notifyRemotePeer(remoteUserId, "", Notify.TYPING)
            }
        }
        debugLine("ChatScreen", "Sent typing notification")
    }

    private fun stopTyping() {
        if (isCurrentlyTyping) {
            isCurrentlyTyping = false
            typingTimer?.cancel()
            typingTimer = null

            lifecycleScope.launch {
                if (remoteUserId.startsWith("group")) {
                    notifyGroupTyping(remoteUserId, Notify.STOP_TYPING)
                } else {
                    notifyRemotePeer(remoteUserId, "", Notify.STOP_TYPING)
                }
            }
            debugLine("ChatScreen", "Sent stop typing notification")
        }
    }

    /** The MTC team stays reachable when the trial has expired: that is when help is needed. */
    override fun isSubscriptionGateExempt(): Boolean =
        ::remoteUserId.isInitialized && Support.isSupport(remoteUserId)

    private fun showAssistantDisclosureIfNeeded() {
        if (getPreference(AiAssistant.DISCLOSURE_ACCEPTED_KEY, this) == "true") return

        showClubbyDisclosure(
            this,
            titleRes = R.string.assistant_disclosure_title,
            acceptRes = R.string.assistant_disclosure_accept,
            onAccept = { setPreference(AiAssistant.DISCLOSURE_ACCEPTED_KEY, "true", this) },
            onDecline = { finish() }
        )
    }

    override fun onDestroy() {
        typingTimer?.cancel()
        handler.removeCallbacksAndMessages(null)
        hideToolbarHandler.removeCallbacksAndMessages(null)
        closeDateNavigator()
        ViewModelProviderHolder.messageViewModel = null

        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()

        if (shouldFinish) {
            shouldFinish = false
            finish()
            return
        }

        listenToRemoteCallEvents()

        MessageReceivedNotification.cancel(remoteUserId)

        executor = Executors.newSingleThreadExecutor()
        val config = BundledEmojiCompatConfig(this, executor).apply {
            setReplaceAll(true)
        }

        EmojiCompat.init(config)

        lifecycleScope.launch {
            debugLine("ChatScreen", "onResume, Sending seen notification")
            messageViewModel.sendSeenNotificationForUnseenMessages(remoteUserId = remoteUserId)
        }

        if (remoteUserId.startsWith("group")) {
            loadGroupPicture()
        }

        maybeShowKeyChangeDialog()
    }

    private var keyChangeDialogShowing = false

    /**
     * Surfaces a pending identity change for this peer (reinstall or new phone, so their
     * published key no longer matches the verified one). Until the user decides, sends
     * cannot be sealed with a key they can read, so the dialog comes back on every open of
     * this chat. Accepting is the ONLY path that stores the new key: niente nell'app
     * updates a changed key silently.
     */
    private fun maybeShowKeyChangeDialog() {
        if (remoteUserId.startsWith("group")) return
        if (isAssistantChat || NoteToSelf.isNoteToSelf(remoteUserId)) return
        if (keyChangeDialogShowing) return
        if (PeerIdentityChange.pending(this, remoteUserId) == null) return

        keyChangeDialogShowing = true
        showMtcMessageDialog(
            this,
            icon = R.drawable.lock,
            title = getString(R.string.key_change_title),
            message = getString(R.string.key_change_message, name),
            confirmText = R.string.key_change_accept,
            onConfirm = {
                lifecycleScope.launch {
                    val ok = PeerIdentityChange.acceptNewIdentity(this@ChatScreen, remoteUserId)
                    keyChangeDialogShowing = false
                    if (ok) {
                        showToast(getString(R.string.key_change_accepted), this@ChatScreen)
                        // Refresh the pairing both ways: our profile reaches them sealed
                        // with the key they can now read.
                        getPeerViewModel().sendMyProfileToRemotePeer(remoteUserId)
                    } else {
                        showToast(getString(R.string.key_change_failed), this@ChatScreen)
                    }
                }
            },
            cancelText = R.string.key_change_later,
            onCancel = { keyChangeDialogShowing = false }
        ).setOnCancelListener { keyChangeDialogShowing = false }
    }

    override fun onPostResume() {
        super.onPostResume()

        Handler(Looper.getMainLooper()).postDelayed({
            lockToBottom = false
        }, 5000)
    }

    private fun loadGroupPicture() {
        lifecycleScope.launch {
            try {
                val snapshot = withContext(Dispatchers.IO) {
                    com.google.firebase.firestore.FirebaseFirestore.getInstance()
                        .collection("groups").document(remoteUserId)
                        .get().await()
                }
                val pictureUrl = snapshot.getString("picture")

                // The name too: a rename by the admin reaches nobody else, so this read (the
                // one the picture already needed) is where a member picks it up ("Cass" stayed
                // on Gio's phone after Romy renamed the group "Casa", Dec 2026).
                val groupName = snapshot.getString("name")?.trim()
                if (!groupName.isNullOrEmpty() && groupName != name) {
                    name = groupName
                    if (!isToggledMenu) findViewById<TextView>(R.id.name).text = groupName
                    withContext(Dispatchers.IO) {
                        getPeerViewModel().updatePeerName(remoteUserId, groupName)
                    }
                    debugLine("ChatScreen", "Group renamed, local name updated")
                }

                // And the description, which Notify.GROUP does not carry: a member added by a
                // contact gets it here, the first time the group chat opens.
                val description = snapshot.getString("description")?.trim().orEmpty()
                withContext(Dispatchers.IO) {
                    val peers = getPeerViewModel()
                    peers.getPeer(remoteUserId)?.takeIf { it.bio.orEmpty() != description }?.let {
                        peers.updatePeerProfile(remoteUserId, it.name, description, it.picture)
                        debugLine("ChatScreen", "Group description updated")
                    }
                }

                if (!pictureUrl.isNullOrEmpty()) {
                    val profilePic: ImageView = findViewById(R.id.profilePic)
                    Glide.with(this@ChatScreen)
                        .load(pictureUrl)
                        .placeholder(R.drawable.group_placeholder)
                        .error(R.drawable.group_placeholder)
                        .into(profilePic)

                    withContext(Dispatchers.IO) {
                        getPeerViewModel().updatePeerPicture(remoteUserId, pictureUrl)
                    }
                }
            } catch (e: Exception) {
                debugLine("ChatScreen", "Error loading group picture: ${e.message}")
            }
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(typingWatchdogRunnable)
        typingIndicatorAdapter.stopTyping()
        LocalBroadcastManager.getInstance(this).unregisterReceiver(remoteCallEventsReceiver)
        if (this::executor.isInitialized) {
            executor.shutdown()
        }
    }

    private fun showPlaceholder() {
        findViewById<CardView>(R.id.chat_insert).visibility = View.VISIBLE

        val imageView = findViewById<ImageView>(R.id.chat_imageAttached)
        imageView.visibility = View.VISIBLE

        Glide.with(this@ChatScreen)
            .load(R.drawable.blur2)
            .into(imageView)

        startBlinkingAnimation(imageView)

        // Close button, cosi' the user can dismiss the web preview
        findViewById<ImageButton>(R.id.close_with_background).apply {
            visibility = View.VISIBLE
            setOnClickListener { dismissWebPreview() }
        }
        findViewById<ImageButton>(R.id.close).visibility = View.GONE
    }

    private fun dismissWebPreview() {
        findViewById<CardView>(R.id.chat_insert).visibility = View.GONE
        findViewById<ImageButton>(R.id.close_with_background).visibility = View.GONE
        findViewById<ImageView>(R.id.chat_imageAttached).clearAnimation()

        webUrl = null
        webTitle = ""
        webDescription = ""
        imageUrl = ""
        webPreviewDismissed = true
        editText.text?.clear()
    }

    /** The button beside the message field swaps the keyboard with emojis and stickers, and back. */
    private fun setupEmojiPanel() {
        emojiPanel.setup(
            editText,
            // The assistant understands only text.
            onSticker = if (isAssistantChat) null else ::sendMtcSticker,
            onOpenChanged = { open ->
                emojiButton.setImageResource(if (open) R.drawable.ic_keyboard else R.drawable.ic_mtc_postman)
                emojiButton.contentDescription =
                    getString(if (open) R.string.keyboard else R.string.emoji_and_stickers)
            }
        )

        // On the decor view: below it the insets are already used up.
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { view, insets ->
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            emojiPanel.onKeyboardHeight((keyboard - bars).coerceAtLeast(0))
            ViewCompat.onApplyWindowInsets(view, insets)
        }

        emojiButton.setOnClickListener {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            editText.requestFocus()
            if (emojiPanel.isOpen) {
                // The panel closes by itself when the keyboard arrives.
                imm.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
            } else {
                emojiPanel.open()
                imm.hideSoftInputFromWindow(editText.windowToken, 0)
            }
        }
    }

    private fun sendMtcSticker(selected: MtcSticker) {
        lifecycleScope.launch {
            val uri = withContext(Dispatchers.IO) { selected.copyForMessage(applicationContext) } ?: return@launch
            sendObject(
                listOf(remoteUserId),
                uri.toString(),
                "", "", "",
                lifecycleScope,
                messageViewModel,
                Type.STICKER
            )
        }
    }

    private fun handlePasteContent(content: ContentInfoCompat) {
        val clip = content.clip
        val type = clip.description.getMimeType(0)

        when (type) {
            "image/png" -> {
                val targetUri = copyUri(clip.getItemAt(0).uri, this)
                sendObject(
                    listOf(remoteUserId),
                    targetUri.toString(),
                    "", "", "",
                    lifecycleScope,
                    messageViewModel,
                    Type.STICKER
                )
            }

            "image/gif" -> {
                val targetUri = copyUri(clip.getItemAt(0).uri, this)
                debugLine("handleRichContent", "targetUri: $targetUri")

                val intent = Intent(this, SendGif::class.java).apply {
                    putExtra("gifPath", targetUri.toString())
                    putExtra("peerPicturePath", listOf(peerPicturePath).joinToString(","))
                    putExtra("userId", listOf(remoteUserId).joinToString(","))
                }
                startActivity(intent)
            }

            else -> {
                val plainText = clip.getItemAt(0).text.toString()
                editText.setText(plainText)
                editText.setSelection(plainText.length)

                editText.isFocusable = true
                editText.isFocusableInTouchMode = true

                editText.postDelayed({
                    editText.requestFocus()
                    val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                    imm.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
                }, 300)
            }
        }
    }

    private fun scrollToBottom(reason: String = "unspecified") {
        // Logged here, at the origin: the post below erases the real caller from the
        // stack, so the ScrollProbe alone cannot tell the FAB from the keyboard listener.
        // This line plus the probe line name both the site and the effect.
        debugLine("ScrollProbe", "scrollToBottom requested, reason=$reason, firstVisible=${(recyclerView.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition()}")
        recyclerView.post {
            val lm = recyclerView.layoutManager as LinearLayoutManager
            lm.scrollToPositionWithOffset(0, 0)
            recyclerView.post {
                if (recyclerView.canScrollVertically(1)) {
                    lm.scrollToPositionWithOffset(0, 0)
                }
            }
        }
    }

    private fun startHandleKeyboard() {
        recyclerView.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom ->
            // Only chase the resize when the user was already at the bottom.
            // Unconditional, this yanked a reader away from older messages every time the
            // RecyclerView got shorter, and it shrinks for more reasons than the keyboard:
            // the composer growing a line, insets, the 12 Aug log caught it firing at
            // firstVisible=2 while a reply was being typed. WhatsApp behaviour: the
            // keyboard never steals your place.
            if (bottom < oldBottom && isAtBottom) {
                recyclerView.post {
                    scrollToBottom("keyboard/layout shrink")
                }
            }
        }
    }

    override fun getExtraData(): Map<String, String?> {
        return mapOf("userId" to remoteUserId)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingSharedText()
    }

    private fun handleIncomingSharedText() {
        val newText = intent?.getStringExtra("text") ?: emptyString()

        if (newText.isNotEmpty()) {
            intent?.removeExtra("text")

            val detectedUrl = extractUrl(newText)
            val textToPaste = detectedUrl ?: newText

            if (detectedUrl != null) {
                // webUrl BEFORE setText, so the TextWatcher's afterTextChanged sees it
                // non null and skips its own fetchWebsiteInfo call
                webUrl = detectedUrl

                editText.setText(textToPaste)
                editText.setSelection(textToPaste.length)

                showPlaceholder()

                lifecycleScope.launch {
                    val cached = WebPreviewCache.consume(detectedUrl)
                    if (cached != null) {
                        imageUrl = cached.imageUrl
                        webTitle = cached.title
                        webDescription = cached.description
                        updateUI(webTitle, webDescription, imageUrl)
                    } else {
                        val info = fetchWebsiteInfo(detectedUrl, this@ChatScreen)
                        imageUrl = info.imageUrl
                        webTitle = info.title
                        webDescription = info.description
                        updateUI(webTitle, webDescription, imageUrl)
                    }
                }
            } else {
                val clipData = ClipData.newPlainText("label", textToPaste)
                val contentInfo = ContentInfoCompat.Builder(clipData, ContentInfoCompat.SOURCE_CLIPBOARD).build()

                if (::editText.isInitialized) {
                    handlePasteContent(contentInfo)
                }
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu?): Boolean {
        val menuRes = if (isToggledMenu && toggledMenuRes != null) {
            toggledMenuRes!!
        } else {
            originalMenuRes
        }
        menuInflater.inflate(menuRes, menu)

        menu?.let {
            try {
                val method = it.javaClass.getDeclaredMethod(
                    "setOptionalIconsVisible",
                    Boolean::class.javaPrimitiveType
                )
                method.isAccessible = true
                method.invoke(it, true)
            } catch (_: Exception) { }
        }

        if (remoteUserId.startsWith("group")) {
            menu?.findItem(R.id.phone_call)?.isVisible = false
            // The video button stays: in a group it starts a group call instead of the
            // 1:1 one, which is the only reason it used to be hidden.
            menu?.findItem(R.id.video_call)?.isVisible = !isToggledMenu
            menu?.findItem(R.id.calendar)?.isVisible = !isToggledMenu
        }

        // The MTC team is reached in writing only: no calls to the support phone.
        if (isAssistantChat || NoteToSelf.isNoteToSelf(remoteUserId) || Support.isSupport(remoteUserId)) {
            menu?.findItem(R.id.phone_call)?.isVisible = false
            menu?.findItem(R.id.video_call)?.isVisible = false
        }

        // Calls switched off with this contact, on this phone or on theirs (contact screen).
        if (!remoteUserId.startsWith("group") && !CallPermission.canCall(remoteUserId)) {
            menu?.findItem(R.id.phone_call)?.isVisible = false
            menu?.findItem(R.id.video_call)?.isVisible = false
        }

        menu?.findItem(R.id.action_search)?.isVisible = !isToggledMenu

        // Disappearing messages: not in the selection menus, nor for Clubby, Note to self and
        // the MTC team chat.
        menu?.findItem(R.id.disappearing)?.isVisible =
            !isToggledMenu && DisappearingTimer.isAvailableFor(remoteUserId)

        return true
    }

    /**
     * Disappearing messages for this chat: Off, 24 hours, 7 days, 90 days (docs/disappearing-messages.md).
     * The current value is read first; choosing it again changes nothing and announces nothing.
     *
     * The shared MtcDialog look (dialog_disappearing.xml), in the neutral colours of the admin
     * dialog since the choice can be changed back: the chat's picture or initial with a timer
     * badge, its name, one row per choice, Cancel and Save. Picture as the other MtcDialogs take
     * it: the local row, shown only when it decodes, otherwise the initial stays.
     *
     * In a group only an admin changes it (one or more, roles from groups/{id}.members through
     * isGroupAdmin). Anyone else, or anyone whose role cannot be read (offline with no cache),
     * sees the current setting read only: rows disabled, the admin only line in the info box,
     * Close instead of Cancel and no Save. This is the only gate: receiving phones accept a
     * change from any member, because a phone that cannot read the roles would otherwise refuse
     * an admin's change and the group would split on two timers.
     */
    private fun showDisappearingDialog() {
        val chatId = remoteUserId
        lifecycleScope.launch {
            val current = DisappearingTimer.current(applicationContext, chatId)
            val choices = DisappearingTimer.choices()
            val canChange = !chatId.startsWith("group") || isGroupAdmin(chatId)
            val picture = try {
                getPeerViewModel().getPeer(chatId)?.picture
            } catch (e: Exception) {
                debugLine("ChatScreen", "Peer lookup for the disappearing dialog failed: ${e.message}")
                null
            }
            if (isFinishing || isDestroyed) return@launch

            val view = layoutInflater.inflate(R.layout.dialog_disappearing, null, false)
            val dialog = AlertDialog.Builder(this@ChatScreen).setView(view).create()

            view.findViewById<TextView>(R.id.disappearingName).text = name
            view.findViewById<TextView>(R.id.dialogInitial).text = dialogInitialOf(name)
            if (!picture.isNullOrBlank() && picture != NO_PICTURE) {
                val pictureView = view.findViewById<ImageView>(R.id.disappearingPic)
                try {
                    pictureView.setImageURI(picture.toUri())
                } catch (e: Exception) {
                    debugLine("ChatScreen", "Disappearing dialog picture not readable: ${e.message}")
                }
                if (pictureView.drawable != null) pictureView.visibility = View.VISIBLE
            }

            val group = view.findViewById<RadioGroup>(R.id.disappearing_choices)
            choices.forEachIndexed { index, seconds ->
                val row = layoutInflater.inflate(
                    R.layout.dialog_disappearing_choice, group, false
                ) as RadioButton
                row.id = View.generateViewId()
                row.tag = index
                row.text = DisappearingTimer.choiceLabel(this@ChatScreen, seconds)
                row.isChecked = seconds == current
                row.isEnabled = canChange
                group.addView(row)
            }

            if (!canChange) {
                view.findViewById<TextView>(R.id.disappearingNote).setText(R.string.disappearing_admin_only)
                view.findViewById<TextView>(R.id.dialogCancel).setText(R.string.close)
                view.findViewById<View>(R.id.dialogConfirm).visibility = View.GONE
            }

            view.findViewById<View>(R.id.dialogConfirm).setOnClickListener {
                val checked = group.findViewById<RadioButton>(group.checkedRadioButtonId)
                val chosen = (checked?.tag as? Int)?.let { choices.getOrNull(it) }
                dialog.dismiss()
                if (chosen == null || chosen == current) return@setOnClickListener
                lifecycleScope.launch {
                    try {
                        DisappearingTimer.setByMe(applicationContext, chatId, chosen) { line ->
                            messageViewModel.insert(line)
                        }
                    } catch (e: Exception) {
                        debugLine("ChatScreen", "Disappearing timer change failed: ${e.message}")
                    }
                }
            }
            view.findViewById<View>(R.id.dialogCancel).setOnClickListener { dialog.dismiss() }

            popInOnShow(dialog, view.findViewById(R.id.dialogHero))
            dialog.show()
            fitMtcDialogWindow(dialog)
        }
    }

    /**
     * Starts a group call with people chosen from this group.
     *
     * Mai implicito. A group can hold sixty odd people while the room seats eight, so
     * ringing everyone would be impossible and rude: the picker asks who, exactly as
     * WhatsApp does inside a group. The membership list comes from Firestore rather than
     * the local peers, because a member added on another phone must still be callable.
     */
    private fun startGroupVideoCall() {
        if (GroupCallManager.isBusy()) {
            showToast(getString(R.string.group_call_ongoing), this)
            return
        }
        if (!GroupCallManager.canUseGroupCalls(this)) {
            showToast(getString(R.string.group_call_no_allowance), this)
            return
        }

        lifecycleScope.launch {
            val members = withContext(Dispatchers.IO) {
                try {
                    val snapshot = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                        .collection("groups").document(remoteUserId)
                        .get().await()
                    @Suppress("UNCHECKED_CAST")
                    (snapshot.get("members") as? Map<String, Any>)?.keys?.toList().orEmpty()
                } catch (e: Exception) {
                    debugLine("ChatScreen", "Could not read group members: ${e.message}")
                    emptyList()
                }
            }

            val callable = members.filter { it != MySelf.userId() }
            if (callable.isEmpty()) {
                showToast(getString(R.string.group_call_no_members), this@ChatScreen)
                return@launch
            }

            val intent = Intent(this@ChatScreen, SelectPeersForGroup::class.java).apply {
                putStringArrayListExtra(SelectPeersForGroup.EXTRA_INCLUDED, ArrayList(callable))
                putExtra(
                    SelectPeersForGroup.EXTRA_MAX_SELECTION,
                    GroupCallConfig.MAX_PARTICIPANTS - 1
                )
                putExtra(
                    SelectPeersForGroup.EXTRA_TITLE,
                    getString(R.string.group_call_who_to_call)
                )
            }
            groupCallPickerResult.launch(intent)
        }
    }

    private val groupCallPickerResult =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val chosen = result.data
                ?.getStringArrayListExtra(SelectPeersForGroup.RESULT_SELECTED)
                ?: return@registerForActivityResult
            if (chosen.isEmpty()) return@registerForActivityResult

            GroupCallService.start(this, chosen, true)
            // From here, not from the service: a service cannot start an activity in the
            // background, and the call screen must be up before the camera opens.
            startActivity(Intent(this, GroupCall::class.java))
        }

    private fun openSearch(searchContainer: LinearLayout, searchEditText: EditText) {
        searchContainer.visibility = View.VISIBLE
        searchContainer.alpha = 0f
        searchContainer.translationY = -searchContainer.height.toFloat().coerceAtLeast(36f * resources.displayMetrics.density)

        searchContainer.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(250)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .setListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    searchEditText.requestFocus()
                    val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                    imm.showSoftInput(searchEditText, InputMethodManager.SHOW_IMPLICIT)
                }
            })
            .start()

        isSearchOpen = true
    }

    private fun closeSearch(searchContainer: LinearLayout, searchEditText: EditText) {
        messageViewModel.setSearchQuery("")
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(searchEditText.windowToken, 0)

        searchContainer.animate()
            .alpha(0f)
            .translationY(-searchContainer.height.toFloat().coerceAtLeast(36f * resources.displayMetrics.density))
            .setDuration(200)
            .setInterpolator(android.view.animation.AccelerateInterpolator())
            .setListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    searchContainer.visibility = View.GONE
                    searchEditText.text.clear()
                    searchEditText.clearFocus()
                    searchContainer.translationY = 0f
                    searchContainer.alpha = 1f
                }
            })
            .start()

        isSearchOpen = false
    }

    private fun updateUI(title: String, description: String, imageUrl: String) {
        findViewById<TextView>(R.id.chat_nameAttached).text = title
        findViewById<TextView>(R.id.chat_textAttached).text = description
        findViewById<CardView>(R.id.chat_insert).visibility = View.VISIBLE

        val imageView = findViewById<ImageView>(R.id.chat_imageAttached)
        imageView.clearAnimation()

        // No picture or a picture that does not load: title and description only, no placeholder.
        if (imageUrl.isBlank()) {
            Glide.with(this@ChatScreen).clear(imageView)
            hideWebPreviewImage(imageView)
            return
        }
        Glide.with(this@ChatScreen)
            .load(imageUrl)
            .listener(object : RequestListener<Drawable> {
                override fun onLoadFailed(e: GlideException?, model: Any?, target: Target<Drawable>, isFirstResource: Boolean): Boolean {
                    hideWebPreviewImage(imageView)
                    return true
                }
                override fun onResourceReady(resource: Drawable, model: Any, target: Target<Drawable>, dataSource: DataSource, isFirstResource: Boolean): Boolean = false
            })
            .into(imageView)
    }

    /**
     * The close button over the picture would sit on the title: use the plain one instead.
     * Called from onLoadFailed too: never start or clear a Glide load here, inside a
     * RequestListener Glide throws IllegalStateException and the app crashes.
     */
    private fun hideWebPreviewImage(imageView: ImageView) {
        imageView.visibility = View.GONE
        findViewById<ImageButton>(R.id.close_with_background).visibility = View.GONE
        findViewById<ImageButton>(R.id.close).apply {
            visibility = View.VISIBLE
            setOnClickListener { dismissWebPreview() }
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        removeReactionOverlay()

        return when (item.itemId) {
            R.id.action_search -> {
                val searchContainer = findViewById<LinearLayout>(R.id.searchContainer)
                val searchEditText = findViewById<EditText>(R.id.searchEditText)
                if (isSearchOpen) {
                    closeSearch(findViewById(R.id.searchContainer), findViewById(R.id.searchEditText))
                } else {
                    openSearch(searchContainer, searchEditText)
                }
                true
            }
            R.id.phone_call -> {
                // The button is hidden then, this only covers a menu not yet refreshed.
                if (!CallPermission.canCall(remoteUserId)) return true
                debugLine("ChatScreen", "Initiating Audio call")

                // With the microphone denied the call would start "deaf".
                // ensureCallPermissions launches the recovery (request or settings
                // dialog); the user taps the call button again after granting.
                if (ensureCallPermissions(this, isVideo = false)) {
                    startCall(this, remoteUserId, false)
                }

                true
            }

            R.id.calendar -> {
                toggleDateNavigator()
                true
            }

            R.id.disappearing -> {
                showDisappearingDialog()
                true
            }

            R.id.video_call -> {
                debugLine("ChatScreen", "Initiating Video call")

                if (ensureCallPermissions(this, isVideo = true)) {
                    if (remoteUserId.startsWith("group")) {
                        startGroupVideoCall()
                    } else if (CallPermission.canCall(remoteUserId)) {
                        startCall(this, remoteUserId, true)
                    }
                }

                true
            }

            R.id.delete -> {
                val selectedMessageIds = messagesAdapter.getSelectedMessagesIds()

                messagesAdapter.clearSelectionStateOnly()

                toggleMenu(false)

                lifecycleScope.launch {
                    val selectedMessages = messageViewModel.getMessagesByIds(selectedMessageIds)
                    messageViewModel.deleteMessages(selectedMessages)
                }
                true
            }

            R.id.copy -> {
                val selectedMessageId = messagesAdapter.getSelectedMessagesIds().first()
                lifecycleScope.launch {
                    val selectedMessage = messageViewModel.getMessage(selectedMessageId)
                    selectedMessage?.let {
                        val clipboard =
                            getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText("textMessage", it.text)
                        clipboard.setPrimaryClip(clip)
                    }
                    messagesAdapter.toggleSelection(selectedMessageId)
                    toggleMenu(false)
                }

                true
            }

            R.id.reply -> {

                val selectedMessageId = messagesAdapter.getSelectedMessagesIds().first()
                editText.setRichContentEnabled(false)

                lifecycleScope.launch {
                    messageReply(messageViewModel.getMessage(selectedMessageId), selectedMessageId)
                }

                true
            }

            R.id.forward -> {

                if (!forwardImages) {
                    lifecycleScope.launch {
                        val selectedMessageId = messagesAdapter.getSelectedMessagesIds().first()
                        messageToForward = messageViewModel.getMessage(selectedMessageId) ?: return@launch
                        editText.setRichContentEnabled(false)

                        if (messageToForward == null) return@launch

                        if (messageToForward!!.subType == SubType.FORWARD) {
                            nameToForward = messageToForward!!.nameAttached
                            textToForward = messageToForward!!.textAttached
                        } else {
                            nameToForward = name
                            textToForward = messageToForward!!.text
                        }

                        if (messageToForward!!.type == Type.WEB) {
                            imageUrl = messageToForward!!.replyId.toString()
                            webTitle = messageToForward!!.nameAttached.toString()
                            webDescription = messageToForward!!.textAttached.toString()
                            textToForward = messageToForward!!.text
                        }

                        val intent = Intent(this@ChatScreen, SelectPeersForForward::class.java)
                        intent.putExtra("excludedUserId", remoteUserId)
                        // Forwarding a received contact card: exclude groups/AI/note-to-self.
                        intent.putExtra("contactShareMode", messageToForward?.type == Type.CONTACT)
                        getPeersResult.launch(intent)

                        messagesAdapter.toggleSelection(selectedMessageId)
                        toggleMenu(false)
                    }
                    editText.setRichContentEnabled(true)

                } else {

                    lifecycleScope.launch {

                        val selectedMessageUris = messagesAdapter.getSelectedMessagesUris()
                        val selectedMessageId = messagesAdapter.getSelectedMessagesIds().first()

                        messageToForward =
                            messageViewModel.getMessage(selectedMessageId) ?: return@launch
                        editText.setRichContentEnabled(false)

                        messageToForward?.uri = selectedMessageUris.joinToString(separator = ",")
                        messageToForward?.type = Type.MULTIPLE_IMAGES
                        nameToForward = ""
                        textToForward = ""

                        val intent = Intent(this@ChatScreen, SelectPeersForForward::class.java)
                        intent.putExtra("excludedUserId", remoteUserId)
                        getPeersResult.launch(intent)

                        messagesAdapter.removeSelection()
                        // Not messagesAdapter.refresh(): see MessageRepository.reloadMessages().
                        messageViewModel.reloadMessages()

                        toggleMenu(false)

                        forwardImages = false
                    }
                    editText.setRichContentEnabled(true)
                }
                true
            }

            R.id.share -> {
                lifecycleScope.launch {
                    val selectedMessageId = messagesAdapter.getSelectedMessagesIds().first()
                    val selectedMessage = messageViewModel.getMessage(selectedMessageId) ?: return@launch
                    val messageType = selectedMessage.type

                    when(messageType) {
                        Type.TEXT -> {
                            shareContent(selectedMessage.text, this@ChatScreen, "text/plain")
                        }
                        Type.IMAGE -> {
                            shareContent(selectedMessage.uri, this@ChatScreen, "image/jpeg")
                        }
                        Type.STICKER -> {
                            shareContent(selectedMessage.uri, this@ChatScreen, "image/png")
                        }
                        Type.GIF -> {
                            shareContent(selectedMessage.uri, this@ChatScreen, "image/gif")
                        }
                        Type.VIDEO -> {
                            shareContent(selectedMessage.uri, this@ChatScreen, "video/*")
                        }
                        Type.AUDIO -> {
                            shareContent(selectedMessage.uri, this@ChatScreen, "audio/m4a")
                        }
                        Type.WEB -> {
                            shareContent(selectedMessage.text, this@ChatScreen, "text/plain")
                        }
                        else -> {
                            // A file message's type is "file" plus name, extension and size, so
                            // it never equals Type.FILE: this branch is the one that serves it.
                            if (isFileType(messageType)) shareFileMessage(selectedMessage)
                        }
                    }

                    messagesAdapter.toggleSelection(selectedMessageId)
                    toggleMenu(false)
                }
                true
            }

            android.R.id.home -> {
                val intent = Intent(this, AppTab::class.java)
                intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                startActivity(intent)
                finish()
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun messageReply(selectedMessage: Message?, selectedMessageId: String) {
        selectedMessage?.let {
            textAttached = it.text

            if (it.originalSenderId != null) {
                lifecycleScope.launch {
                    // The plain name, without the non contact mark: nameAttached travels to the
                    // other members, for whom this sender may well be a contact.
                    val senderName = MemberProfileExchange.resolve(
                        applicationContext, it.originalSenderId, it.chatGroupId
                    ).name ?: name
                    nameAttached = senderName
                    findViewById<TextView>(R.id.chat_nameAttached).text = nameAttached
                }
            } else {
                nameAttached = name
            }

            subType = SubType.REPLY
            replyId = it.messageId

            findViewById<CardView>(R.id.chat_insert).visibility = View.VISIBLE

            if (typeHasImageAttached(it.type)) {
                findViewById<ImageView>(R.id.chat_imageAttached).visibility = View.VISIBLE
                findViewById<ImageButton>(R.id.close_with_background).visibility = View.VISIBLE
                findViewById<ImageButton>(R.id.close).visibility = View.GONE

                when {
                    isFileType(it.type) -> {
                        Glide.with(this@ChatScreen)
                            .load(toImage(getFileDetailFromType(it.type)[1], this))
                            .into(findViewById(R.id.chat_imageAttached))
                    }
                    it.type == Type.AUDIO -> {
                        // Assign the VARIABLE, not just the compose bar view: textAttached
                        // is what gets saved locally and sent to the peer.
                        textAttached = "<${this@ChatScreen.getString(R.string.audio)}>"
                        findViewById<ImageView>(R.id.chat_imageAttached).visibility = View.GONE
                    }
                    it.type == Type.WEB -> {
                        val webImage = safeUrl(selectedMessage.replyId)
                        if (webImage == null) {
                            // Link without a picture: same layout as a text reply.
                            findViewById<ImageView>(R.id.chat_imageAttached).visibility = View.GONE
                            findViewById<ImageButton>(R.id.close_with_background).visibility = View.GONE
                            findViewById<ImageButton>(R.id.close).visibility = View.VISIBLE
                        } else {
                            Glide.with(this@ChatScreen)
                                .load(webImage)
                                .into(findViewById(R.id.chat_imageAttached))
                        }
                    }
                    it.type == Type.CONTACT -> {
                        val peer = Json.decodeFromString<Peer>(it.text)
                        textAttached = getString(R.string.contact) + ": "+ peer.name

                        Glide.with(this@ChatScreen)
                            .load(safeUrl(selectedMessage.uri))
                            .into(findViewById(R.id.chat_imageAttached))
                    }
                    it.type == Type.MULTIPLE_IMAGES -> {
                        lifecycleScope.launch {
                            Glide.with(this@ChatScreen)
                                .load(buildMultiImagePreview(selectedMessage.uri))
                                .into(findViewById(R.id.chat_imageAttached))
                        }
                    }
                    else -> {
                        Glide.with(this@ChatScreen)
                            .load(safeUrl(selectedMessage.uri))
                            .into(findViewById(R.id.chat_imageAttached))
                    }
                }

                findViewById<ImageView>(R.id.camera_icon).visibility =
                    if (it.type == Type.VIDEO) View.VISIBLE else View.GONE
            } else {
                findViewById<ImageView>(R.id.chat_imageAttached).visibility = View.GONE
                findViewById<ImageButton>(R.id.close_with_background).visibility = View.GONE
                findViewById<ImageButton>(R.id.close).visibility = View.VISIBLE
            }

            findViewById<TextView>(R.id.chat_nameAttached).text = nameAttached
            findViewById<TextView>(R.id.chat_textAttached).text = textAttached

            editText.requestFocus()
            editText.postDelayed({
                val imm =
                    getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
            }, 200)

            messagesAdapter.toggleSelection(selectedMessageId)
            toggleMenu(false)

            findViewById<ImageButton>(R.id.close).setOnClickListener {
                findViewById<CardView>(R.id.chat_insert).visibility = View.GONE

                textAttached = null
                nameAttached = null
                subType = null
            }
            findViewById<ImageButton>(R.id.close_with_background).setOnClickListener {
                findViewById<CardView>(R.id.chat_insert).visibility = View.GONE

                textAttached = null
                nameAttached = null
                subType = null
            }
        }
    }

    override fun onItemClick(message: Message) {
        if (messagesAdapter.isAnyMessageSelected()) {
            messagesAdapter.toggleSelection(message.messageId)
        }
        if (messagesAdapter.isAnyMessageSelected()) {
            toggleMenu(true)
        } else {
            toggleMenu(false)

            if (message.type == Type.IMAGE || message.type == Type.MULTIPLE_IMAGES) {
                val intent = Intent(this, ImageGalleryActivity::class.java).apply {
                    putExtra("messageId", message.messageId)
                    putExtra("userId", remoteUserId)
                }
                startActivity(intent)
            }

            if (message.type == Type.VIDEO) {
                val intent = Intent(this, VideoView::class.java).apply {
                    putExtra("uri", message.uri)
                    putExtra("userId", remoteUserId)
                    putExtra("messageDate", message.date)
                }
                startActivity(intent)
            }

            if (isFileType(message.type)) {
                openFileMessage(message)
            }

            if(message.subType == SubType.REPLY){
                scrollToOriginalMessage(message.replyId)
            }

        }
    }

    /**
     * Opens a file message in another app. A plain ACTION_VIEW, not a chooser, so Android shows
     * its own "Just once / Always" sheet, as WhatsApp does.
     */
    private fun openFileMessage(message: Message) {
        if (message.uri.isBlank()) return
        val uri = try {
            makeContent(message.uri, this)
        } catch (e: Exception) {
            debugLine("openFileMessage", "No content uri for ${message.uri}: ${e.message}")
            showToast(getString(R.string.file_not_available), this)
            return
        }
        // Sent files live in our private storage, received ones in Downloads: the user may have
        // deleted the latter.
        val readable = try {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (e: Exception) {
            false
        }
        if (!readable) {
            showToast(getString(R.string.file_not_available), this)
            return
        }
        val detail = getFileDetailFromType(message.type)
        val extension = detail.getOrNull(1)?.lowercase() ?: ""
        val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: contentResolver.getType(uri)
            ?: "*/*"

        lifecycleScope.launch {
            // The stored copy has a code name (guid when sent, content hash when received): the
            // viewer gets a temporary copy under the real name, falling back to the original.
            val toOpen = withContext(Dispatchers.IO) {
                copyWithRealName(uri, detail.getOrNull(0))
            } ?: uri
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(toOpen, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                showToast(getString(R.string.no_app_to_open_file), this@ChatScreen)
            } catch (e: SecurityException) {
                debugLine("openFileMessage", "SecurityException: ${e.message}")
                showToast(getString(R.string.file_not_available), this@ChatScreen)
            }
        }
    }

    /** Shares a file message to another app under its real name, not the stored copy's code. */
    private suspend fun shareFileMessage(message: Message) {
        val source = try {
            makeContent(message.uri, this)
        } catch (e: Exception) {
            showToast(getString(R.string.file_not_available), this)
            return
        }
        val detail = getFileDetailFromType(message.type)
        val named = withContext(Dispatchers.IO) {
            copyWithRealName(source, detail.getOrNull(0), "share_out")
        }
        if (named == null && withContext(Dispatchers.IO) {
                runCatching { contentResolver.openAssetFileDescriptor(source, "r")?.use { true } }.getOrNull() != true
            }) {
            showToast(getString(R.string.file_not_available), this)
            return
        }
        val mimeType = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(detail.getOrNull(1)?.lowercase() ?: "")
            ?: contentResolver.getType(source)
            ?: "*/*"
        // Built here rather than with shareContent(): that one treats text/plain as text to
        // paste, which would send a .txt file's address instead of the file.
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, named ?: source)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.share_via)))
    }

    /** One copy at a time per [folder] in files/: the previous one is removed first. */
    private fun copyWithRealName(source: Uri, realName: String?, folder: String = "open_with"): Uri? {
        val name = realName?.replace(Regex("[\\\\/:*?\"<>|]"), "_")?.trim()
            ?.takeIf { it.isNotEmpty() && it != "Unknown" } ?: return null
        return try {
            val dir = File(filesDir, folder)
            dir.deleteRecursively()
            dir.mkdirs()
            val target = File(dir, name)
            val copied = contentResolver.openInputStream(source)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            if (copied == null) null else FileProvider.getUriForFile(this, "$packageName.provider", target)
        } catch (e: Exception) {
            debugLine("openFileMessage", "Copy with real name failed: ${e.message}")
            null
        }
    }

    private fun scrollToOriginalMessage(replyId: String?) {
        if (replyId.isNullOrEmpty()) return

        lifecycleScope.launch {
            val targetPosition = withContext(Dispatchers.IO) {
                messagesAdapter.getPositionByMessageId(replyId, remoteUserId,this@ChatScreen)
            }
            if (targetPosition != RecyclerView.NO_POSITION) {
                recyclerView.smoothScrollToPosition(targetPosition)
            } else {
                debugLine("scrollToOriginalMessage", "Unable to find original message.")
            }
        }
    }


    override fun onSwipeToReply(message: Message) {
        lifecycleScope.launch {
            messageReply(message, message.messageId)
            messagesAdapter.toggleSelection(message.messageId)
        }
    }

    override fun onSwipeToDismissPlaceholder(message: Message) {
        val isGroup = message.chatGroupId != null

        showMtcMessageDialog(
            this,
            icon = R.drawable.cancel,
            danger = true,
            message = getString(R.string.cancel_transfer_confirm),
            confirmText = R.string.yes,
            onConfirm = {
                lifecycleScope.launch {
                    val current = messageViewModel.getMessage(message.messageId)
                    if (current == null || current.status != Status.RECEIVING) {
                        // Completed while the dialog was open: delivery wins.
                        return@launch
                    }
                    // A group transfer is refused, not cancelled: it keeps running for
                    // the other members, we just drop out of the recipients. Used to be a
                    // silent local delete, which left the chunks arriving and the
                    // placeholder coming back.
                    if (isGroup) {
                        refuseIncomingGroupTransfer(current, this@ChatScreen)
                    } else {
                        cancelIncomingTransfer(current, this@ChatScreen)
                    }
                }
            },
            cancelText = R.string.no
        )
    }

    override fun onSwipeToCancelSend(message: Message) {
        showMtcMessageDialog(
            this,
            icon = R.drawable.cancel,
            danger = true,
            message = getString(R.string.cancel_send_confirm),
            confirmText = R.string.yes,
            onConfirm = {
                lifecycleScope.launch {
                    val current = messageViewModel.getMessage(message.messageId) ?: return@launch
                    if (current.status != getString(R.string.sending)
                        && current.status != getString(R.string.sent)) {
                        // Status changed while the dialog was open: delivery wins.
                        if (current.status == getString(R.string.delivered) || current.status == Notify.SEEN) {
                            showToast(getString(R.string.delivered), this@ChatScreen)
                        }
                        return@launch
                    }
                    cancelOutgoingSend(current, this@ChatScreen)
                }
            },
            cancelText = R.string.no
        )
    }

    override fun onViewProfileClick(message: Message) {
        val peer = Json.decodeFromString<Peer>(message.text)

        val intent = Intent(this, PeerView::class.java).apply {
            putExtra("userId", peer.userId)
            putExtra("name", peer.name)
            putExtra("bio", peer.bio)
            putExtra("picture", message.uri)
            putExtra("fromChat", true)
        }

        peerViewLauncher.launch(intent)
    }

    override fun onAddContactClick(message: Message) {
        val peer = Json.decodeFromString<Peer>(message.text)

        // The shared contact carries the peer's public key as attested by the mutual
        // friend: derive the fingerprint from it so AcquireContactWorker can succeed.
        // Without one the worker refuses to store the key and the request never closes.
        val fingerprint = peer.publicKey
            ?.takeIf { it.isNotEmpty() }
            ?.let { KeyManager.fingerprintOf(it) }

        lifecycleScope.launch {
            acquiringNewContact(
                userId = peer.userId,
                name = peer.name,
                bio = peer.bio,
                fingerprint = fingerprint,
                context = this@ChatScreen,
                supportFragmentManager = supportFragmentManager,
                finishOnAccept = false,
                resultKey = NewPeerDialog.RESULT_CONTACT_ACCEPTED
            )
        }
    }

    /** The club of a club card: its link carries the id (sendClubCard). */
    private fun clubInviteOf(message: Message): ClubInvite? =
        parseClubInvite(message.text.toUri(), fromInstall = false)
            ?.let { if (it.clubName.isEmpty()) it.copy(clubName = message.nameAttached.orEmpty()) else it }

    /** "See club details": the club page for a member, the club invite for anyone else. */
    override fun onViewClubClick(message: Message) {
        val invite = clubInviteOf(message) ?: return
        lifecycleScope.launch {
            if (getClubViewModel().getClub(invite.clubId) != null) {
                startActivity(Intent(this@ChatScreen, EditClub::class.java).apply {
                    putExtra("clubId", invite.clubId)
                })
            } else {
                ClubInviteDialog.show(this@ChatScreen, invite)
            }
        }
    }

    /** "Join club": joins at once, as the invite's Join does, and shows the Clubs tab. */
    override fun onJoinClubClick(message: Message) {
        val invite = clubInviteOf(message) ?: return
        lifecycleScope.launch {
            val result = if (getClubViewModel().getClub(invite.clubId) != null) {
                ClubJoinResult.JOINED
            } else {
                withContext(NonCancellable) { joinClubByLink(invite.clubId) }
            }
            ClubInviteDialog.showJoinResult(this@ChatScreen, result)
        }
    }

    override fun onItemLongClick(
        message: Message,
        anchorView: View,
        displayHeader: Boolean
    ): Boolean {
        val isFirstClick = !messagesAdapter.isAnyMessageSelected()

        messagesAdapter.toggleSelection(message.messageId)
        if (messagesAdapter.isAnyMessageSelected()) {
            toggleMenu(true)
            if (isFirstClick && message.type != Type.MISSED_CALL && !DisappearingTimer.isNotice(message)) {
                lifecycleScope.launch {
                    val showRequestContact = if (message.chatGroupId != null) {
                        val senderId = message.originalSenderId ?: message.fromUserId
                        senderId != MySelf.userId() && getPeerViewModel().getPeer(senderId) == null
                    } else false

                    showReactionOverlay(message, anchorView, showRequestContact)
                }
            }
        } else {
            toggleMenu(false)
        }
        return true
    }

    override fun isAnyMessageSelected(): Boolean {
        return messagesAdapter.isAnyMessageSelected()
    }

    override fun onMenuOpened(featureId: Int, menu: Menu): Boolean {
        if (menu.javaClass.simpleName.equals("MenuBuilder", ignoreCase = true)) {
            try {
                val method = menu.javaClass.getDeclaredMethod("setOptionalIconsVisible", Boolean::class.javaPrimitiveType)
                method.isAccessible = true
                method.invoke(menu, true)
            } catch (_: Exception) { }
        }
        return super.onMenuOpened(featureId, menu)
    }

    @SuppressLint("RestrictedApi")
    override fun onPrepareOptionsMenu(menu: Menu?): Boolean {
        if (menu is MenuBuilder) {
            menu.setOptionalIconsVisible(true)
        }
        menu?.findItem(R.id.action_search)?.icon?.setTint(android.graphics.Color.BLACK)
        menu?.findItem(R.id.calendar)?.icon?.setTint(android.graphics.Color.BLACK)
        menu?.findItem(R.id.disappearing)?.icon?.setTint(android.graphics.Color.BLACK)
        return super.onPrepareOptionsMenu(menu)
    }

    private fun toggleMenu(toggle: Boolean): Boolean {
        if (isSearchOpen) {
            closeSearch(findViewById(R.id.searchContainer), findViewById(R.id.searchEditText))
        }

        isToggledMenu = toggle
        toggledMenuRes = if (toggle) {
            findViewById<TextView>(R.id.name).text = emptyString()
            determineMenuRes(messagesAdapter.getSelectedMessagesTypes())
        } else {
            findViewById<TextView>(R.id.name).text = name
            null
        }
        invalidateOptionsMenu()
        return isToggledMenu
    }

    private fun determineMenuRes(types: List<String>): Int {
        // Delete | Reply | Forward | Share | Copy

        if (!types.all { it == types.first() }) {
            return R.menu.chat_dxxxx
        }

        if (types.count() > 1 && types.first() != Type.IMAGE) {
            return R.menu.chat_dxxxx
        }

        return when (types.first()) {
            Type.TEXT -> R.menu.chat_drfsc
            Type.IMAGE -> getImageMenu(types)
            Type.MULTIPLE_IMAGES -> R.menu.chat_drfsx
            Type.GIF -> R.menu.chat_drfxx
            Type.STICKER -> R.menu.chat_drfxx
            Type.VIDEO -> R.menu.chat_drfsx
            Type.WEB -> R.menu.chat_drfsc
            Type.AUDIO -> R.menu.chat_drfsx
            Type.MISSED_CALL -> R.menu.chat_dxxxx
            // A disappearing messages change line: delete only, like a missed call.
            DisappearingTimer.SELECTION_KIND -> R.menu.chat_dxxxx

            else -> {
                if(isFileType(types.first())){
                    R.menu.chat_drfxx
                } else {
                    R.menu.chat
                }
            }
        }
    }

    private fun getImageMenu(types: List<String>): Int {
        if (types.count() == 1) {
            return R.menu.chat_drfsx
        } else {
            forwardImages = true
            return R.menu.chat_drfxx
        }
    }

    private val getPeersResult =
    registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            if (messageToForward == null) return@registerForActivityResult
            val selectedPeers: List<String> =
                result.data?.getStringArrayListExtra("selectedPeers")
                    ?: return@registerForActivityResult
            val type = messageToForward?.type ?: return@registerForActivityResult

            when (type) {
                Type.CONTACT -> {
                    if(messageToForward!!.fromUserId.isEmpty()) {
                        val peerViewModel = getPeerViewModel()
                        peerViewModel.sendContacts(selectedPeers, remoteUserId)
                    } else {
                        val peerViewModel = getPeerViewModel()
                        val peer = Json.decodeFromString<Peer>(messageToForward!!.text)
                        peerViewModel.forwardContact(peer.userId, selectedPeers)
                    }
                }

                Type.TEXT -> {
                    val viewModel = ViewModelProviderHolder.messageViewModel
                    viewModel?.let {
                        selectedPeers.forEach { peerId ->
                            forwardText(
                                peerId,
                                textToForward,
                                nameToForward,
                                lifecycleScope,
                                viewModel
                            )
                        }
                    }
                }

                Type.AUDIO -> {
                    val viewModel = ViewModelProviderHolder.messageViewModel
                    viewModel?.let {
                        val authorId = if(messageToForward!!.nameAttached.isNullOrEmpty()) {
                            messageToForward!!.fromUserId
                        } else {
                            messageToForward!!.nameAttached
                        }

                        selectedPeers.forEach { peerId ->
                            forwardAudio(
                                peerId,
                                authorId,
                                messageToForward!!.uri,
                                lifecycleScope,
                                viewModel
                            )
                        }
                    }
                }

                Type.WEB -> {
                    val viewModel = ViewModelProviderHolder.messageViewModel

                    if (textToForward.isNullOrEmpty()) return@registerForActivityResult

                    val webLink = textToForward.toString()

                    viewModel?.let {
                        selectedPeers.forEach { peerId ->
                            forwardWeb(
                                peerId,
                                imageUrl,
                                webTitle,
                                webDescription,
                                webLink,
                                lifecycleScope,
                                viewModel
                            )
                        }
                    }
                }

                Type.IMAGE -> {
                    val intent = Intent(this, SendImage::class.java).apply {
                        putExtra("imagePath", messageToForward!!.uri)
                        putExtra("messageToForward", textToForward)
                        putExtra("fromName", nameToForward)
                        putExtra("userId", selectedPeers.joinToString(","))
                    }
                    startActivity(intent)
                }

                Type.MULTIPLE_IMAGES -> {
                    val intent = Intent(this, SendImages::class.java).apply {
                        putExtra("userId", selectedPeers.joinToString(","))
                        putExtra("fromName", nameToForward)
                        putExtra("uriList", messageToForward!!.uri)
                        putExtra("messageToForward", textToForward)
                    }
                    startActivity(intent)
                }

                Type.GIF -> {
                    val intent = Intent(this, SendGif::class.java).apply {
                        putExtra("userId", selectedPeers.joinToString(","))
                        putExtra("fromName", nameToForward)
                        putExtra("gifPath", messageToForward!!.uri)
                        putExtra("messageToForward", textToForward)
                    }
                    startActivity(intent)
                }

                Type.VIDEO -> {
                    val intent = Intent(this, SendVideo::class.java).apply {
                        putExtra("imagePath", messageToForward!!.uri)
                        putExtra("messageToForward", textToForward)
                        putExtra("fromName", nameToForward)
                        putExtra("userId", selectedPeers.joinToString(","))
                    }
                    startActivity(intent)
                }

                else -> {
                    if(isFileType(type)){
                        val intent = Intent(this, SendFile::class.java).apply {
                            putExtra("filePath", messageToForward!!.uri)
                            putExtra("fileName", getFileDetailFromType(messageToForward!!.type).getOrNull(0))
                            putExtra("messageToForward", textToForward)
                            putExtra("fromName", nameToForward)
                            putExtra("userId", selectedPeers.joinToString(","))
                            putExtra("peerPicturePath", peerPicturePath)
                        }
                        startActivity(intent)
                    } else {
                        debugLine("messageForward", "Type not supported")
                    }
                }
            }
        }
    }

    private val getImageResult =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val receivedUris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    result.data?.getParcelableArrayListExtra("uriList", Uri::class.java)
                        ?: emptyList()
                } else {
                    @Suppress("DEPRECATION")
                    result.data?.getParcelableArrayListExtra("uriList") ?: emptyList()
                }

                if (receivedUris.isNotEmpty()) {
                    if (receivedUris.size == 1) {
                        var fileName = guid()
                        val previewFileName = fileName + "preview.jpg"
                        fileName += ".jpg"

                        // Decode and save off the main thread (a full res photo freezes
                        // low RAM devices), then open SendImage.
                        lifecycleScope.launch(Dispatchers.IO) {
                            val imageUri: Uri? = saveBitmapFromUri(receivedUris[0], fileName, SENT_IMAGE_QUALITY)
                            saveBitmapFromUri(receivedUris[0], previewFileName, 50)

                            val userIdList: List<String> = listOf(remoteUserId)
                            val peerPicturePathList: List<String> = listOf(peerPicturePath)

                            withContext(Dispatchers.Main) {
                                val intent = Intent(this@ChatScreen, SendImage::class.java).apply {
                                    putExtra("imagePath", imageUri.toString())
                                    putExtra("peerPicturePath", peerPicturePathList.joinToString(","))
                                    putExtra("userId", userIdList.joinToString(","))
                                    pendingCaptionText?.let { putExtra("caption", it) }
                                }
                                startActivity(intent)
                                pendingCaptionText?.let { editText.text?.clear(); pendingCaptionText = null }
                            }
                        }
                    } else {
                        val intent = Intent(this, SendImages::class.java).apply {
                            putExtra("uriList", receivedUris.joinToString(",") { it.toString() })
                            putExtra("peerPicturePath", peerPicturePath)
                            putExtra("name", name)
                            putExtra("userId", remoteUserId)
                            pendingCaptionText?.let { putExtra("caption", it) }
                        }
                        startActivity(intent)
                        pendingCaptionText?.let { editText.text?.clear(); pendingCaptionText = null }
                    }
                }
            }
        }

    private val getVideoResult =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val imageUri: Uri? = result.data?.data

                imageUri?.let {
                    val userIdList: List<String> = listOf(remoteUserId)
                    val peerPicturePathList: List<String> = listOf(peerPicturePath)

                    val intent = Intent(this, SendVideo::class.java).apply {
                        putExtra("imagePath", it.toString())
                        putExtra("peerPicturePath", peerPicturePathList.joinToString(","))
                        putExtra("userId", userIdList.joinToString(","))
                        pendingCaptionText?.let { putExtra("caption", it) }
                    }
                    startActivity(intent)
                    pendingCaptionText?.let { editText.text?.clear(); pendingCaptionText = null }
                }
            }
        }

    private fun setKeyboardVisibilityListener(
        rootLayout: View,
        onVisibilityChanged: (Boolean) -> Unit
    ) {
        rootLayout.viewTreeObserver.addOnGlobalLayoutListener(object :
            ViewTreeObserver.OnGlobalLayoutListener {
            private var lastVisibility: Boolean = false

            override fun onGlobalLayout() {
                val rect = Rect()
                rootLayout.getWindowVisibleDisplayFrame(rect)
                val screenHeight = rootLayout.height
                val keypadHeight = screenHeight - rect.bottom

                val isKeyboardVisible = keypadHeight > screenHeight * 0.15
                if (isKeyboardVisible != lastVisibility) {
                    lastVisibility = isKeyboardVisible
                    onVisibilityChanged(isKeyboardVisible)
                }
            }
        })
    }

    private val startRecordingRunnable = Runnable {
        startRecording()
    }

    private val micTouchListener = View.OnTouchListener { view, motionEvent ->
        when (motionEvent.action) {
            MotionEvent.ACTION_DOWN -> {
                handler.postDelayed(startRecordingRunnable, 500)
                view.isPressed = true
                true
            }

            MotionEvent.ACTION_MOVE -> {
                if (isRecording) {
                    val x = motionEvent.x
                    val y = motionEvent.y
                    handleSlide(x, y)
                }
                true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_OUTSIDE -> {
                handler.removeCallbacks(startRecordingRunnable)
                view.isPressed = false
                if (isRecording && !isLocked) {
                    stopRecording()
                    sendAudioFile()

                    microphoneActive.visibility = View.GONE
                    microphone.visibility = View.VISIBLE

                } else {
                    view.performClick()
                }
                true
            }

            else -> false
        }
    }

    private fun handleSlide(x: Float, y: Float) {
        val slideOffset = 150

        if (y < -slideOffset) {
            lockRecording()
        } else if (x < -slideOffset) {
            cancelRecording()
        }
    }

    private fun lockRecording() {
        isLocked = true
        showRecordingLockedUI()
    }

    private fun cancelRecording() {
        if (isRecording) {
            stopRecording()
            deleteAudioFile()
            hideRecordingLockedUI()
            showToast("Recording cancelled", this)
        }
    }

    private fun startRecording() {
        isRecording = true
        showRecordingUI()

        recordingImage.startAnimation(blinkAnimation)
        rewind.startAnimation(blinkAnimation)
        upIcon.startAnimation(blinkAnimation)

        recordingChronometer.base = SystemClock.elapsedRealtime()
        recordingChronometer.start()

        val filePath =
            "${this.filesDir.absolutePath}/voice_message_${System.currentTimeMillis()}.m4a"
        val uriFilePath =
            FileProvider.getUriForFile(this, "${this.packageName}.provider", File(filePath))
        audioFilePath = uriFilePath.toString()

        mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setOutputFile(filePath)
            try {
                prepare()
                start()
            } catch (e: IOException) {
                debugLine("Exception, failed to start Recording", e.message.toString())
            }
        }
    }

    private fun stopRecording() {
        isRecording = false
        isLocked = false

        microphoneActive.clearAnimation()
        rewind.clearAnimation()
        recordingChronometer.stop()

        hideRecordingUI()
        hideRecordingLockedUI()

        mediaRecorder?.apply {
            try {
                stop()
                release()
            } catch (e: RuntimeException) {
                debugLine("Stop recording failed", e.message.toString())
                deleteAudioFile()
            }
        }
        mediaRecorder = null
    }

    private fun deleteAudioFile() {
        val file = audioFilePath?.let { File(it) }
        if (file != null) {
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun showRecordingUI() {
        sendButton.visibility = View.INVISIBLE
        microphone.visibility = View.INVISIBLE
        microphoneActive.visibility = View.VISIBLE
        recordingView.visibility = View.VISIBLE
        chatLayoutBackground.visibility = View.INVISIBLE
        editText.visibility = View.INVISIBLE
        camera.visibility = View.INVISIBLE
        attach.visibility = View.INVISIBLE
        emojiButton.visibility = View.INVISIBLE
        cancelButton.visibility = View.VISIBLE
        rewind.visibility = View.VISIBLE
        lockingView.visibility = View.VISIBLE
    }

    private fun hideRecordingUI() {
        sendButton.visibility = View.INVISIBLE
        microphone.visibility = View.VISIBLE
        microphoneActive.visibility = View.GONE
        recordingView.visibility = View.GONE
        chatLayoutBackground.visibility = View.VISIBLE
        editText.visibility = View.VISIBLE
        camera.visibility = View.VISIBLE
        attach.visibility = View.VISIBLE
        emojiButton.visibility = View.VISIBLE
        cancelButton.visibility = View.GONE
        rewind.visibility = View.GONE
        lockingView.visibility = View.GONE
    }

    private fun showRecordingLockedUI() {
        cancelButton.visibility = View.GONE
        stopRecording.visibility = View.VISIBLE
        microphoneActive.visibility = View.GONE
        sendButton.visibility = View.VISIBLE
        recordingView.visibility = View.VISIBLE
        chatLayoutBackground.visibility = View.INVISIBLE
        editText.visibility = View.INVISIBLE
        camera.visibility = View.INVISIBLE
        attach.visibility = View.INVISIBLE
        emojiButton.visibility = View.INVISIBLE
        lockingView.visibility = View.GONE
        rewind.visibility = View.GONE
        rewind.clearAnimation()
    }

    private fun hideRecordingLockedUI() {
        cancelButton.visibility = View.GONE
        stopRecording.visibility = View.GONE
    }

    private fun sendAudioFile() {
        if (!audioFilePath.isNullOrEmpty()) {
            sendObject(
                listOf(remoteUserId),
                audioFilePath!!,
                "",
                "",
                "",
                lifecycleScope,
                messageViewModel,
                Type.AUDIO
            )
        } else
            debugLine("sendAudioFile", "Audio file is empty")
    }

    private fun showReactionOverlay(message: Message, anchorView: View, showRequestContact: Boolean = false) {
        val isMyMessage = message.fromUserId == MySelf.userId()
        val isGroupMessage = message.chatGroupId != null

        // No overlay for outgoing 1:1 messages (no reactions, no info)
        if (isMyMessage && !isGroupMessage) return

        removeReactionOverlay()

        val inflater = LayoutInflater.from(this)
        val reactionView = inflater.inflate(R.layout.popup_reaction_bar, rootLayout, false)

        val emojiLike = reactionView.findViewById<TextView>(R.id.emoji_like)
        val emojiLove = reactionView.findViewById<TextView>(R.id.emoji_love)
        val emojiLaugh = reactionView.findViewById<TextView>(R.id.emoji_laugh)
        val emojiBlink = reactionView.findViewById<TextView>(R.id.emoji_blink)
        val emojiPlus = reactionView.findViewById<ImageButton>(R.id.plus_icon_button)

        // Mark the emoji already on this message, so it reads as the one a second tap
        // withdraws instead of one more choice.
        lifecycleScope.launch {
            val mine = ReactionManager.myEmoji(message.messageId) ?: return@launch
            listOf(emojiLike, emojiLove, emojiLaugh, emojiBlink)
                .firstOrNull { it.text.toString() == mine }
                ?.setBackgroundResource(R.drawable.circle_selected_reaction)
        }

        emojiLike.setOnClickListener {
            removeReactionOverlay()
            sendReactionToServer(message, "👍")
        }

        emojiLove.setOnClickListener {
            removeReactionOverlay()
            sendReactionToServer(message, "❤️")
        }

        emojiLaugh.setOnClickListener {
            removeReactionOverlay()
            sendReactionToServer(message, "😂")
        }

        emojiBlink.setOnClickListener {
            removeReactionOverlay()
            sendReactionToServer(message, "😉")
        }

        emojiPlus.setOnClickListener {
            removeReactionOverlay()
            showAllEmojiSelector(message)
        }

        val wrapperLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // Reactions on incoming messages, and on your own group messages too: in a group
        // you are one member among several e puoi reagire come tutti.
        if (!isMyMessage || isGroupMessage) {
            wrapperLayout.addView(reactionView)
        }

        // Show "Info" button for outgoing group messages
        if (isMyMessage) {
            val infoView = inflater.inflate(R.layout.popup_message_info, wrapperLayout, false)
            infoView.setOnClickListener {
                removeReactionOverlay()
                messagesAdapter.toggleSelection(message.messageId)
                messagesAdapter.removeSelection()
                toggleMenu(false)

                val intent = Intent(this, MessageInfoActivity::class.java).apply {
                    putExtra("messageId", message.messageId)
                    putExtra("chatGroupId", message.chatGroupId)
                }
                startActivity(intent)
            }
            wrapperLayout.addView(infoView)
        }

        if (showRequestContact) {
            val requestContactView = inflater.inflate(R.layout.popup_request_contact, wrapperLayout, false)
            requestContactView.setOnClickListener {
                removeReactionOverlay()
                messagesAdapter.toggleSelection(message.messageId)
                messagesAdapter.removeSelection()
                toggleMenu(false)

                // A direct request, as from a club member list (see MemberCard): the member
                // decides on their New contact requests.
                val senderId = message.originalSenderId ?: message.fromUserId
                val groupId = message.chatGroupId ?: return@setOnClickListener
                lifecycleScope.launch {
                    val identity = MemberProfileExchange.resolve(applicationContext, senderId, groupId)
                    MemberCard.request(
                        this@ChatScreen, senderId,
                        identity.name ?: getString(R.string.member), identity.bio, identity.picture
                    )
                }
            }
            wrapperLayout.addView(requestContactView)
        }

        val location = IntArray(2)
        anchorView.getLocationOnScreen(location)

        val anchorRect = Rect(
            location[0],
            location[1],
            location[0] + anchorView.width,
            location[1] + anchorView.height
        )

        wrapperLayout.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )

        val wrapperWidth = wrapperLayout.measuredWidth
        val wrapperHeight = wrapperLayout.measuredHeight

        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels

        val desiredY = anchorRect.top - wrapperHeight

        val toolbarHeightPx: Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            58f,
            resources.displayMetrics
        ).toInt()

        val statusBarHeight = getStatusBarHeight()
        val topBarHeightPx = toolbarHeightPx + statusBarHeight
        var finalY = desiredY

        if (finalY < topBarHeightPx) {
            finalY = anchorRect.bottom - wrapperHeight
        }

        if (finalY + wrapperHeight > screenHeight) {
            finalY = screenHeight - wrapperHeight
        }

        var x = screenWidth - wrapperWidth
        if (x < 0) x = 0
        if (x + wrapperWidth > screenWidth) x = screenWidth - wrapperWidth

        wrapperLayout.translationX = x.toFloat()
        wrapperLayout.translationY = finalY.toFloat()

        val container = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(android.graphics.Color.TRANSPARENT)

            setOnTouchListener { v, event ->
                if (event.action == MotionEvent.ACTION_DOWN) {
                    val wrapperRect = Rect()
                    wrapperLayout.getGlobalVisibleRect(wrapperRect)

                    val tappedOutside =
                        !wrapperRect.contains(event.rawX.toInt(), event.rawY.toInt())
                    if (tappedOutside) {
                        removeReactionOverlay()

                        val recyclerLocation = IntArray(2)
                        recyclerView.getLocationOnScreen(recyclerLocation)
                        val xInRecycler = event.rawX - recyclerLocation[0]
                        val yInRecycler = event.rawY - recyclerLocation[1]
                        val childView = recyclerView.findChildViewUnder(xInRecycler, yInRecycler)

                        if (childView != null) {
                            val newPosition = recyclerView.getChildAdapterPosition(childView)
                            if (newPosition != RecyclerView.NO_POSITION) {
                                val newMessage = messagesAdapter.snapshot()[newPosition]
                                if (newMessage != null) {
                                    messagesAdapter.toggleSelection(newMessage.messageId)
                                    if (!messagesAdapter.isAnyMessageSelected()) {
                                        toggleMenu(false)
                                    } else {
                                        toggleMenu(true)
                                    }
                                }
                            }
                        }

                        v.performClick()

                        return@setOnTouchListener true
                    }
                }
                false
            }

            addView(wrapperLayout)
        }

        rootLayout.addView(container)
        reactionBarView = container
    }

    private fun getStatusBarHeight(): Int {
        val insets = window?.decorView?.rootWindowInsets ?: return fallbackStatusBarHeight()
        val windowInsetsCompat = WindowInsetsCompat.toWindowInsetsCompat(insets)
        val statusBarInset = windowInsetsCompat.getInsets(WindowInsetsCompat.Type.statusBars()).top
        return if (statusBarInset > 0) statusBarInset else fallbackStatusBarHeight()
    }

    private fun fallbackStatusBarHeight(): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            24f,
            resources.displayMetrics
        ).toInt()
    }

    private fun removeReactionOverlay() {
        reactionBarView?.let { rootLayout.removeView(it) }
        reactionBarView = null
    }

    private fun sendReactionToServer(message: Message, emoji: String) {
        messagesAdapter.toggleSelection(message.messageId)
        messagesAdapter.removeSelection()
        toggleMenu(false)
        lifecycleScope.launch {
            // Picking the emoji you already put on this message withdraws it, which
            // travels as an empty emoji. Nobody else's reaction is touched.
            val applied = if (ReactionManager.myEmoji(message.messageId) == emoji) "" else emoji

            ReactionManager.apply(
                message.messageId,
                MySelf.userId()!!,
                applied,
                System.currentTimeMillis()
            )
            sendReaction(message, applied)
        }
    }

    private fun showAllEmojiSelector(message: Message) {
        messagesAdapter.toggleSelection(message.messageId)
        messagesAdapter.removeSelection()
        val emojiPicker = EmojiPickerBottomSheet { selectedEmoji ->
            sendReactionToServer(message, selectedEmoji)
        }
        emojiPicker.show(supportFragmentManager, "EmojiPickerBottomSheet")
    }

    private fun showFilePicker() {
        val mimeTypes = arrayOf(
            "application/pdf",
            "image/*",
            "video/*",
            "audio/*",
            "text/*",
            "*/*"
        )
        filePickerLauncher.launch(mimeTypes)
    }

    private fun handleSelectedFile(uri: Uri) {
        sendFileMessage(uri)
    }

    private fun sendFileMessage(uri: Uri) {
        uri.let {
            val userIdList: List<String> = listOf(remoteUserId)
            val peerPicturePathList: List<String> = listOf(peerPicturePath)

            val intent = Intent(this, SendFile::class.java).apply {
                putExtra("filePath", it.toString())
                putExtra("peerPicturePath", peerPicturePathList.joinToString(","))
                putExtra("userId", userIdList.joinToString(","))
                pendingCaptionText?.let { putExtra("caption", it) }
            }
            startActivity(intent)
            pendingCaptionText?.let { editText.text?.clear(); pendingCaptionText = null }
        }
    }

    private fun setupToolbarAutoHide() {
        hideToolbarRunnable = Runnable {
            if (isToolbarVisible) {
                hideToolbarWithAnimation()
            }
        }

        startHideToolbarTimer()
    }

    private fun showToolbarWithAnimation() {
        if (!isToolbarVisible) {
            isToolbarVisible = true
            bottomControlsContainer.apply {
                visibility = View.VISIBLE
                alpha = 0f
                translationY = height.toFloat()
                animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(300)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .start()
            }
        }
    }

    private fun hideToolbarWithAnimation() {
        if (isToolbarVisible) {
            isToolbarVisible = false
            bottomControlsContainer.animate()
                .alpha(0f)
                .translationY(bottomControlsContainer.height.toFloat())
                .setDuration(300)
                .setInterpolator(android.view.animation.AccelerateInterpolator())
                .withEndAction {
                    bottomControlsContainer.visibility = View.GONE
                }
                .start()
        }
    }

    private fun startHideToolbarTimer() {
        cancelHideToolbarTimer()
        hideToolbarRunnable?.let {
            hideToolbarHandler.postDelayed(it, TOOLBAR_HIDE_DELAY)
        }
    }

    private fun cancelHideToolbarTimer() {
        hideToolbarRunnable?.let {
            hideToolbarHandler.removeCallbacks(it)
        }
    }

    private var allPagesLoaded = false

    private fun toggleDateNavigator() {
        if (dateNavigatorView != null) {
            closeDateNavigator()
            return
        }

        if (allPagesLoaded) {
            openDateNavigator()
        } else {
            preloadAllPagesAndOpenNavigator()
        }
    }

    private fun preloadAllPagesAndOpenNavigator() {
        recyclerView.visibility = View.INVISIBLE

        val progressBar = android.widget.ProgressBar(this).apply {
            id = View.generateViewId()
        }
        val params = ConstraintLayout.LayoutParams(
            ConstraintLayout.LayoutParams.WRAP_CONTENT,
            ConstraintLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
            startToStart = ConstraintLayout.LayoutParams.PARENT_ID
            endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
        }
        rootLayout.addView(progressBar, params)

        lifecycleScope.launch {
            messagesAdapter.loadStateFlow
                .filter { it.append.endOfPaginationReached }
                .take(1)
                .collect {
                    allPagesLoaded = true
                    recyclerView.post {
                        rootLayout.removeView(progressBar)
                        val lm = recyclerView.layoutManager as LinearLayoutManager
                        lm.scrollToPositionWithOffset(0, 0)
                        recyclerView.visibility = View.VISIBLE
                        openDateNavigator()
                    }
                }
        }

        recyclerView.scrollToPosition(messagesAdapter.itemCount - 1)

        val forceLoadListener = object : () -> Unit {
            override fun invoke() {
                if (!allPagesLoaded) {
                    recyclerView.scrollToPosition(messagesAdapter.itemCount - 1)
                } else {
                    messagesAdapter.removeOnPagesUpdatedListener(this)
                }
            }
        }
        // Registered once. It used to be added twice, which made the forced page loading
        // run at double rate and, worse, left it registered per sempre:
        // removeOnPagesUpdatedListener drops a single registration per call.
        messagesAdapter.addOnPagesUpdatedListener(forceLoadListener)
    }

    private fun openDateNavigator() {
        val myUserId = MySelf.userId() ?: return

        lifecycleScope.launch {
            val dates = messageViewModel.getDistinctMessageDays(myUserId, remoteUserId)
            if (dates.isEmpty()) return@launch

            val inflater = LayoutInflater.from(this@ChatScreen)
            val navigator = inflater.inflate(R.layout.view_date_navigator, rootLayout, false)

            val datesRecycler = navigator.findViewById<RecyclerView>(R.id.dates_recycler)
            val closeButton = navigator.findViewById<ImageButton>(R.id.close_navigator)
            val dragHandle = navigator.findViewById<View>(R.id.drag_handle)

            datesRecycler.layoutManager = LinearLayoutManager(this@ChatScreen)
            datesRecycler.adapter = DateNavigatorAdapter(dates) { timestamp ->
                scrollToDate(timestamp)
            }

            closeButton.setOnClickListener { closeDateNavigator() }

            var dX = 0f
            var dY = 0f

            dragHandle.setOnTouchListener { view, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        dX = navigator.x - event.rawX
                        dY = navigator.y - event.rawY
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        navigator.x = (event.rawX + dX)
                            .coerceIn(0f, (rootLayout.width - navigator.width).toFloat())
                        navigator.y = (event.rawY + dY)
                            .coerceIn(0f, (rootLayout.height - navigator.height).toFloat())
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        view.performClick()
                        true
                    }
                    else -> false
                }
            }

            navigator.post {
                navigator.x = 24 * resources.displayMetrics.density
                navigator.y = (rootLayout.height - navigator.height - 80 * resources.displayMetrics.density)
            }

            rootLayout.addView(navigator)
            dateNavigatorView = navigator
            invalidateOptionsMenu()
        }
    }

    private fun closeDateNavigator() {
        dateNavigatorView?.let { rootLayout.removeView(it) }
        dateNavigatorView = null
        invalidateOptionsMenu()
    }

    private fun scrollToDate(timestamp: Long) {
        val myUserId = MySelf.userId() ?: return

        lifecycleScope.launch {
            val position = withContext(Dispatchers.IO) {
                messageViewModel.getPositionForDate(myUserId, remoteUserId, timestamp)
            }
            val targetPosition = position - 1
            if (targetPosition >= 0) {
                val lm = recyclerView.layoutManager as LinearLayoutManager
                lm.scrollToPositionWithOffset(position, recyclerView.height - (80 * resources.displayMetrics.density).toInt())
                recyclerView.post {
                    lm.scrollToPositionWithOffset(position, recyclerView.height - (80 * resources.displayMetrics.density).toInt())
                }
            }
        }
    }
}


