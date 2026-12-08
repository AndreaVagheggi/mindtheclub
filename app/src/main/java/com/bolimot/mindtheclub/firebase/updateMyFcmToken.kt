package com.bolimot.mindtheclub.firebase

import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.tools.MySelf
import com.google.firebase.functions.ktx.functions
import com.google.firebase.ktx.Firebase
import kotlinx.coroutines.tasks.await
import com.bolimot.mindtheclub.crypto.KeyManager

suspend fun updateMyFcmToken(
    userId: String,
    newToken: String,
    oldToken: String?
): Boolean {
    val payload = hashMapOf(
        "userId" to userId,
        "newToken" to newToken,
        "oldToken" to oldToken,
        // Proof of possession of the identity key (open item 2). Null when it cannot be had:
        // the server then checks oldToken exactly as before.
        "proof" to fetchOwnershipProof(userId),
        "publicKey" to KeyManager.getMyPublicKey(),
        // Ownership marker: whichever installation last synced owns the
        // identity; every other one deactivates itself on its next start.
        "installationId" to com.bolimot.mindtheclub.functions.InstallationIdentity
            .get(com.bolimot.mindtheclub.start.App.context()),
        // Trial anchor tied to the identity: the cloud function only ever keeps
        // the EARLIEST value, so a reinstall cannot buy a fresh 30 days.
        "trialStartedAt" to com.bolimot.mindtheclub.billing.TrialManager
            .startedAt(com.bolimot.mindtheclub.start.App.context())
    )

    debugLine("updateMyFcmToken", "Trying to update token, with callable")

    return try {
        Firebase.functions
            .getHttpsCallable("updateMyFcmToken")
            .call(payload)
            .await()

        MySelf.fcmTokenSet(newToken)

        debugLine("updateMyFcmToken", "Token updated successfully and locally")

        true
    } catch (e: Exception) {
        debugLine("updateMyFcmToken", "Error updating token: ${e.message}")
        false
    }
}

/**
 * The token from getPushChallenge, opened with this phone's identity key: it proves to
 * updateMyFcmToken that the caller holds the key published in users/{userId}, which knowing the
 * userId and reading the old token no longer can (open item 2). Same exchange mtcx uses for
 * updateMyPushEndpoint.
 *
 * Null, never an exception, when there is nothing to prove with (no key published yet, first
 * registration), when this phone does not hold the published key, or on any error: the update
 * then goes ahead with oldToken alone, exactly as before this proof existed.
 */
private suspend fun fetchOwnershipProof(userId: String): String? {
    return try {
        val result = Firebase.functions
            .getHttpsCallable("getPushChallenge")
            .call(hashMapOf("userId" to userId))
            .await()
        val sealed = (result.data as? Map<*, *>)?.get("challenge") as? String
        if (sealed == null) {
            debugLine("updateMyFcmToken", "No key published yet, no proof needed")
            return null
        }
        val proof = KeyManager.decrypt(sealed)
        if (proof == null) {
            debugLine("updateMyFcmToken", "Cannot open the challenge: this phone does not hold the published key")
        }
        proof
    } catch (e: Exception) {
        debugLine("updateMyFcmToken", "Ownership proof unavailable: ${e.message}")
        null
    }
}