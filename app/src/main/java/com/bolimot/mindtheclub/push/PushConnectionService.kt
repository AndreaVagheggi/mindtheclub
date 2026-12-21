package com.bolimot.mindtheclub.push

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.os.UserManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.firebase.MyFirebaseMessagingService
import com.bolimot.mindtheclub.functions.InstallationIdentity
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.start.MainActivity
import com.bolimot.mindtheclub.start.syncFirebaseTokenInBackground
import com.bolimot.mindtheclub.tools.MySelf
import com.google.firebase.Firebase
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.unifiedpush.android.connector.UnifiedPush
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/*
 * mtcx only: the app receives its own pushes, no distributor app to install.
 *
 *   PushConnectionService   foreground service, holds the line to our server (NtfyLine)
 *   PushConnectionReceiver  starts it at boot and after an update, and checks on it
 *   PushWatchWorker         every 15 minutes: restarts it, or collects the messages itself
 *   PushLines               what is stored: topics, keys, where each line resumes
 *
 * The plan and the reasons are in docs/push-integrato.md.
 */

private const val TAG = "PushConnection"

/** How a push reaches MyFirebaseMessagingService from inside this app. */
interface PushReceiver : IBinder {
    /** The JSON data map, Web Push layer already removed. Call it off the main thread. */
    fun receive(content: ByteArray)

    companion object {
        /** Bind action that asks MyFirebaseMessagingService for this binder, not the connector's. */
        const val ACTION_LOCAL = "com.bolimot.mindtheclub.push.LOCAL"
    }
}

/** Topics, keys and resume points. The topic is a capability: never in a log line. */
object PushLines {
    const val OWN = "push.mindtheclub.com"

    /** Only while our server does not answer. Same software, 250 messages a day at most. */
    const val FALLBACK = "ntfy.sh"

    private const val PREFS = "mtcx_push_lines"
    private const val KEY_PRIVATE = "private"
    private const val KEY_P256DH = "p256dh"
    private const val KEY_AUTH = "auth"
    private const val KEY_LEGACY_UNTIL = "legacyUntil"
    private const val KEY_NOTICE = "noticePending"
    private const val LEGACY_DONE = -1L
    private const val LEGACY_MS = 48 * 60 * 60 * 1000L
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

    @Volatile private var cachedKeys: WebPushKeys? = null

    private fun prefs(context: Context): SharedPreferences =
        context.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun keys(context: Context): WebPushKeys {
        cachedKeys?.let { return it }
        val p = prefs(context)
        val private = p.getString(KEY_PRIVATE, null)
        val p256dh = p.getString(KEY_P256DH, null)
        val auth = p.getString(KEY_AUTH, null)
        val saved = if (private != null && p256dh != null && auth != null) {
            WebPushKeys.restore(private, p256dh, auth)
        } else null
        val keys = saved ?: WebPushKeys.generate().also {
            p.edit(commit = true) {
                putString(KEY_PRIVATE, it.exportPrivate())
                putString(KEY_P256DH, it.p256dh)
                putString(KEY_AUTH, it.auth)
            }
            // New keys behind an address already published would make every push unreadable.
            if (p256dh != null) PushEndpointStore.setPublished(null, context)
        }
        cachedKeys = keys
        return keys
    }

    /**
     * "up" plus 12 random characters, the shape the ntfy app itself uses: ntfy.sh counts a topic
     * of exactly this length against its subscriber, any other against the sender's address,
     * which is Google's and shared.
     */
    @Synchronized
    fun topic(context: Context, host: String): String {
        val p = prefs(context)
        p.getString("topic@$host", null)?.let { return it }
        val random = SecureRandom()
        val topic = "up" + (1..12).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
        p.edit(commit = true) { putString("topic@$host", topic) }
        return topic
    }

    fun url(context: Context, host: String): String = "https://$host/${topic(context, host)}?up=1"

    fun endpoint(context: Context, host: String): PushEndpointData {
        val keys = keys(context)
        return PushEndpointData(url(context, host), keys.p256dh, keys.auth)
    }

    /** True for an address this app listens to by itself, false for one given by a distributor. */
    fun isOurs(context: Context, url: String?): Boolean =
        url != null && (url == url(context, OWN) || url == url(context, FALLBACK))

