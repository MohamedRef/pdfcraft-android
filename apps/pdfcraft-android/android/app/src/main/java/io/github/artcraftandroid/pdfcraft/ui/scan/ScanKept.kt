package io.github.artcraftandroid.pdfcraft.ui.scan

import android.content.SharedPreferences

// What the new scanner (io.github.artcraftandroid.pdfcraft.scanner) still uses from the former Compose scanner (#877).

/**
 * The mean colour (0xRRGGBB) of the disc of radius [radius] around ([cx], [cy]) of a picture
 * [width] × [height] whose pixels are [argb] (row by row); pixels off the picture are left out.
 * Null when the disc is wholly off it.
 */
internal fun scanDiscMean(argb: IntArray, width: Int, height: Int, cx: Float, cy: Float, radius: Float): Int? {
    if (width <= 0 || height <= 0 || argb.size < width * height || !cx.isFinite() || !cy.isFinite()) return null
    val r = radius.coerceAtLeast(0.5f)
    val x0 = kotlin.math.floor(cx - r).toInt().coerceAtLeast(0)
    val x1 = kotlin.math.ceil(cx + r).toInt().coerceAtMost(width - 1)
    val y0 = kotlin.math.floor(cy - r).toInt().coerceAtLeast(0)
    val y1 = kotlin.math.ceil(cy + r).toInt().coerceAtMost(height - 1)
    var n = 0L
    var sr = 0L
    var sg = 0L
    var sb = 0L
    for (y in y0..y1) {
        for (x in x0..x1) {
            val dx = x + 0.5f - cx
            val dy = y + 0.5f - cy
            if (dx * dx + dy * dy > r * r) continue
            val p = argb[y * width + x]
            sr += (p shr 16) and 0xFF
            sg += (p shr 8) and 0xFF
            sb += p and 0xFF
            n++
        }
    }
    if (n == 0L) return null
    fun avg(s: Long) = ((s + n / 2) / n).toInt()
    return (avg(sr) shl 16) or (avg(sg) shl 8) or avg(sb)
}

/** The eyedropper's disc on the made page: about a 250th of its longer side, at least a pixel and a half. */
internal fun scanDropperRadius(width: Int, height: Int): Float = (maxOf(width, height) / 250f).coerceAtLeast(1.5f)

/** Settings ▸ Preferences ▸ Scan: "Turn pages upright automatically" (#339), on unless switched off. */
internal object ScanUprightSetting {
    private const val KEY = "scanUprightAuto"

    fun get(prefs: SharedPreferences): Boolean = prefs.getBoolean(KEY, true)

    fun set(prefs: SharedPreferences, on: Boolean) {
        prefs.edit().putBoolean(KEY, on).apply()
    }
}

