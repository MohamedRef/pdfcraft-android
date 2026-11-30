package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Back on the Pages screen (#923): the swipe does what the top-left button does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PagesBackTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun backStepsMatchTheTopLeftButton() {
        assertEquals(PagesBackStep.LeaveOrganizing, pagesBackStep(exporting = false, organizing = true))
        assertEquals(PagesBackStep.Close, pagesBackStep(exporting = false, organizing = false))
        // picking pages to export as pictures: Back leaves the grid at once
        assertEquals(PagesBackStep.Close, pagesBackStep(exporting = true, organizing = true))
    }

    @Test fun viewerHandlersStandDownOnlyWhilePagesShow() {
        assertTrue(viewerBackStandsDown(pagesOpen = true))
        assertFalse(viewerBackStandsDown(pagesOpen = false))
    }

    /**
     * A viewer handler added after the Pages screen's (as one that leaves and comes back into the
     * composition is) used to sit on top and take the swipe, with nothing seen to happen. Standing
     * down while Pages shows, it no longer can, whatever the order.
     */
    @Test fun pagesTakesBackWhateverOrderTheHandlersWereAdded() {
        var pagesOpen by mutableStateOf(true)
        var viewerGeneration by mutableIntStateOf(0)
        var pagesBacks = 0
        var viewerBacks = 0
        rule.setContent {
            if (pagesOpen) BackHandler { pagesBacks++; pagesOpen = false }
            // the viewer's tool handler, added again after the Pages screen's
            key(viewerGeneration) {
                BackHandler(enabled = !viewerBackStandsDown(pagesOpen)) { viewerBacks++ }
            }
        }
        rule.runOnIdle { viewerGeneration++ }
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.runOnIdle {
            assertEquals(1, pagesBacks)
            assertEquals(0, viewerBacks)
            assertFalse(pagesOpen)
        }
        // with Pages closed the viewer's handler is back in charge
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.runOnIdle { assertEquals(1, viewerBacks) }
    }
}