    fun memory(context: Context, host: String): LineMemory = PrefsMemory(prefs(context), host)

    /** Our address took over from a distributor app: keep listening to that one for two days. */
    fun startLegacyPeriod(context: Context) {
        if (prefs(context).getLong(KEY_LEGACY_UNTIL, 0L) != 0L) return
        prefs(context).edit {
            putLong(KEY_LEGACY_UNTIL, System.currentTimeMillis() + LEGACY_MS)
            putBoolean(KEY_NOTICE, true)
        }
    }

    /** True once, when the two days are over: time to leave the distributor. */
    @Synchronized
    fun consumeLegacyEnd(context: Context): Boolean {
        val until = prefs(context).getLong(KEY_LEGACY_UNTIL, 0L)
        if (until <= 0L || System.currentTimeMillis() < until) return false
        prefs(context).edit { putLong(KEY_LEGACY_UNTIL, LEGACY_DONE) }
        return true
    }

    /** True once, after the move from a distributor app: the user can be told. */
    fun consumeNotice(context: Context): Boolean {
        if (!prefs(context).getBoolean(KEY_NOTICE, false)) return false
        prefs(context).edit { remove(KEY_NOTICE) }
        return true
    }

    private class PrefsMemory(private val prefs: SharedPreferences, host: String) : LineMemory {
        private val keySince = "since@$host"
        private val keySeen = "seen@$host"
        private val seen = LinkedHashSet<String>().apply {
            prefs.getString(keySeen, null)?.split(',')?.filter { it.isNotEmpty() }?.let { addAll(it) }
        }

        override var since: Long
            get() = prefs.getLong(keySince, 0L)
            set(value) = prefs.edit { putLong(keySince, value) }

        @Synchronized
        override fun isNew(id: String): Boolean = id !in seen

        @Synchronized
        override fun markSeen(id: String) {
            seen.add(id)
            while (seen.size > MAX_SEEN) seen.remove(seen.first())
            prefs.edit { putString(keySeen, seen.joinToString(",")) }
        }

        private companion object {
            const val MAX_SEEN = 500
        }
    }
}

/** Opens push bodies and hands them to MyFirebaseMessagingService, in the order they came. */
private class PushInbox(private val context: Context) : ServiceConnection {
    private val receiver = CompletableDeferred<PushReceiver>()
    private val bound = context.bindService(
        Intent(context, MyFirebaseMessagingService::class.java).setAction(PushReceiver.ACTION_LOCAL),
        this,
        Context.BIND_AUTO_CREATE
    )

    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
        (service as? PushReceiver)?.let { receiver.complete(it) }
    }

    override fun onServiceDisconnected(name: ComponentName?) = Unit // Same process: it cannot die alone.

    /** Blocks, never on the main thread. False when the receiving side is not there. */
    fun deliver(body: ByteArray): Boolean {
        // The packet woke the phone for an instant; the handler takes its own wake lock later.
        val wakeLock = holdAwake(context, "message", 10_000L)
        try {
            val content = try {
                PushLines.keys(context).open(body)
            } catch (e: Exception) {
                debugLine(TAG, "Push body not readable, dropping it: ${e.javaClass.simpleName}")
                return true
            }
            val target = runBlocking { withTimeoutOrNull(8_000L) { receiver.await() } } ?: return false
            target.receive(content)
            return true
        } finally {
            if (wakeLock.isHeld) wakeLock.release()
        }
    }

    fun close() {
        if (bound) context.unbindService(this)
    }
}

