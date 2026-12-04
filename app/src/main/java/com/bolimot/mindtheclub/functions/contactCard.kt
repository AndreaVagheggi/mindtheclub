package com.bolimot.mindtheclub.functions

import com.bolimot.mindtheclub.dataModels.MessageData
import com.bolimot.mindtheclub.database.message.Message
import com.bolimot.mindtheclub.sending.sendMessage
import com.bolimot.mindtheclub.sending.sendSingleMessage
import com.bolimot.mindtheclub.start.App
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.Type
import kotlinx.serialization.json.Json

/**
 * Sends [contactUserId]'s contact card (the whole Peer row, public key included) to [toUserId]
 * as a Type.CONTACT message. The card is what lets the recipient add the contact with a key
 * attested by us, the mutual contact (see ChatScreen.onAddContactClick).
 *
 * Moved here unchanged from PeerViewModel.sendContact, so the FCM service can use it too.
 *
 * [userInitiated] false: the card goes out automatically (a member card asked by another
 * group member, see contactAcquisition/memberCard.kt). It skips sendMessage, which would
 * otherwise start this user's trial clock for something they did not do.
 */
suspend fun sendContactCard(contactUserId: String, toUserId: String, userInitiated: Boolean = true): Boolean {
    try {
        val peer = getPeerDao(App.context()).getPeer(contactUserId) ?: return false

        val profileString = Json.encodeToString(peer)
        if (profileString.isEmpty()) return false

        val myUserId = MySelf.userId()
        if (myUserId.isNullOrEmpty()) return false

        val profilePicture = peer.picture?.takeIf { it != "null" && it.isNotEmpty() } ?: ""

        val messageViewModel = getMessageViewModel(myUserId, toUserId)

        val message = Message(
            0,
            myUserId,
            toUserId,
            guid(),
            "",
            "",
            0,
            profileString,
            null,
            null,
            profilePicture,
            Type.CONTACT,
            null,
            System.currentTimeMillis(),
            "",
            null
        )

        if (messageViewModel.insert(message)) {
            val data = MessageData.fromMessage(message)
            if (userInitiated) sendMessage(data) else sendSingleMessage(data)
            return true
        }
    } catch (ex: Exception) {
        debugLine("sendContact", "Cannot send contact: ${ex.message}")
    }
    return false
}
