package com.bolimot.mindtheclub.functions

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.chat.ChatScreen
import com.bolimot.mindtheclub.contactAcquisition.getAcquisitionStatus
import com.bolimot.mindtheclub.sending.notifyRemotePeer
import com.bolimot.mindtheclub.tools.Location
import com.bolimot.mindtheclub.tools.Notify
import com.bolimot.mindtheclub.tools.ProfileType

private const val TAG = "DirectContactGate"
private const val NOTICE_PREFS = "NotAContactNotice"
private const val NOTICE_INTERVAL_MS = 24 * 60 * 60 * 1000L
private const val CHANNEL_ID = "contact_status"

/**
 * Direct (non group) messages are accepted only from a contact.
 *
 * Deleting a contact is local: the other side keeps us and keeps writing. The FCM gate lets a
 * fellow group member through, rightly, because group traffic comes from members who are not
 * necessarily contacts; but it cannot tell a group message from a direct one. So a direct
 * message from a former contact who shares a group with us was saved and notified with no chat
 * to show it in, and answered allReceived: the sender saw it delivered (Noemi e Gio, 4 Dec
 * 2026, the "ghost" notification).
 *
 * Here the direct message is refused instead: never stored, never notified. The sender is told
 * with CANCEL_TRANSFER, which every build already understands (it stops the send and marks the
 * message cancelled), plus NOT_A_CONTACT so an updated sender can say why.
 */
object DirectContactGate {

    /**
     * A contact, or one being acquired right now: a peer row (any status, a pending request
     * included) or an acquisition in progress, same rule as the FCM gate minus the group branch.
     */
    suspend fun isKnownContact(context: Context, userId: String): Boolean {
        if (getPeerDao(context).exist(userId)) return true
        return getAcquisitionStatus(userId, Location.LOCAL, ProfileType.LOCAL, context) != null ||
            getAcquisitionStatus(userId, Location.LOCAL, ProfileType.REMOTE, context) != null ||
            getAcquisitionStatus(userId, Location.REMOTE, ProfileType.LOCAL, context) != null ||
            getAcquisitionStatus(userId, Location.REMOTE, ProfileType.REMOTE, context) != null
    }

    /**
     * Refuses direct message [messageId] from [fromUserId]. Marked cancelled first, so the
     * chunks still in flight and every recovery nudge for it are dropped silently by the checks
     * that already exist (receiveData, PENDING, COMPLETED): the sender is answered once.
     */
    fun refuse(context: Context, fromUserId: String, messageId: String) {
        if (messageId.isEmpty() || CancelledTransferRegistry.isCancelled(context, messageId)) return
        CancelledTransferRegistry.markCancelled(context, messageId)
        debugLine(TAG, "Refused direct message $messageId from $fromUserId: not a contact")
        notifyRemotePeer(fromUserId, messageId, Notify.CANCEL_TRANSFER)
        notifyRemotePeer(fromUserId, messageId, Notify.NOT_A_CONTACT)
    }
}

/**
 * Sender side of NOT_A_CONTACT: tells the user, at most once a day per person, that their
 * messages to [peerUserId] are not delivered because that person no longer has them as a
 * contact. The message itself is already marked cancelled by CANCEL_TRANSFER.
 */
suspend fun showNotAContactNotice(context: Context, peerUserId: String) {
    val peer = getPeerDao(context).getPeer(peerUserId) ?: return

    val prefs = context.getSharedPreferences(NOTICE_PREFS, Context.MODE_PRIVATE)
    val now = System.currentTimeMillis()
    if (now - prefs.getLong(peerUserId, 0L) < NOTICE_INTERVAL_MS) return
    prefs.edit { putLong(peerUserId, now) }

    val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (notificationManager.getNotificationChannel(CHANNEL_ID) == null) {
        notificationManager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.not_a_contact_channel),
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }

    val intent = Intent(context, ChatScreen::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra("userId", peerUserId)
    }
    val pendingIntent = PendingIntent.getActivity(
        context,
        "notContact_$peerUserId".hashCode(),
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val text = context.getString(R.string.not_a_contact_notice, peer.name)
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.mtc_logo_small_icon)
        .setContentTitle(peer.name)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setAutoCancel(true)
        .setContentIntent(pendingIntent)
        .build()

    try {
        notificationManager.notify("notContact_$peerUserId".hashCode(), notification)
        debugLine(TAG, "Not-a-contact notice shown for $peerUserId")
    } catch (e: SecurityException) {
        debugLine(TAG, "SecurityException on not-a-contact notice: ${e.message}")
    }
}
