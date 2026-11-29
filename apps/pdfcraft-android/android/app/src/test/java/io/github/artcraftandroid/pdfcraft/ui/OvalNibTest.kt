package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.ui.geometry.Offset
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkAppearance
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkNib
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkSaveStroke
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkStyle
import io.github.artcraftandroid.pdfcraft.ui.viewer.PEN_MIN_OVAL
import io.github.artcraftandroid.pdfcraft.ui.viewer.PenDials
import io.github.artcraftandroid.pdfcraft.ui.viewer.decodeInkJournalStroke
import io.github.artcraftandroid.pdfcraft.ui.viewer.encodeInkJournalStroke
import io.github.artcraftandroid.pdfcraft.ui.viewer.inkSaveCommands
import io.github.artcraftandroid.pdfcraft.ui.viewer.lassoTransformedSaved
import io.github.artcraftandroid.pdfcraft.ui.viewer.penDialsOf
import io.github.artcraftandroid.pdfcraft.ui.viewer.toList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #896: the fountain pen's and the brush's oval tip, from the dials to the save and the journal. */
class OvalNibTest {
    private val fountainNib = InkNib(-35f, 0.35f)

    private fun stroke(nib: InkNib?, style: InkStyle = InkStyle.Fountain) = InkSaveStroke(
        page = 0,
        appearance = InkAppearance(0xFF000000.toInt(), 1f, 2f, null, style, nib = nib),
        points = List(5) { Offset(10f + it * 5f, 20f + it) },
        scales = List(5) { 1f + it * 0.1f },
        pressureSensitive = true,
    )

    @Test
    fun the_fountain_pen_and_the_brush_have_an_oval_tip_and_the_others_a_round_one() {
        assertEquals(InkNib(-35f, 0.70f), PenDials.default(InkStyle.Fountain).inkNib)
        assertEquals(InkNib(-30f, 0.45f), PenDials.default(InkStyle.Brush).inkNib)
        for (style in listOf(InkStyle.Ballpoint, InkStyle.Calligraphy, InkStyle.Pencil, InkStyle.Highlighter)) {
            assertNull(style.name, PenDials.default(style).inkNib)
        }
        // every default survives its own clamps
        for (style in InkStyle.entries) assertEquals(style.name, PenDials.default(style), PenDials.default(style).sanitized())
    }

    @Test
    fun the_default_oval_tips_have_the_expected_round_equivalent_width_ranges() {
        // The equal-area diameter accounts for each nib shape. The fountain has a tighter range than the brush.
        val f = PenDials.default(InkStyle.Fountain)
        assertEquals(1.42f, f.maxScale * kotlin.math.sqrt(f.oval), 0.01f)
        assertEquals(0.88f, f.minScale * kotlin.math.sqrt(f.oval), 0.01f)
        val b = PenDials.default(InkStyle.Brush)
        assertEquals(2.4f, b.maxScale * kotlin.math.sqrt(b.oval), 0.03f)
        assertEquals(0.3f, b.minScale * kotlin.math.sqrt(b.oval), 0.01f)
    }

    @Test
    fun a_bad_stored_oval_becomes_a_round_tip_and_the_dials_round_trip() {
        val bad = PenDials(1f, 1f, oval = Float.NaN, ovalAngleDeg = 500f).sanitized()
        assertEquals(1f, bad.oval, 0f)
        assertEquals(90f, bad.ovalAngleDeg, 0f)
        assertNull(bad.inkNib)
        assertEquals(PEN_MIN_OVAL, PenDials(1f, 1f, oval = 0f).sanitized().oval, 0f)
        val d = PenDials.default(InkStyle.Brush)
        assertEquals(d, penDialsOf(d.toList()).sanitized())
        // dials stored before the oval read as a round tip
        assertNull(penDialsOf(d.toList().dropLast(2)).sanitized().inkNib)
        // an oval tip alone still draws as a pressure outline
        assertTrue(PenDials(1f, 1f, oval = 0.5f).varies)
    }

    @Test
    fun the_nib_space_maps_back_to_the_page_and_turns_with_the_drawing() {
        val p = Offset(12.5f, -7f)
        val back = fountainNib.fromNib(fountainNib.toNib(p))
        assertEquals(p.x, back.x, 1e-4f)
        assertEquals(p.y, back.y, 1e-4f)
        // along the long axis a step keeps its length; across it, it grows by 1 / roundness
        val rad = Math.toRadians(-35.0)
        val along = fountainNib.toNib(Offset(kotlin.math.cos(rad).toFloat(), kotlin.math.sin(rad).toFloat()))
        assertEquals(1f, along.getDistance(), 1e-4f)
        val across = fountainNib.toNib(Offset(-kotlin.math.sin(rad).toFloat(), kotlin.math.cos(rad).toFloat()))
        assertEquals(1f / 0.35f, across.getDistance(), 1e-3f)
        assertEquals(55f, fountainNib.turned(90f).angleDeg, 1e-4f)
        assertEquals(-35f, fountainNib.turned(180f).angleDeg, 1e-4f)
        assertEquals(-85f, fountainNib.turned(-50f).angleDeg, 1e-4f)
        assertEquals(55f, lassoTransformedSaved(stroke(fountainNib), Offset.Zero, 1f, 90f).appearance.nib!!.angleDeg, 1e-4f)
    }

    @Test
    fun a_pressure_stroke_saves_its_nib_and_a_round_one_or_a_marker_does_not() {
        val saved = inkSaveCommands(listOf(stroke(fountainNib))) { "#000000" }.single()
        @Suppress("UNCHECKED_CAST")
        val nib = saved["nib"] as List<Double>
        assertEquals(-35.0, nib[0], 1e-4)
        assertEquals(0.35, nib[1], 1e-4)
        assertNotNull(saved["widths"])
        assertNull(inkSaveCommands(listOf(stroke(null))) { "#000000" }.single()["nib"])
        // a constant-width line has no outline to draw with a tip
        val plain = stroke(fountainNib).copy(pressureSensitive = false)
        assertTrue(inkSaveCommands(listOf(plain)) { "#000000" }.none { it.containsKey("nib") })
        // strokes with different tips are not saved as one annotation
        assertEquals(2, inkSaveCommands(listOf(stroke(fountainNib), stroke(fountainNib.turned(10f)))) { "#000000" }.size)
    }

    @Test
    fun the_journal_keeps_the_nib_and_reads_an_old_stroke_as_round() {
        val s = stroke(fountainNib)
        assertEquals(s, decodeInkJournalStroke(encodeInkJournalStroke(s)))
        val round = stroke(null)
        val bytes = encodeInkJournalStroke(round)
        assertEquals(round, decodeInkJournalStroke(bytes))
        // a journal written before #896 ends without the nib's flag
        assertEquals(round, decodeInkJournalStroke(bytes.copyOf(bytes.size - 1)))
    }
}
