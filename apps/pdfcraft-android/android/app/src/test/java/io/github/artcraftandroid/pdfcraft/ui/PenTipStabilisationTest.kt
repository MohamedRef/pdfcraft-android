package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.ui.viewer.InkStyle
import io.github.artcraftandroid.pdfcraft.ui.viewer.PEN_STABILISATION_DEFAULT
import io.github.artcraftandroid.pdfcraft.ui.viewer.PEN_STABILISATION_MAX
import io.github.artcraftandroid.pdfcraft.ui.viewer.PEN_TIP_DEFAULT
import io.github.artcraftandroid.pdfcraft.ui.viewer.PEN_TIP_SHARP
import io.github.artcraftandroid.pdfcraft.ui.viewer.PenDials
import io.github.artcraftandroid.pdfcraft.ui.viewer.PenStrokeStats
import io.github.artcraftandroid.pdfcraft.ui.viewer.PressureSource
import io.github.artcraftandroid.pdfcraft.ui.viewer.inkStrokeFields
import io.github.artcraftandroid.pdfcraft.ui.viewer.penSettingsApplied
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** #569: the Tip setting in each pen's popover and the Stabilisation setting in Pen settings. */
class PenTipStabilisationTest {
    @Test
    fun the_middle_of_both_is_the_pen_as_it_comes() {
        for (style in InkStyle.entries) {
            val d = PenDials.default(style)
            assertSame(style.name, d, penSettingsApplied(d, PEN_TIP_DEFAULT, PEN_STABILISATION_DEFAULT))
            // a stored value that is not a number reads as the middle
            assertSame(style.name, d, penSettingsApplied(d, Float.NaN, Float.NaN))
        }
    }

    @Test
    fun tip_goes_from_round_ends_to_pointed_ends() {
        val brush = PenDials.default(InkStyle.Brush)
        val round = penSettingsApplied(brush, 0f, PEN_STABILISATION_DEFAULT)
        assertEquals(0f, round.taperStart, 0f)
        assertEquals(0f, round.taperEnd, 0f)
        val sharp = penSettingsApplied(brush, 1f, PEN_STABILISATION_DEFAULT)
        assertEquals(brush.taperStart * 2f, sharp.taperStart, 1e-5f)
        assertEquals(brush.taperEnd * 2f, sharp.taperEnd, 1e-5f)
        // a pen with round ends of its own still gets pointed ones at 100 %, and then varies
        val ball = PenDials.default(InkStyle.Ballpoint)
        val pointed = penSettingsApplied(ball, 1f, PEN_STABILISATION_DEFAULT)
        assertEquals(PEN_TIP_SHARP, pointed.taperStart, 1e-5f)
        assertEquals(PEN_TIP_SHARP, pointed.taperEnd, 1e-5f)
        assertTrue(pointed.varies)
        // only the ends and the smoothing change
        assertEquals(brush.copy(taperStart = 0f, taperEnd = 0f), round)
        // steps in between grow steadily
        var last = -1f
        for (i in 0..20) {
            val t = penSettingsApplied(brush, i / 20f, PEN_STABILISATION_DEFAULT).taperEnd
            assertTrue(t >= last)
            last = t
        }
    }

    @Test
    fun stabilisation_goes_from_none_to_the_most() {
        val fountain = PenDials.default(InkStyle.Fountain)
        assertEquals(0f, penSettingsApplied(fountain, PEN_TIP_DEFAULT, 0f).smoothing, 0f)
        assertEquals(PEN_STABILISATION_MAX, penSettingsApplied(fountain, PEN_TIP_DEFAULT, 1f).smoothing, 1e-5f)
        assertEquals(fountain.smoothing / 2f, penSettingsApplied(fountain, PEN_TIP_DEFAULT, 0.25f).smoothing, 1e-5f)
        for (style in InkStyle.entries) {
            val d = penSettingsApplied(PenDials.default(style), 0.8f, 0.9f)
            assertEquals(style.name, d, d.sanitized())
        }
    }

    @Test
    fun both_settings_are_in_the_stroke_log() {
        val stats = PenStrokeStats(InkStyle.Fountain, PressureSource.Pen, 1.5f, PenDials.default(InkStyle.Fountain), 1f, tipSetting = 0.8f, stabilisationSetting = 0.3f)
        val fields = inkStrokeFields(stats, Float.NaN, Float.NaN, null).toMap()
        assertEquals(0.8f, fields["tip_setting"])
        assertEquals(0.3f, fields["stabilisation_setting"])
    }
}
