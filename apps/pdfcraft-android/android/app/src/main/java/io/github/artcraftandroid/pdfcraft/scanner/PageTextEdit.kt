package io.github.artcraftandroid.pdfcraft.scanner

import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/**
 * Edit Text (#1043): a line the page's text recognition found is changed on the page itself. Built
 * from what Markup already has: the Erase rectangle with the edge fill paints the line over with
 * the paper around it, and a text box writes the new words in its place, in the line's own ink
 * colour and about its height. Both are ordinary marks, so Undo in Markup and Remove marks reach them.
 */
internal object PageTextEdit {
    /** The erase rectangle reaches this share of the line's height beyond its box on every side. */
    const val MARGIN = .12f
    /** The words' font size as a share of the line box's height. */
    const val HEIGHT = .8f
    /** The widest the new words may be, as a share of the line box's width, before they are made smaller. */
    const val WIDEST = 1.05f

    /** The line box [box] (left, top, right, bottom, shares of the page) grown by [MARGIN] of its height and kept on the page. */
    @JvmStatic fun eraseBox(box: FloatArray): FloatArray {
        val m = (box[3] - box[1]) * MARGIN
        return floatArrayOf(maxOf(0f, box[0] - m), maxOf(0f, box[1] - m), minOf(1f, box[2] + m), minOf(1f, box[3] + m))
    }

    /**
     * The font size in pixels for the new words on a [pageW] × [pageH] page: [HEIGHT] of the box's
     * height, made smaller if the words, [widthAt100] wide at size 100, would pass [WIDEST] of its width.
     */
    @JvmStatic fun fontPixels(box: FloatArray, pageW: Int, pageH: Int, widthAt100: Float): Float {
        val byHeight = maxOf(1f, (box[3] - box[1]) * pageH * HEIGHT)
        val room = (box[2] - box[0]) * pageW * WIDEST
        val wide = widthAt100 * byHeight / 100f
        return if (wide > room && wide > 0f) maxOf(1f, byHeight * room / wide) else byHeight
    }

    /** The line's ink colour: the mean of its darkest sixth of [pixels] (ARGB), opaque; black when there are none. */
    @JvmStatic fun inkColour(pixels: IntArray): Int {
        if (pixels.isEmpty()) return 0xff000000.toInt()
        fun luma(c: Int) = (77 * (c shr 16 and 255) + 150 * (c shr 8 and 255) + 29 * (c and 255)) shr 8
        val dark = pixels.sortedBy(::luma).take(maxOf(1, pixels.size / 6))
        val r = dark.sumOf { it shr 16 and 255 } / dark.size
        val g = dark.sumOf { it shr 8 and 255 } / dark.size
        val b = dark.sumOf { it and 255 } / dark.size
        return (0xff shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Whether Scanner testing's "Edit Text" is on. */
    @JvmStatic fun offered(context: android.content.Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", android.content.Context.MODE_PRIVATE).getString("scanLab", null)).editText

    /** A line changed on the page, without its words. */
    @JvmStatic fun logged(before: Int, after: Int, lineHeightPx: Int) {
        Diag.event(DiagArea.Scan, "edit_text_on_page", "chars_before" to before, "chars_after" to after, "line_px" to lineHeightPx)
    }
}
