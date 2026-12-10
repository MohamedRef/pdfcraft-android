package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.os.SystemClock
import android.view.MotionEvent
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper

/**
 * The scanner's title renames on a double tap, and on any click that is not a touch: a keyboard's
 * Enter, Switch Access or Voice Access (#959). A single tap only shows the hint (#912).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TitleRenameTest {
    private fun title(onRename: () -> Unit): TextView =
        TextView(ApplicationProvider.getApplicationContext<Application>()).also {
            TitleRename.attach(it) { onRename() }
        }

    private fun tap(view: TextView, at: Long) {
        val down = MotionEvent.obtain(at, at, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        val up = MotionEvent.obtain(at, at + 40, MotionEvent.ACTION_UP, 10f, 10f, 0)
        view.dispatchTouchEvent(down)
        view.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    @Test fun aClickThatIsNotATouchRenames() {
        var renames = 0
        val view = title { renames++ }
        // what a keyboard's Enter, Switch Access and Voice Access do
        view.performClick()
        assertEquals(1, renames)
    }

    @Test fun aSingleTapDoesNotRename() {
        var renames = 0
        val view = title { renames++ }
        tap(view, SystemClock.uptimeMillis())
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, renames)
    }

    @Test fun aDoubleTapRenamesOnce() {
        var renames = 0
        val view = title { renames++ }
        val start = SystemClock.uptimeMillis()
        tap(view, start)
        tap(view, start + 120)
        assertEquals(1, renames)
    }
}
