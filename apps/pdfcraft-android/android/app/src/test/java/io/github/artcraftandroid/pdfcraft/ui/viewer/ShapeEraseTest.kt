package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.ui.geometry.Offset
import io.github.artcraftandroid.pdfcraft.core.CommentInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Draw eraser and the lasso over saved shapes and ink: by their line, not by the box around them. */
class ShapeEraseTest {
    private fun comment(subtype: String, rect: List<Float> = listOf(0f, 0f, 100f, 100f), points: List<Float> = emptyList(), contents: String? = null, opacity: Float = 1f, locked: Boolean = false, index: Int = 0) = CommentInfo(
        page = 0u, index = index.toUInt(), subtype = subtype, kind = subtype, author = null, contents = contents,
        modified = null, rect = rect, color = null, name = "c$index", replyTo = null, state = null,
        locked = locked, fillSign = false, opacity = opacity, width = 2f, hidden = false, points = points,
        lines = emptyList(), highlight = false,
    )
    private fun erases(c: CommentInfo, path: List<Offset>, onlyHighlights: Boolean = false) =
        markupsOnPath(erasableMarkups(listOf(c), 0, onlyHighlights), path, 4f).isNotEmpty()

    @Test fun shapesGoWhenTheirLineIsTouchedAndNotWhenTheirInsideIs() {
        val inside = listOf(Offset(45f, 50f), Offset(55f, 50f))
        for (type in listOf("Square", "Circle")) {
            assertTrue(type, erases(comment(type), listOf(Offset(50f, -10f), Offset(50f, 10f))))
            assertFalse(type, erases(comment(type), inside))
        }
        val cloud = comment("Polygon", rect = listOf(-8f, -8f, 108f, 108f), points = listOf(0f, 0f, 100f, 0f, 100f, 100f, 0f, 100f))
        assertTrue("the last side too", erases(cloud, listOf(Offset(-10f, 50f), Offset(2f, 50f))))
        assertTrue("a scallop outside the corners", erases(cloud, listOf(Offset(50f, -10f))))
        assertFalse(erases(cloud, inside))
    }

    @Test fun anArrowGoesByItsLineNotItsBox() {
        val arrow = comment("Line", points = listOf(0f, 0f, 100f, 100f))
        assertTrue(erases(arrow, listOf(Offset(60f, 40f), Offset(40f, 60f))))
        assertFalse(erases(arrow, listOf(Offset(90f, 10f))))
        assertFalse("ends unknown: left alone", erases(comment("Line"), listOf(Offset(50f, 50f))))
    }

    @Test fun tapeLockedShapesAndTheHighlighterEraserLeaveThem() {
        val edge = listOf(Offset(50f, -10f), Offset(50f, 10f))
        assertFalse(erases(comment("Square", contents = "PdfCraft tape", opacity = 0f), edge))
        assertFalse(erases(comment("Square", locked = true), edge))
        assertFalse(erases(comment("Square"), edge, onlyHighlights = true))
    }

    private fun box(l: Float, t: Float, r: Float, b: Float) = listOf(Offset(l, t), Offset(r, t), Offset(r, b), Offset(l, b))

    @Test fun aLoopInsideABigDrawingDoesNotTakeIt() {
        val ring = List(41) { i -> (i / 40.0 * 2 * Math.PI).let { Offset(50f + 48f * Math.cos(it).toFloat(), 50f + 48f * Math.sin(it).toFloat()) } }
        val ink = comment("Ink", index = 3)
        val lines = listOf(ErasableInkStroke(3, 0, ring, List(ring.size) { 1f }))
        assertFalse(inkLassoHitsSaved(box(40f, 40f, 60f, 60f), ink, lines))
        assertTrue("crossing it", inkLassoHitsSaved(box(40f, -10f, 60f, 20f), ink, lines))
        assertTrue("around it", inkLassoHitsSaved(box(-10f, -10f, 110f, 110f), ink, lines))
        assertTrue("its lines not known: by its box", inkLassoHitsSaved(box(40f, 40f, 60f, 60f), ink, null))
        assertFalse(inkLassoHitsSaved(box(40f, 40f, 60f, 60f), comment("Circle"), null))
        assertTrue("text is taken by its box", inkLassoHitsSaved(box(40f, 40f, 60f, 60f), comment("FreeText"), null))
    }

    @Test fun aDotIsTaken() {
        val dot = comment("Ink", rect = listOf(49f, 49f, 51f, 51f))
        assertTrue(inkLassoHitsSaved(box(40f, 40f, 60f, 60f), dot, listOf(ErasableInkStroke(0, 0, listOf(Offset(50f, 50f)), listOf(1f)))))
    }

    @Test fun aRecolouredDraftIsACopyWithItsShape() {
        val s = InkStroke(0, InkAppearance(0xFF000000.toInt(), 1f, 2f, null)).apply { points.add(Offset(1f, 2f)); points.add(Offset(3f, 4f)); scales.add(1f); scales.add(0.5f) }
        val red = lassoRecolouredDraft(s, 0xFFFF0000.toInt())
        assertEquals(0xFFFF0000.toInt(), red.appearance.argb)
        assertEquals(0xFF000000.toInt(), s.appearance.argb)
        assertEquals(s.points.toList() to s.scales.toList(), red.points.toList() to red.scales.toList())
    }
}
