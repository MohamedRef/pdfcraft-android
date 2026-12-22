package io.github.artcraftandroid.pdfcraft.scanner

import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Swiping between pages in the scanner's page editor (#1208). */
class PageSwipeTest {
    private val width = 1000f
    private val travel = 48f
    private val fling = 400f

    @Test
    fun leftSwipeGoesForwardLeftToRight() {
        assertEquals(1, PageSwipe.step(-500f, 0f, width, false, travel, fling))
        assertEquals(-1, PageSwipe.step(500f, 0f, width, false, travel, fling))
    }

    @Test
    fun rightSwipeGoesForwardInArabic() {
        assertEquals(1, PageSwipe.step(500f, 0f, width, true, travel, fling))
        assertEquals(-1, PageSwipe.step(-500f, 0f, width, true, travel, fling))
    }

    @Test
    fun shortSlowSwipeStays() {
        assertEquals(0, PageSwipe.step(-200f, -100f, width, false, travel, fling))
    }

    @Test
    fun quickShortSwipeGoesOn() {
        assertEquals(1, PageSwipe.step(-80f, -2000f, width, false, travel, fling))
        assertEquals(1, PageSwipe.step(80f, 2000f, width, true, travel, fling))
    }

    @Test
    fun flingBackAgainstTheDragStays() {
        assertEquals(0, PageSwipe.step(-80f, 2000f, width, false, travel, fling))
        assertEquals(0, PageSwipe.step(-20f, -2000f, width, false, travel, fling))
    }

    @Test
    fun onlyExistingPages() {
        assertTrue(PageSwipe.exists(0, 1, 3))
        assertFalse(PageSwipe.exists(0, -1, 3))
        assertFalse(PageSwipe.exists(2, 1, 3))
        assertFalse(PageSwipe.exists(1, 0, 3))
    }

    @Test
    fun dragTowardNoPageStretches() {
        assertEquals(-300f, PageSwipe.resisted(-300f, true), 0f)
        assertEquals(-100f, PageSwipe.resisted(-300f, false), 0f)
    }

    @Test
    fun pageDragOptionIsOnAndKept() {
        assertTrue(ScanLab().pageDrag)
        assertFalse(ScanLab.decode(ScanLab(pageDrag = false).encode()).pageDrag)
        assertTrue(ScanLab.decode("").pageDrag)
    }
}
