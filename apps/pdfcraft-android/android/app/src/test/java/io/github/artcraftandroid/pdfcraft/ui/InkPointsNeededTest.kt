package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.ui.geometry.Offset
import io.github.artcraftandroid.pdfcraft.ui.viewer.INK_SIMPLIFY_DENSITY
import io.github.artcraftandroid.pdfcraft.ui.viewer.INK_SIMPLIFY_DP
import io.github.artcraftandroid.pdfcraft.ui.viewer.INK_SIMPLIFY_WIDTH_DP
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkStyle
import io.github.artcraftandroid.pdfcraft.ui.viewer.PressureRange
import io.github.artcraftandroid.pdfcraft.ui.viewer.inkPointsNeeded
import io.github.artcraftandroid.pdfcraft.ui.viewer.inkStyleWidthFactor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #894: a lifted line drops the points it does not need. The line the engine draws through what is
 * left (a Catmull-Rom curve through each point, `smooth_segments`, as [inkLine]) stays within a
 * tenth of a dp on the glass of the line through every point, and its width within as much.
 */
class InkPointsNeededTest {
    /** The engine's curve piece from kept point [k] to the next (`smooth_segments`, as [inkLine]), [per] samples, on the glass. */
    private fun piece(kept: List<Offset>, k: Int, per: Int = 64): List<Offset> {
        val p1 = kept[k]; val p2 = kept[k + 1]
        if (kept.size < 3) return List(per + 1) { p1 + (p2 - p1) * (it / per.toFloat()) }
        val p0 = kept[maxOf(k - 1, 0)]; val p3 = kept[minOf(k + 2, kept.size - 1)]
        val c1 = Offset(p1.x + (p2.x - p0.x) / 6f, p1.y + (p2.y - p0.y) / 6f)
        val c2 = Offset(p2.x - (p3.x - p1.x) / 6f, p2.y - (p3.y - p1.y) / 6f)
        return List(per + 1) {
            val t = it / per.toFloat(); val u = 1 - t
            Offset(u * u * u * p1.x + 3 * u * u * t * c1.x + 3 * u * t * t * c2.x + t * t * t * p2.x, u * u * u * p1.y + 3 * u * u * t * c1.y + 3 * u * t * t * c2.y + t * t * t * p2.y)
        }
    }

    private fun toPolyline(p: Offset, line: List<Offset>): Float {
        var best = Float.MAX_VALUE
        for (j in 0 until line.size - 1) {
            val a = line[j]; val d = line[j + 1] - a; val l2 = d.x * d.x + d.y * d.y
            val t = if (l2 <= 0f) 0f else (((p.x - a.x) * d.x + (p.y - a.y) * d.y) / l2).coerceIn(0f, 1f)
            best = minOf(best, (p - (a + d * t)).getDistance())
        }
        return best
    }

