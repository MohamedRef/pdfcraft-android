package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BookFallbackTest {
    // Below BookSpread's minimum size so the real no-detection path runs without a native model.
    private fun spread() = Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until height) for (x in 0 until width) {
            setPixel(x, y, Color.rgb(if (x < 4) 40 else 200, y * 40, x * 30))
        }
    }

    @Test
    fun automaticFallbackKeepsBothLeavesAndTurnsEachAsReviewed() {
        val app = RuntimeEnvironment.getApplication()
        val source = spread()
        val original = CaptureScenes.split(source, "0.5,0.5,0.5,0")
        for (turns in 0..3) {
            val pages = CaptureScenes.bookPages(app, source, "0.5,0.5,0.5,0,$turns,1", BookScanFacts(app))
            assertEquals(2, pages.size)
            pages.forEachIndexed { i, page ->
                assertEquals(if (turns % 2 == 0) 4 else 6, page.width)
                assertEquals(if (turns % 2 == 0) 6 else 4, page.height)
                for (y in 0..5) for (x in 0..3) {
                    val (u, v) = when (turns) {
                        0 -> x to y
                        1 -> (5 - y) to x
                        2 -> (3 - x) to (5 - y)
                        else -> y to (3 - x)
                    }
                    assertEquals(original[i].getPixel(x, y), page.getPixel(u, v))
                }
                page.recycle()
            }
            assertFalse(source.isRecycled)
        }
        original.forEach { it.recycle() }
        source.recycle()
    }

    @Test
    fun legacyClockwiseFlagStillTurnsBeforeSplitting() {
        val app = RuntimeEnvironment.getApplication()
        val source = spread()
        val pages = CaptureScenes.bookPages(app, source, "0.5,0.5,0.5,0,1", BookScanFacts(app))
        assertEquals(2, pages.size)
        pages.forEach { page ->
            assertEquals(3, page.width)
            assertEquals(8, page.height)
            page.recycle()
        }
        assertFalse(source.isRecycled)
        source.recycle()
    }
}
