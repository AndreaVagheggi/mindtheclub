package com.bolimot.mindtheclub.functions

import android.content.Context
import android.net.Uri
import com.bolimot.mindtheclub.BuildConfig
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.assistant.AiAssistant
import com.bolimot.mindtheclub.dataModels.MessageData
import com.bolimot.mindtheclub.database.chatTimer.ChatTimer
import com.bolimot.mindtheclub.database.chatTimer.ChatTimerDao
import com.bolimot.mindtheclub.database.database.DatabaseProvider
import com.bolimot.mindtheclub.database.inbox.Inbox
import com.bolimot.mindtheclub.database.message.Message
import com.bolimot.mindtheclub.sending.sendMessage
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.SubType
import com.bolimot.mindtheclub.tools.Type
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * The disappearing messages setting of a chat, WhatsApp model: see docs/disappearing-messages.md.
 *
 * This object keeps the SETTING, announces its changes, and stamps each message with its timer
 * and deadline ([stampOutgoing], [stampIncoming]). Removing expired messages is a separate step.
 *
 * A change is announced with an ordinary Type.TEXT message carrying [SubType.TIMER], so it travels
 * the normal path (sealed, fanout and relay, recovery) and an older version simply shows the
 * sentence in [Message.text] and acknowledges it.
 *
 * Every phone keeps the value of the change with the latest send date, so two people changing it
 * at the same moment end on the same value everywhere.
 */
object DisappearingTimer {

    private const val DAY = 24L * 60 * 60

    /** WhatsApp's choices, in seconds. 0 = off. */
    val CHOICES: List<Long> = listOf(0L, DAY, 7 * DAY, 90 * DAY)

    /**
     * Test builds only (ENABLE_DEBUG_TOOLS: the "(log)" build of button A and debug builds), to see
     * a message disappear on the bench. Never in the production build.
     */
    private const val DEBUG_CHOICE = 2L * 60

    /** Anything outside this range in a received change is ignored: it cannot come from us. */
    private const val MIN_ACCEPTED = 60L
    private const val MAX_ACCEPTED = 366L * DAY

    /**
     * What a selected notice reports as its "type" to the chat's selection menu: delete only, like
     * a missed call. Never stored, never sent.
     */
    const val SELECTION_KIND = "timerNotice"

    private val lock = Mutex()

    private fun dao(context: Context): ChatTimerDao =
        DatabaseProvider.provideDatabase(context).chatTimerDao()

    /** The choices offered in the dialog. */
    fun choices(): List<Long> = if (BuildConfig.ENABLE_DEBUG_TOOLS) CHOICES + DEBUG_CHOICE else CHOICES

    /** Not for Clubby, Note to self or the MTC team chat. */
    fun isAvailableFor(chatId: String): Boolean =
        chatId.isNotEmpty() &&
                !AiAssistant.isAssistant(chatId) &&
                !NoteToSelf.isNoteToSelf(chatId) &&
                !Support.isSupport(chatId)

    fun isAcceptable(seconds: Long): Boolean =
        seconds == 0L || seconds in MIN_ACCEPTED..MAX_ACCEPTED

    /** True for the change line of a chat. */
    fun isNotice(message: Message): Boolean =
        message.type == Type.TEXT && message.subType == SubType.TIMER

    /** The value a change line announces, null when it cannot be read or is out of range. */
    fun noticeSeconds(message: Message): Long? =
        message.textAttached?.trim()?.toLongOrNull()?.takeIf { isAcceptable(it) }

    /** Seconds a new message in [chatId] lives; 0 when the timer is off or was never set. */
    suspend fun current(context: Context, chatId: String): Long = try {
        dao(context).get(chatId)?.seconds ?: 0L
    } catch (e: Exception) {
        debugLine("DisappearingTimer", "Read failed for $chatId: ${e.message}")
        0L
    }

