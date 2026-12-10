package io.github.artcraftandroid.pdfcraft.scanner

import org.junit.Assert.assertEquals
import org.junit.Test

/** The document grid's page order (#1057): dragging one page, and Reverse order. */
class PageOrderTest {
    private val five = listOf("a", "b", "c", "d", "e")

    @Test
    fun aPageDraggedLaterShiftsThePagesBetweenBack() {
        assertEquals(listOf("b", "c", "a", "d", "e"), PageOrder.moved(five, 0, 2))
        assertEquals(listOf("a", "c", "d", "e", "b"), PageOrder.moved(five, 1, 4))
    }

    @Test
    fun aPageDraggedEarlierShiftsThePagesBetweenOn() {
        assertEquals(listOf("e", "a", "b", "c", "d"), PageOrder.moved(five, 4, 0))
        assertEquals(listOf("a", "d", "b", "c", "e"), PageOrder.moved(five, 3, 1))
    }

    @Test
    fun movingBackUndoesAMove() {
        for (from in five.indices) for (to in five.indices)
            assertEquals(five, PageOrder.moved(PageOrder.moved(five, from, to), to, from))
    }

    @Test
    fun aMoveOutOfRangeOrInPlaceChangesNothing() {
        assertEquals(five, PageOrder.moved(five, 2, 2))
        assertEquals(five, PageOrder.moved(five, -1, 2))
        assertEquals(five, PageOrder.moved(five, 1, 5))
    }

    @Test
    fun reverseTurnsTheSelectedPagesAroundAmongTheirPlaces() {
        assertEquals(listOf("d", "b", "c", "a", "e"), PageOrder.reversed(five, setOf("a", "d")))
        assertEquals(listOf("a", "e", "d", "c", "b"), PageOrder.reversed(five, setOf("b", "c", "d", "e")))
    }

    @Test
    fun reverseWithOneOrNoPageSelectedTurnsTheWholeDocument() {
        // as the viewer's Reverse order
        assertEquals(five.asReversed().toList(), PageOrder.reversed(five, setOf("c")))
        assertEquals(five.asReversed().toList(), PageOrder.reversed(five, emptySet()))
    }
}
