package io.github.artcraftandroid.pdfcraft.ui.viewer

import org.junit.Assert.assertEquals
import org.junit.Test

/** #810: the results list opens at the hit on screen, and marks every occurrence of the term. */
class SearchResultsListTest {
    private val rows = listOf(
        SearchRow.Page(0, 2), SearchRow.Hit(0, 0, "a"), SearchRow.Hit(1, 0, "b"),
        SearchRow.Page(4, 1), SearchRow.Hit(2, 4, "c"),
    )

    @Test
    fun opensAtTheRowOfTheCurrentHit() {
        assertEquals(1, searchRowOf(rows, 0))
        assertEquals(4, searchRowOf(rows, 2))
    }

    @Test
    fun opensAtTheTopWhenNoHitIsCurrent() {
        assertEquals(0, searchRowOf(rows, -1))
        assertEquals(0, searchRowOf(rows, 9))
        assertEquals(0, searchRowOf(emptyList(), 0))
    }

    @Test
    fun marksEveryOccurrenceIgnoringCase() {
        assertEquals(listOf(0 until 4, 9 until 13), matchRanges("Tool box tool", " tool "))
        assertEquals(listOf(4 until 8), matchRanges("the أداة كتب", "أداة"))
        assertEquals(listOf(0 until 6, 7 until 11), matchRanges("كِتَاب كتاب", "كتاب"))
    }

    @Test
    fun marksNothingForAnEmptyQueryOrNoMatch() {
        assertEquals(emptyList<IntRange>(), matchRanges("tool", "  "))
        assertEquals(emptyList<IntRange>(), matchRanges("tool", "pen"))
    }

    @Test
    fun marksOnlyWhatTheSearchOptionsFind() {
        assertEquals(listOf(9 until 13), matchRanges("tool box Tool", "Tool", caseSensitive = true))
        assertEquals(listOf(5 until 9), matchRanges("etat État", "Etat", caseSensitive = true))
        assertEquals(listOf(6 until 9), matchRanges("start art", "art", wholeWords = true))
        assertEquals(listOf(6 until 10), matchRanges("كتابي كتاب", "كتاب", wholeWords = true))
    }
}
