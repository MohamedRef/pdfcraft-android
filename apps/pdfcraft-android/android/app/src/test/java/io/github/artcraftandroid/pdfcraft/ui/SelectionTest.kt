package io.github.artcraftandroid.pdfcraft.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ticking rows of a list (#1271). */
class SelectionTest {
    @Test
    fun selectAllTicksWhatIsShownAndAgainUnticksIt() {
        val t = Ticks<Int>()
        assertFalse(t.active)
        t.toggle(3)
        t.toggleAll(listOf(1, 2, 3))
        assertEquals(setOf(1, 2, 3), t.keys)
        t.toggleAll(listOf(1, 2, 3))
        assertFalse(t.active)
    }

    @Test
    fun rowsKeepTheOrderTheyWereTickedIn() {
        val t = Ticks<Int>()
        listOf(3, 1, 2, 1).forEach(t::toggle)
        assertEquals(listOf(3, 2), t.keys.toList())
    }

    @Test
    fun aRowTheListNoLongerShowsIsUnticked() {
        val t = Ticks<Int>()
        t.set(listOf(1, 2, 3))
        t.keepOnly(listOf(2, 4))
        assertEquals(setOf(2), t.keys)
        t.keepOnly(emptyList())
        assertFalse(t.active)
    }

    @Test
    fun anEmptyListIsNotAllTicked() {
        assertFalse(allTicked(emptySet<Int>(), emptyList()))
        assertFalse(allTicked(setOf(1), listOf(1, 2)))
        assertTrue(allTicked(setOf(1, 2, 3), listOf(1, 2)))
    }

    private val outline = listOf(listOf(1), listOf(1, 1), listOf(1, 1, 1), listOf(1, 2), listOf(2)).map { OutlineRow(it, it.toString(), 0) }

    @Test
    fun aBookmarkIsTickedWithTheOnesUnderIt() {
        val all = outlineToggled(outline, emptySet(), listOf(1))
        assertEquals(setOf(listOf(1), listOf(1, 1), listOf(1, 1, 1), listOf(1, 2)), all)
        // keeping one means keeping what it is under
        assertEquals(setOf(listOf(1, 2)), outlineToggled(outline, all, listOf(1, 1)))
        assertEquals(emptySet<List<Int>>(), outlineToggled(outline, all, listOf(1)))
    }
}