    /** Message types the user writes. Reactions, profiles, missed calls and change lines never expire. */
    private val CONTENT_TYPES = setOf(
        Type.TEXT, Type.IMAGE, Type.MULTIPLE_IMAGES, Type.VIDEO, Type.AUDIO,
        Type.STICKER, Type.GIF, Type.WEB, Type.CONTACT
    )

    /** True for the messages a chat timer applies to. */
    fun appliesTo(type: String, subType: String?): Boolean =
        subType != SubType.TIMER && (type in CONTENT_TYPES || isFileType(type))

    /**
     * True for a message that has, or had, a deadline: such messages never go into a backup
     * (owner's decision, 20 Dec 2026).
     */
    fun isTimed(message: Message): Boolean =
        message.expired || message.expiresAt != null || (message.expireAfter ?: 0L) > 0L

    /**
     * True when the content these chunks belong to will get a deadline once saved: the same rule
     * as [stampIncoming] (the attached timer, else the chat's for a sender that attached none).
     * Its media are then kept in this app's private storage instead of the phone's gallery, as
     * WhatsApp does, so that expiring them never has to touch the gallery.
     */
    suspend fun willExpire(context: Context, chunk: Inbox): Boolean {
        if (!appliesTo(chunk.type, chunk.subType)) return false
        return try {
            val attached = chunk.expireAfter?.takeIf { isAcceptable(it) }
            if (attached != null) return attached > 0L
            val chatId = chunk.chatGroupId ?: chunk.fromUserId
            val timer = dao(context).get(chatId) ?: return false
            timer.seconds > 0L && chunk.date >= timer.since
        } catch (e: Exception) {
            debugLine("DisappearingTimer", "willExpire failed for ${chunk.messageId}: ${e.message}")
            false
        }
    }

    /**
     * Moves (or copies) a received file into this app's private storage under a name of its own,
     * one per message, so no other message ever shares it. Null on any failure: the caller then
     * saves the file exactly as before.
     */
    fun privateCopy(context: Context, source: File, messageKey: String, extension: String): Uri? {
        return try {
            if (!source.exists()) return null
            val safeKey = messageKey.replace(Regex("[^A-Za-z0-9_-]"), "_")
            val safeExt = extension.replace(Regex("[^A-Za-z0-9]"), "")
            val name = if (safeExt.isEmpty()) "dm_$safeKey" else "dm_$safeKey.$safeExt"
            val target = File(context.filesDir, name)
            if (!source.renameTo(target)) {
                source.copyTo(target, overwrite = true)
            }
            debugLine("DisappearingTimer", "Received media of $messageKey kept private")
            Uri.fromFile(target)
        } catch (e: Exception) {
            debugLine("DisappearingTimer", "Private copy failed for $messageKey, saved as usual: ${e.message}")
            null
        }
    }

    /**
     * An outgoing message gets the timer of its chat, on the wire and on its own row.
     *
     * A chat that never had a timer (no ChatTimer row, the case of every chat until somebody uses
     * the feature) leaves the message UNTOUCHED: no field on the wire, nothing written. Once a chat
     * has a row the value is always explicit, 0 included, so receivers never have to guess.
     *
     * The row matters as much as the wire: relays to further group members, sendMe answers and
     * re-sends are all rebuilt from the row (MessageData.fromMessage), never from this object.
     * Its key is the one sendMessageWork uses for the status, groupId when set, else messageId.
     *
     * Any failure returns the message unchanged: a message is never held back by its timer.
     */
    suspend fun stampOutgoing(context: Context, message: MessageData): MessageData {
        if (message.expireAfter != null || !appliesTo(message.type, message.subType)) return message
        return try {
            val timer = dao(context).get(message.toUserId) ?: return message
            val seconds = timer.seconds.takeIf { isAcceptable(it) } ?: 0L
            val expiresAt = if (seconds > 0) message.date + seconds * 1000 else null
            val key = message.groupId.ifEmpty { message.messageId }
            getMessageDao(context).setExpiry(key, seconds, expiresAt)
            expiresAt?.let { DisappearingSweep.scheduleAt(context, it) }
            debugLine("DisappearingTimer", "Outgoing $key stamped with ${seconds}s")
            message.copy(expireAfter = seconds)
        } catch (e: Exception) {
            debugLine("DisappearingTimer", "Stamp failed for ${message.messageId}, sent without timer: ${e.message}")
            message
        }
    }

