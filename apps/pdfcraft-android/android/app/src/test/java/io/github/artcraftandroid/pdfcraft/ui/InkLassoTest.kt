package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.ui.geometry.Offset
import io.github.artcraftandroid.pdfcraft.ui.viewer.MAX_INK_LASSO_POINTS
import io.github.artcraftandroid.pdfcraft.ui.viewer.addInkLassoPoint
import io.github.artcraftandroid.pdfcraft.ui.viewer.boundedInkLassoMove
import io.github.artcraftandroid.pdfcraft.ui.viewer.inkLassoBounds
import io.github.artcraftandroid.pdfcraft.ui.viewer.inkLassoHitsStroke
import org.junit.Assert.*
import org.junit.Test

class InkLassoTest {
    private val loop = listOf(
        Offset(10f, 10f), Offset(90f, 10f), Offset(90f, 90f), Offset(10f, 90f),
    )

    @Test fun selectsIntersectingAndInteriorDraftStrokes() {
        assertTrue(inkLassoHitsStroke(loop, listOf(Offset(20f, 20f), Offset(70f, 70f))))
        assertTrue(inkLassoHitsStroke(loop, listOf(Offset(0f, 50f), Offset(100f, 50f))))
        assertTrue(inkLassoHitsStroke(loop, listOf(Offset(10f, 10f), Offset(10f, 90f))))
        assertFalse(inkLassoHitsStroke(loop, listOf(Offset(120f, 50f), Offset(150f, 50f))))
    }

    @Test fun ignoresIncompleteAndMalformedLassos() {
        assertFalse(inkLassoHitsStroke(loop.take(2), listOf(Offset(20f, 20f), Offset(70f, 70f))))
        assertFalse(inkLassoHitsStroke(loop, listOf(Offset(20f, 20f))))
        assertFalse(inkLassoHitsStroke(loop + Offset(Float.NaN, 10f), listOf(Offset(20f, 20f), Offset(70f, 70f))))
        assertNull(inkLassoBounds(listOf(listOf(Offset(Float.POSITIVE_INFINITY, 1f)))))
    }

    @Test fun boundedDragMovesGroupWithoutClippingOrDistortion() {
        val paths = listOf(
            listOf(Offset(10f, 20f), Offset(30f, 40f)),
            listOf(Offset(60f, 70f), Offset(90f, 95f)),
        )
        assertEquals(Offset(10f, 5f), boundedInkLassoMove(paths, Offset(25f, 30f), 100f, 100f))
        assertEquals(Offset(-10f, -20f), boundedInkLassoMove(paths, Offset(-99f, -99f), 100f, 100f))
        assertEquals(Offset.Zero, boundedInkLassoMove(paths, Offset(Float.NaN, 1f), 100f, 100f))
        assertEquals(Offset.Zero, boundedInkLassoMove(paths, Offset(1f, 1f), 0f, 100f))
    }

    @Test fun aSelectionPastAnEdgeMovesBackInAndNoFurtherOut() {
        val edge = listOf(listOf(Offset(-2f, 20f), Offset(30f, 40f)))
        assertEquals(Offset(10f, 5f), boundedInkLassoMove(edge, Offset(10f, 5f), 100f, 100f))
        assertEquals("no further out, and free along the edge", Offset(0f, 5f), boundedInkLassoMove(edge, Offset(-10f, 5f), 100f, 100f))
        assertEquals("to the other edge", Offset(70f, 0f), boundedInkLassoMove(edge, Offset(500f, 0f), 100f, 100f))
        val wide = listOf(listOf(Offset(-10f, 20f), Offset(130f, 40f)))
        assertEquals(Offset(10f, 0f), boundedInkLassoMove(wide, Offset(50f, 0f), 100f, 100f))
        assertEquals(Offset(-30f, 0f), boundedInkLassoMove(wide, Offset(-50f, 0f), 100f, 100f))
    }

    @Test fun inkPathRecordingHasFiniteBoundedGrowth() {
        val points = mutableListOf<Offset>()
        repeat(4000) { addInkLassoPoint(points, Offset(it.toFloat(), (it % 5).toFloat())) }
        assertTrue(points.size in 2..MAX_INK_LASSO_POINTS)
        assertEquals(Offset(0f, 0f), points.first())
        assertEquals(Offset(3999f, 4f), points.last())
        val before = points.size
        addInkLassoPoint(points, Offset(Float.NaN, 0f))
        addInkLassoPoint(points, points.last())
        assertEquals(before, points.size)
    }

