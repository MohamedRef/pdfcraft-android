package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.pdfcraft.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The handle that runs through a long document's page grid (#1274). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PageGridScrubberTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun theHandleReachesBothEnds() {
        assertEquals(0, scrubbedPage(0f, 869, 6))
        assertEquals(863, scrubbedPage(1f, 869, 6))
        assertEquals(863, scrubbedPage(7f, 869, 6))
        assertEquals(0, scrubbedPage(1f, 4, 6))
    }

    @Test fun draggingItToTheBottomShowsTheLastPages() {
        lateinit var grid: LazyGridState
        val held = mutableListOf<Boolean>()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            grid = rememberLazyGridState()
            Box(Modifier.fillMaxSize()) {
                LazyVerticalGrid(GridCells.Fixed(2), state = grid, modifier = Modifier.fillMaxSize()) {
                    items(869) { Text("$it", Modifier.height(180.dp)) }
                }
                PageGridScrubber(grid, 869) { held += it }
            }
        }
        rule.mainClock.advanceTimeBy(400)
        assertFalse(grid.canScrollBackward)
        val handle = rule.onNodeWithContentDescription(rule.activity.getString(R.string.viewer_page_of, 1, 869))
        handle.performTouchInput {
            down(center)
            repeat(20) { moveBy(Offset(0f, 200f)) }
        }
        rule.mainClock.advanceTimeBy(200)
        rule.runOnUiThread { assertTrue("page ${grid.firstVisibleItemIndex}", grid.firstVisibleItemIndex > 850) }
        rule.onNodeWithContentDescription("869", substring = true).performTouchInput { up() }
        rule.mainClock.advanceTimeBy(50)
        assertEquals(listOf(true, false), held)
    }
}
