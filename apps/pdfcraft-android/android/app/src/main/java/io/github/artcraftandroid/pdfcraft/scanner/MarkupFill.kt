package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.graphics.Bitmap
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import io.github.artcraftandroid.pdfcraft.core.ScanCancel
import io.github.artcraftandroid.pdfcraft.core.ScanMarkup
import io.github.artcraftandroid.pdfcraft.core.ScanStroke
import io.github.artcraftandroid.pdfcraft.core.scanMarkupDraw
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea

/**
 * Markup's Whiteout and Erase rectangle through the engine's eraser (#858): the same fills the
 * earlier scanner used (#495, #503), so the paper around a mark, or the colours at its edge, are
 * painted over it with a soft edge instead of one flat colour. The engine draws on the page's own
 * pixels; only the rectangle it changed is written back.
 */
internal object MarkupFill {
    const val PAPER = "paper"
    const val EDGE = "edge"
    const val COLOUR = "colour"
    /** Continues lines and texture into what is rubbed, patch by patch (#506); offered only with its testing option on. */
    const val PATCH = "patch"
    /** Smudge (#859): the engine blurs the page under the brush. */
    const val BLUR = "blur"

    /** The engine's tool for a fill; null for one it does not know. */
    /** Whether Scanner testing's "Markup eraser: offer Continue lines and patterns" is on (#506). */
    @JvmStatic fun patchOffered(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).markupPatch

    /** The fills the eraser's sheet offers: the patch fill only with its testing option on (#506). */
    @JvmStatic fun offered(patch: Boolean): Array<String> =
        if (patch) arrayOf(PAPER, EDGE, PATCH, COLOUR) else arrayOf(PAPER, EDGE, COLOUR)

    /** The fill the eraser starts with: the saved one if it is still offered, else the paper. */
    @JvmStatic fun startWith(saved: String?, patch: Boolean): String = if (saved != null && saved in offered(patch)) saved else PAPER

    @JvmStatic fun tool(fill: String?): String? = when (fill) {
        PAPER -> "erase"
        EDGE -> "erase_edge"
        COLOUR -> "erase_colour"
        PATCH -> "erase_patch"
        BLUR -> "smudge"
        else -> null
    }

