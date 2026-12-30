package com.bolimot.mindtheclub.tools

import android.content.Context
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.core.content.FileProvider
import com.bolimot.mindtheclub.R
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.guid
import java.io.File

/**
 * MindTheClub's own stickers, in the order of the picker. The image itself is what gets sent, so
 * they can be added, changed or removed freely. [emoji] is what TalkBack reads.
 */
enum class MtcSticker(@DrawableRes val drawable: Int, val emoji: String) {
    HELLO(R.drawable.sticker_mtc_hello, "\uD83D\uDC4B"),
    GOOD_MORNING(R.drawable.sticker_mtc_good_morning, "\u2600\uFE0F"),
    GOOD_NIGHT(R.drawable.sticker_mtc_good_night, "\uD83C\uDF19"),
    THUMBS_UP(R.drawable.sticker_mtc_thumbs_up, "\uD83D\uDC4D"),
    THANKS(R.drawable.sticker_mtc_thanks, "\uD83D\uDE4F"),
    SORRY(R.drawable.sticker_mtc_sorry, "\uD83E\uDD7A"),
    HUG(R.drawable.sticker_mtc_hug, "\uD83E\uDD17"),
    LOVE(R.drawable.sticker_mtc_love, "\u2764\uFE0F"),
    LAUGH(R.drawable.sticker_mtc_laugh, "\uD83D\uDE02"),
    PARTY(R.drawable.sticker_mtc_party, "\uD83C\uDF89"),
    MAIL(R.drawable.sticker_mtc_mail, "\uD83D\uDC8C"),
    ON_MY_WAY(R.drawable.sticker_mtc_on_my_way, "\uD83C\uDFC3");

    /** A copy of the image that belongs to one message, as for a sticker from the keyboard. */
    fun copyForMessage(context: Context): Uri? = try {
        val file = File(context.filesDir, "${guid()}.png")
        context.resources.openRawResource(drawable).use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
    } catch (e: Exception) {
        debugLine("MtcSticker", "Copy failed: ${e.message}")
        null
    }
}
