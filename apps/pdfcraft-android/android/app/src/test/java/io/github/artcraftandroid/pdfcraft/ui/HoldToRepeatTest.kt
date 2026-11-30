package io.github.artcraftandroid.pdfcraft.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Held, Undo and Redo keep going until nothing is left (#931 #942). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class HoldToRepeatTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var left by mutableIntStateOf(0)
    private val holds = mutableListOf<Pair<Int, String>>()

    /** An Undo with [steps] steps to take back, under a parent that, like a page, takes every event it sees. */
    private fun show(steps: Int) {
        left = steps
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) {
                Box(
                    Modifier.fillMaxSize().pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final).changes.forEach { it.consume() }
                        }
                    },
                ) {
                    BarIcon(
                        LucideIcons.Undo2, "Undo", { if (left > 0) left-- }, Modifier.padding(40.dp).testTag("undo"),
                        enabled = left > 0, repeatWhenReady = { true },
                        onHoldEnded = { steps, ended, _ -> holds += steps to ended },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun aHoldUndoesEverythingThenStops() {
        show(12)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("undo").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(300)
        assertEquals("one step at once", 11, left)
        // a finger or pen held still still sends small moves
        repeat(60) { i ->
            rule.onNodeWithTag("undo").performTouchInput { moveTo(center + Offset(if (i % 2 == 0) 1f else -1f, 0f)) }
            rule.mainClock.advanceTimeBy(100)
        }
        assertEquals("the whole history", 0, left)
        rule.onNodeWithTag("undo").performTouchInput { up() }
        rule.mainClock.advanceTimeBy(100)
        assertEquals(listOf(12 to "end"), holds)
    }

    @Test
    fun aTapIsOneStep() {
        show(5)
        rule.onNodeWithTag("undo").performClick()
        rule.waitForIdle()
        assertEquals(4, left)
        assertEquals(listOf(1 to "up"), holds)
    }

    @Test
    fun liftingStopsTheRepeat() {
        show(50)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("undo").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(1_200)
        rule.onNodeWithTag("undo").performTouchInput { up() }
        rule.mainClock.advanceTimeBy(100)
        val afterLift = left
        rule.mainClock.advanceTimeBy(2_000)
        assertEquals("nothing after the lift", afterLift, left)
        assertEquals(true, afterLift in 40..47)
    }
}