    /**
     * Draw eraser strokes on [bitmap] (mutable, ARGB_8888). Stroke i is the engine tool [tools]
     * of colour [colours] (0xRRGGBB, used by the colour fill), [widths] as a share of the
     * bitmap's longer side, and [points] x, y, x, y … as shares of its width and height. Returns
     * false when the engine could not draw them, so the caller can fall back.
     */
    @JvmStatic fun apply(bitmap: Bitmap, tools: Array<String>, colours: IntArray, widths: FloatArray, points: Array<FloatArray>): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0 || tools.isEmpty()) return true
        val strokes = tools.indices.mapNotNull { i ->
            val xy = points[i]
            if (xy.size < 2) return@mapNotNull null
            val withPressure = FloatArray(xy.size / 2 * 3)
            for (p in 0 until xy.size / 2) {
                withPressure[3 * p] = xy[2 * p]
                withPressure[3 * p + 1] = xy[2 * p + 1]
                withPressure[3 * p + 2] = 1f
            }
            ScanStroke(tools[i], (colours[i] and 0xFFFFFF).toUInt(), widths[i], withPressure.toList())
        }
        if (strokes.isEmpty()) return true
        return try {
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val rgba = ByteArray(w * h * 4)
            for (i in pixels.indices) {
                val p = pixels[i]
                rgba[4 * i] = (p ushr 16).toByte()
                rgba[4 * i + 1] = (p ushr 8).toByte()
                rgba[4 * i + 2] = p.toByte()
                rgba[4 * i + 3] = 0xFF.toByte()
            }
            val patch = scanMarkupDraw(rgba, w.toUInt(), h.toUInt(), 0u, ScanMarkup(0u, strokes, emptyList()), ScanCancel())
                ?: return true
            // the eraser's fills on the diagnostics log: counts and time only (#506)
            val a = patch.applied
            Diag.event(
                DiagArea.Scan, "markup_fill",
                "erase" to a.erase.toInt(), "erase_edge" to a.eraseEdge.toInt(), "erase_colour" to a.eraseColour.toInt(),
                "erase_patch" to a.erasePatch.toInt(), "ms" to a.ms.toInt(),
            )
            val pw = patch.width.toInt()
            val ph = patch.height.toInt()
            val row = IntArray(pw)
            for (y in 0 until ph) {
                for (x in 0 until pw) {
                    val i = (y * pw + x) * 4
                    row[x] = (0xFF shl 24) or ((patch.rgba[i].toInt() and 0xFF) shl 16) or
                        ((patch.rgba[i + 1].toInt() and 0xFF) shl 8) or (patch.rgba[i + 2].toInt() and 0xFF)
                }
                bitmap.setPixels(row, 0, pw, patch.x.toInt(), patch.y.toInt() + y, pw, 1)
            }
            true
        } catch (e: Exception) {
            android.util.Log.w("PdfCraftScan", "Markup fill failed", e)
            false
        } catch (e: LinkageError) {
            android.util.Log.w("PdfCraftScan", "Markup fill failed", e)
            false
        }
    }

    /** [radius], made smaller for a [quad] (pixels, as [quadRows]) narrower than the brush, so its rows stay inside it. */
    @JvmStatic fun rowRadius(quad: FloatArray, radius: Float): Float {
        require(quad.size == 8)
        fun side(a: Int, b: Int) = Math.hypot((quad[2 * b] - quad[2 * a]).toDouble(), (quad[2 * b + 1] - quad[2 * a + 1]).toDouble()).toFloat()
        val narrow = minOf(side(0, 1), side(3, 2), side(0, 3), side(1, 2))
        return minOf(radius, narrow / 2).coerceAtLeast(0.5f)
    }

    /**
     * A filled quadrilateral as one eraser stroke the engine can draw: rows [radius] apart from
     * edge to edge, joined at their ends, each pulled in by [radius] so the brush's round end
     * reaches the side and not past it. [quad] is four corners x, y in pixels, in order around
     * (top left, top right, bottom right, bottom left as drawn). Returns x, y, x, y … in pixels.
     */
    @JvmStatic fun quadRows(quad: FloatArray, radius: Float): FloatArray {
        require(quad.size == 8)
        val r = radius.coerceAtLeast(0.5f)
        fun lerp(a: Int, b: Int, t: Float) = floatArrayOf(
            quad[2 * a] + (quad[2 * b] - quad[2 * a]) * t,
            quad[2 * a + 1] + (quad[2 * b + 1] - quad[2 * a + 1]) * t,
        )
        val leftLength = Math.hypot((quad[6] - quad[0]).toDouble(), (quad[7] - quad[1]).toDouble()).toFloat()
        val rightLength = Math.hypot((quad[4] - quad[2]).toDouble(), (quad[5] - quad[3]).toDouble()).toFloat()
        val tall = maxOf(leftLength, rightLength)
        val out = ArrayList<Float>()
        if (tall <= 2 * r) {
            // one row through the middle covers it
            addRow(out, lerp(0, 3, .5f), lerp(1, 2, .5f), r, false)
        } else {
            val rows = Math.ceil(((tall - 2 * r) / r).toDouble()).toInt() + 1
            for (k in 0 until rows) {
                val t = (r + (tall - 2 * r) * k / (rows - 1).coerceAtLeast(1)) / tall
                addRow(out, lerp(0, 3, t), lerp(1, 2, t), r, k % 2 == 1)
            }
        }
        return out.toFloatArray()
    }

    private fun addRow(out: MutableList<Float>, left: FloatArray, right: FloatArray, r: Float, backwards: Boolean) {
        val dx = right[0] - left[0]
        val dy = right[1] - left[1]
        val length = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val (a, b) = if (length <= 2 * r) {
            val mid = floatArrayOf(left[0] + dx / 2, left[1] + dy / 2)
            mid to mid
        } else {
            val ux = dx / length * r
            val uy = dy / length * r
            floatArrayOf(left[0] + ux, left[1] + uy) to floatArrayOf(right[0] - ux, right[1] - uy)
        }
        val (first, second) = if (backwards) b to a else a to b
        out += first[0]; out += first[1]; out += second[0]; out += second[1]
    }
}
