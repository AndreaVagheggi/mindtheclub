package com.bolimot.mindtheclub.functions

import ProcessedMessageCache
import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.bolimot.mindtheclub.database.database.AppDatabase
import com.bolimot.mindtheclub.database.database.DatabaseProvider
import com.bolimot.mindtheclub.database.inbox.Inbox
import com.bolimot.mindtheclub.database.message.Message
import com.bolimot.mindtheclub.sending.computeDeliveryDocId
import com.bolimot.mindtheclub.sending.notifyRemotePeer
import com.bolimot.mindtheclub.sending.stopSendPipeline
import com.bolimot.mindtheclub.start.App
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.Notify
import com.bolimot.mindtheclub.tools.Type
import com.bolimot.mindtheclub.works.DisappearingSweepWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Disappearing messages, the part that removes them: see docs/disappearing-messages.md, sections
 * 6.3, 7 and 8.
 *
 * Each phone removes its own copies when their deadline passes and tells nobody: sender and
 * receivers know the same deadline, so every side of every recovery loop stops on its own.
 *
 * An expired message is not deleted outright. Its row stays as an empty TOMBSTONE (expired = 1)
 * for [TOMBSTONE_KEEP_MS], because every duplicate guard of the receive path looks for that row:
 * deleting it would turn late copies and leftovers into "never seen" content that recovery asks
 * for again (MessageRepository.purgeChatLeftovers explains how that went on 19 Aug).
 *
 * Nothing here runs for a message without a deadline, which is every message of a chat that never
 * had a timer.
 */
object DisappearingSweep {

    /** The longest recovery ceiling in the system: delivery document and pending tracker, 14 days. */
    private const val TOMBSTONE_KEEP_MS = 14L * 24 * 60 * 60 * 1000

    private const val WORK_NAME = "disappearingSweep"
    private const val PREFS = "DisappearingSweepPrefs"
    private const val KEY_SCHEDULED_AT = "scheduledAt"

    private val lock = Mutex()

    private fun messageDao(context: Context) = DatabaseProvider.provideDatabase(context).messageDao()

    // ------------------------------------------------------------------ deadlines

    /** True when a message sent at [date] with [expireAfter] seconds is past its deadline. */
    fun isPastDeadline(date: Long, expireAfter: Long?): Boolean {
        if (expireAfter == null || expireAfter <= 0L || date <= 0L) return false
        return date + expireAfter * 1000 <= System.currentTimeMillis()
    }

    /** True for a row that must never be served, relayed or shown again. */
    fun isGone(message: Message?): Boolean {
        if (message == null) return false
        if (message.expired) return true
        val expiresAt = message.expiresAt ?: return false
        return expiresAt <= System.currentTimeMillis()
    }

    /**
     * The deadline read back from a batch table, for the dispatch paths that only have the tables.
     * Batch tables built before this version have no expireAfter column: never past a deadline.
     */
    fun batchIsPastDeadline(messageId: String): Boolean {
        if (!messageId.matches(Regex("^[a-zA-Z0-9_]+$"))) return false
        return try {
            val db = AppDatabase.getInstance(App.context()).openHelper.readableDatabase
            db.query("SELECT date, expireAfter FROM batch${messageId}1 LIMIT 1", emptyArray()).use { c ->
                if (!c.moveToFirst() || c.isNull(1)) return false
                isPastDeadline(c.getLong(0), c.getLong(1))
            }
        } catch (e: Exception) {
            false
        }
    }

    // ------------------------------------------------------------------ the sweep

    /**
     * Expires every message past its deadline, drops old tombstones and schedules the next run.
     * Safe to call from anywhere and as often as wanted: it does nothing when nothing is due.
     * Runs on the IO dispatcher whatever the caller. Returns how many messages it expired.
     */
    suspend fun sweep(context: Context): Int = withContext(Dispatchers.IO) {
        var expired = 0
        try {
            lock.withLock {
                val dao = messageDao(context)
                val now = System.currentTimeMillis()
                val due = dao.getDueExpiries(now)
                if (due.isNotEmpty()) {
                    debugLine("DisappearingSweep", "${due.size} message(s) past their deadline")
                }
                for (message in due) {
                    expireMessage(context, message)
                    expired++
                }
                val dropped = dao.deleteOldTombstones(now - TOMBSTONE_KEEP_MS)
                if (dropped > 0) debugLine("DisappearingSweep", "Dropped $dropped old tombstone(s)")
            }
        } catch (e: Exception) {
            debugLine("DisappearingSweep", "Sweep failed: ${e.message}")
        }
        scheduleNext(context)
        expired
    }

