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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import io.github.artcraftandroid.pdfcraft.ui.viewer.UndoMenuButton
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

    private var undone by mutableIntStateOf(0)

    /** The reading bar's Undo with its menu (#945): [steps] to undo, none to redo yet. */
    private fun showMenuButton(steps: Int) {
        left = steps
        undone = 0
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) {
                Box(Modifier.fillMaxSize().padding(40.dp)) {
                    UndoMenuButton(
                        canUndo = left > 0, canRedo = undone > 0,
                        onUndo = { if (left > 0) { left--; undone++ } },
                        onRedo = { if (undone > 0) { undone--; left++ } },
                        undoLabel = "Add drawing", redoLabel = "Add drawing", ready = { true },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun theReadingBarsUndoRepeatsWhenHeldAndItsMenuItemsToo() {
        showMenuButton(8)
        rule.mainClock.autoAdvance = false
        val button = rule.onNodeWithContentDescription("Undo")
        button.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(4_000)
        button.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(100)
        assertEquals("held to the end, not a menu", 0, left)
        assertEquals(8, undone)
        // nothing left to undo: a tap opens the menu, and a held Redo there redoes everything
        button.performTouchInput { down(center); up() }
        rule.mainClock.advanceTimeBy(500)
        val redoItem = rule.onNodeWithText("Redo Add drawing")
        redoItem.assertIsDisplayed()
        redoItem.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(4_000)
        redoItem.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(500)
        assertEquals(8, left)
        assertEquals(0, undone)
        // the menu stays open for more taps
        rule.onNodeWithText("Undo Add drawing").assertIsDisplayed()
    }

    @Test
    fun aTapOnTheCornerMarkOpensTheMenuEvenWithStepsToUndo() {
        showMenuButton(3)
        rule.onNodeWithTag(io.github.artcraftandroid.pdfcraft.ui.viewer.UNDO_MENU_CORNER_TAG).performClick()
        rule.waitForIdle()
        assertEquals("the corner opens the menu, it does not undo", 3, left)
        rule.onNodeWithText("Undo Add drawing").assertIsDisplayed()
    }

    @Test
    fun aKeyboardOrDpadPressesAHeldRepeatButtonOnce() {
        fun key(action: Int, code: Int) = androidx.compose.ui.input.key.KeyEvent(android.view.KeyEvent(action, code))
        var presses = 0
        // the key's down is taken (so focus doesn't move) and its lift presses once (#1016)
        assertEquals(true, pressKey(key(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER), true) { presses++ })
        assertEquals(0, presses)
        assertEquals(true, pressKey(key(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DPAD_CENTER), true) { presses++ })
        assertEquals(1, presses)
        // other keys, or a disabled button, pass the key on
        assertEquals(false, pressKey(key(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_A), true) { presses++ })
        assertEquals(false, pressKey(key(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER), false) { presses++ })
        assertEquals(1, presses)
    }
}
