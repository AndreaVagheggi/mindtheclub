package com.bolimot.mindtheclub.functions

import android.content.Context
import androidx.core.content.edit
import com.bolimot.mindtheclub.BuildConfig
import com.bolimot.mindtheclub.start.App

/**
 * "Hide my IP" for one contact, TEST ONLY (Dec 2026). With it on, every WebRTC connection this
 * phone makes with that contact gathers relay candidates only (RTCClient.initializePeerConnection),
 * so the contact sees the TURN server's address, never ours. Each phone enforces its own switch:
 * nothing is sent to the other side.
 *
 * Exists to find out why relay only connections were unreliable (Stealth, removed Aug 2026) on a
 * few chosen contacts, without touching anyone else. So:
 *  - it does nothing at all unless the build carries the debug tools (log builds): a store build
 *    ignores whatever is stored here, and the switch is not shown;
 *  - off for every contact by default, club contacts included, until the tests say otherwise;
 *  - not in the backup yet.
 *
 * If no TURN server could be obtained (monthly relay cap, worker down) the connection simply
 * fails: relay only with no relay server gathers nothing. It never falls back to a direct path.
 */
object IpPrivacy {
    private const val PREFS = "IpPrivacy"
    private const val KEY_HIDDEN_FOR = "hiddenFor"

    /** Whether this build offers the switch at all. */
    val available: Boolean get() = BuildConfig.ENABLE_DEBUG_TOOLS

    private fun prefs() =
        App.context().applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun ids(): Set<String> = prefs().getStringSet(KEY_HIDDEN_FOR, null)?.toSet() ?: emptySet()

    fun isHiddenFrom(userId: String): Boolean = available && userId in ids()

    @Synchronized
    fun setHiddenFrom(userId: String, hidden: Boolean) {
        val current = ids()
        val next = if (hidden) current + userId else current - userId
        if (next == current) return
        prefs().edit { putStringSet(KEY_HIDDEN_FOR, next) }
        debugLine("IpPrivacy", "Hide my IP ${if (hidden) "ON" else "OFF"} for $userId")
    }
}
