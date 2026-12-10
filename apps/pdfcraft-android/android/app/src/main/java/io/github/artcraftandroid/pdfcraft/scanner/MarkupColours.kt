package io.github.artcraftandroid.pdfcraft.scanner

import android.content.SharedPreferences
import androidx.compose.ui.graphics.toArgb
import io.github.artcraftandroid.pdfcraft.ui.scan.scanDiscMean
import io.github.artcraftandroid.pdfcraft.ui.viewer.CommentPalette
import io.github.artcraftandroid.pdfcraft.ui.viewer.argbToHsv
import io.github.artcraftandroid.pdfcraft.ui.viewer.hsvToArgb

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
