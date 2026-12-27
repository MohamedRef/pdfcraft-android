package io.github.artcraftandroid.pdfcraft.ui.viewer

import io.github.artcraftandroid.pdfcraft.ui.parsePageRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Picking several pages at once in Pages (#1290). */
class PageSelectTest {
    // pages 1, 2 and 5 of six are landscape
    private val landscape = listOf(true, true, false, false, true, false)

    @Test fun slidingPicksTheRangeAndSlidingBackLetsGo() {
        val before = setOf(0, 8)
        assertEquals(setOf(0, 8, 3), PageSelect.slide(before, 3, 3))
        assertEquals(setOf(0, 8, 3, 4, 5, 6), PageSelect.slide(before, 3, 6))
        assertEquals("back past the first one", setOf(0, 8, 2, 3), PageSelect.slide(before, 3, 2))
        assertEquals("a page ticked before stays", setOf(0, 8, 7), PageSelect.slide(before, 7, 7))
    }

    @Test fun quickChoices() {
        assertEquals(setOf(2, 3, 4, 5), PageSelect.pages(QuickPick.ToEnd, landscape, 2))
        assertEquals(setOf(0, 1, 2), PageSelect.pages(QuickPick.FromStart, landscape, 2))
        assertEquals(setOf(0, 1, 4), PageSelect.pages(QuickPick.Landscape, landscape, null))
        assertEquals("pages 1, 3 and 5", setOf(0, 2, 4), PageSelect.pages(QuickPick.Odd, landscape, null))
        assertEquals(setOf(1, 3, 5), PageSelect.pages(QuickPick.Even, landscape, null))
    }

    @Test fun choicesThatStandForNothingHaveNoPages() {
        assertEquals("already the last page", emptySet<Int>(), PageSelect.pages(QuickPick.ToEnd, landscape, 5))
        assertEquals("already the first page", emptySet<Int>(), PageSelect.pages(QuickPick.FromStart, landscape, 0))
        assertEquals(emptySet<Int>(), PageSelect.pages(QuickPick.ToEnd, landscape, null))
        assertEquals("the page went", emptySet<Int>(), PageSelect.pages(QuickPick.FromStart, landscape, 6))
        assertEquals(emptySet<Int>(), PageSelect.pages(QuickPick.Landscape, listOf(false, false), 0))
    }

    @Test fun typedRangesTakeArabicCommasAndDigits() {
        assertEquals(listOf(1, 2, 3, 6, 9, 10), parsePageRange("1-3, 6, 9-", 10))
        assertEquals(listOf(1, 2, 3, 6), parsePageRange("١-٣، ٦", 10))
        assertNull(parsePageRange("4, 11", 10))
    }

    @Test fun bothHalvesAreTickedAfterASplit() {
        // pages 1, 3 and 4 ticked; 1 and 4 are landscape and became two each
        assertEquals(setOf(0, 1, 3, 4, 5), ticksAfterSplit(setOf(0, 2, 3), setOf(0, 3)))
    }

    @Test fun theCutSnapsToTheMiddle() {
        assertEquals(0.5f, cutAt(0.49f), 0f)
        assertEquals(0.47f, cutAt(0.468f), 1e-6f)
        assertEquals(0.35f, cutAt(0.2f), 1e-6f)
        assertEquals(0.65f, cutAt(0.9f), 1e-6f)
    }
}
