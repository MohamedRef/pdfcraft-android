package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.ui.viewer.InkStyle
import io.github.artcraftandroid.pdfcraft.ui.viewer.PEN_LEAN_FULL_DEG
import io.github.artcraftandroid.pdfcraft.ui.viewer.PEN_MAX_SCALE
import io.github.artcraftandroid.pdfcraft.ui.viewer.PenDials
import io.github.artcraftandroid.pdfcraft.ui.viewer.inkStrokeFields
import io.github.artcraftandroid.pdfcraft.ui.viewer.PenStrokeStats
import io.github.artcraftandroid.pdfcraft.ui.viewer.PressureSource
import io.github.artcraftandroid.pdfcraft.ui.viewer.penDialsOf
import io.github.artcraftandroid.pdfcraft.ui.viewer.penLeanNib
import io.github.artcraftandroid.pdfcraft.ui.viewer.toList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** #893: the brush's oval tip lies the way the pen leans as it comes down. */
class BrushTiltNibTest {
    private val brush = PenDials.default(InkStyle.Brush)
    private fun rad(deg: Float) = Math.toRadians(deg.toDouble()).toFloat()

    @Test
    fun only_the_brush_follows_the_lean() {
        assertEquals(1f, brush.tiltNib, 0f)
        for (style in InkStyle.entries.filter { it != InkStyle.Brush }) assertEquals(style.name, 0f, PenDials.default(style).tiltNib, 0f)
        val fountain = PenDials.default(InkStyle.Fountain)
        assertSame(fountain, penLeanNib(fountain, rad(45f), rad(135f)))
    }

    @Test
    fun no_lean_reported_or_almost_upright_keeps_the_dials() {
        assertSame(brush, penLeanNib(brush, Float.NaN, rad(135f)))
        assertSame(brush, penLeanNib(brush, rad(45f), Float.NaN))
        assertSame(brush, penLeanNib(brush, rad(8f), rad(135f)))
        // a round tip has no direction to turn
        val round = brush.copy(oval = 1f)
        assertSame(round, penLeanNib(round, rad(45f), rad(135f)))
    }

    @Test
    fun the_long_axis_lies_along_the_pen_either_way_it_points() {
        // pointing to the lower right (a right hand) or to the upper left: the same line on the page, 45° down to the right
        assertEquals(45f, penLeanNib(brush, rad(50f), rad(135f)).ovalAngleDeg, 0.01f)
        assertEquals(45f, penLeanNib(brush, rad(50f), rad(-45f)).ovalAngleDeg, 0.01f)
        // up the screen: upright on the page; to the right: level
        assertEquals(90f, kotlin.math.abs(penLeanNib(brush, rad(50f), 0f).ovalAngleDeg), 0.01f)
        assertEquals(0f, penLeanNib(brush, rad(50f), rad(90f)).ovalAngleDeg, 0.01f)
        // a left hand, pointing to the lower left
        assertEquals(-45f, penLeanNib(brush, rad(50f), rad(-135f)).ovalAngleDeg, 0.01f)
    }

    @Test
    fun the_tip_gets_flatter_the_further_the_pen_leans_and_the_line_keeps_its_weight() {
        var last = 1.01f
        for (deg in listOf(15f, 25f, 35f, 45f, PEN_LEAN_FULL_DEG, 70f)) {
            val d = penLeanNib(brush, rad(deg), rad(135f))
            assertTrue("$deg", d.oval < last + 1e-6f)
            assertTrue("$deg", d.oval >= brush.oval - 1e-6f)
            last = d.oval
            // the width across the oval's area stays the brush's own
            assertEquals("$deg", brush.maxScale * sqrt(brush.oval), d.maxScale * sqrt(d.oval), 0.01f)
            assertEquals("$deg", brush.minScale * sqrt(brush.oval), d.minScale * sqrt(d.oval), 0.01f)
            assertTrue(d.maxScale <= PEN_MAX_SCALE)
            assertEquals(d, d.sanitized())
        }
        assertEquals(brush.oval, penLeanNib(brush, rad(PEN_LEAN_FULL_DEG), rad(135f)).oval, 1e-6f)
        // half the dial, half the flattening
        val half = penLeanNib(brush.copy(tiltNib = 0.5f), rad(PEN_LEAN_FULL_DEG), rad(135f))
        assertEquals(1f - (1f - brush.oval) * 0.5f, half.oval, 1e-6f)
    }

    @Test
    fun the_dial_is_stored_and_logged() {
        assertEquals(brush, penDialsOf(brush.toList()))
        assertEquals(0f, PenDials(1f, 1f, tiltNib = Float.NaN).sanitized().tiltNib, 0f)
        assertEquals(1f, PenDials(1f, 1f, tiltNib = 3f).sanitized().tiltNib, 0f)
        val leaned = penLeanNib(brush, rad(45f), rad(135f))
        val stats = PenStrokeStats(InkStyle.Brush, PressureSource.Pen, 2f, leaned, 1f, pointingDeg = 135f)
        val fields = inkStrokeFields(stats, 40f, 46f, true, true).toMap()
        assertEquals(135, fields["pointing_deg"])
        assertEquals(45, fields["nib_angle"])
        assertEquals(true, fields["pointing_reported"])
        assertEquals(leaned.oval, fields["nib_oval"] as Float, 1e-6f)
    }
}
