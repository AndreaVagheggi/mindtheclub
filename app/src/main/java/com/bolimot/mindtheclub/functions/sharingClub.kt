package com.bolimot.mindtheclub.functions

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.content.ContextCompat.getString
import androidx.core.graphics.createBitmap
import androidx.core.graphics.set
import com.bolimot.mindtheclub.R
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

fun generateQRCodeForClub(text: String): Bitmap? {
    val width = 500
    val height = 500

    try {
        val qrCodeWriter = QRCodeWriter()
        val bitMatrix = qrCodeWriter.encode(text, BarcodeFormat.QR_CODE, width, height)

        val bitmap = createBitmap(width, height, Bitmap.Config.RGB_565)
        for (x in 0 until width) {
            for (y in 0 until height) {
                bitmap[x, y] = if (bitMatrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        return bitmap
    }
    catch(e: Exception) {
        debugLine("generateQRCode", "Exception: ${e.message}")
        return null
    }
}

/**
 * Shares the club card (picture, name, description and QR code) with the club link as its
 * caption: whoever receives it on a phone cannot scan it, so they tap the link instead
 * (functions/clubInvite.kt). The text is also on the clipboard, for apps that drop the caption.
 */
suspend fun shareClub(textToShare: String, clubId: String, picture: String?, name: String?, description: String?, context: Context) {
    val clubName = name.orEmpty()
    val text = context.getString(R.string.club_invite_share_text, clubName) + "\n\n" +
            buildClubLink(clubId, clubName)
    val title = context.getString(R.string.group_invite_share_title, clubName)

    generateClubQRCode(textToShare, context)?.let{
        saveClubBitmap(it, picture, name, description).let{
            val shareIntent = Intent().apply {
                action = Intent.ACTION_SEND
                putExtra(Intent.EXTRA_STREAM, it)
                putExtra(Intent.EXTRA_TEXT, text)
                putExtra(Intent.EXTRA_SUBJECT, title)
                type = "image/jpeg"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("Label", text)
            clipboard.setPrimaryClip(clip)

            val chooser = Intent.createChooser(shareIntent, getString(context, R.string.share_via))
            context.startActivity(chooser)
        }
    }
}