    /**
     * The deadline of an incoming message, computed when it is saved (MessageRepository.saveMessage).
     *
     * The timer is the one the sender attached. When the sender said nothing (an older version, or
     * an older group relay that dropped the field) the chat's own timer applies, but only to a
     * message sent after that timer was set: the WhatsApp rule, which is a rule of the chat.
     *
     * The clock starts at the send time, or at the arrival time if earlier: phones share no clock,
     * and a sender clock running ahead must not make a message live longer.
     *
     * Known limit: a message from such a sender that arrives BEFORE the change line keeps no
     * deadline. Rare (an older phone in the chain and the two arriving out of order), and the safe
     * side: nothing is deleted that should have stayed.
     */
    suspend fun stampIncoming(context: Context, message: Message): Message {
        if (message.expiresAt != null || message.expired) return message
        if (!appliesTo(message.type, message.subType)) return message
        return try {
            val attached = message.expireAfter?.takeIf { isAcceptable(it) }
            val seconds = attached ?: run {
                val chatId = message.chatGroupId ?: message.fromUserId
                dao(context).get(chatId)
                    ?.takeIf { it.seconds > 0 && message.date >= it.since }
                    ?.seconds
            } ?: return message
            if (seconds <= 0) return message
            val start = minOf(message.date, message.receivedAt ?: System.currentTimeMillis())
            val expiresAt = start + seconds * 1000
            debugLine(
                "DisappearingTimer",
                "Incoming ${message.messageId} expires in ${(expiresAt - System.currentTimeMillis()) / 1000}s" +
                        if (attached == null) " (chat timer, sender did not say)" else ""
            )
            DisappearingSweep.scheduleAt(context, expiresAt)
            message.copy(expiresAt = expiresAt)
        } catch (e: Exception) {
            debugLine("DisappearingTimer", "Incoming stamp failed for ${message.messageId}: ${e.message}")
            message
        }
    }

    /**
     * This user changes the timer of [chatId]: stored here, then announced to the chat.
     *
     * [insert] saves the change line the way the chat screen saves any outgoing message
     * (MessageViewModel.insert), so the chat scrolls to it like to anything just sent.
     *
     * The send date is never earlier than the stored change: with a peer whose clock runs ahead,
     * "now" could be older than the change it announced, and every other phone would then ignore
     * ours. One millisecond after it keeps the order the user sees.
     */
    suspend fun setByMe(
        context: Context,
        chatId: String,
        seconds: Long,
        insert: suspend (Message) -> Boolean
    ): Boolean {
        if (!isAvailableFor(chatId) || !isAcceptable(seconds)) return false
        val myUserId = MySelf.userId() ?: return false

        // The setting is stored only once its change line is saved: a setting the chat does not
        // show, and the others were never told about, would leave this phone out of step.
        val notice = lock.withLock {
            val existing = try { dao(context).get(chatId) } catch (e: Exception) { null }
            val date = maxOf(System.currentTimeMillis(), (existing?.since ?: 0L) + 1)
            val line = buildNotice(context, chatId, myUserId, seconds, date)
            if (!insert(line)) {
                debugLine("DisappearingTimer", "Change line not saved for $chatId, setting unchanged")
                return false
            }
            dao(context).upsert(ChatTimer(chatId, seconds, date, myUserId))
            line
        }
        debugLine("DisappearingTimer", "Set by me: $chatId -> ${seconds}s")

        sendMessage(MessageData.fromMessage(notice))
        return true
    }

