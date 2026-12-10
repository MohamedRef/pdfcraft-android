package io.github.artcraftandroid.pdfcraft.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** File thumbnails are drawn at the cell's real pixel size, never scaled up (#1077). */
class ThumbSideTest {
    @Test fun aListCellOnADensePhoneIsDrawnLargeEnoughToCropWithoutEnlarging() {
        // the list cell is 36 x 42 dp; the owner's phone is about 3.5x (1440 px wide)
        val cellPx = 42 * 3.5f
        val side = thumbSide(cellPx)
        assertEquals(256, side)
        // a portrait A4 page drawn at that side still covers the cell's width once cropped
        assertTrue(side * 595f / 842f >= 36 * 3.5f)
    }

    @Test fun sidesComeInStepsAndStayWithinBounds() {
        assertEquals(160, thumbSide(10f))
        assertEquals(0, thumbSide(300f) % 64)
        assertEquals(768, thumbSide(5_000f))
    }
}
