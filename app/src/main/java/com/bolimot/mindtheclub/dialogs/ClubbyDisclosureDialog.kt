package com.bolimot.mindtheclub.dialogs

import android.app.Activity
import androidx.annotation.StringRes
import com.bolimot.mindtheclub.R

/**
 * What Clubby is and where its messages go. Shown when Clubby is turned on in Options and the
 * first time its chat is opened; only the title and the accept button differ. It cannot be
 * dismissed without an answer: exactly one of [onAccept] and [onDecline] runs.
 */
fun showClubbyDisclosure(
    activity: Activity,
    @StringRes titleRes: Int,
    @StringRes acceptRes: Int,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    showMtcMessageDialog(
        activity,
        icon = R.drawable.clubby,
        tintIcon = false,
        title = activity.getString(titleRes),
        message = activity.getString(R.string.assistant_disclosure_intro),
        points = listOf(
            MtcDialogPoint(R.drawable.ic_cloud, R.string.assistant_disclosure_cloud),
            MtcDialogPoint(R.drawable.ic_visibility_off, R.string.assistant_disclosure_identity),
            MtcDialogPoint(R.drawable.block, R.string.assistant_disclosure_training),
            MtcDialogPoint(R.drawable.lock, R.string.assistant_disclosure_other_chats)
        ),
        footer = activity.getString(R.string.assistant_disclosure_care),
        confirmText = acceptRes,
        onConfirm = onAccept,
        cancelText = R.string.cancel,
        onCancel = onDecline,
        cancelable = false
    )
}
