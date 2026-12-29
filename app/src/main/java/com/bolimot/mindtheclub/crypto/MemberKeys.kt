package com.bolimot.mindtheclub.crypto

import android.content.Context
import androidx.core.content.edit
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.getPeerDao
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The public key to seal a push signal with, for anyone: contacts and people who are not contacts
 * (members of a shared group, participants of a group call).
 *
 * For a contact it is the key verified at pairing, read from Peer, with no network. For anyone
 * else it is the key published in users/{id}, kept here for [FRESH_MS]. That key has no
 * fingerprint to be checked against, so it is used ONLY to seal: it is never written on Peer and
 * never makes anybody a verified contact.
 */
object MemberKeys {

    sealed interface Lookup {
        data class Found(val publicKey: String) : Lookup
        /** The user document does not exist: same meaning as the relay's "not-found". */
        data object NoUser : Lookup
        /** The document exists without a key. */
        data object NotPublished : Lookup
        /** Could not be read now, try again later. */
        data object Unavailable : Lookup
    }

    private const val TAG = "MemberKeys"
    private const val PREFS = "MemberKeys"
    private const val FRESH_MS = 24 * 60 * 60 * 1000L
    private const val READ_TIMEOUT_MS = 5_000L

    suspend fun resolve(context: Context, userId: String): Lookup {
        getPeerDao(context).getPeer(userId)?.publicKey?.takeIf { it.isNotEmpty() }
            ?.let { return Lookup.Found(it) }

        // Stored as "<fetchedAt>|<publicKey>".
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(userId, null)?.split("|", limit = 2)
        val fetchedAt = stored?.getOrNull(0)?.toLongOrNull() ?: 0L
        val storedKey = stored?.getOrNull(1)?.takeIf { it.isNotEmpty() }
        val now = System.currentTimeMillis()
        if (storedKey != null && now - fetchedAt in 0 until FRESH_MS) return Lookup.Found(storedKey)

        val doc = try {
            withTimeoutOrNull(READ_TIMEOUT_MS) {
                FirebaseFirestore.getInstance().collection("users").document(userId).get().await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            debugLine(TAG, "Cannot read the key of $userId: ${e.message}")
            null
        }

        val publicKey = doc?.get("publicKey") as? String
        if (!publicKey.isNullOrEmpty()) {
            prefs.edit { putString(userId, "$now|$publicKey") }
            return Lookup.Found(publicKey)
        }

        // No answer from the server: an older key is better than none.
        if (doc == null || doc.metadata.isFromCache) {
            return storedKey?.let { Lookup.Found(it) } ?: Lookup.Unavailable
        }
        return if (doc.exists()) Lookup.NotPublished else Lookup.NoUser
    }
}
