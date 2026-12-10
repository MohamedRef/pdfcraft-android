package io.github.artcraftandroid.pdfcraft.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Erase rectangle as one engine eraser stroke covers its rectangle and does not spill past it (#858). */
class MarkupFillTest {
    private fun coverage(quad: FloatArray, brush: Float): Triple<Int, Int, Int> {
        val r = MarkupFill.rowRadius(quad, brush)
        val pts = MarkupFill.quadRows(quad, r)
        val xs = quad.filterIndexed { i, _ -> i % 2 == 0 }
        val ys = quad.filterIndexed { i, _ -> i % 2 == 1 }
        var inside = 0
        var covered = 0
        var spilled = 0
        for (y in (ys.min().toInt() - 8)..(ys.max().toInt() + 8)) for (x in (xs.min().toInt() - 8)..(xs.max().toInt() + 8)) {
            val px = x + .5f
            val py = y + .5f
            var d = Float.MAX_VALUE
            val n = pts.size / 2
            for (k in 0 until maxOf(1, n - 1)) {
                val ax = pts[2 * k]; val ay = pts[2 * k + 1]
                val bx = pts[2 * minOf(k + 1, n - 1)]; val by = pts[2 * minOf(k + 1, n - 1) + 1]
                val dx = bx - ax; val dy = by - ay; val l2 = dx * dx + dy * dy
                val t = if (l2 > 0) (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0f, 1f) else 0f
                d = minOf(d, Math.hypot((px - ax - t * dx).toDouble(), (py - ay - t * dy).toDouble()).toFloat())
            }
            var isInside = true
            for (i in 0 until 4) {
                val j = (i + 1) % 4
                val cross = (quad[2 * j] - quad[2 * i]) * (py - quad[2 * i + 1]) - (quad[2 * j + 1] - quad[2 * i + 1]) * (px - quad[2 * i])
                if (cross < 0) isInside = false
            }
            if (isInside) { inside++; if (d <= r) covered++ } else if (d <= r) spilled++
        }
        return Triple(inside, covered, spilled)
    }

    @Test
    fun rowsFillARectangleUpToItsSides() {
        val (inside, covered, spilled) = coverage(floatArrayOf(10f, 20f, 210f, 20f, 210f, 120f, 10f, 120f), 6f)
        assertEquals(0, spilled)
        // only the four corners are left round, by the brush's radius
        assertTrue("covered $covered of $inside", inside - covered <= 4 * 36)
    }

    @Test
    fun aStripNarrowerThanTheBrushStaysInside() {
        val quad = floatArrayOf(5f, 5f, 45f, 5f, 45f, 12f, 5f, 12f)
        assertEquals(3.5f, MarkupFill.rowRadius(quad, 6f), 1e-4f)
        val (inside, covered, spilled) = coverage(quad, 6f)
        assertEquals(0, spilled)
        assertTrue(covered > inside * 9 / 10)
    }

    @Test
    fun aSlantedQuadIsCoveredToo() {
        val (inside, covered, spilled) = coverage(floatArrayOf(0f, 0f, 300f, 10f, 290f, 200f, 10f, 190f), 4f)
        assertEquals(0, spilled)
        assertTrue(covered > inside * 99 / 100)
    }

    @Test
    fun eachFillHasItsEngineTool() {
        assertEquals("erase", MarkupFill.tool(MarkupFill.PAPER))
        assertEquals("erase_edge", MarkupFill.tool(MarkupFill.EDGE))
        assertEquals("erase_colour", MarkupFill.tool(MarkupFill.COLOUR))
        assertEquals("erase_patch", MarkupFill.tool(MarkupFill.PATCH))
        assertNull(MarkupFill.tool(null))
        assertNull(MarkupFill.tool("flat"))
    }

    @Test
    fun thePatchFillIsOfferedOnlyWithItsTestingOption() {
        assertEquals(listOf("paper", "edge", "colour"), MarkupFill.offered(false).toList())
        assertEquals(listOf("paper", "edge", "patch", "colour"), MarkupFill.offered(true).toList())
        // a saved patch fill falls back to the paper once the option is off
        assertEquals("paper", MarkupFill.startWith("patch", false))
        assertEquals("patch", MarkupFill.startWith("patch", true))
        assertEquals("edge", MarkupFill.startWith("edge", false))
        assertEquals("paper", MarkupFill.startWith(null, true))
    }
}
