package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.ui.geometry.Offset
import io.github.artcraftandroid.pdfcraft.core.CommentInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1422: a space opened between written lines moves what is written below it, as far as the page has room. */
class InkSpaceTest {
    private fun box(top: Float, bottom: Float) = InkLassoBounds(50f, top, 90f, bottom)

    private fun draft(top: Float, bottom: Float, group: Any? = null) = InkStroke(0, InkAppearance(0xFF000000.toInt(), 1f, 2f, null)).also {
        it.points.addAll(listOf(Offset(50f, top), Offset(90f, bottom)))
        it.scales.addAll(listOf(1f, 1f))
        it.group = group
    }

    private fun saved(index: Int, top: Float, bottom: Float) = CommentInfo(
        page = 0u, index = index.toUInt(), subtype = "Ink", kind = "Drawing", author = null, contents = null, modified = null,
        rect = listOf(50f, top, 90f, bottom), color = 0u, name = null, replyTo = null, state = null, locked = false, fillSign = false,
        opacity = 1f, width = 2f, hidden = false, points = emptyList(),
    )

    private fun plan(y: Float, drafts: List<InkStroke> = emptyList(), saved: List<CommentInfo> = emptyList()) =
        inkSpacePlan(y, drafts, saved, pageHeight = 800f, reach = 8f, generation = 1L)

    @Test fun aTouchInTheGapPartsTheLinesThere() {
        assertEquals(125f, inkSpaceLine(125f, listOf(box(100f, 120f), box(130f, 150f)), 8f), 0f)
        assertEquals("nothing written near it", 400f, inkSpaceLine(400f, listOf(box(100f, 120f)), 8f), 0f)
    }

    @Test fun aTouchInTheLettersSettlesInTheGapBesideThem() {
        val lines = listOf(box(100f, 120f), box(102f, 119f), box(130f, 150f), box(131f, 148f))
        val line = inkSpaceLine(117f, lines, 8f)
        assertTrue("$line", line in 120f..130f)
    }

    /** Arabic: the gap between a letter and the dots under it is not the gap between the lines. */
    @Test fun lettersKeepTheirDots() {
        val letter = box(100f, 112f)
        val dots = box(114f, 117f)
        val next = box(130f, 150f)
        val line = inkSpaceLine(113f, listOf(letter, dots, next), 14f)
        assertTrue("$line", line in 117f..130f)
    }

    @Test fun whatIsBelowMovesAndWhatIsAboveStays() {
        val above = draft(100f, 120f)
        // a tall letter that reaches a little over the line is still below it
        val below = draft(122f, 150f)
        val p = plan(125f, listOf(above, below), listOf(saved(0, 90f, 118f), saved(1, 140f, 160f), saved(2, 300f, 320f)))
        assertEquals(listOf(below), p.drafts)
        assertEquals(listOf(1, 2), p.saved.map { it.index.toInt() })
        assertEquals(480f, p.room, 0.01f)
    }

    @Test fun aDashedLineMovesWhole() {
        val one = Any()
        val pieces = listOf(draft(100f, 110f, one), draft(140f, 150f, one), draft(180f, 190f, one))
        assertEquals(pieces, plan(120f, pieces).drafts)
        assertTrue("its middle is above", plan(170f, pieces).isEmpty)
    }

    @Test fun itStopsAtTheEndOfThePage() {
        val s = InkSpace(0, 125f)
        s.dragTo(185f)
        assertEquals("the finger leads until what is below is known", 60f, s.by, 0f)
        s.plan = plan(125f, saved = listOf(saved(0, 130f, 760f)))
        assertEquals(40f, s.by, 0.01f)
        assertTrue(s.full)
        s.dragTo(150f)
        assertEquals(25f, s.by, 0.01f)
        assertFalse(s.full)
        s.dragTo(90f)
        assertEquals("up does not close anything", 0f, s.by, 0f)
    }

    @Test fun aFullPageMovesNothing() {
        val s = InkSpace(0, 125f).apply { plan = plan(125f, saved = listOf(saved(0, 130f, 803f))); dragTo(160f) }
        assertEquals(0f, s.by, 0f)
        assertTrue(s.full)
    }

    @Test fun nothingBelowIsToldApart() {
        assertTrue(plan(300f, listOf(draft(100f, 120f)), listOf(saved(0, 100f, 120f))).isEmpty)
    }

    @Test fun choosingTheLassoAgainOrAnotherToolLeavesSpace() {
        val ctl = ViewerController()
        ctl.lassoMode = true
        ctl.spaceMode = true
        ctl.lassoMode = true
        assertFalse(ctl.spaceMode)
        ctl.spaceMode = true
        ctl.lassoMode = false
        assertFalse(ctl.spaceMode)
    }
}
