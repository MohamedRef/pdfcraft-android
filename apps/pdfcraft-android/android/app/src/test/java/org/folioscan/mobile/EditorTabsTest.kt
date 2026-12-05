package org.folioscan.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page editor's tools in tabs (#1043). */
class EditorTabsTest {
    @Test
    fun everyToolIsInExactlyOneTab() {
        val tabbed = (0..2).flatMap { EditorTabs.tools(it, true, true) }
        assertEquals(tabbed.size, tabbed.distinct().size)
        assertEquals(EditorTabs.tools(0, false, true).toSet(), tabbed.toSet())
    }

    @Test
    fun eachTabHoldsItsOwnKindOfTool() {
        assertEquals(listOf("retake", "crop", "extract_text"), EditorTabs.tools(EditorTabs.IMAGES, true, true))
        assertEquals(listOf("sign", "markup"), EditorTabs.tools(EditorTabs.MARKUP, true, true))
        assertEquals(listOf("rotate", "page_title"), EditorTabs.tools(EditorTabs.PAGE, true, true))
        assertEquals(listOf("rotate"), EditorTabs.tools(EditorTabs.PAGE, true, false))
    }

    @Test
    fun withTheTabsOffEveryToolIsInOneRowAsBefore() {
        assertEquals(listOf("retake", "rotate", "crop", "extract_text", "sign", "markup"), EditorTabs.tools(EditorTabs.PAGE, false, false))
        assertTrue(EditorTabs.showsFilters(EditorTabs.MARKUP, false))
    }

    @Test
    fun onlyImagesShowsTheFilters() {
        assertTrue(EditorTabs.showsFilters(EditorTabs.IMAGES, true))
        assertFalse(EditorTabs.showsFilters(EditorTabs.MARKUP, true))
        assertFalse(EditorTabs.showsFilters(EditorTabs.PAGE, true))
    }
}
