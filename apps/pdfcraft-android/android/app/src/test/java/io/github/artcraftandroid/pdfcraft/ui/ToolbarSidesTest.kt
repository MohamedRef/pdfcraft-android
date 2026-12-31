package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.pdfcraft.ui.viewer.ContentsTab
import io.github.artcraftandroid.pdfcraft.ui.viewer.DOCK_SIDE_SPACE
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageMode
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageSize
import io.github.artcraftandroid.pdfcraft.ui.viewer.Spread
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerDockEdge
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerShortcut
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerState
import io.github.artcraftandroid.pdfcraft.ui.viewer.commentsFitBeside
import io.github.artcraftandroid.pdfcraft.ui.viewer.contentsFitWithComments
import io.github.artcraftandroid.pdfcraft.ui.viewer.dockSides
import io.github.artcraftandroid.pdfcraft.ui.viewer.panelOpensWithDocument
import io.github.artcraftandroid.pdfcraft.ui.viewer.readingScreens
import io.github.artcraftandroid.pdfcraft.ui.viewer.shownSpread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The room the pages leave for the movable toolbar and the panels beside them (#1384), and a phone on its side (#1385). */
class ToolbarSidesTest {
    private val letter = PageSize(612f, 792f)

    private fun state(mode: PageMode, spread: Spread = Spread.Single, rtl: Boolean = false) = ViewerState(List(9) { letter }).apply {
        gap = 10f
        setPadding(100f, 50f)
        switchMode(mode)
        showSpread(spread)
        chooseDirection(rtl)
        setViewport(1000f, 1400f)
    }

    @Test
    fun noPageIsUnderTheToolbarWhicheverWayPagesFollowEachOther() {
        for (mode in PageMode.entries) for (spread in Spread.entries) for (rtl in listOf(false, true)) for ((left, right) in listOf(66f to 0f, 0f to 66f)) {
            val v = state(mode, spread, rtl)
            v.setSides(left, right)
            for (page in 0 until 9) {
                v.goToPage(page)
                val r = v.pageRectOnScreen(page)
                val at = "$mode $spread rtl=$rtl left=$left page=$page $r"
                // the last pages down a column stop at its end, short of the top of the screen
                if (mode != PageMode.Continuous || page < 5) assertEquals(at, v.layout.groupOf(page), v.layout.groupOf(v.currentPage))
                // a row of pages runs on past the edges; its ends stay clear, and so does every page fitted to the width
                if (mode != PageMode.Horizontal) assertTrue(at, r.left >= left - 0.5f && r.right <= 1000f - right + 0.5f)
            }
            if (mode == PageMode.Horizontal) {
                val ends = v.layout.rects
                assertTrue(ends.minOf { it.left } >= left - 0.5f && ends.maxOf { it.right } <= v.layout.width - right + 0.5f)
            }
        }
    }

    @Test
    fun theReaderStaysWhereTheyAreWhenTheToolbarComesAndGoes() {
        val v = state(PageMode.Continuous)
        // at its start a document stays at its start
        v.setSides(66f, 0f)
        assertEquals(0f, v.scrollY, 0.01f)
        assertEquals(100f, v.pageRectOnScreen(0).top, 0.01f)
        v.goToPage(5, 300f)
        val spot = v.spot()
        v.setSides(0f, 0f)
        v.setSides(66f, 0f)
        assertEquals(spot.page, v.spot().page)
        assertEquals(spot.yPoints, v.spot().yPoints, 1f)
    }

    @Test
    fun aTouchStillFindsThePlaceUnderIt() {
        val v = state(PageMode.Continuous)
        v.setSides(66f, 0f)
        v.zoomTo(2f, Offset(500f, 500f))
        val p = v.screenToPage(Offset(500f, 500f))!!
        val back = v.pageToScreen(p.page, p.x, p.y)
        assertEquals(500f, back.x, 0.1f)
        assertEquals(500f, back.y, 0.1f)
    }

    @Test
    fun onlyAToolbarAtASideTakesWidth() {
        assertEquals(DOCK_SIDE_SPACE to 0.dp, dockSides(ViewerDockEdge.Left, narrow = false))
        assertEquals(0.dp to DOCK_SIDE_SPACE, dockSides(ViewerDockEdge.Right, narrow = false))
        for (edge in listOf(ViewerDockEdge.Top, ViewerDockEdge.Bottom)) assertEquals(0.dp to 0.dp, dockSides(edge, narrow = false))
        assertEquals(0.dp to 0.dp, dockSides(ViewerDockEdge.Left, narrow = true))
    }

    @Test
    fun theCommentsStandBesideThePageOnATabletOnly() {
        assertTrue(commentsFitBeside(1280, 800, false))
        assertTrue(commentsFitBeside(800, 800, false))
        assertFalse(commentsFitBeside(700, 600, false))
        assertFalse(commentsFitBeside(915, 412, false)) // a phone on its side
        assertTrue(commentsFitBeside(915, 412, true)) // a DeX window
        assertTrue(contentsFitWithComments(1280))
        assertFalse(contentsFitWithComments(1000))
    }

    @Test
    fun automaticTwoPagesGoByTheRoomThePanelsLeave() {
        assertEquals(Spread.TwoUp, shownSpread(Spread.Single, auto = true, widthDp = 1280, heightDp = 800, pageWidthDp = 980))
        assertEquals(Spread.Single, shownSpread(Spread.Single, auto = true, widthDp = 1280, heightDp = 800, pageWidthDp = 620))
        // pages the reader chose stay as chosen
        assertEquals(Spread.TwoUp, shownSpread(Spread.TwoUp, auto = false, widthDp = 1280, heightDp = 800, pageWidthDp = 620))
    }

    @Test
    fun withTheToolbarThePanelOpensByItselfOnlyOnceUsed() {
        assertTrue(panelOpensWithDocument(null, pages = 9, dock = false))
        assertFalse(panelOpensWithDocument(null, pages = 9, dock = true))
        assertFalse(panelOpensWithDocument(true to null, pages = 9, dock = true))
        assertTrue(panelOpensWithDocument(true to ContentsTab.Contents, pages = 9, dock = true))
        assertFalse(panelOpensWithDocument(false to ContentsTab.Contents, pages = 9, dock = true))
    }

    @Test
    fun aPhoneOnItsSideIsShortAndATabletIsNot() {
        assertTrue(shortScreen(832, 384))
        assertTrue(shortScreen(915, 412))
        assertFalse(shortScreen(384, 832))
        assertFalse(shortScreen(1280, 800))
        assertFalse(shortScreen(411, 400)) // half of a phone in split screen
    }

    @Test
    fun pageKeysMoveTheTextAlmostAScreen() {
        assertEquals(0.85f, readingScreens(ViewerShortcut.NextPage), 0f)
        assertEquals(-0.85f, readingScreens(ViewerShortcut.PreviousPage), 0f)
        assertEquals(0f, readingScreens(ViewerShortcut.Find), 0f)
    }
}