private fun holdAwake(context: Context, why: String, ms: Long): PowerManager.WakeLock =
    (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MindTheClub:push-$why")
        .apply { setReferenceCounted(false); acquire(ms) }

/**
 * Holds the connection. A foreground service of type specialUse, like the ntfy app's, because
 * three things depend on it: in doze the process keeps its network and its wake locks, and an
 * incoming call may start CallService from the background.
 */
class PushConnectionService : Service() {

    companion object {
        private const val CHANNEL_ID = "push_connection"
        private const val NOTIFICATION_ID = 121

        /** How long our server must be unreachable, with a network, before ntfy.sh steps in. */
        private const val FALLBACK_AFTER_MS = 10 * 60_000L
        private const val FALLBACK_MIN_FAILURES = 3

        /** ntfy.sh may refuse the first messages (507) for some seconds after a new subscription. */
        private const val FALLBACK_SETTLE_MS = 30_000L

        /** Our server must hold for this long before the address goes back to it. */
        private const val RETURN_AFTER_MS = 60_000L

        /** The ntfy.sh line stays a little after the return, for what was already on its way. */
        private const val FALLBACK_LINGER_MS = 5 * 60_000L

        @Volatile
        private var instance: PushConnectionService? = null

        /** An identity to receive for, on a phone that still owns it, already unlocked once. */
        fun shouldRun(context: Context): Boolean =
            UserManagerCompat.isUserUnlocked(context) &&
                    !InstallationIdentity.isDeactivated(context) &&
                    MySelf.userId() != null

        /** Starts it, or checks on it when it is already there. False when Android refuses. */
        fun start(context: Context): Boolean {
            if (!shouldRun(context)) return false
            instance?.let { it.check(); return true }
            return try {
                ContextCompat.startForegroundService(context, Intent(context, PushConnectionService::class.java))
                true
            } catch (e: Exception) {
                // Android 12+ refuses it from the background, outside the exempt moments.
                debugLine(TAG, "Service start refused: ${e.javaClass.simpleName}")
                false
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val hasNetwork = MutableStateFlow(false)
    private var network: Network? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var inbox: PushInbox? = null

    @Volatile private var own: NtfyLine? = null
    @Volatile private var fallback: NtfyLine? = null
    private var fallbackJob: Job? = null
    private var ownPublishedSince = 0L

    /** The server whose address must be the published one; null until a line is confirmed. */
    private val wanted = MutableStateFlow<String?>(null)
    private val publishKick = Channel<Unit>(Channel.CONFLATED)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!promote()) {
            stopSelf()
            return
        }
        if (!shouldRun(this)) {
            stopSelf()
            return
        }
        debugLine(TAG, "Service started")
        instance = this
        inbox = PushInbox(applicationContext)
        watchNetwork()

        own = line(PushLines.OWN).also { scope.launch { it.run(hasNetwork) } }
        // Killed while on the reserve server: senders still use that address, listen there too.
        if (PushEndpointStore.published(this) == PushLines.url(this, PushLines.FALLBACK)) startFallback()

        scope.launch { publishLoop() }
        scope.launch {
            while (true) {
                delay(60_000L)
                evaluate()
            }
        }
        PushConnectionReceiver.scheduleCheck(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every startForegroundService must be answered, also when already running.
        if (instance == null || !promote()) {
            stopSelf()
            return START_NOT_STICKY
        }
        check()
        return START_STICKY
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            debugLine(TAG, "Service stopped")
        }
        own?.stop()
        fallback?.stop()
        scope.cancel()
        networkCallback?.let {
            (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it)
        }
        inbox?.close()
        super.onDestroy()
    }

    private fun promote(): Boolean {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        // Created every time: that is how its name follows the phone's language.
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.push_connection_channel), NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) }
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.mtc_logo_small_icon)
            .setContentTitle(getString(R.string.push_connection_text))
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .setGroup(CHANNEL_ID)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
            true
        } catch (e: Exception) {
            debugLine(TAG, "Foreground refused: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun line(host: String): NtfyLine {
        // Awake only while connecting: released as soon as the attempt succeeds or fails.
        var connecting: PowerManager.WakeLock? = null
        return NtfyLine(
            host = host,
            topic = PushLines.topic(this, host),
            memory = PushLines.memory(this, host),
            onMessage = { inbox?.deliver(it) ?: false },
            onChange = {
                evaluate()
                connecting?.let { if (it.isHeld) it.release() }
                connecting = null
            },
            beforeAttempt = { connecting = holdAwake(this, "connect", 20_000L) },
            log = { debugLine(TAG, it) },
            clock = { SystemClock.elapsedRealtime() }
        )
    }

    /** Wi-Fi to mobile and back: the old socket is dead without knowing it, so start again at once. */
    private fun watchNetwork() {
        val manager = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(available: Network) {
                val changed = network != null && network != available
                network = available
                hasNetwork.value = true
                if (changed) reconnectAll() else kickAll()
            }

            override fun onLost(lost: Network) {
                if (network != lost) return
                network = null
                hasNetwork.value = false
                reconnectAll()
            }
        }
        networkCallback = callback
        manager.registerDefaultNetworkCallback(callback)
    }

    private fun reconnectAll() {
        own?.reconnect()
        fallback?.reconnect()
    }

    private fun kickAll() {
        own?.kick()
        fallback?.kick()
        publishKick.trySend(Unit)
    }

    /** Called by the alarm, the worker and the app when opened. Never blocks. */
    fun check() {
        for (line in listOfNotNull(own, fallback)) {
            if (line.isSilent()) {
                debugLine(TAG, "${line.host} is silent, connecting again")
                line.reconnect()
            } else if (line.openSince == 0L) {
                line.kick()
            }
        }
        publishKick.trySend(Unit)
        evaluate()
    }

    /** Decides which server's address must be published, and whether the reserve is needed. */
    @Synchronized
    private fun evaluate() {
        if (InstallationIdentity.isDeactivated(this)) {
            debugLine(TAG, "Identity moved to another phone, stopping")
            stopSelf()
            return
        }
        val ownLine = own ?: return
        val reserve = fallback
        val now = SystemClock.elapsedRealtime()
        val published = PushEndpointStore.published(this)

        ownPublishedSince = if (published != ownLine.endpoint) 0L else ownPublishedSince.takeIf { it > 0L } ?: now

        if (ownLine.openSince > 0L) {
            if (reserve == null || now - ownLine.openSince >= RETURN_AFTER_MS) wanted.value = PushLines.OWN
            if (reserve != null && ownPublishedSince > 0L && wanted.value == PushLines.OWN &&
                now - maxOf(ownPublishedSince, ownLine.openSince) >= FALLBACK_LINGER_MS
            ) stopFallback()
        } else if (ownLine.downSince > 0L && now - ownLine.downSince >= FALLBACK_AFTER_MS &&
            ownLine.failures >= FALLBACK_MIN_FAILURES
        ) {
            // While the address is still a distributor's, that one keeps working by itself.
            val distributorServes = published != null && !PushLines.isOurs(this, published)
            if (reserve == null) {
                if (!distributorServes) startFallback()
            } else if (reserve.openSince > 0L && now - reserve.openSince >= FALLBACK_SETTLE_MS) {
                wanted.value = PushLines.FALLBACK
            }
        }

        if (published == ownLine.endpoint && PushLines.consumeLegacyEnd(this)) leaveDistributor()
    }

    @Synchronized
    private fun startFallback() {
        if (fallback != null) return
        debugLine(TAG, "Listening on ${PushLines.FALLBACK} too")
        val line = line(PushLines.FALLBACK)
        fallback = line
        fallbackJob = scope.launch { line.run(hasNetwork) }
    }

    @Synchronized
    private fun stopFallback() {
        debugLine(TAG, "Back on ${PushLines.OWN}, leaving ${PushLines.FALLBACK}")
        fallback?.stop()
        fallbackJob?.cancel()
        fallback = null
        fallbackJob = null
    }

    /** Two days after the move: nothing can be waiting there any more. */
    private fun leaveDistributor() {
        try {
            if (UnifiedPush.getSavedDistributor(this) != null) {
                UnifiedPush.unregister(this)
                debugLine(TAG, "Left the external distributor")
            }
        } catch (e: Exception) {
            debugLine(TAG, "Leaving the distributor failed: ${e.message}")
        }
    }

    private suspend fun publishLoop() {
        wanted.collectLatest { host ->
            if (host == null) return@collectLatest
            var pause = 5_000L
            while (!publish(host)) {
                withTimeoutOrNull(pause) { publishKick.receive() }
                pause = (pause * 2).coerceAtMost(10 * 60_000L)
            }
        }
    }

    /**
     * Makes [host]'s address the published one. It goes through syncFirebaseTokenInBackground,
     * which refuses, and deactivates this phone, when another installation owns the identity.
     * That check treats an unreadable document as "nobody": fine with the app open, not here,
     * where an old phone in a drawer could take an identity back by itself. So the document
     * must have been read from the server first.
     */
    private suspend fun publish(host: String): Boolean {
        val endpoint = PushLines.endpoint(this, host)
        if (PushEndpointStore.published(this) == endpoint.url) {
            if (PushEndpointStore.current(this) != endpoint) PushEndpointStore.setCurrent(endpoint, this)
            return true
        }
        if (InstallationIdentity.isDeactivated(this)) return true
        val userId = MySelf.userId() ?: return false

        val wakeLock = holdAwake(this, "publish", 60_000L)
        try {
            try {
                Firebase.firestore.collection("users").document(userId).get(Source.SERVER).await()
            } catch (e: Exception) {
                debugLine(TAG, "Address not published yet, identity not readable: ${e.javaClass.simpleName}")
                return false
            }
            val hadDistributor = UnifiedPush.getSavedDistributor(this) != null
            PushEndpointStore.setCurrent(endpoint, this)
            syncFirebaseTokenInBackground(userId)
            if (PushEndpointStore.published(this) != endpoint.url) {
                return InstallationIdentity.isDeactivated(this)
            }
            debugLine(TAG, "Now reachable through $host")
            if (hadDistributor && host == PushLines.OWN) PushLines.startLegacyPeriod(this)
            evaluate()
            return true
        } finally {
            if (wakeLock.isHeld) wakeLock.release()
        }
    }
}

