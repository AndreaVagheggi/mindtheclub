package com.bolimot.mindtheclub.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PendingIntent.FLAG_ONE_SHOT
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import androidx.core.app.NotificationCompat
import androidx.core.app.TaskStackBuilder
import androidx.core.net.toUri
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.views.AppTab
import com.bolimot.mindtheclub.views.NewPeersActivity

/** Notification id of "new contact request": one at a time, a newer request replaces it. */
const val NEW_CONTACT_REQUEST_NOTIFICATION_ID = 137

/**
 * "New contact request", opening the New contact requests screen. Shown by AppTab when a
 * request arrives with the app open, and by the CONTACT_REQUEST push for a club request, which
 * is never auto-accepted and would otherwise wait unseen until the app is opened.
 * Moved here unchanged from AppTab.showNewRequestNotification on 8 Dec 2026.
 */
fun showNewContactRequestNotification(context: Context) {
    val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val channelId = "NewRequestNotification_v2"

    if (notificationManager.getNotificationChannel(channelId) == null) {
        // Remove the old channel: it may hold a stale numeric-ID sound URI
        notificationManager.deleteNotificationChannel("NewRequestNotification")

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .build()

        // Name based URI: numeric R.raw ids shift between builds, and the channel stores
        // the URI permanently at creation time.
        val soundUri = ("android.resource://" + context.packageName + "/raw/notification_sound").toUri()

        val channel = NotificationChannel(channelId, "New Request Channel", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Channel for new requests"
            setSound(soundUri, audioAttributes)
            setShowBadge(true)
        }
        notificationManager.createNotificationChannel(channel)
    }

    val backStackIntent = Intent(context, AppTab::class.java)
    val newRequestsIntent = Intent(context, NewPeersActivity::class.java)

    val pendingIntent = TaskStackBuilder.create(context)
        .addNextIntentWithParentStack(backStackIntent)
        .addNextIntent(newRequestsIntent)
        .getPendingIntent(FLAG_ONE_SHOT, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    val builder = NotificationCompat.Builder(context, channelId)
        .setSmallIcon(R.drawable.mtc_logo_small_icon)
        .setContentTitle(context.getString(R.string.new_contact_request))
        .setContentText(context.getString(R.string.contact_request))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)

    builder.setContentIntent(pendingIntent)

    notificationManager.notify(NEW_CONTACT_REQUEST_NOTIFICATION_ID, builder.build())
}
