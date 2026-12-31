package com.bolimot.mindtheclub.assistant

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.dataModels.MessageData
import com.bolimot.mindtheclub.database.message.Message
import com.bolimot.mindtheclub.database.peer.Peer
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getMessageDao
import com.bolimot.mindtheclub.functions.getMessageRepository
import com.bolimot.mindtheclub.functions.getPeerDao
import com.bolimot.mindtheclub.functions.getPeerViewModel
import com.bolimot.mindtheclub.functions.getPreference
import com.bolimot.mindtheclub.functions.guid
import com.bolimot.mindtheclub.functions.setPreference
import com.bolimot.mindtheclub.notifications.MessageReceivedNotification
import com.bolimot.mindtheclub.receiving.chatScreenIsInForeground
import com.bolimot.mindtheclub.start.App
import com.bolimot.mindtheclub.tools.Broadcast
import com.bolimot.mindtheclub.tools.Contact
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.NO_PICTURE
import com.bolimot.mindtheclub.tools.Notify
import com.bolimot.mindtheclub.tools.SoundManager
import com.bolimot.mindtheclub.tools.Type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import com.bolimot.mindtheclub.tools.MtcEmoticon
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * The AI Assistant is a local pseudo peer backed by the mtc-ai Cloudflare Worker. Messages
 * addressed to [USER_ID] never enter the P2P pipeline: they are POSTed to the Worker (App Check
 * protected) and the model reply is inserted as a normal incoming message, so the rest of the app
 * treats this like any other conversation.
 */
object AiAssistant {

    const val USER_ID = "mtc-ai-assistant"
    const val DISCLOSURE_ACCEPTED_KEY = "aiAssistantDisclosureAccepted"
    const val SHOW_CLUBBY_KEY = "showClubbyOption"
    private const val CLIENT_ID_KEY = "aiAssistantClientId"

    private const val WORKER_URL = "https://mtc-ai.long-sun-7368.workers.dev"
    // A new picture needs a new name: that is how installs that already have Clubby pick it up.
    private const val AVATAR_FILE_NAME = "mtcAssistantPostman"
    private const val OLD_AVATAR_FILE_NAME = "mtcAssistantAvatar"
    private const val HISTORY_LIMIT = 12
    private const val TAG = "AiAssistant"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    fun isAssistant(userId: String?): Boolean = userId == USER_ID

    /** "Show Clubby" option (OptionsActivity), off by default. Hides the pinned row, forward
     *  selection and search entries; the chat data stays intact. With no explicit choice saved,
     *  users who already accepted the disclosure (installs that had Clubby on by default and used
     *  it) keep seeing it after the update. */
    fun isVisible(context: Context): Boolean =
        when (getPreference(SHOW_CLUBBY_KEY, context)) {
            "true" -> true
            "false" -> false
            else -> getPreference(DISCLOSURE_ACCEPTED_KEY, context) == "true"
        }

    /**
     * Creates the Assistant peer and its welcome message once, on first launch. If the user
     * blocked the peer it is not re-created: getPeer() returns blocked peers too, so the
     * existence check keeps their choice.
     */
    suspend fun ensureSeeded(context: Context) {
        try {
            val myUserId = MySelf.userId() ?: return
            val peerDao = getPeerDao(context)
            val name = context.getString(R.string.assistant_name)

            val existing = peerDao.getPeer(USER_ID)
            if (existing != null) {
                // Name, description (also a language change) or picture changed in an app update,
                // or an older backup restored: refresh in place.
                val bio = context.getString(R.string.assistant_bio)
                val avatar = File(context.filesDir, AVATAR_FILE_NAME)
                val hasAvatar = existing.picture == Uri.fromFile(avatar).toString() && avatar.exists()
                if (existing.name != name || existing.bio != bio || !hasAvatar) {
                    val picture = if (hasAvatar) existing.picture else savedAvatarUri(context)
                    peerDao.updatePeerProfile(USER_ID, name, bio, picture)
                    if (picture != NO_PICTURE) File(context.filesDir, OLD_AVATAR_FILE_NAME).delete()
                }
                return
            }

            val peer = Peer(
                uid = 0,
                userId = USER_ID,
                token = "",
                name = name,
                bio = context.getString(R.string.assistant_bio),
                picture = savedAvatarUri(context),
                status = Contact.ACTIVE,
                privateId = ""
            )

            if (!getPeerViewModel().addNewPeer(peer)) {
                debugLine(TAG, "Failed to insert assistant peer")
                return
            }

            val welcome = Message(
                uid = 0,
                fromUserId = USER_ID,
                toUserId = myUserId,
                messageId = guid(),
                replyId = "",
                groupId = "",
                groupSize = 0,
                text = context.getString(R.string.assistant_welcome),
                textAttached = "",
                nameAttached = "",
                uri = "",
                type = Type.TEXT,
                subType = "",
                date = System.currentTimeMillis(),
                status = ""
            )
            getMessageRepository(context).saveMessage(welcome, messageIn = true)
            debugLine(TAG, "Assistant peer seeded")
        } catch (e: Exception) {
            debugLine(TAG, "ensureSeeded failed: ${e.message}")
        }
    }

