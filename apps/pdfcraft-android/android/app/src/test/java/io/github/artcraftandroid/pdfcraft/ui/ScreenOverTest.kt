package io.github.artcraftandroid.pdfcraft.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A screen over another comes and goes with a short movement (#1061), and is gone after it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScreenOverTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun aClosedScreenStaysForItsMovementThenGoes() {
        var page by mutableStateOf<String?>(null)
        rule.setContent { Box(Modifier.fillMaxSize()) { ScreenOver(page) { Text("page $it") } } }
        rule.onNodeWithText("page 3").assertDoesNotExist()
        page = "3"
        rule.waitForIdle()
        rule.onNodeWithText("page 3").assertExists()
        rule.mainClock.autoAdvance = false
        page = null
        // still drawn, with the value it had, while it moves away
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(PdfMotion.SCREEN_OUT_MS / 2L)
        rule.onNodeWithText("page 3").assertExists()
        rule.mainClock.advanceTimeBy(PdfMotion.SCREEN_OUT_MS + 100L)
        rule.onNodeWithText("page 3").assertDoesNotExist()
    }

    @Test fun aScreenOpenWhileTrueGoesWhenFalse() {
        var open by mutableStateOf(true)
        rule.setContent { ScreenOverWhile(open) { Text("settings") } }
        rule.onNodeWithText("settings").assertExists()
        open = false
        rule.waitForIdle()
        rule.onNodeWithText("settings").assertDoesNotExist()
    }
}
