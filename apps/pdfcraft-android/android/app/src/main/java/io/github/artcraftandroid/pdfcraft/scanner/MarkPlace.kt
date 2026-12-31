package io.github.artcraftandroid.pdfcraft.scanner

import android.graphics.Matrix
import android.os.SystemClock
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import java.io.File
import kotlin.math.abs

/**
 * Keeps marks on the print they were put on when a page is flattened, or no longer is (#1368).
 *
 * A mark's points are photo coordinates worked out through the page's flat crop. On a flattened page
 * the print is not where the flat crop has it, so the same numbers mean another place. Each mark
 * therefore remembers the page it was put on ([key], `placed` in the saved marks), and is moved
 * through the two pages' curves when it is drawn on another. Marks from before this have none.
 */
internal object MarkPlace {
    const val PHOTO = "photo"

    /** The page as cut out now: one key for every page that is not flattened, else its crop. */
    @JvmStatic fun key(page: Store.Page): String =
        if (ProScanOptions.flattenGeometry(page.filter, page.curvedCrop, page.lookOptions)) "flat|${page.corners}" else PHOTO

    /** [ink] with marks from before places were kept taken as put on [page] as it is now. */
    @JvmStatic fun tagged(ink: String?, page: Store.Page): String? {
        if (ink.isNullOrEmpty() || ink == "[]" || ink.contains("\"placed\":")) return ink
        val strokes = try {
            PageInk.decode(ink)
        } catch (_: IllegalArgumentException) {
            return ink // marks that can't be read are left for whoever draws them to report
        }
        place(strokes, key(page))
        return PageInk.encode(strokes)
    }

    /** Marks that say nothing yet are on [key]. */
    @JvmStatic fun place(strokes: List<PageInk.Stroke>, key: String) {
        for (s in strokes) if (s.placed == null) s.placed = key
    }

    /** Moves [strokes] to where their print is on [page], cut out as [key]. Call off the UI thread. */
    @JvmStatic fun settle(store: Store, page: Store.Page, key: String, strokes: List<PageInk.Stroke>) {
        val away = strokes.filter { it.placed != null && it.placed != key }
        if (away.isEmpty()) return
        val file = File(store.photos, page.file)
        val header = PageJpeg.describe(file)
        settle(page, key, away, header.displayWidth, header.displayHeight) { CurvedPage.of(store.context, file, it) }
    }

    /** As above for a photo [width] × [height]; [curve] gives a flattened page's grid for its crop. */
    fun settle(page: Store.Page, key: String, away: List<PageInk.Stroke>, width: Int, height: Int,
               curve: (String) -> ClassicRectifier.CurveGrid?) {
        val started = SystemClock.uptimeMillis()
        fun sheet(place: String): Sheet {
            val corners = if (place == PHOTO) page.corners else place.substringAfter('|')
            return Sheet(Images.corners(corners), width, height, if (place == PHOTO) null else curve(corners))
        }
        val to = sheet(key)
        var moved = 0
        for ((place, marks) in away.groupBy { it.placed!! }) {
            val from = sheet(place)
            for (s in marks) {
                if (from.grid != null || to.grid != null) {
                    s.points.forEach { move(it, from, to) }
                    moved++
                }
                s.placed = key
            }
        }
        if (moved > 0) Diag.event(DiagArea.Scan, "markup_moved", "marks" to moved, "flattened" to (to.grid != null),
            "ms" to SystemClock.uptimeMillis() - started)
    }

    /** One way a photo is cut out: [corners] as shares of it, and the curve [grid] of a flattened page. */
    class Sheet(corners: FloatArray, width: Int, height: Int, val grid: ClassicRectifier.CurveGrid?) {
        /** A mark's numbers to its place on the upright page, and back. */
        val toPage = Matrix()
        val fromPage = Matrix()
        /** The flat crop to the photo, as ClassicRectifier cuts it, and back. */
        val toPhoto = Matrix()
        val fromPhoto = Matrix()

