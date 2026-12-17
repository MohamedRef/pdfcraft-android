package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.PdfcraftTheme
import io.github.artcraftandroid.pdfcraft.ui.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class Model3dControlsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun modelAndMeasurementCoordinatesStayOnTheSameSideInArabic() {
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Box(Modifier.size(280.dp).testTag("page")) {
                    Box(model3dAnchor { IntOffset(27, 68) }.size(65.dp).testTag("model"))
                }
            }
        }
        val page = rule.onNodeWithTag("page").fetchSemanticsNode().boundsInRoot
        val model = rule.onNodeWithTag("model").fetchSemanticsNode().boundsInRoot
        assertEquals(27f, model.left - page.left, 0.5f)
        assertEquals(68f, model.top - page.top, 0.5f)
    }

    private fun button(label: Int) = rule.onNodeWithContentDescription(rule.activity.getString(label))

    @Test fun scriptNoteClearsButMissingGeometryRemainsVisible() {
        val script = rule.activity.getString(R.string.model3d_script_partial)
        val geometry = rule.activity.getString(R.string.model3d_geometry_partial)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Column {
                Model3dInlineNotice("first", geometryIncomplete = false, scriptIncomplete = true)
                Model3dInlineNotice("second", geometryIncomplete = true, scriptIncomplete = true)
            }
        }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText(script).assertIsDisplayed()
        rule.onNodeWithText(geometry).assertIsDisplayed()
        rule.mainClock.advanceTimeBy(7000)
        rule.onNodeWithText(script).assertDoesNotExist()
        rule.onNodeWithText(geometry).assertIsDisplayed()
    }

    @Test fun tallNarrowModelStillOffersAllActions() {
        val taps = mutableListOf<String>()
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) {
                Box(Modifier.size(84.dp, 230.dp)) {
                    Model3dLiveToolbar(Modifier, { taps += "reset" }, { taps += "full" }, { taps += "close" })
                }
            }
        }
        button(R.string.model3d_view_home).assertIsDisplayed().performClick()
        button(R.string.model3d_full_screen).assertIsDisplayed().performClick()
        button(R.string.viewer_close).assertIsDisplayed().performClick()
        assertEquals(listOf("reset", "full", "close"), taps)
    }

    @Test fun tinyModelHasAnAccessibleCloseAction() {
        var closed = 0
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) {
                Model3dLiveToolbar(Modifier.size(72.dp), {}, {}, { closed++ })
            }
        }
        button(R.string.common_more_options).assertIsDisplayed().performClick()
        rule.onNodeWithText(rule.activity.getString(R.string.viewer_close)).assertIsDisplayed().performClick()
        assertEquals(1, closed)
    }

    @Test fun shortScreenKeepsTheToolsVisibleAndCanScrollToEarlierViews() {
        rule.setContent {
            Box(Modifier.size(300.dp, 180.dp)) {
                Model3dControlPanel {
                    Text("Views", Modifier.size(90.dp, 60.dp))
                    Text("Lights", Modifier.size(90.dp, 60.dp))
                    Text("Tools", Modifier.size(90.dp, 60.dp))
                }
            }
        }
        rule.onNodeWithText("Tools").assertIsDisplayed()
        rule.onNodeWithText("Views").performScrollTo().assertIsDisplayed()
    }

    @Test fun closeRemainsVisibleWhenTheFullScreenActionsOverflow() {
        var closed = 0
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) {
                Box(Modifier.size(240.dp, 70.dp)) {
                    Model3dHeader({ closed++ }) { Text("A long model title, annotations, parts and export", Modifier.size(600.dp, 48.dp)) }
                }
            }
        }
        button(R.string.viewer_close).assertIsDisplayed().performClick()
        assertEquals(1, closed)
    }
}
