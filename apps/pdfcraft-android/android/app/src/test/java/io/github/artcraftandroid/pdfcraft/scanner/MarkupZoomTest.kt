package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Markup's zoom keeps the page on the screen (#863). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MarkupZoomTest {
    private val fit = RectF(0f, 100f, 400f, 660f)

    @Test
    fun atFitThePageStaysCentredWhateverThePan() {
        val pan = floatArrayOf(80f, -50f)
        val out = RectF()
        PageInk.placed(fit, 1f, pan, 400f, 760f, out)
        assertEquals(RectF(0f, 100f, 400f, 660f), out)
        assertEquals(0f, pan[0], 1e-4f)
        assertEquals(0f, pan[1], 1e-4f)
    }

    @Test
    fun zoomedThePageMovesButItsEdgesStayAtTheScreensEdges() {
        val out = RectF()
        val pan = floatArrayOf(0f, 0f)
        PageInk.placed(fit, 2f, pan, 400f, 760f, out)
        assertEquals(800f, out.width(), 1e-3f)
        assertEquals(200f, out.centerX(), 1e-3f)
        val far = floatArrayOf(5000f, 5000f)
        PageInk.placed(fit, 2f, far, 400f, 760f, out)
        assertEquals(0f, out.left, 1e-3f)
        assertEquals(0f, out.top, 1e-3f)
        val back = floatArrayOf(-5000f, -5000f)
        PageInk.placed(fit, 2f, back, 400f, 760f, out)
        assertEquals(400f, out.right, 1e-3f)
        assertEquals(760f, out.bottom, 1e-3f)
    }
}
