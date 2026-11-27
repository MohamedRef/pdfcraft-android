package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.ui.viewer.StrokeTrace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTracesTest {
    @Test
    fun strokeTraceSummarisesOneStroke() {
        val t = StrokeTrace()
        t.down(time = 1_000, eraser = false, active = true)
        repeat(10) { t.move(count = 4) }
        listOf(8L, 10L, 12L, 30L).forEach { t.latency(ms = it) }
        val s = t.up(time = 1_200, cancelled = false)!!
        assertEquals(200, s.durationMs)
        assertEquals(10, s.events)
        assertEquals(40, s.samples)
        assertEquals(200, s.sampleHz)
        assertEquals(4, s.normal!!.count)
        assertEquals(10, s.normal!!.medianMs)
        assertEquals(30, s.normalMaxMs)
        // the pen lifted: a second up is not a stroke
        assertNull(t.up(time = 1_300, cancelled = false))
    }

    @Test
    fun strokeTraceCountsFramesDrawTimeAndRecompositions() {
        val t = StrokeTrace()
        t.down(time = 0, eraser = false, active = true, pointer = "finger")
        // draws 8, 8 and 25 ms apart: one dropped frame
        listOf(0L, 8L, 16L, 41L).forEachIndexed { i, ms -> t.drawn(nowNs = 1_000_000_000L + ms * 1_000_000, tookUs = 100L + i * 100) }
        repeat(3) { t.recomposed() }
        val s = t.up(time = 50, cancelled = false)!!
        assertEquals("finger", s.pointer)
        assertEquals(4, s.draws)
        assertEquals(8, s.frameGap!!.medianMs)
        assertEquals(25, s.frameGapMaxMs)
        assertEquals(400, s.drawMaxUs)
        assertEquals(3, s.recompositions)
        // an idle trace ignores draws
        t.drawn(nowNs = 2_000_000_000L, tookUs = 5)
        t.recomposed()
        t.down(time = 0, eraser = true, active = true)
        assertEquals("eraser", t.up(time = 10, cancelled = false)!!.pointer)
    }

    @Test
    fun strokeTraceIsIdleWhileTheLogIsOff() {
        val t = StrokeTrace()
        t.down(time = 0, eraser = true, active = false)
        t.move(5)
        t.latency(ms = 9)
        assertNull(t.up(time = 100, cancelled = true))
    }
}