    private fun buildNotice(
        context: Context,
        chatId: String,
        myUserId: String,
        seconds: Long,
        date: Long
    ): Message {
        val isGroup = chatId.startsWith("group")
        return Message(
            uid = 0,
            fromUserId = myUserId,
            toUserId = chatId,
            messageId = guid(),
            replyId = "",
            groupId = "",
            groupSize = 0,
            text = legacyText(context, seconds),
            textAttached = seconds.toString(),
            nameAttached = null,
            uri = "",
            type = Type.TEXT,
            subType = SubType.TIMER,
            date = date,
            status = context.getString(R.string.sending),
            chatGroupId = if (isGroup) chatId else null,
            originalSenderId = if (isGroup) myUserId else null,
            // The line itself never disappears, as in WhatsApp.
            expireAfter = 0L
        )
    }

    /**
     * A change announced by somebody else in [chatId]. Kept only when newer than the stored one.
     * Returns true when the stored value changed.
     */
    suspend fun applyRemote(
        context: Context,
        chatId: String,
        seconds: Long,
        since: Long,
        changedBy: String
    ): Boolean {
        if (chatId.isEmpty() || !isAcceptable(seconds)) return false
        return try {
            lock.withLock {
                val existing = dao(context).get(chatId)
                if (existing != null && existing.since >= since) {
                    debugLine("DisappearingTimer", "Older change ignored for $chatId (${seconds}s)")
                    false
                } else {
                    dao(context).upsert(ChatTimer(chatId, seconds, since, changedBy))
                    debugLine("DisappearingTimer", "Applied remote change: $chatId -> ${seconds}s")
                    true
                }
            }
        } catch (e: Exception) {
            debugLine("DisappearingTimer", "Apply failed for $chatId: ${e.message}")
            false
        }
    }

    /**
     * "7 days", "24 hours", "2 minutes": whole days from two days up, else whole hours, else
     * minutes. One day reads "24 hours", as in WhatsApp.
     */
    fun formatDuration(context: Context, seconds: Long): String {
        val res = context.resources
        return when {
            seconds >= 2 * DAY && seconds % DAY == 0L -> {
                val n = (seconds / DAY).toInt()
                res.getQuantityString(R.plurals.disappearing_days, n, n)
            }
            seconds >= 3600 && seconds % 3600 == 0L -> {
                val n = (seconds / 3600).toInt()
                res.getQuantityString(R.plurals.disappearing_hours, n, n)
            }
            else -> {
                val n = (seconds / 60).toInt().coerceAtLeast(1)
                res.getQuantityString(R.plurals.disappearing_minutes, n, n)
            }
        }
    }

    /** Label of a choice in the dialog. */
    fun choiceLabel(context: Context, seconds: Long): String =
        if (seconds == 0L) context.getString(R.string.disappearing_off) else formatDuration(context, seconds)

    /**
     * The change line as shown in the chat, in this phone's language. [senderName] null means the
     * change is mine.
     */
    fun noticeText(context: Context, message: Message, senderName: String?): String {
        val seconds = noticeSeconds(message) ?: return message.text
        return if (seconds == 0L) {
            if (senderName == null) context.getString(R.string.disappearing_notice_off_me)
            else context.getString(R.string.disappearing_notice_off_other, senderName)
        } else {
            val duration = formatDuration(context, seconds)
            if (senderName == null) context.getString(R.string.disappearing_notice_on_me, duration)
            else context.getString(R.string.disappearing_notice_on_other, senderName, duration)
        }
    }

    /** The chat list preview of a change line. */
    fun previewText(context: Context, message: Message): String {
        val seconds = noticeSeconds(message) ?: return message.text
        return if (seconds == 0L) context.getString(R.string.disappearing_preview_off)
        else context.getString(R.string.disappearing_preview_on, formatDuration(context, seconds))
    }

    /** What an older version shows: a sentence in the sender's language, first person. */
    private fun legacyText(context: Context, seconds: Long): String =
        if (seconds == 0L) context.getString(R.string.disappearing_legacy_off)
        else context.getString(R.string.disappearing_legacy_on, formatDuration(context, seconds))
}