/** Boot, app update, and the alarm that checks the line while the phone sleeps. */
class PushConnectionReceiver : BroadcastReceiver() {

    companion object {
        private const val ACTION_CHECK = "com.bolimot.mindtheclub.push.CHECK"
        private const val CHECK_EVERY_MS = 10 * 60_000L

        /**
         * A dead connection makes no noise and coroutine timers stop while the phone sleeps:
         * only an alarm finds it. Inexact, so it needs no permission and shares other wake-ups.
         */
        fun scheduleCheck(context: Context) {
            val intent = Intent(context, PushConnectionReceiver::class.java).setAction(ACTION_CHECK)
            val pending = PendingIntent.getBroadcast(
                context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + CHECK_EVERY_MS,
                pending
            )
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_CHECK, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Unit
            else -> return
        }
        if (!PushConnectionService.shouldRun(context)) return
        scheduleCheck(context)
        PushWatchWorker.schedule(context)
        if (!PushConnectionService.start(context)) PushWatchWorker.runNow(context)
    }
}

/**
 * The safety net. Every 15 minutes it brings the service back; when Android does not allow it
 * from the background, it collects what the server kept, so messages are late but never lost.
 * Calls do not ring in that state, until the app is opened.
 */
class PushWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    companion object {
        private const val PERIODIC_NAME = "PushWatchPeriodic"
        private const val NOW_NAME = "PushWatchNow"

