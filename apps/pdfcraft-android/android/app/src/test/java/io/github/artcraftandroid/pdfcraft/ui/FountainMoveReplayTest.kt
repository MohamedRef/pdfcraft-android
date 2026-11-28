package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.ui.geometry.Offset
import io.github.artcraftandroid.pdfcraft.ui.viewer.*
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class FountainMoveReplayTest {
    private fun widths(taper: Float): List<Float> {
        val dials = PenDials.default(InkStyle.Fountain).copy(taperEnd = taper)
        val dynamics = PenDynamics(dials, PressureSource.Pen, PressureRange(), 4f)
        val points = mutableListOf<Offset>()
        val scales = mutableListOf<Float>()
        val shown = mutableListOf<Float>()
        repeat(28) { i ->
            val point = Offset(i.toFloat(), 0f)
            points.add(point)
            scales.add(dynamics.next(point, i * 14L, .5f))
            if (i >= 17) {
                val end = dynamics.endPreview(points, scales)
                val index = 15
                shown.add(if (end != null && index >= end.from) end.scales[index - end.from] else scales[index])
            }
        }
        return shown
    }

    @Test fun movingTipRewritesRecentlyDrawnFountainWidths() {
        val current = widths(2f)
        val withoutTaper = widths(0f)
        println("FOUNTAIN_MOVE current=$current no_end_taper=$withoutTaper")
        assertTrue("current end preview widens previously drawn ink", current.max() - current.min() > .1f)
        assertTrue("without end taper the same point remains stable", withoutTaper.max() - withoutTaper.min() < 1e-6f)
        assertTrue("default fountain keeps the already drawn width", widths(PenDials.default(InkStyle.Fountain).taperEnd).let { it.max() - it.min() < 1e-6f })
    }

    @Test fun replayOfRecordedPressurePatternKeepsPastSamplesStable() {
        val path = listOf(.05f to .56f, .15f to .38f, .25f to .16f, .27f to .37f, .19f to .70f, .29f to .78f, .45f to .52f, .55f to .45f, .54f to .68f, .65f to .76f, .83f to .62f, .98f to .49f)
        val d = PenDynamics(PenDials.default(InkStyle.Fountain), PressureSource.Pen, PressureRange(), 4f)
        val points = mutableListOf(Offset(path[0].first * 250f, path[0].second * 135f))
        val widths = mutableListOf(d.next(points[0], 0L, .3f))
        for (i in 1 until path.size) for (j in 1..4) {
            val t = j / 4f
            val x = (path[i - 1].first + t * (path[i].first - path[i - 1].first)) * 250f
            val y = (path[i - 1].second + t * (path[i].second - path[i - 1].second)) * 135f
            val pressure = .24f + .56f * kotlin.math.sin((i + t) * .51f).let { it * it }
            val p = Offset(x, y)
            val oldWidths = widths.toList()
            points.add(p)
            widths.add(d.next(p, ((i - 1) * 4L + j) * 14L, pressure))
            val end = d.endPreview(points, widths)
            val rendered = if (end == null) widths else widths.subList(0, end.from) + end.scales
            assertEquals("previously shown widths changed at sample $i/$j", oldWidths, rendered.dropLast(1))
        }
    }
}
