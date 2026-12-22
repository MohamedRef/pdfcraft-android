package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.graphics.Bitmap
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/**
 * An imported photo is read once for its edges and its upright check (#1207): the upright check's
 * 1120 px read, with the edge finder's 350 px copy made from it, where each used to decode the
 * photo itself.
 */
internal object ImportReads {
    /** The long side the edge finder looks at. */
    const val EDGE_SIDE = 350

    /** The long side the upright check reads. */
    const val UPRIGHT_SIDE = 1120

    /** Scanner testing's "Imported photos: read each photo once for its edges and upright check" (on by default). */
    @JvmStatic
    fun enabled(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).importReadOnce

    /** The sizes of each halving step from [width] x [height] down to a long side of at most [side], last step included. */
    @JvmStatic
    fun steps(width: Int, height: Int, side: Int): List<IntArray> {
        val out = ArrayList<IntArray>()
        var w = width
        var h = height
        // halving with a filter averages 2 x 2 pixels, as a decoder's scaling does; one large
        // bilinear step would skip pixels and alias fine print
        while (maxOf(w, h) > side * 2) {
            w = maxOf(1, w / 2)
            h = maxOf(1, h / 2)
            out.add(intArrayOf(w, h))
        }
        if (maxOf(w, h) > side) {
            val scale = side.toDouble() / maxOf(w, h)
            out.add(intArrayOf(maxOf(1, Math.round(w * scale).toInt()), maxOf(1, Math.round(h * scale).toInt())))
        }
        return out
    }

    /** [photo] at a long side of at most [side]; [photo] itself when it is small enough. Never recycles [photo]. */
    @JvmStatic
    fun shrink(photo: Bitmap, side: Int): Bitmap {
        var current = photo
        for (size in steps(photo.width, photo.height, side)) {
            val next = Bitmap.createScaledBitmap(current, size[0], size[1], true)
            if (current !== photo && next !== current) current.recycle()
            current = next
        }
        return current
    }

    @JvmStatic
    fun logged(pages: Int, readOnce: Int, ms: Long) =
        Diag.event(DiagArea.Scan, "import_reads", "pages" to pages, "read_once" to readOnce, "ms" to ms)
}