    @Test fun noOverlapWhenBoundsDoNotIntersect() {
        assertFalse(inkLassoHitsStroke(loop, listOf(Offset(-100f, -100f), Offset(-50f, -50f))))
        assertNull(inkLassoBounds(emptyList()))
    }
}

class SavedLassoTest {
    private val rect = listOf(100f, 100f, 140f, 120f)

    @org.junit.Test fun aLoopAroundASavedRectangleSelectsIt() {
        val loop = listOf(androidx.compose.ui.geometry.Offset(90f, 90f), androidx.compose.ui.geometry.Offset(150f, 90f), androidx.compose.ui.geometry.Offset(150f, 130f), androidx.compose.ui.geometry.Offset(90f, 130f))
        org.junit.Assert.assertTrue(io.github.artcraftandroid.pdfcraft.ui.viewer.inkLassoHitsRect(loop, rect))
    }

    @org.junit.Test fun aLoopCrossingOrInsideTheRectangleSelectsIt() {
        val crossing = listOf(androidx.compose.ui.geometry.Offset(120f, 50f), androidx.compose.ui.geometry.Offset(130f, 50f), androidx.compose.ui.geometry.Offset(125f, 110f))
        org.junit.Assert.assertTrue(io.github.artcraftandroid.pdfcraft.ui.viewer.inkLassoHitsRect(crossing, rect))
        val inside = listOf(androidx.compose.ui.geometry.Offset(110f, 105f), androidx.compose.ui.geometry.Offset(120f, 105f), androidx.compose.ui.geometry.Offset(115f, 115f))
        org.junit.Assert.assertTrue(io.github.artcraftandroid.pdfcraft.ui.viewer.inkLassoHitsRect(inside, rect))
    }

    @org.junit.Test fun aLoopElsewhereOrABadRectangleSelectsNothing() {
        val away = listOf(androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(20f, 0f), androidx.compose.ui.geometry.Offset(10f, 20f))
        org.junit.Assert.assertFalse(io.github.artcraftandroid.pdfcraft.ui.viewer.inkLassoHitsRect(away, rect))
        org.junit.Assert.assertFalse(io.github.artcraftandroid.pdfcraft.ui.viewer.inkLassoHitsRect(away, listOf(1f, 2f)))
        org.junit.Assert.assertNull(io.github.artcraftandroid.pdfcraft.ui.viewer.lassoRectOutline(listOf(0f, 0f, Float.NaN, 1f)))
    }

    @org.junit.Test fun onlyDrawingsAndShapesTheUserCanMoveAreTargets() {
        val t: (String, Boolean, Boolean, String?) -> Boolean = { s, l, f, r -> io.github.artcraftandroid.pdfcraft.ui.viewer.savedLassoTarget(s, l, f, r) }
        org.junit.Assert.assertTrue(t("Ink", false, false, null))
        org.junit.Assert.assertTrue(t("Square", false, false, null))
        org.junit.Assert.assertFalse(t("Highlight", false, false, null))
        org.junit.Assert.assertFalse(t("Ink", true, false, null))
        org.junit.Assert.assertFalse(t("Ink", false, true, null))
        org.junit.Assert.assertFalse(t("FreeText", false, false, "parent"))
    }

    @Test fun moveFromKnownBoundsMatchesMoveFromPaths() {
        // #85: a drag uses the selection's bounds worked out once, with the same result.
        val paths = List(300) { i -> List(200) { k -> Offset(10f + (i % 30) + k * 0.1f, 20f + i * 0.2f + (k % 7)) } }
        val bounds = inkLassoBounds(paths)
        for (req in listOf(Offset(25f, 30f), Offset(-99f, -99f), Offset(0f, 0f), Offset(500f, -3f))) {
            assertEquals(boundedInkLassoMove(paths, req, 600f, 800f), boundedInkLassoMove(bounds, req, 600f, 800f))
        }
        assertEquals(Offset.Zero, boundedInkLassoMove(null, Offset(5f, 5f), 600f, 800f))
    }
}
