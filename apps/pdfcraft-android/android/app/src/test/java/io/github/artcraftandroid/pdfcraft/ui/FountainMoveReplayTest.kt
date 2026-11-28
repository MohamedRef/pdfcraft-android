package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.ui.geometry.Offset
import io.github.artcraftandroid.pdfcraft.ui.viewer.*
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class FountainMoveReplayTest {
    private val recordedPath = listOf(.05f to .56f, .15f to .38f, .25f to .16f, .27f to .37f, .19f to .70f, .29f to .78f, .45f to .52f, .55f to .45f, .54f to .68f, .65f to .76f, .83f to .62f, .98f to .49f)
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
        val path = recordedPath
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

    @Test fun measurePressureSpeedAndNibProjectionSeparately() {
        val base = PenDials.default(InkStyle.Fountain)
        fun distribution(dials: PenDials, varying: Boolean): List<Float> {
            val d = PenDynamics(dials, PressureSource.Pen, PressureRange(), 3.5f)
            val values = mutableListOf<Float>()
            var previous = Offset(recordedPath[0].first * 250f, recordedPath[0].second * 135f)
            d.next(previous, 0L, if (varying) .3f else .5f)
            for (i in 1 until recordedPath.size) for (j in 1..4) {
                val t = j / 4f
                val p = Offset((recordedPath[i-1].first + t * (recordedPath[i].first - recordedPath[i-1].first)) * 250f,
                    (recordedPath[i-1].second + t * (recordedPath[i].second - recordedPath[i-1].second)) * 135f)
                val pressure = if (varying) .24f + .56f * kotlin.math.sin((i + t) * .51f).let { it * it } else .5f
                val width = d.next(p, ((i - 1) * 4L + j) * 14L, pressure) * 3.5f
                val nib = dials.inkNib
                val dir = kotlin.math.atan2((p - previous).y, (p - previous).x)
                val angle = dir - Math.toRadians((nib?.angleDeg ?: 0f).toDouble()).toFloat()
                val across = if (nib == null) 1f else kotlin.math.sqrt(kotlin.math.sin(angle) * kotlin.math.sin(angle) + nib.roundness * nib.roundness * kotlin.math.cos(angle) * kotlin.math.cos(angle))
                if (i >= 2) values += width * across
                previous = p
            }
            val sorted = values.sorted()
            return listOf(.1f, .5f, .9f).map { sorted[((sorted.size - 1) * it).toInt()] }
        }
        for (varying in listOf(false, true)) for ((name, dials) in listOf("default" to base, "no_speed" to base.copy(speedThin = 0f), "round" to base.copy(oval = 1f))) {
            val percentiles = distribution(dials, varying)
            println("FOUNTAIN_DISTRIBUTION pressure=${if (varying) "varying" else "fixed"} mode=$name p10_median_p90=$percentiles")
            assertTrue(percentiles.all { it.isFinite() && it > 0f })
        }
    }
}