    /**
     * One message, in the order purgeChatLeftovers taught: stop sending, clear the trackers, and
     * only then the chunks. Every step is independent: one failing never stops the others.
     */
    private suspend fun expireMessage(context: Context, message: Message) {
        val messageId = message.messageId
        val contentKey = contentKeyOf(messageId, message.chatGroupId, message.originalSenderId, message.date)
        val inboxDao = getInboxDao(context)

        // 1. Every transfer of this content that this phone could still be running or retrying:
        //    its batch tables (1:1, group origin and relays alike) and its pending entries.
        step("stop sending $messageId") {
            for ((hopId, toUserId) in batchHopsOf(message)) {
                stopSendPipeline(hopId, toUserId, context)
            }
            PendingMessageTracker.getAll(context)
                .filter { it.messageKey == messageId || it.messageId == messageId || sameContent(it, message) }
                .forEach { PendingMessageTracker.remove(context, it.messageId, it.toUserId) }
        }

        // 2. What this phone was waiting for or owed about it.
        step("clear trackers $messageId") {
            val incomingIds = inboxDao.getMessageIdsForContentKey(contentKey).toMutableSet()
            incomingIds.add(messageId)
            IncomingPendingTracker.getAll(context)
                .filter { it.messageId in incomingIds }
                .forEach { IncomingPendingTracker.remove(context, it.messageId, it.fromUserId, "expired") }
            for (id in incomingIds) RecoveryProgress.clear(context, id)
            message.originalSenderId?.let { GroupSeenTracker.remove(context, messageId, it, "expired") }
        }

        // 3. Only now the chunks: a tracker left without chunks would ask for the whole message.
        step("drop chunks $messageId") { inboxDao.deleteByContent(contentKey) }

        // 4. Its files, its reactions, its browsing rows and its per member statuses.
        step("delete files $messageId") { deletePrivateFiles(context, message) }
        step("delete reactions $messageId") { getReactionRepository(context).deleteReactions(messageId) }
        step("delete browsing rows $messageId") {
            getImageDao(context).deleteImages(listOf(messageId))
            getVideoDao(context).deleteImages(listOf(messageId))
        }
        step("delete statuses $messageId") {
            DatabaseProvider.provideDatabase(context).groupMessageStatusDao().deleteForMessage(messageId)
        }

        // 5. The row becomes a tombstone.
        step("tombstone $messageId") {
            messageDao(context).markTombstone(messageId)
            debugLine("DisappearingSweep", "Expired $messageId (${message.type})")
        }
    }