    /**
     * Replaces the whole outbound P2P path for messages addressed to the Assistant. Called from
     * sendMessage(), where the outgoing message is already stored and visible.
     */
    fun handleOutgoing(data: MessageData) {
        CoroutineScope(Dispatchers.IO).launch {
            val context = App.context()
            val repo = getMessageRepository(context)

            try {
                // System traffic (profile updates, reactions) must not trigger a reply.
                if (data.type == Type.PROFILE || data.type == Type.REACTION) {
                    return@launch
                }

                repo.updateStatus(data.messageId, Notify.SEEN)

                // Forwarded texts carry their content in textAttached, not text.
                val userText = data.text?.takeIf { it.isNotBlank() } ?: data.textAttached
                if (data.type != Type.TEXT || userText.isNullOrBlank()) {
                    insertReply(context.getString(R.string.assistant_text_only))
                    return@launch
                }

                setTypingIndicator(true)
                val reply = try {
                    requestReply(context)
                } finally {
                    setTypingIndicator(false)
                }
                insertReply(reply)
            } catch (e: Exception) {
                debugLine(TAG, "handleOutgoing failed: ${e.message}")
                setTypingIndicator(false)
                insertReply(context.getString(R.string.assistant_error_generic))
            }
        }
    }

    private suspend fun requestReply(context: Context): String {
        val myUserId = MySelf.userId() ?: return context.getString(R.string.assistant_error_generic)

        val history = getMessageDao(context)
            .getRecentMessages(myUserId, USER_ID, HISTORY_LIMIT)
            .reversed()

        val messages = JSONArray()
        for (msg in history) {
            if (msg.type != Type.TEXT) continue
            val content = msg.text.ifBlank { msg.textAttached ?: "" }
            if (content.isBlank()) continue
            messages.put(JSONObject().apply {
                put("role", if (msg.fromUserId == USER_ID) "assistant" else "user")
                put("content", MtcEmoticon.plain(content))
            })
        }

        // The Worker only uses "userId" as the key of the daily cap, so it gets a random code
        // with no link to the real userId: Clubby never learns who the user is.
        val payload = JSONObject().apply {
            put("userId", clientId(context))
            put("messages", messages)
        }

        val request = Request.Builder()
            .url(WORKER_URL)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return try {
            client.newCall(request).execute().use { resp ->
                val bodyStr = resp.body?.string() ?: ""
                when {
                    resp.isSuccessful -> {
                        val reply = JSONObject(bodyStr).optString("reply", "")
                        reply.ifBlank { context.getString(R.string.assistant_error_generic) }
                    }
                    resp.code == 429 -> {
                        val error = try { JSONObject(bodyStr).optString("error", "") } catch (_: Exception) { "" }
                        if (error == "cap_global") {
                            context.getString(R.string.assistant_limit_global)
                        } else {
                            context.getString(R.string.assistant_limit_user)
                        }
                    }
                    else -> {
                        debugLine(TAG, "Worker HTTP ${resp.code}: $bodyStr")
                        context.getString(R.string.assistant_error_generic)
                    }
                }
            }
        } catch (e: Exception) {
            debugLine(TAG, "Worker call failed: ${e.message}")
            context.getString(R.string.assistant_error_network)
        }
    }

    /** Random code generated once per install and sent in place of the userId. */
    @Synchronized
    private fun clientId(context: Context): String {
        getPreference(CLIENT_ID_KEY, context)?.takeIf { it.isNotBlank() }?.let { return it }
        val id = guid()
        setPreference(CLIENT_ID_KEY, id, context)
        return id
    }

    private suspend fun insertReply(text: String) {
        val context = App.context()
        val myUserId = MySelf.userId() ?: return

        val message = Message(
            uid = 0,
            fromUserId = USER_ID,
            toUserId = myUserId,
            messageId = guid(),
            replyId = "",
            groupId = "",
            groupSize = 0,
            text = text,
            textAttached = "",
            nameAttached = "",
            uri = "",
            type = Type.TEXT,
            subType = "",
            date = System.currentTimeMillis(),
            status = ""
        )

        if (getMessageRepository(context).saveMessage(message, messageIn = true)) {
            if (!chatScreenIsInForeground(USER_ID)) {
                MessageReceivedNotification.show(message)
            } else {
                SoundManager.playIncoming()
            }
        }
    }

    private fun setTypingIndicator(typing: Boolean) {
        val action = if (typing) Broadcast.ACTION_START_TYPING else Broadcast.ACTION_STOP_TYPING
        val intent = Intent(action).putExtra("userId", USER_ID)
        LocalBroadcastManager.getInstance(App.context()).sendBroadcast(intent)
    }

    /**
     * Copies the bundled avatar into filesDir so Peer.picture behaves exactly like any received
     * profile picture (loadBitmap needs a real file:// path).
     */
    private fun savedAvatarUri(context: Context): String {
        return try {
            val bitmap = BitmapFactory.decodeResource(context.resources, R.drawable.clubby_avatar)
            val file = File(context.filesDir, AVATAR_FILE_NAME)
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            Uri.fromFile(file).toString()
        } catch (e: Exception) {
            debugLine(TAG, "Avatar copy failed: ${e.message}")
            NO_PICTURE
        }
    }
}
