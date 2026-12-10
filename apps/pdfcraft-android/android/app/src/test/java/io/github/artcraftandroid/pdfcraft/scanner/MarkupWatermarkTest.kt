package io.github.artcraftandroid.pdfcraft.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Markup's watermark (#1043): the engine's defaults, its fitted size, its turn and what a tap hits. */
class MarkupWatermarkTest {
    @Test
    fun defaultsAreTheEnginesWatermark() {
        // pdfcraft_edit::Watermark::default: grey 0.6, opacity 0.5, 45 degrees, about half the diagonal
        assertEquals(0xff999999.toInt(), MarkupWatermark.COLOUR)
        assertEquals(0.5f, MarkupWatermark.OPACITY)
        assertEquals(45f, MarkupWatermark.DIAGONAL)
        assertEquals(0.5f, MarkupWatermark.WIDTHS[MarkupWatermark.FIT])
    }

    @Test
    fun fittedWordsSpanTheirShareOfTheDiagonal() {
        // 300 x 400 page: diagonal 500; words 250 px wide at size 100 → half the diagonal at size 100
        assertEquals(100f, MarkupWatermark.fontPixels(.5f, 300f, 400f, 250f), 1e-3f)
        assertEquals(150f, MarkupWatermark.fontPixels(.75f, 300f, 400f, 250f), 1e-3f)
        // nothing measured: the smallest size, never a division by zero
        assertEquals(1f, MarkupWatermark.fontPixels(.5f, 300f, 400f, 0f))
    }

    @Test
    fun widthsRoundToTheNearestChoice() {
        assertEquals(0, MarkupWatermark.widthIndex(.31f))
        assertEquals(1, MarkupWatermark.widthIndex(.5f))
        assertEquals(2, MarkupWatermark.widthIndex(.9f))
    }

    @Test
    fun theTurnFollowsThePage() {
        // made on an unturned page: 45 degrees counter-clockwise is the canvas's -45
        assertEquals(-45f, MarkupWatermark.canvasDegrees(45f, 0f))
        // the page turned a quarter clockwise since: the words turn with it
        assertEquals(45f, MarkupWatermark.canvasDegrees(45f, 90f))
    }

    @Test
    fun aTapHitsTheTurnedBoxNotItsUnturnedCorners() {
        // a 200 x 20 box at the origin, turned 45 degrees clockwise
        assertTrue(MarkupWatermark.hits(0f, 0f, 200f, 20f, 45f, 60f, 60f, 0f))
        assertFalse(MarkupWatermark.hits(0f, 0f, 200f, 20f, 45f, 90f, -5f, 0f))
        assertTrue(MarkupWatermark.hits(0f, 0f, 200f, 20f, 0f, 90f, -5f, 0f))
        // a finger's room around it
        assertTrue(MarkupWatermark.hits(0f, 0f, 200f, 20f, 0f, 0f, 15f, 6f))
    }

    @Test
    fun aLevelMarkOnATurnedPageStaysLevel() {
        // Gitar review on PR 1047: a level mark read -90 or -180 after a page turn and opened as diagonal
        assertFalse(MarkupWatermark.diagonal(0f))
        assertFalse(MarkupWatermark.diagonal(-90f))
        assertFalse(MarkupWatermark.diagonal(-180f))
        assertFalse(MarkupWatermark.diagonal(270f))
        assertTrue(MarkupWatermark.diagonal(45f))
        assertTrue(MarkupWatermark.diagonal(-45f))
        assertTrue(MarkupWatermark.diagonal(-135f))
        assertTrue(MarkupWatermark.diagonal(225f))
    }
}