    private suspend fun step(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            debugLine("DisappearingSweep", "Could not $what: ${e.message}")
        }
    }

    private fun sameContent(entry: PendingMessageTracker.PendingEntry, message: Message): Boolean =
        !message.chatGroupId.isNullOrEmpty() &&
                entry.chatGroupId == message.chatGroupId &&
                entry.originalSenderId == (message.originalSenderId ?: "") &&
                entry.messageDate == message.date

    /**
     * Every batch table on this phone that carries this content, as (messageId, toUserId): the
     * message's own tables (1:1), and every group hop, origin or relay, whose rows carry the same
     * group, original sender and date. Hop ids are digests (groupHopId), so they are found by what
     * the rows say, not by name.
     */
    private fun batchHopsOf(message: Message): Set<Pair<String, String>> {
        val found = LinkedHashSet<Pair<String, String>>()
        val db = AppDatabase.getInstance(App.context()).openHelper.readableDatabase
        val tables = mutableListOf<String>()
        db.query("SELECT name FROM sqlite_master WHERE type='table' AND name LIKE 'batch%'", emptyArray()).use { c ->
            while (c.moveToNext()) tables.add(c.getString(0))
        }
        for (table in tables) {
            if (!table.matches(Regex("^[a-zA-Z0-9_]+$"))) continue
            try {
                db.query(
                    "SELECT messageId, toUserId, chatGroupId, originalSenderId, date FROM `$table` LIMIT 1",
                    emptyArray()
                ).use { c ->
                    if (!c.moveToFirst()) return@use
                    val hopId = c.getString(0) ?: return@use
                    val toUserId = c.getString(1) ?: ""
                    val sameMessage = hopId == message.messageId
                    val sameGroupContent = !message.chatGroupId.isNullOrEmpty() &&
                            c.getString(2) == message.chatGroupId &&
                            c.getString(3) == message.originalSenderId &&
                            c.getLong(4) == message.date
                    if (sameMessage || sameGroupContent) found.add(hopId to toUserId)
                }
            } catch (_: Exception) { }
        }
        return found
    }

    /**
     * Deletes the files of an expired message, ONLY inside this app's own storage and only when no
     * other live message uses them. A file in the phone's public gallery is never touched here:
     * the user may have it elsewhere, and received media of a disappearing chat are kept out of the
     * gallery by a later step. Contact cards and profiles point at contacts' pictures: never.
     */
    private suspend fun deletePrivateFiles(context: Context, message: Message) {
        if (message.type == Type.CONTACT || message.type == Type.PROFILE) return
        if (message.uri.isBlank()) return
        val uris = if (message.type == Type.MULTIPLE_IMAGES) splitToList(message.uri) else listOf(message.uri)
        val roots = listOfNotNull(context.filesDir?.canonicalPath, context.cacheDir?.canonicalPath)
        val dao = messageDao(context)

        for (uriString in uris) {
            if (uriString.isBlank()) continue
            val uri = Uri.parse(uriString)
            if (uri.scheme != "file") continue
            val file = File(uri.path ?: continue)
            val path = file.canonicalPath
            if (roots.none { path.startsWith(it + File.separator) }) continue
            if (dao.countOtherUsersOfUri(uriString, message.messageId) > 0) {
                debugLine("DisappearingSweep", "File of ${message.messageId} still used by another message, kept")
                continue
            }
            if (file.exists()) file.delete()
            if (message.type == Type.IMAGE) {
                val dot = path.lastIndexOf('.')
                if (dot > 0) File(path.substring(0, dot) + "preview" + path.substring(dot)).let { if (it.exists()) it.delete() }
            }
        }
        if (message.type == Type.IMAGE) {
            File(context.filesDir, "${message.messageId}preview.jpg").let { if (it.exists()) it.delete() }
        }
    }

    // ------------------------------------------------------------------ arrival

    /**
     * True when a chunk belongs to content whose deadline has already passed. Only the timer the
     * sender attached is read here, never the chat's: this runs on every first chunk, and a
     * fallback read would cost a database lookup on all traffic. Content from a sender that
     * attached nothing is caught at assembly, see [isExpiredAtAssembly].
     */
    fun isChunkPastDeadline(chunk: Inbox): Boolean =
        isPastDeadline(chunk.date, chunk.expireAfter?.takeIf { DisappearingTimer.isAcceptable(it) })

    /**
     * At assembly: the content is past its deadline (attached timer, or the chat's for a sender
     * that attached nothing), or this phone already holds it as a tombstone.
     */
    suspend fun isExpiredAtAssembly(context: Context, chunk: Inbox): Boolean {
        if (!DisappearingTimer.appliesTo(chunk.type, chunk.subType)) return false
        if (isGone(savedRowOf(context, chunk))) return true
        if (isChunkPastDeadline(chunk)) return true
        if (chunk.expireAfter != null) return false
        return try {
            val chatId = chunk.chatGroupId ?: chunk.fromUserId
            val timer = DatabaseProvider.provideDatabase(context).chatTimerDao().get(chatId)
            timer != null && timer.seconds > 0 && chunk.date >= timer.since &&
                    isPastDeadline(chunk.date, timer.seconds)
        } catch (e: Exception) {
            false
        }
    }

    /**
     * The id a receive function saves this content under (receiveManager: messageKey), so the
     * tombstone sits exactly where the real message would have.
     */
    private fun rowKeyOf(chunk: Inbox): String = when {
        chunk.type == Type.MULTIPLE_IMAGES -> chunk.groupId.ifEmpty { chunk.messageId }
        chunk.chatGroupId != null && chunk.groupId.isNotEmpty() -> chunk.groupId
        else -> chunk.messageId
    }

    /** The saved row of the content a chunk belongs to, if this phone has one. */
    private suspend fun savedRowOf(context: Context, chunk: Inbox): Message? {
        val dao = messageDao(context)
        dao.getMessage(rowKeyOf(chunk))?.let { return it }
        // The placeholder key (receiveData.insertReceivingPlaceholder), when it differs.
        dao.getMessage(chunk.groupId.ifEmpty { chunk.messageId })?.let { return it }
        val group = chunk.chatGroupId
        val sender = chunk.originalSenderId
        if (!group.isNullOrEmpty() && !sender.isNullOrEmpty() && chunk.date > 0L) {
            return dao.getGroupMessage(group, sender, chunk.date)
        }
        return null
    }

    /**
     * Content that reached this phone after its deadline: acknowledged and discarded, never saved,
     * shown, notified or relayed. Mirrors the "duplicate group message" branch of the receive
     * functions, with two differences on purpose:
     *  - NOT markContentComplete: this phone must never be picked as a seeder for content it
     *    does not hold (RecoverySource);
     *  - a tombstone row is left behind, so that later chunks of the same content are dropped by
     *    the existing "already assembled" check in receiveData, instead of starting again.
     *
     * The acknowledgement is what stops the sender: without it, it would announce for days a
     * message nobody will ever take.
     *
     * [chunk] is any chunk of the content; its fields identify it.
     */
    suspend fun acceptExpiredOnArrival(context: Context, chunk: Inbox) {
        try {
            val contentKey = contentKeyOf(chunk)
            val existing = savedRowOf(context, chunk)
            when {
                existing == null -> insertTombstoneFor(context, chunk)
                // A half received placeholder: it becomes the tombstone.
                !existing.expired -> lock.withLock { expireMessage(context, existing) }
            }
            getInboxDao(context).deleteByContent(contentKey)
            ProcessedMessageCache.markProcessed(chunk.messageId)

            val originalSenderId = chunk.originalSenderId
            val deliveryId = chunk.chatGroupId?.let {
                computeDeliveryDocId(it, originalSenderId ?: chunk.fromUserId, chunk.date)
            }
            notifyRemotePeer(chunk.fromUserId, chunk.messageId, Notify.ALL_RECEIVED, deliveryId)
            if (deliveryId != null && originalSenderId != null && originalSenderId != chunk.fromUserId) {
                notifyRemotePeer(originalSenderId, chunk.messageId, Notify.ALL_RECEIVED, deliveryId)
            }
            debugLine("DisappearingSweep", "Arrived past its deadline, acknowledged and discarded: ${chunk.messageId}")
        } catch (e: Exception) {
            debugLine("DisappearingSweep", "Expired arrival handling failed for ${chunk.messageId}: ${e.message}")
        }
    }

    /** The tombstone of content never saved here, keyed the way the receive functions key it. */
    private suspend fun insertTombstoneFor(context: Context, chunk: Inbox) {
        val myUserId = MySelf.userId() ?: return
        val key = rowKeyOf(chunk)
        val tombstone = Message(
            uid = 0,
            fromUserId = chunk.chatGroupId ?: chunk.originalSenderId ?: chunk.fromUserId,
            toUserId = myUserId,
            messageId = key,
            replyId = null,
            groupId = chunk.groupId,
            groupSize = chunk.groupSize,
            text = "",
            textAttached = null,
            nameAttached = null,
            uri = "",
            type = chunk.type,
            subType = chunk.subType,
            date = chunk.date,
            status = "",
            reaction = null,
            chatGroupId = chunk.chatGroupId,
            originalSenderId = chunk.originalSenderId,
            receivedAt = System.currentTimeMillis(),
            expireAfter = chunk.expireAfter,
            // The guard period of a tombstone counts from here.
            expiresAt = System.currentTimeMillis(),
            expired = true
        )
        try {
            messageDao(context).insert(tombstone)
        } catch (e: Exception) {
            // Unique messageId: another copy got there first, which is just as good.
            debugLine("DisappearingSweep", "Tombstone for $key not inserted: ${e.message}")
        }
    }

    // ------------------------------------------------------------------ scheduling

    /**
     * Makes sure a sweep runs at [expiresAt]. Only moves the planned run EARLIER: a later deadline
     * never postpones an earlier one. Android may still run it late (invariant 16); the chat on
     * screen does not depend on it.
     */
    fun scheduleAt(context: Context, expiresAt: Long) {
        try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val planned = prefs.getLong(KEY_SCHEDULED_AT, 0L)
            val now = System.currentTimeMillis()
            if (planned in (now + 1) until expiresAt) return
            val delay = (expiresAt - now).coerceAtLeast(0L)
            val request = OneTimeWorkRequestBuilder<DisappearingSweepWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
            prefs.edit { putLong(KEY_SCHEDULED_AT, expiresAt) }
        } catch (e: Exception) {
            debugLine("DisappearingSweep", "Scheduling failed: ${e.message}")
        }
    }

    /** After a sweep: plan the next one from the database, or nothing when no deadline is left. */
    private suspend fun scheduleNext(context: Context) {
        try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.edit { remove(KEY_SCHEDULED_AT) }
            val next = messageDao(context).getNextExpiry() ?: return
            scheduleAt(context, next)
        } catch (e: Exception) {
            debugLine("DisappearingSweep", "Next sweep not planned: ${e.message}")
        }
    }

    /** The next deadline of one chat, for the chat screen. */
    fun observeNextExpiryForChat(context: Context, remoteUserId: String): Flow<Long?> {
        val myUserId = MySelf.userId() ?: return emptyFlow()
        return messageDao(context).observeNextExpiryForChat(myUserId, remoteUserId)
    }
}
