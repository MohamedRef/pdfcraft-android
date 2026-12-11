package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.artcraftandroid.pdfcraft.ui.viewer.DropMark
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageDrag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageDragTest {
    private val pages = listOf("1", "2", "3", "4", "5", "6")

    /** What `page_move` does (organize::move_pages): taken out, then put in at `to - 1` among the rest. */
    private fun engineMove(order: List<String>, picked: Collection<Int>, to: Int) = PageDrag.moved(order, picked, to - 1)

    private fun drop(picked: List<Int>, slot: Int): List<String> {
        val to = PageDrag.moveTo(picked, slot, pages.size) ?: return pages
        return engineMove(pages, picked, to)
    }

    @Test fun onePageForwardLandsInTheGapItWasDroppedIn() {
        // page 1 dropped between pages 2 and 3 (#1099: it used to land after page 3)
        assertEquals(listOf("2", "1", "3", "4", "5", "6"), drop(listOf(0), 2))
        assertEquals(listOf("2", "3", "4", "5", "6", "1"), drop(listOf(0), 6))
    }

    @Test fun onePageBackward() {
        assertEquals(listOf("5", "1", "2", "3", "4", "6"), drop(listOf(4), 0))
        assertEquals(listOf("1", "5", "2", "3", "4", "6"), drop(listOf(4), 1))
    }

    @Test fun severalPagesKeepTheirOrderAndGoTogether() {
        // pages 2, 5 and 6 dropped between 3 and 4
        assertEquals(listOf("1", "3", "2", "5", "6", "4"), drop(listOf(5, 1, 4), 3))
        // to the start and the end
        assertEquals(listOf("2", "5", "1", "3", "4", "6"), drop(listOf(1, 4), 0))
        assertEquals(listOf("1", "3", "4", "6", "2", "5"), drop(listOf(1, 4), 6))
    }

    @Test fun droppingWherePagesAlreadyAreChangesNothing() {
        assertNull(PageDrag.moveTo(listOf(2), 2, 6))
        assertNull(PageDrag.moveTo(listOf(2), 3, 6))
        assertNull(PageDrag.moveTo(listOf(2, 3), 3, 6))
        assertNull(PageDrag.moveTo(listOf(0, 1), 0, 6))
        assertNull(PageDrag.moveTo(emptyList(), 3, 6))
        assertNull(PageDrag.moveTo(listOf(1), 7, 6))
        // not next to each other: dropping between them gathers them
        assertEquals(listOf("1", "2", "4", "3", "5", "6"), drop(listOf(1, 3), 2))
    }

    @Test fun theMarkerFollowsTheNearestCardAndSide() {
        // two across, 100 wide, 24 apart, rows 180 tall with 12 between
        val cards = mapOf(
            0 to Rect(24f, 12f, 124f, 192f), 1 to Rect(148f, 12f, 248f, 192f),
            2 to Rect(24f, 204f, 124f, 384f), 3 to Rect(148f, 204f, 248f, 384f),
        )
        assertEquals(DropMark(0, after = false), PageDrag.dropAt(cards, Offset(30f, 50f)))
        assertEquals(DropMark(0, after = true), PageDrag.dropAt(cards, Offset(110f, 50f)))
        assertEquals(1, PageDrag.dropAt(cards, Offset(110f, 50f))?.slot)
        // in the gap between the columns: the nearer card
        assertEquals(DropMark(1, after = false), PageDrag.dropAt(cards, Offset(140f, 300f - 196f)))
        // right of the last card in a row, and below everything: after the last card
        assertEquals(DropMark(3, after = true), PageDrag.dropAt(cards, Offset(270f, 300f)))
        assertEquals(4, PageDrag.dropAt(cards, Offset(240f, 500f))?.slot)
        // between the rows: the nearer row
        assertEquals(DropMark(2, after = false), PageDrag.dropAt(cards, Offset(30f, 200f)))
        assertNull(PageDrag.dropAt(emptyMap(), Offset.Zero))
    }

    @Test fun edgeScrollGrowsTowardTheEdge() {
        assertEquals(0f, PageDrag.edgeStep(500f, 1000f, 100f, 20f), 0f)
        assertEquals(-20f, PageDrag.edgeStep(0f, 1000f, 100f, 20f), 0f)
        assertEquals(-10f, PageDrag.edgeStep(50f, 1000f, 100f, 20f), 0.01f)
        assertEquals(10f, PageDrag.edgeStep(950f, 1000f, 100f, 20f), 0.01f)
        assertEquals(20f, PageDrag.edgeStep(1200f, 1000f, 100f, 20f), 0f)
    }
}
