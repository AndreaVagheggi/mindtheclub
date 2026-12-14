package com.bolimot.mindtheclub.functions

import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.dialogs.GroupInviteDialog
import com.bolimot.mindtheclub.tools.QRCodeData
import com.bolimot.mindtheclub.tools.Share
import com.bolimot.mindtheclub.views.AppTab
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * One reader for every MindTheClub QR code, used by both in-app scanners (ScanQRCode from the
 * profile, ScanClubQRCode from the Clubs tab): whichever the user opens, a contact, group or club
 * code just works. The codes carry the same links as the invites (/add, /join, /club), so the QR
 * shown by the website's invite page on a computer is read here too. Legacy "mtc;" and "mtcl;"
 * codes, already printed or posted, are still accepted.
 */

private const val TAG = "ScannedInvite"

sealed class ScannedInvite {
    data class Contact(val qr: QRCodeData) : ScannedInvite()
    data class Group(val invite: GroupInvite) : ScannedInvite()
    data class Club(val clubId: String) : ScannedInvite()
}

/** What [raw], the text of a scanned code, invites to, or null when it is not one of ours. */
/**
 * What kind of code was read, for the log only: never its content, which can hold names and ids.
 * Says why a code the scanners saw was not taken.
 */
fun describeScannedCode(raw: String): String {
    val text = raw.trim()
    if (text.startsWith("https://") || text.startsWith("http://")) {
        val uri = text.toUri()
        val host = uri.host?.lowercase()?.removePrefix("www.")
        return if (host == "mindtheclub.com") "our link, path ${uri.path}, keys ${uri.queryParameterNames}"
        else "a link to another site"
    }
    return when {
        text.startsWith("mtc;") -> "an old contact code, ${text.split(";").size} parts"
        text.startsWith("mtcl;") -> "an old club code, ${text.split(";").size} parts"
        else -> "plain text, ${text.length} characters"
    }
}

fun parseScannedInvite(raw: String?): ScannedInvite? {
    val text = raw?.trim()
    if (text.isNullOrEmpty()) return null

    if (text.startsWith("https://") || text.startsWith("http://")) {
        val uri = text.toUri()
        // Only our own links: the code of another site never adds a contact or joins anything.
        if (uri.host?.lowercase()?.removePrefix("www.") != "mindtheclub.com") return null
        return when (uri.path?.trimEnd('/')) {
            "/add" -> parseQRCode(text)?.let { contactOf(it) }
            "/join" -> parseGroupInvite(uri, fromInstall = false)?.let { ScannedInvite.Group(it) }
            "/club" -> parseClubInvite(uri, fromInstall = false)?.let { ScannedInvite.Club(it.clubId) }
            else -> null
        }
    }

    parseQRCode(text)?.let { return contactOf(it) }
    parseClubQRCode(text)?.let { qr ->
        if (qr.name.isNotEmpty() && qr.clubId.isNotEmpty()) return ScannedInvite.Club(qr.clubId)
    }
    return null
}

private fun contactOf(qr: QRCodeData): ScannedInvite? =
    if (qr.name.isNotEmpty() && qr.userId.isNotEmpty()) ScannedInvite.Contact(qr) else null

/**
 * Acts on [invite] and closes [scanner]. Pointing the camera at a code is already the decision,
 * so a group or a club is joined without asking again, as club codes always were; a contact goes
 * to the usual "add contact" flow on the main screen.
 *
 * A join that has started is finished even if the user leaves the scanner meanwhile
 * (NonCancellable): what comes after it, opening the group or the clubs, is then skipped.
 */
fun actOnScannedInvite(scanner: AppCompatActivity, invite: ScannedInvite) {
    when (invite) {
        is ScannedInvite.Contact -> {
            debugLine(TAG, "Contact code scanned: ${invite.qr.userId}")
            scanner.startActivity(Intent(scanner, AppTab::class.java).apply {
                putExtra("sharing", Share.PROFILE)
                putExtra("name", invite.qr.name)
                putExtra("userId", invite.qr.userId)
                putExtra("bio", invite.qr.bio)
                putExtra("fingerprint", invite.qr.fingerprint)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            })
            scanner.finish()
        }

        is ScannedInvite.Group -> scanner.lifecycleScope.launch {
            val groupId = invite.invite.groupId
            debugLine(TAG, "Group code scanned: $groupId")
            val context = scanner.applicationContext
            when (withContext(NonCancellable) { joinGroupByInvite(groupId) }) {
                GroupJoinResult.JOINED, GroupJoinResult.ALREADY_MEMBER ->
                    GroupInviteDialog.openGroupChat(scanner, groupId, invite.invite.inviterName)
                GroupJoinResult.FULL -> showToast(context.getString(R.string.group_invite_full), context)
                GroupJoinResult.NOT_FOUND -> showToast(context.getString(R.string.group_invite_gone), context)
                GroupJoinResult.FAILED -> showToast(context.getString(R.string.group_invite_failed), context)
            }
            scanner.finish()
        }

        is ScannedInvite.Club -> scanner.lifecycleScope.launch {
            debugLine(TAG, "Club code scanned: ${invite.clubId}")
            val context = scanner.applicationContext
            when (withContext(NonCancellable) { joinClubByLink(invite.clubId) }) {
                // Where the club now is: the main screen, on the Clubs page.
                ClubJoinResult.JOINED -> scanner.startActivity(Intent(scanner, AppTab::class.java).apply {
                    putExtra(AppTab.EXTRA_OPEN_CLUBS, true)
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                })
                ClubJoinResult.NOT_FOUND -> showToast(context.getString(R.string.club_not_found), context)
                ClubJoinResult.FAILED -> showToast(context.getString(R.string.club_join_failed), context)
            }
            scanner.finish()
        }
    }
}
