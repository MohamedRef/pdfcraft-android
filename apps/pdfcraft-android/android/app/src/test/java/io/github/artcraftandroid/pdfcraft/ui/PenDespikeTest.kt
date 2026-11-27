package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.ui.geometry.Offset
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkStyle
import io.github.artcraftandroid.pdfcraft.ui.viewer.PenDials
import io.github.artcraftandroid.pdfcraft.ui.viewer.PenDynamics
import io.github.artcraftandroid.pdfcraft.ui.viewer.PressureRange
import io.github.artcraftandroid.pdfcraft.ui.viewer.PressureSource
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** #892: one packet of wrong pressure leaves no mark in the line; a real change of pressure still does. */
class PenDespikeTest {
    /** A straight stroke at 550 samples a second, 250 dp/s, with [pressure] per sample index. */
    private fun widths(style: InkStyle, pressure: (Int) -> Float): List<Float> {
        val dyn = PenDynamics(PenDials.default(style), PressureSource.Pen, PressureRange(0.08f, 0.18f), 2f, dpPerPt = 1f)
        return List(400) { i -> dyn.next(Offset(i * 250f / 550f, 0f), (i * 1000L) / 550L, pressure(i)) }
    }

    @Test fun oneBadPacketLeavesNoBump() {
        for (style in listOf(InkStyle.Fountain, InkStyle.Brush, InkStyle.Ballpoint, InkStyle.Pencil)) {
            val clean = widths(style) { 0.13f }
            for (spike in listOf(0.9f, 0.01f)) {
                val spiked = widths(style) { if (it == 200) spike else 0.13f }
                val worst = clean.indices.maxOf { abs(clean[it] - spiked[it]) }
                assertTrue("$style with one packet at $spike moved the width by $worst", worst < 1e-6f)
            }
        }
    }

    @Test fun aRealPressStillWidensTheLine() {
        val clean = widths(InkStyle.Brush) { 0.13f }
        // pressed harder for 40 samples (about 70 ms)
        val pressed = widths(InkStyle.Brush) { if (it in 200 until 240) 0.25f else 0.13f }
        assertTrue("a press widens the line", pressed[239] > clean[239] * 1.2f)
    }
}
