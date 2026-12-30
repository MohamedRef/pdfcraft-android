package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Who writes on the zoom pad, with real pen and finger events. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PadTouchTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val touches = mutableListOf<PointerType>()
    private var start = 0L

    private fun show(penOnly: Boolean) {
        rule.setContent {
            Box(Modifier.fillMaxSize().eachPadTouch(Unit, { penOnly }) { down ->
                touches += down.type
                while (awaitPointerEvent().changes.any { it.id == down.id && it.pressed }) Unit
            })
        }
        rule.waitForIdle()
        start = android.os.SystemClock.uptimeMillis()
    }

    private fun send(action: Int, vararg pointers: Pair<Int, Int>) {
        val props = pointers.map { (id, tool) -> MotionEvent.PointerProperties().apply { this.id = id; toolType = tool } }.toTypedArray()
        val at = pointers.map { (id, _) -> MotionEvent.PointerCoords().apply { x = 60f + 60f * id; y = 200f; pressure = 0.5f; size = 0.1f } }.toTypedArray()
        val event = MotionEvent.obtain(start, start, action, pointers.size, props, at, 0, 0, 1f, 1f, 1, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        rule.runOnUiThread { rule.activity.window.decorView.dispatchTouchEvent(event) }
        rule.waitForIdle()
    }

    private val palm = 0 to MotionEvent.TOOL_TYPE_FINGER
    private val pen = 1 to MotionEvent.TOOL_TYPE_STYLUS
    private val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT

    @Test fun thePenWritesStrokeAfterStrokeBesideARestingPalm() {
        show(penOnly = true)
        send(MotionEvent.ACTION_DOWN, palm)
        repeat(2) {
            send(MotionEvent.ACTION_POINTER_DOWN or second, palm, pen)
            send(MotionEvent.ACTION_POINTER_UP or second, palm, pen)
        }
        send(MotionEvent.ACTION_UP, palm)
        assertEquals(listOf(PointerType.Stylus, PointerType.Stylus), touches)
    }

    @Test fun withThePenOnlyAFingerAloneWritesNothing() {
        show(penOnly = true)
        send(MotionEvent.ACTION_DOWN, palm)
        send(MotionEvent.ACTION_UP, palm)
        assertEquals(emptyList<PointerType>(), touches)
    }

    @Test fun aFingerWritesWhereItMay() {
        show(penOnly = false)
        send(MotionEvent.ACTION_DOWN, palm)
        send(MotionEvent.ACTION_UP, palm)
        assertEquals(listOf(PointerType.Touch), touches)
    }
}
