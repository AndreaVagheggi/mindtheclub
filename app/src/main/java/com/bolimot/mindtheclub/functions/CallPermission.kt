package com.bolimot.mindtheclub.functions

import android.content.Context
import androidx.core.content.edit
import com.bolimot.mindtheclub.start.App
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The per contact "Audio and video calls" switch (contact screen, PeerView).
 *
 * Two facts per contact, kept apart:
 *  - MINE: whether this phone accepts calls with that contact. This phone enforces it, both
 *    ways: no call button, and an incoming call is refused with CallEvent.REJECT before it rings
 *    (myFirebaseMessagingService). Nothing depends on the other phone's version.
 *  - REMOTE: what the contact said about its own switch, carried in the profile message
 *    ([PROFILE_FIELD], see [withMySetting]). Used only to hide the call buttons here; the
 *    contact's phone refuses the call anyway.
 *
 * Stored as the contacts with calls OFF, so every contact that was never touched (all of them
 * before this feature) is allowed, exactly as before. A new contact gets its defaults in
 * [initForNewContact]: off on both sides for a contact made through a club, on for any other.
 *
 * Not on the Peer row on purpose: Peer is also the profile sent to other phones and the backup
 * format, so a field there would travel where it must not. The two sets go in the backup
 * (BackupData.callsOffMine / callsOffRemote).
 */
object CallPermission {
    private const val PREFS = "CallPermission"
    private const val KEY_MINE_OFF = "mineOff"
    private const val KEY_REMOTE_OFF = "remoteOff"

    /** Field added to the profile JSON. Older versions ignore it (ignoreUnknownKeys). */
    const val PROFILE_FIELD = "callsAllowed"

    private val _changes = MutableStateFlow(0)
    /** Bumped on every change, so an open chat can refresh its call buttons. */
    val changes: StateFlow<Int> = _changes

    private fun prefs(context: Context = App.context()) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun ids(key: String): Set<String> = prefs().getStringSet(key, null)?.toSet() ?: emptySet()

    @Synchronized
    private fun update(key: String, userId: String, off: Boolean) {
        val current = ids(key)
        val next = if (off) current + userId else current - userId
        if (next == current) return
        prefs().edit { putStringSet(key, next) }
        _changes.value = _changes.value + 1
    }

    fun isAllowedByMe(userId: String): Boolean = userId !in ids(KEY_MINE_OFF)

    fun isAllowedByRemote(userId: String): Boolean = userId !in ids(KEY_REMOTE_OFF)

    /** Call buttons shown only when neither side has switched calls off. */
    fun canCall(userId: String): Boolean = isAllowedByMe(userId) && isAllowedByRemote(userId)

    fun setAllowedByMe(userId: String, allowed: Boolean) {
        update(KEY_MINE_OFF, userId, !allowed)
        debugLine("CallPermission", "Calls with $userId ${if (allowed) "allowed" else "switched off"} here")
    }

    fun setAllowedByRemote(userId: String, allowed: Boolean) {
        if (isAllowedByRemote(userId) == allowed) return
        update(KEY_REMOTE_OFF, userId, !allowed)
        debugLine("CallPermission", "Contact $userId has calls ${if (allowed) "allowed" else "switched off"}")
    }

    /**
     * Defaults for a contact row that did not exist before. A club contact starts with calls off
     * on both sides (both phones apply the same default, and each tells the other in its
     * profile); any other contact starts allowed, which also clears what a deleted contact with
     * the same userId may have left.
     */
    fun initForNewContact(userId: String, fromClub: Boolean) {
        update(KEY_MINE_OFF, userId, fromClub)
        update(KEY_REMOTE_OFF, userId, fromClub)
        debugLine("CallPermission", "New contact $userId, calls ${if (fromClub) "off (club)" else "allowed"}")
    }

    /** [profileJson] with this phone's switch for [remoteUserId] added. Unchanged if it cannot be parsed. */
    fun withMySetting(profileJson: String, remoteUserId: String): String = try {
        val obj = Json.parseToJsonElement(profileJson).jsonObject
        JsonObject(obj + (PROFILE_FIELD to JsonPrimitive(isAllowedByMe(remoteUserId)))).toString()
    } catch (e: Exception) {
        debugLine("CallPermission", "Profile JSON not extended: ${e.message}")
        profileJson
    }

    /** The contact's switch from its profile JSON. Absent (an older version, which has no switch): allowed. */
    fun readFromProfile(profileJson: String): Boolean = try {
        Json.parseToJsonElement(profileJson).jsonObject[PROFILE_FIELD]?.jsonPrimitive?.booleanOrNull ?: true
    } catch (e: Exception) {
        true
    }

    fun exportMineOff(): List<String> = ids(KEY_MINE_OFF).toList()

    fun exportRemoteOff(): List<String> = ids(KEY_REMOTE_OFF).toList()

    /** Restore: added to what is here, so a restore never switches calls back on by itself. */
    fun adoptRestored(mineOff: List<String>, remoteOff: List<String>) {
        if (mineOff.isEmpty() && remoteOff.isEmpty()) return
        synchronized(this) {
            prefs().edit {
                putStringSet(KEY_MINE_OFF, ids(KEY_MINE_OFF) + mineOff)
                putStringSet(KEY_REMOTE_OFF, ids(KEY_REMOTE_OFF) + remoteOff)
            }
            _changes.value = _changes.value + 1
        }
    }
}
