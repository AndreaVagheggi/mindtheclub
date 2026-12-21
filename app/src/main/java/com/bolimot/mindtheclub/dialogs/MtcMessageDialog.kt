package com.bolimot.mindtheclub.dialogs

import android.app.Activity
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.widget.ImageViewCompat
import com.bolimot.mindtheclub.R

/** One line of the grey box of [showMtcMessageDialog]. */
class MtcDialogPoint(@param:DrawableRes val icon: Int, @param:StringRes val text: Int)

/**
 * A message or a question in the shared MtcDialog look (mtc_message_dialog.xml). Use it instead
 * of AlertDialog.Builder with setMessage.
 *
 * Behaves like the platform dialog: a button closes it, then its callback runs. [onCancel] is
 * the cancel BUTTON only; for Back or a tap outside set an OnCancelListener on the returned
 * dialog, and an OnDismissListener for any way of closing.
 *
 * @param title left out, the message is written larger and stands as the title.
 * @param cancelText left out, only the confirm button is shown.
 * @param tintIcon false for the colour logos (Clubby, MTC).
 * @param danger red, for what cannot be undone.
 */
fun showMtcMessageDialog(
    activity: Activity,
    @DrawableRes icon: Int,
    title: CharSequence? = null,
    message: CharSequence,
    points: List<MtcDialogPoint> = emptyList(),
    footer: CharSequence? = null,
    @StringRes confirmText: Int,
    onConfirm: () -> Unit = {},
    @StringRes cancelText: Int? = null,
    onCancel: () -> Unit = {},
    tintIcon: Boolean = true,
    danger: Boolean = false,
    cancelable: Boolean = true
): AlertDialog {
    val view = activity.layoutInflater.inflate(R.layout.mtc_message_dialog, null, false)
    val dialog = AlertDialog.Builder(activity).setView(view).setCancelable(cancelable).create()
    fun colors(id: Int) = ColorStateList.valueOf(ContextCompat.getColor(activity, id))

    val hero = view.findViewById<View>(R.id.messageHero)
    if (danger) ViewCompat.setBackgroundTintList(hero, colors(R.color.dialog_danger_container))
    view.findViewById<ImageView>(R.id.messageIcon).apply {
        setImageResource(icon)
        val tint = if (danger) R.color.dialog_on_danger_container else R.color.dialog_chip_fg
        ImageViewCompat.setImageTintList(this, if (tintIcon) colors(tint) else null)
    }

    val body = view.findViewById<TextView>(R.id.messageBody)
    body.text = message
    if (title.isNullOrEmpty()) {
        view.findViewById<View>(R.id.messageTitle).visibility = View.GONE
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        body.setTextColor(ContextCompat.getColor(activity, R.color.empty_state_title))
        (body.layoutParams as ViewGroup.MarginLayoutParams).topMargin =
            (16 * activity.resources.displayMetrics.density).toInt()
    } else {
        view.findViewById<TextView>(R.id.messageTitle).text = title
    }

    if (points.isNotEmpty()) {
        val box = view.findViewById<LinearLayout>(R.id.messagePoints)
        box.visibility = View.VISIBLE
        points.forEachIndexed { index, point ->
            val row = activity.layoutInflater.inflate(R.layout.mtc_dialog_point, box, false)
            row.findViewById<ImageView>(R.id.pointIcon).setImageResource(point.icon)
            row.findViewById<TextView>(R.id.pointText).setText(point.text)
            if (index > 0) {
                (row.layoutParams as ViewGroup.MarginLayoutParams).topMargin =
                    (10 * activity.resources.displayMetrics.density).toInt()
            }
            box.addView(row)
        }
    }
    if (!footer.isNullOrEmpty()) {
        view.findViewById<TextView>(R.id.messageFooter).apply {
            text = footer
            visibility = View.VISIBLE
        }
    }

    val confirm = view.findViewById<TextView>(R.id.dialogConfirm)
    confirm.setText(confirmText)
    if (danger) ViewCompat.setBackgroundTintList(confirm, colors(R.color.dialog_danger))
    confirm.setOnClickListener {
        dialog.dismiss()
        onConfirm()
    }
    val cancel = view.findViewById<TextView>(R.id.dialogCancel)
    if (cancelText == null) {
        cancel.visibility = View.GONE
    } else {
        cancel.setText(cancelText)
        cancel.setOnClickListener {
            dialog.dismiss()
            onCancel()
        }
        stackActionsIfTooWide(activity, view.findViewById(R.id.dialogActions), cancel, confirm)
    }

    popInOnShow(dialog, hero)
    dialog.show()
    fitMtcDialogWindow(dialog)
    return dialog
}

/**
 * Two long labels ("Accept new identity" in most languages) do not fit side by side: one above
 * the other then, the confirm button first, as Material does. Widths as in [fitMtcDialogWindow].
 */
private fun stackActionsIfTooWide(
    activity: Activity,
    actions: LinearLayout,
    cancel: View,
    confirm: View
) {
    val metrics = activity.resources.displayMetrics
    val card = (metrics.widthPixels - 48 * metrics.density).coerceAtMost(400 * metrics.density)
    val room = card - actions.paddingStart - actions.paddingEnd
    val any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    cancel.measure(any, any)
    confirm.measure(any, any)
    val gap = (confirm.layoutParams as ViewGroup.MarginLayoutParams).marginStart
    if (cancel.measuredWidth + gap + confirm.measuredWidth <= room) return

    actions.orientation = LinearLayout.VERTICAL
    actions.gravity = Gravity.END
    actions.removeView(cancel)
    actions.addView(cancel)
}
