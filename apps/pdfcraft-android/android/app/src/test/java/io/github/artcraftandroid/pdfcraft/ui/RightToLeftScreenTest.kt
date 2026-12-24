package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.pdfcraft.ui.viewer.HorizontalScrubber
import io.github.artcraftandroid.pdfcraft.ui.viewer.HsvColorPicker
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageMode
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageSize
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerState
import io.github.artcraftandroid.pdfcraft.ui.viewer.argbToHsv
import io.github.artcraftandroid.pdfcraft.ui.viewer.atScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What sits over a page (menus, handles, text boxes, the page pill) is where the page and the
 * finger are, also with the app in Arabic; and a gesture set up once works with what shows now.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-mdpi")
class RightToLeftScreenTest {
    @get:Rule val rule = createComposeRule()

    private fun show(direction: LayoutDirection = LayoutDirection.Rtl, content: @Composable () -> Unit) {
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) { CompositionLocalProvider(LocalLayoutDirection provides direction, content = content) }
        }
        rule.waitForIdle()
    }

    private fun at(tag: String): Offset = rule.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot

    @Test fun aPlaceOnThePageIsNotMirrored() {
        show {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.offset { IntOffset(50, 70) }.testTag("offset").size(20.dp))
                Box(Modifier.atScreen { IntOffset(50, 70) }.testTag("atScreen").size(20.dp))
            }
        }
        assertEquals("why atScreen exists", Offset(360f - 50 - 20, 70f), at("offset"))
        assertEquals(Offset(50f, 70f), at("atScreen"))
        assertEquals(20, rule.onNodeWithTag("atScreen").fetchSemanticsNode().size.width)
    }

    @Test fun leftToRightIsAsBefore() {
        show(LayoutDirection.Ltr) { Box(Modifier.fillMaxSize()) { Box(Modifier.atScreen { IntOffset(50, 70) }.testTag("atScreen").size(20.dp)) } }
        assertEquals(Offset(50f, 70f), at("atScreen"))
    }

    @Test fun onlyTheThingItselfTakesTouches() {
        var page = 0
        var menu = 0
        show {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.testTag("page").fillMaxSize().clickable { page++ })
                Box(Modifier.atScreen { IntOffset(100, 100) }.size(50.dp).clickable { menu++ })
            }
        }
        rule.onNodeWithTag("page").performTouchInput { click(Offset(20f, 20f)) }
        rule.onNodeWithTag("page").performTouchInput { click(Offset(125f, 125f)) }
        rule.waitForIdle()
        assertEquals(1 to 1, page to menu)
    }

    private val pill = SemanticsMatcher("the page pill") { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.any { "of 21" in it } == true }

    private fun book(rightToLeft: Boolean) = ViewerState(List(21) { PageSize(300f, 400f) }).apply {
        mode = PageMode.Horizontal
        chooseDirection(rightToLeft)
        setViewport(360f, 800f)
    }

    private fun drag(dx: Float) {
        rule.onNode(pill).performTouchInput {
            down(center)
            // past the touch slop first, which the drag does not count
            repeat(20) { moveBy(Offset(dx / 20, 0f)) }
            up()
        }
        rule.waitForIdle()
    }

    private fun pillX() = rule.onNode(pill).fetchSemanticsNode().positionInRoot.x

    /** The pill follows the finger, and a second drag goes on from where the first one left it. */
    private fun pillFollows(direction: LayoutDirection) {
        val v = book(rightToLeft = false)
        show(direction) { Box(Modifier.fillMaxSize()) { HorizontalScrubber(v, 21, null, true, 0.dp, {}, {}) } }
        assertEquals(24f, pillX(), 1f)
        drag(120f)
        val first = v.currentPage
        val x = pillX()
        assertTrue("page $first", first in 7..10)
        assertTrue("pill at $x", x > 110f)
        drag(60f)
        assertTrue("page $first then ${v.currentPage}", v.currentPage > first)
        assertTrue("pill at $x then ${pillX()}", pillX() > x + 20)
        drag(-60f)
        assertTrue("back to ${v.currentPage}", v.currentPage in first - 2..first + 2)
    }

    @Test fun thePagePillFollowsTheFinger() = pillFollows(LayoutDirection.Ltr)

    @Test fun thePagePillFollowsTheFingerInArabic() = pillFollows(LayoutDirection.Rtl)

    @Test fun anArabicBooksPillStartsOnTheRight() {
        val v = book(rightToLeft = true)
        show { Box(Modifier.fillMaxSize()) { HorizontalScrubber(v, 21, null, true, 0.dp, {}, {}) } }
        assertEquals(360f - 24 - 48, pillX(), 1f)
        drag(-120f)
        assertTrue("page ${v.currentPage}", v.currentPage in 7..10)
    }

    /** The colour square takes the hue shown now, not the one it was first shown with. */
    @Test fun theColourSquareUsesTheHueOnScreen() {
        val red = 0xFFFF0000.toInt()
        val blue = 0xFF0000FF.toInt()
        var pen by mutableStateOf(red)
        show(LayoutDirection.Ltr) {
            var taken by remember { mutableStateOf(0) }
            HsvColorPicker(pen) { pen = it; taken++ }
        }
        val square = rule.onNodeWithContentDescription("Saturation", substring = true, ignoreCase = true)
        square.performTouchInput { click(Offset(width * 0.5f, height * 0.5f)) }
        rule.waitForIdle()
        assertEquals(0f, argbToHsv(pen)[0], 2f)
        // as the hue slider, a recent colour or a favourite pen does
        pen = blue
        rule.waitForIdle()
        square.performTouchInput { click(Offset(width * 0.75f, height * 0.25f)) }
        rule.waitForIdle()
        assertEquals(240f, argbToHsv(pen)[0], 2f)
    }
}
