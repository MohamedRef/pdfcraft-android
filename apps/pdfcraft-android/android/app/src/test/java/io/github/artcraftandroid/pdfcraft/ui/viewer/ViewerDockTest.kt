package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.LayoutDirection
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.PdfcraftTheme
import io.github.artcraftandroid.pdfcraft.ui.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-w800dp-h1280dp-mdpi")
class ViewerDockTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun picksTheClosestPhysicalEdge() {
        val points = mapOf(
            ViewerDockEdge.Left to Offset(-10f, 510f),
            ViewerDockEdge.Right to Offset(710f, 400f),
            ViewerDockEdge.Top to Offset(355f, 26f),
            ViewerDockEdge.Bottom to Offset(380f, 1190f),
        )
        points.forEach { (edge, point) -> assertEquals(edge, nearestViewerDockEdge(point, 700f, 1200f)) }
    }

    @Test fun searchDoesNotMoveWhenRtlToolbarChangesEdge() {
        var edge by mutableStateOf(ViewerDockEdge.Left)
        val opened = mutableListOf<String>()
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    ViewerDock(
                        edge, { edge = it }, QuickTool.DEFAULT_BAR, { opened += it.id },
                        { opened += "contents" }, { opened += "bookmarks" }, { opened += "share" },
                        { opened += "search" }, { opened += "view" }, {}, false,
                    )
                }
            }
        }
        val search = rule.onNodeWithTag("viewer_dock_search")
        val initialSearch = search.fetchSemanticsNode().boundsInRoot
        for (side in listOf(ViewerDockEdge.Top, ViewerDockEdge.Right, ViewerDockEdge.Bottom)) {
            rule.onNodeWithTag("viewer_dock_handle").performClick()
            rule.onNodeWithText(rule.activity.getString(side.title)).performClick()
            assertEquals(side, edge)
            assertEquals(initialSearch, search.fetchSemanticsNode().boundsInRoot)
        }
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.sheet_tab_contents)).performClick()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.sheet_tab_bookmarks)).performClick()
        search.performClick()
        assertEquals(listOf("contents", "bookmarks", "search"), opened)
    }

    @Test fun draggingTheHandleMovesFromLeftToRight() {
        var edge by mutableStateOf(ViewerDockEdge.Left)
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) {
                ViewerDock(edge, { edge = it }, QuickTool.DEFAULT_BAR, {}, {}, {}, {}, {}, {}, {}, false)
            }
        }
        val handle = rule.onNodeWithTag("viewer_dock_handle")
        val from = handle.fetchSemanticsNode().boundsInRoot
        val right = rule.onNodeWithTag("viewer_dock_search").fetchSemanticsNode().boundsInRoot.center.x
        handle.performTouchInput {
            swipe(center, center + Offset(right - from.center.x, 0f), durationMillis = 500)
        }
        rule.runOnIdle { assertEquals(ViewerDockEdge.Right, edge) }
    }

    @Test fun aBoxShowsWhereADraggedToolbarWillLand() {
        var edge by mutableStateOf(ViewerDockEdge.Left)
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) {
                ViewerDock(edge, { edge = it }, QuickTool.DEFAULT_BAR, {}, {}, {}, {}, {}, {}, {}, false)
            }
        }
        val handle = rule.onNodeWithTag("viewer_dock_handle")
        rule.onNodeWithTag("viewer_dock_landing").assertDoesNotExist()
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val from = handle.fetchSemanticsNode().boundsInRoot.center
        handle.performTouchInput { down(center); moveBy(Offset(60f, 0f)); moveBy(Offset(root.right - 20f - from.x - 60f, root.height / 2f - from.y)) }
        val box = rule.onNodeWithTag("viewer_dock_landing").fetchSemanticsNode().boundsInRoot
        assertEquals(ViewerDockEdge.Left, edge)
        assertEquals(root.right, box.right, 1f)
        // clear of the Search button
        assertTrue(box.bottom <= rule.onNodeWithTag("viewer_dock_search").fetchSemanticsNode().boundsInRoot.top)
        handle.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(ViewerDockEdge.Right, edge)
        rule.onNodeWithTag("viewer_dock_landing").assertDoesNotExist()
        // it landed on the box
        val landed = rule.onNodeWithTag("viewer_dock_handle").fetchSemanticsNode().boundsInRoot
        assertEquals(box.top + 3f, landed.top, 1.5f)
    }

    @Test fun theToolbarOnTheRightStopsAboveSearch() {
        for (height in listOf(300f, 600f, 671f, 1200f)) {
            val r = dockRect(ViewerDockEdge.Right, buttons = 11, width = 368f, height = height)
            assertTrue("$height $r", r.top >= -0.01f && r.bottom <= height - DOCK_SEARCH_ROOM_DP + 0.01f)
        }
    }

    @Test fun highlightsOnlyTheOpenNavigationTab() {
        var tab by mutableStateOf<ContentsTab?>(null)
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Dark) {
                ViewerDock(
                    edge = ViewerDockEdge.Left, onEdge = {}, tools = QuickTool.DEFAULT_BAR, onTool = {},
                    onContents = { tab = ContentsTab.Contents }, onBookmarks = { tab = ContentsTab.Bookmarks },
                    onShare = {}, onSearch = {}, onReadingColors = {}, onMoreTools = {},
                    moreToolsOpen = false, contentsTab = tab,
                )
            }
        }
        val contents = rule.onNodeWithContentDescription(rule.activity.getString(R.string.sheet_tab_contents))
        val bookmarks = rule.onNodeWithContentDescription(rule.activity.getString(R.string.sheet_tab_bookmarks))
        contents.assertIsNotSelected().performClick()
        contents.assertIsSelected()
        bookmarks.assertIsNotSelected().performClick()
        bookmarks.assertIsSelected()
        contents.assertIsNotSelected()
        rule.runOnIdle { tab = null }
        bookmarks.assertIsNotSelected()
    }

    @Test fun readingPalettesUseRendererColorsAndWarmTintStaysWithTheViewer() {
        assertTrue(ReadingColors.Sepia.recolorsDocument)
        assertTrue(ReadingColors.SoftDark.recolorsDocument)
        assertFalse(ReadingColors.WarmFilter.recolorsDocument)
        assertEquals("off", ReadingColors.WarmFilter.engineOptions()["mode"])
        assertEquals("#f4e7cd", ReadingColors.Sepia.engineOptions()["background"])
        assertEquals("#dad7d1", ReadingColors.SoftDark.engineOptions()["text"])
        assertEquals(ReadingColors.Sepia, ReadingColors.fromPref("sepia"))
        assertEquals(ReadingColors.WhiteOnBlack, ReadingColors.fromPref("white-on-black"))
    }
}