        init {
            require(toPage.setPolyToPoly(corners, 0, UNIT, 0, 4) && toPage.invert(fromPage)) { "Cannot project the page corners." }
            val px = IntArray(8) { Math.round(corners[it] * if (it % 2 == 0) width else height) }
            // top right, top left, bottom left, bottom right
            val q = ClassicRectifier.canonical(px)
            val photo = FloatArray(8) { q[it].toFloat() / if (it % 2 == 0) width else height }
            require(toPhoto.setPolyToPoly(CANONICAL, 0, photo, 0, 4) && toPhoto.invert(fromPhoto)) { "Cannot project the page corners." }
        }
    }

    /** Moves the mark point [p] from the print at its place on [from] to the same print on [to]. */
    fun move(p: FloatArray, from: Sheet, to: Sheet) {
        from.toPage.mapPoints(p)
        from.grid?.let { at(it, p[0], p[1]).copyInto(p) }
        from.toPhoto.mapPoints(p)
        to.fromPhoto.mapPoints(p)
        to.grid?.let { inverse(it, p[0], p[1]).copyInto(p) }
        to.fromPage.mapPoints(p)
    }

    /** Where ([u], [v]) of the flattened page is on the flat crop; past the page its edge cells go on. */
    fun at(g: ClassicRectifier.CurveGrid, u: Float, v: Float): FloatArray = FloatArray(2).also { sample(g, u, v, it, null) }

    private fun sample(g: ClassicRectifier.CurveGrid, u: Float, v: Float, out: FloatArray, slope: FloatArray?) {
        val gx = u * (g.cols - 1)
        val gy = v * (g.rows - 1)
        val col = gx.toInt().coerceIn(0, g.cols - 2)
        val row = gy.toInt().coerceIn(0, g.rows - 2)
        val fx = gx - col
        val fy = gy - row
        for (k in 0..1) {
            val a = g.xy[2 * (row * g.cols + col) + k]
            val b = g.xy[2 * (row * g.cols + col + 1) + k]
            val c = g.xy[2 * ((row + 1) * g.cols + col) + k]
            val d = g.xy[2 * ((row + 1) * g.cols + col + 1) + k]
            out[k] = (a + fx * (b - a)) * (1 - fy) + (c + fx * (d - c)) * fy
            if (slope != null) {
                slope[k] = ((b - a) * (1 - fy) + (d - c) * fy) * (g.cols - 1)
                slope[2 + k] = ((c + fx * (d - c)) - (a + fx * (b - a))) * (g.rows - 1)
            }
        }
    }

    /** The place on the flattened page that shows ([x], [y]) of the flat crop: [at] the other way. */
    fun inverse(g: ClassicRectifier.CurveGrid, x: Float, y: Float): FloatArray {
        val best = floatArrayOf(x, y)
        val found = FloatArray(2)
        val slope = FloatArray(4)
        sample(g, x, y, found, slope)
        var error = abs(found[0] - x) + abs(found[1] - y)
        repeat(30) {
            if (error < 1e-6f) return best
            val det = slope[0] * slope[3] - slope[2] * slope[1]
            if (abs(det) < 1e-6f) return best
            val ex = x - found[0]
            val ey = y - found[1]
            val du = (ex * slope[3] - ey * slope[2]) / det
            val dv = (ey * slope[0] - ex * slope[1]) / det
            var step = 1f
            while (true) {
                val u = best[0] + step * du
                val v = best[1] + step * dv
                sample(g, u, v, found, slope)
                val next = abs(found[0] - x) + abs(found[1] - y)
                if (next < error) {
                    best[0] = u; best[1] = v; error = next
                    break
                }
                step /= 2
                if (step < 1e-3f) return best
            }
        }
        return best
    }

    private val UNIT = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
    private val CANONICAL = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 1f, 1f)
}
