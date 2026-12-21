package com.bolimot.mindtheclub.push

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** What a line must remember across process restarts: where to resume and what it already saw. */
interface LineMemory {
    /** Server time, in seconds, of the last message handled or of the first connection; 0 if none. */
    var since: Long
    fun isNew(id: String): Boolean
    fun markSeen(id: String)
}

/**
 * One connection to one ntfy server, for one topic: the part the ntfy app used to play.
 *
 * It reads the topic's JSON stream, a plain HTTPS response that never ends, one event per line.
 * The stream, not the websocket: on the stream the server's keepalive is an ordinary line, so
 * we can see it is alive, while OkHttp answers websocket pings without ever telling us. The cost
 * on the radio is the same.
 *
 * Nothing is lost while the line is down: ntfy keeps the messages (seven days on our server) and
 * "since" asks for them. It asks by time, never by message id: sendUnifiedPush sends the real
 * time signals with "Cache: no", ntfy forgets those at once, and resuming from an id it does not
 * know replays the whole seven days (ntfy 2.38.4, ResolveMarker). The half minute of overlap
 * brings back messages already seen: [LineMemory.isNew] drops them.
 *
 * No Android class in here, on purpose: this file runs on a PC against the real server.
 */
class NtfyLine(
    val host: String,
    private val topic: String,
    private val memory: LineMemory,
    /** One push body. False when it could not be handed over: the line drops and asks again. */
    private val onMessage: (ByteArray) -> Boolean,
    /** Opened, closed, or a sign of life from the server. */
    private val onChange: () -> Unit,
    /** Just before each connection attempt: the phone must stay awake for it. */
    private val beforeAttempt: () -> Unit,
    private val log: (String) -> Unit,
    /** Milliseconds, counting the time the phone sleeps too. */
    private val clock: () -> Long
) {
    /** What goes to updateMyPushEndpoint. "up=1" tells ntfy the body is a UnifiedPush message. */
    val endpoint: String = "https://$host/$topic?up=1"

    /** When the current connection was confirmed by the server; 0 while there is none. */
    @Volatile var openSince = 0L
        private set

    /** Since when it is down although the phone has a network; 0 when open, or with no network. */
    @Volatile var downSince = 0L
        private set

    @Volatile var failures = 0
        private set

    @Volatile private var lastEventAt = 0L
    @Volatile private var lastKeepaliveAt = 0L
    @Volatile private var keepaliveGap = 0L
    /** Server time of the last keepalive: everything before it has arrived. Not worth saving. */
    @Volatile private var aliveAt = 0L
    @Volatile private var call: Call? = null
    @Volatile private var stopped = false

    private val kicks = Channel<Unit>(Channel.CONFLATED)

    /** Keeps the line up until [stop]. Waits, without trying, while there is no network. */
    suspend fun run(hasNetwork: StateFlow<Boolean>) {
        while (currentCoroutineContext().isActive && !stopped) {
            if (!hasNetwork.value) {
                downSince = 0L
                hasNetwork.first { it }
            }
            if (downSince == 0L) downSince = clock()

            kicks.tryReceive()
            beforeAttempt()
            val why = connect()
            if (stopped) return
            val lasted = if (openSince > 0L) clock() - openSince else 0L
            openSince = 0L
            // A line that stayed up starts again from the shortest pause.
            if (lasted > STABLE_MS) failures = 0
            failures++
            log("$host down ($why), was up ${lasted / 1000}s, failure $failures")
            onChange()

            withTimeoutOrNull(pause(failures)) { kicks.receive() }
        }
    }

    /** Try now instead of waiting for the pause to end. Nothing happens on an open line. */
    fun kick() {
        kicks.trySend(Unit)
    }

    /** Drops whatever is there and connects again at once: the network changed, or it went quiet. */
    fun reconnect() {
        kicks.trySend(Unit)
        call?.cancel()
    }

    fun stop() {
        stopped = true
        reconnect()
    }

    /** True when the server has been quiet for longer than its own rhythm allows. */
    fun isSilent(): Boolean = openSince > 0L && clock() - lastEventAt > silenceLimit()

    /** Asks once for what the server kept, without staying connected. False when it did not answer. */
    suspend fun poll(): Boolean = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url("https://$host/$topic/json?poll=1&since=${resumeFrom() ?: "all"}").build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext false
                val source = response.body?.source() ?: return@withContext false
                while (!source.exhausted()) handle(source.readUtf8LineStrict(MAX_LINE))
            }
            true
        } catch (e: Exception) {
            log("$host poll failed: ${e.javaClass.simpleName}")
            false
        }
    }

    /** One connection, from the request to its end. Returns why it ended. */
    private suspend fun connect(): String = coroutineScope {
        // The stream has no read timeout of its own at first, so a server that accepts and then
        // says nothing is cut here.
        val guard = launch {
            delay(OPEN_TIMEOUT_MS)
            if (openSince == 0L) call?.cancel()
        }
        val why = withContext(Dispatchers.IO) {
            try {
                val since = resumeFrom()?.let { "?since=$it" } ?: ""
                val c = client.newCall(Request.Builder().url("https://$host/$topic/json$since").build())
                call = c
                if (stopped) return@withContext "stopped"
                c.execute().use { response ->
                    if (!response.isSuccessful) return@withContext "HTTP ${response.code}"
                    val source = response.body?.source() ?: return@withContext "no body"
                    while (true) {
                        source.timeout().timeout(silenceLimit(), TimeUnit.MILLISECONDS)
                        handle(source.readUtf8LineStrict(MAX_LINE))
                    }
                    @Suppress("UNREACHABLE_CODE") "end"
                }
            } catch (e: EOFException) {
                "closed by the server"
            } catch (e: IOException) {
                // The class name only: a message could carry the address of the topic.
                e.javaClass.simpleName
            } catch (e: Exception) {
                "unexpected ${e.javaClass.simpleName}"
            } finally {
                call = null
            }
        }
        guard.cancel()
        why
    }

    private fun handle(line: String) {
        if (line.isBlank()) return
        val event = JSONObject(line)
        val now = clock()
        lastEventAt = now
        when (event.optString("event")) {
            "open" -> {
                // From here on nothing can be missed, even if no message ever arrives before
                // the first interruption.
                if (memory.since == 0L) memory.since = event.getLong("time")
                lastKeepaliveAt = 0L
                downSince = 0L
                openSince = now
                log("$host open")
                onChange()
            }

            "keepalive" -> {
                if (lastKeepaliveAt > 0L) keepaliveGap = now - lastKeepaliveAt
                lastKeepaliveAt = now
                aliveAt = event.getLong("time")
                onChange()
            }

            "message" -> {
                val id = event.getString("id")
                if (!memory.isNew(id)) return
                val text = event.optString("message")
                val body = try {
                    if (event.optString("encoding") == "base64") Base64.getDecoder().decode(text)
                    else text.toByteArray(Charsets.UTF_8)
                } catch (e: IllegalArgumentException) {
                    null // Not one of ours: skipped like any seen message, or it would come back for ever.
                }
                if (body != null && !onMessage(body)) throw IOException("message not handed over")
                memory.markSeen(id)
                memory.since = maxOf(memory.since, event.getLong("time"))
            }
        }
    }

    private fun resumeFrom(): Long? =
        maxOf(memory.since, aliveAt).takeIf { it > 0L }?.let { it - OVERLAP_S }

    /**
     * How long the server may say nothing: a little more than two of its keepalives. The
     * interval is learnt from the server, so it can be changed there without touching the app.
     */
    private fun silenceLimit(): Long =
        if (keepaliveGap <= 0L) MAX_SILENCE_MS
        else (keepaliveGap * 2 + 60_000L).coerceIn(MIN_SILENCE_MS, MAX_SILENCE_MS)

    companion object {
        private const val STABLE_MS = 60_000L
        private const val OVERLAP_S = 30L
        private const val OPEN_TIMEOUT_MS = 40_000L
        private const val MIN_SILENCE_MS = 120_000L
        private const val MAX_SILENCE_MS = 10 * 60_000L
        private const val MAX_PAUSE_MS = 5 * 60_000L
        private const val MAX_LINE = 1L shl 20

        /** 1, 2, 4 ... seconds up to five minutes, half of it random: phones must not return together. */
        private fun pause(failures: Int): Long {
            val full = (1000L shl (failures - 1).coerceIn(0, 9)).coerceAtMost(MAX_PAUSE_MS)
            return full / 2 + Random.nextLong(full / 2 + 1)
        }

        /**
         * HTTP/1.1 only: each line owns its socket, and cancelling a call really closes it. On
         * HTTP/2 a dead connection would stay in the pool and be used again after a network change.
         */
        private val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .protocols(listOf(Protocol.HTTP_1_1))
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(MAX_SILENCE_MS + 60_000L, TimeUnit.MILLISECONDS)
                .build()
        }
    }
}
