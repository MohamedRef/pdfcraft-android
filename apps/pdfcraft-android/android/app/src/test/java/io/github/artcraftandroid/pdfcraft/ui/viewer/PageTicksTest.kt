package io.github.artcraftandroid.pdfcraft.ui.viewer

import org.junit.Assert.assertEquals
import org.junit.Test

/** Ticked pages of the Pages grid stay on their pages, or go (#1274). */
class PageTicksTest {
    private val start = PagesState(5uL, 10, undo = "Rotate page", redo = null)
    private val ticks = setOf(2, 7)

    @Test fun pagesPutInPushTheTicksAfterThemAlong() {
        val after = PagesState(6uL, 13, undo = "Insert pages from {name}", redo = null)
        assertEquals(setOf(2, 10), ticksAfter(ticks, start, after, insertedAt = 3))
        assertEquals("before the first page", setOf(5, 10), ticksAfter(ticks, start, after, insertedAt = 0))
        assertEquals("at the end", ticks, ticksAfter(ticks, start, after, insertedAt = 10))
        assertEquals("somewhere not known", emptySet<Int>(), ticksAfter(ticks, start, after, insertedAt = null))
    }

    @Test fun stepsThatMoveNoPageKeepTheTicks() {
        for (step in listOf("Rotate pages", "Crop pages", "Number pages", "Replace page")) {
            assertEquals(step, ticks, ticksAfter(ticks, start, PagesState(6uL, 10, step, null), null))
        }
        assertEquals("a turn undone", ticks, ticksAfter(ticks, start, PagesState(6uL, 10, null, "Rotate page"), null))
        assertEquals("nothing changed", ticks, ticksAfter(ticks, start, start, null))
        val moved = start.copy(undo = "Move pages")
        assertEquals("only saved", ticks, ticksAfter(ticks, moved, moved.copy(generation = 6uL), null))
    }

    @Test fun undoingOrRedoingAStepThatMovedPagesTakesTheTicksOff() {
        val moved = start.copy(undo = "Move pages")
        assertEquals(emptySet<Int>(), ticksAfter(ticks, moved, PagesState(6uL, 10, "Rotate page", "Move pages"), null))
        val redo = start.copy(redo = "Reverse pages")
        assertEquals(emptySet<Int>(), ticksAfter(ticks, redo, PagesState(6uL, 10, "Reverse pages", null), null))
        // an insert undone: the ticks may be on the pages that went
        val inserted = start.copy(undo = "Insert blank page")
        assertEquals(emptySet<Int>(), ticksAfter(ticks, inserted, PagesState(6uL, 9, "Rotate page", "Insert blank page"), insertedAt = 1))
    }

    @Test fun twoStepsAtOnceCantBeTold() {
        assertEquals(emptySet<Int>(), ticksAfter(ticks, start, PagesState(7uL, 10, "Crop pages", null), null))
    }

    @Test fun ticksFollowTheirPagesToANewOrder() {
        assertEquals(setOf(0, 3), ticksInOrder(setOf(1, 4), listOf(1, 0, 2, 4, 3)))
        assertEquals(setOf(9, 0), ticksInOrder(setOf(0, 9), (0 until 10).reversed().toList()))
    }

    @Test fun columnsFollowTheWidth() {
        assertEquals("a phone", 2, pageColumns(360f, 24f, 24f, 136f, least = 2))
        assertEquals("a narrow split screen", 2, pageColumns(220f, 24f, 24f, 136f, least = 2))
        assertEquals("a phone on its side", 4, pageColumns(800f, 54f, 22f, 136f, least = 4))
        assertEquals("a tablet", 4, pageColumns(800f, 24f, 24f, 136f, least = 2))
        assertEquals("a tablet on its side", 7, pageColumns(1280f, 54f, 22f, 136f, least = 4))
    }
}
