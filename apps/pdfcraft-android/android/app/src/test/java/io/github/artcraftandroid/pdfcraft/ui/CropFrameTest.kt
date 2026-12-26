package io.github.artcraftandroid.pdfcraft.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dragging the crop frame (#1273). */
class CropFrameTest {
    private val whole = floatArrayOf(0f, 0f, 1f, 1f)

    /** The right side pulled over the left one, which sits on the page's edge, used to crash. */
    @Test fun aSideStopsShortOfTheOneAcross() {
        assertArrayEquals(floatArrayOf(0f, 0f, 0.1f, 1f), cropDrag(whole, CropGrip.Right, -2f, 0f), 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 1f, 0.1f), cropDrag(whole, CropGrip.Bottom, 0f, -2f), 1e-6f)
        assertArrayEquals(floatArrayOf(0.9f, 0.9f, 1f, 1f), cropDrag(whole, CropGrip.LeftTop, 2f, 2f), 1e-6f)
    }

    @Test fun everyGripAndDirectionKeepsTheFrameOnThePage() {
        for (grip in CropGrip.entries) {
            for (dx in listOf(-3f, -0.31f, 0.31f, 3f)) for (dy in listOf(-3f, -0.31f, 0.31f, 3f)) {
                var r = floatArrayOf(0.2f, 0.3f, 0.7f, 0.9f)
                repeat(12) {
                    r = cropDrag(r, grip, dx, dy)
                    assertTrue("$grip ${r.toList()}", r.all { v -> v in -1e-5f..1.00001f })
                    assertTrue("$grip ${r.toList()}", r[2] - r[0] > CROP_MIN - 1e-4f && r[3] - r[1] > CROP_MIN - 1e-4f)
                }
            }
        }
    }

    @Test fun movingTheWholeFrameKeepsItsSize() {
        val r = cropDrag(floatArrayOf(0.2f, 0.2f, 0.6f, 0.5f), CropGrip.Whole, 2f, -2f)
        assertArrayEquals(floatArrayOf(0.6f, 0f, 1f, 0.3f), r, 1e-6f)
    }

    @Test fun gripsFollowTheTouch() {
        val r = floatArrayOf(0.2f, 0.2f, 0.8f, 0.8f)
        assertEquals(CropGrip.LeftTop, cropGrip(r, 0.22f, 0.19f))
        assertEquals(CropGrip.Right, cropGrip(r, 0.83f, 0.5f))
        assertEquals(CropGrip.Whole, cropGrip(r, 0.5f, 0.5f))
        assertNull(cropGrip(r, 0.05f, 0.05f))
    }
}