    @Test fun theSheetKeepsItsShapeWithFewerPoints() {
        var before = 0; var after = 0; var worstDp = 0f; var worstWidthDp = 0f
        for (dpPerPt in listOf(0.61f, 1.5f)) for (finger in listOf(false, true)) for (penWidth in listOf(2f, 6f))
            for (style in listOf(InkStyle.Ballpoint, InkStyle.Fountain, InkStyle.Brush, InkStyle.Pencil, InkStyle.Highlighter)) {
                for ((_, stroke) in PenSheet.strokes(finger, dpPerPt)) {
                    val densities = ArrayList<Float>()
                    val line = PenSheet.draw(style, stroke, finger, penWidth, dpPerPt, PressureRange(0.08f, 0.18f), densities = densities)
                    if (densities.size != line.points.size) densities.clear()
                    val widthPt = penWidth * inkStyleWidthFactor(style)
                    val scales = line.widths.map { it / widthPt }
                    val keep = inkPointsNeeded(line.points, scales, densities, INK_SIMPLIFY_DP / dpPerPt, INK_SIMPLIFY_WIDTH_DP / dpPerPt / widthPt, INK_SIMPLIFY_DENSITY)
                    assertTrue(keep.first() && keep.last())
                    // on the glass, in dp
                    val glass = line.points.map { it * dpPerPt }
                    val w = line.widths.map { it * dpPerPt }
                    val idx = line.points.indices.filter { keep[it] }
                    val keptPts = idx.map { glass[it] }
                    val along = FloatArray(glass.size).also { a -> for (i in 1 until glass.size) a[i] = a[i - 1] + (glass[i] - glass[i - 1]).getDistance() }
                    for (k in 0 until idx.size - 1) {
                        val s = idx[k]; val e = idx[k + 1]
                        val curve = piece(keptPts, k)
                        // each dropped point from the new curve, and the new curve from the old line through every point
                        // what the engine draws today: the curve through every point
                        val old = (s until e).flatMap { i -> piece(glass, i, 16).dropLast(1) } + glass[e]
                        for (i in s + 1 until e) {
                            worstDp = maxOf(worstDp, toPolyline(glass[i], curve))
                            val u = if (along[e] > along[s]) (along[i] - along[s]) / (along[e] - along[s]) else 0f
                            worstWidthDp = maxOf(worstWidthDp, kotlin.math.abs(w[i] - (w[s] + (w[e] - w[s]) * u)))
                        }
                        for (c in curve) worstDp = maxOf(worstDp, toPolyline(c, old))
                    }
                    before += line.points.size; after += idx.size
                }
            }
        println("points $before -> $after (${100 - after * 100 / before}% fewer), line moved at most $worstDp dp, width at most $worstWidthDp dp")
        assertTrue("the line moved $worstDp dp", worstDp < 0.1f)
        assertTrue("the width changed $worstWidthDp dp", worstWidthDp < 0.05f)
        assertTrue("only $before -> $after points", after < before * 0.7)
    }

    @Test fun aStraightEvenLineKeepsItsEnds() {
        val pts = List(50) { Offset(it * 0.5f, 0f) }
        val keep = inkPointsNeeded(pts, List(50) { 1f }, emptyList(), 0.03f, 0.03f, 0.02f)
        assertEquals(2, keep.count { it })
        assertTrue(keep.first() && keep.last())
    }

    @Test fun aWidthChangeOnAStraightLineIsKept() {
        val pts = List(50) { Offset(it * 0.5f, 0f) }
        val keep = inkPointsNeeded(pts, List(50) { if (it < 25) 1f else 1.5f }, emptyList(), 0.03f, 0.03f, 0.02f)
        assertTrue(keep.count { it } > 2)
    }

    @Test fun shortOrBrokenLinesAreLeftAlone() {
        assertArrayEquals(booleanArrayOf(true, true), inkPointsNeeded(listOf(Offset.Zero, Offset(1f, 1f)), listOf(1f, 1f), emptyList(), 0.03f, 0.03f, 0.02f))
        val nan = inkPointsNeeded(listOf(Offset.Zero, Offset(Float.NaN, 0f), Offset(2f, 0f)), listOf(1f, 1f, 1f), emptyList(), 0.03f, 0.03f, 0.02f)
        assertTrue(nan.all { it })
    }

    @Test fun aLongStrokeIsQuick() {
        // a long line of cursive written slowly on a zoomed page: thousands of points
        val pts = List(4000) { i -> val a = i * 0.05f; Offset(i * 0.3f + 4f * kotlin.math.sin(a), 6f * (1f - kotlin.math.cos(a))) }
        val scales = List(4000) { 1f + 0.3f * kotlin.math.sin(it * 0.01f) }
        val started = System.nanoTime()
        val keep = inkPointsNeeded(pts, scales, emptyList(), 0.03f, 0.03f, 0.02f)
        val ms = (System.nanoTime() - started) / 1_000_000
        println("4000 points -> ${keep.count { it }} in $ms ms")
        assertTrue("took $ms ms", ms < 500)
    }
}