        private fun network() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PushWatchWorker>(15, TimeUnit.MINUTES).setConstraints(network()).build()
            )
        }

        fun runNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                NOW_NAME,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<PushWatchWorker>().setConstraints(network()).build()
            )
        }
    }

    override suspend fun doWork(): Result {
        val context = applicationContext
        if (!PushConnectionService.shouldRun(context)) return Result.success()
        if (PushConnectionService.start(context)) return Result.success()

        val published = PushEndpointStore.published(context)
        val hosts = listOf(PushLines.OWN, PushLines.FALLBACK).filter { PushLines.url(context, it) == published }
        if (hosts.isEmpty()) return Result.success()

        debugLine(TAG, "Service not allowed now, collecting the messages")
        val inbox = PushInbox(context)
        try {
            for (host in hosts) {
                NtfyLine(
                    host = host,
                    topic = PushLines.topic(context, host),
                    memory = PushLines.memory(context, host),
                    onMessage = { inbox.deliver(it) },
                    onChange = {},
                    beforeAttempt = {},
                    log = { debugLine(TAG, it) },
                    clock = { SystemClock.elapsedRealtime() }
                ).poll()
            }
            // The handler works on the application scope: give it the time this job guarantees.
            delay(10_000L)
        } finally {
            inbox.close()
        }
        return Result.success()
    }
}
