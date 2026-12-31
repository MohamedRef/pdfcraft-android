package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.ui.graphics.toArgb
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.scan.scanDiscMean
import io.github.artcraftandroid.pdfcraft.ui.viewer.CommentPalette
import io.github.artcraftandroid.pdfcraft.ui.viewer.argbToHsv
import io.github.artcraftandroid.pdfcraft.ui.viewer.hsvToArgb
import java.text.NumberFormat
import java.util.Locale

/**
 * Markup's colours (#857), taken from what the app already has: the viewer's 18 named swatches
 * (`CommentPalette`), its HSV conversion, and the earlier scanner's eyedropper average over a
 * small disc (`scanDiscMean`, #503). Recent colours are kept in Markup's own preferences.
 */
internal object MarkupColours {
    const val MAX_RECENT = 8
    private const val RECENT_KEY = "recent_colours"

    /** The swatches, opaque 0xAARRGGBB, in the viewer's order. */
    @JvmStatic fun swatches(): IntArray = CommentPalette.map { it.first.toArgb() or (0xFF shl 24) }.toIntArray()

    /** Each swatch's name, as a string resource. */
    @JvmStatic fun swatchNames(): IntArray = CommentPalette.map { it.second }.toIntArray()

    /**
     * What [argb] is called where it is only seen as a dot (TalkBack, a tooltip): its swatch's name,
     * how dark a gray it is, or else its code.
     */
    @JvmStatic fun nameOf(context: Context, argb: Int): String {
        val opaque = argb or (0xFF shl 24)
        CommentPalette.firstOrNull { it.first.toArgb() == opaque }?.let { return context.getString(it.second) }
        val red = opaque shr 16 and 0xFF
        if (red == (opaque shr 8 and 0xFF) && red == (opaque and 0xFF)) {
            val dark = NumberFormat.getPercentInstance(Locale.getDefault(Locale.Category.FORMAT)).format((255 - red) / 255.0)
            return context.getString(R.string.scan_color_gray, dark)
        }
        return context.getString(R.string.ink_color_hex_name, "\u2066" + MarkupColourSheet.hex(argb) + "\u2069")
    }

    @JvmStatic fun fromHsv(hue: Float, saturation: Float, value: Float): Int = hsvToArgb(hue, saturation, value)

    @JvmStatic fun toHsv(argb: Int): FloatArray = argbToHsv(argb)

    /** The mean colour of [argb] (width × height) inside the disc of [radius] pixels around (cx, cy); null off the picture. */
    @JvmStatic fun discMean(argb: IntArray, width: Int, height: Int, cx: Float, cy: Float, radius: Float): Int? =
        scanDiscMean(argb, width, height, cx, cy, radius)?.let { it or (0xFF shl 24) }

    /** The eyedropper's disc on a picture of width × height: the earlier scanner's size. */
    @JvmStatic fun dropperRadius(width: Int, height: Int): Float = io.github.artcraftandroid.pdfcraft.ui.scan.scanDropperRadius(width, height)

    /** The colours picked last, newest first. */
    @JvmStatic fun recent(prefs: SharedPreferences): IntArray =
        prefs.getString(RECENT_KEY, "").orEmpty().split(',').mapNotNull { it.trim().toLongOrNull(16)?.toInt() }
            .map { it or (0xFF shl 24) }.distinct().take(MAX_RECENT).toIntArray()

    /** Put [argb] first among the recent colours. */
    @JvmStatic fun remember(prefs: SharedPreferences, argb: Int) {
        val opaque = argb or (0xFF shl 24)
        val list = (listOf(opaque) + recent(prefs).filter { it != opaque }).take(MAX_RECENT)
        prefs.edit().putString(RECENT_KEY, list.joinToString(",") { Integer.toHexString(it and 0xFFFFFF) }).apply()
    }
}
