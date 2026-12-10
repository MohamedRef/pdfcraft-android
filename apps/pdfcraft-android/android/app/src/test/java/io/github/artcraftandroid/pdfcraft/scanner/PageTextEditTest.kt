package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Edit Text (#1043): a recognized line is painted over with the paper and written anew in its place. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageTextEditTest {
    @Test
    fun theEraseBoxReachesAroundTheLineAndStaysOnThePage() {
        assertArrayEquals(floatArrayOf(.088f, .188f, .512f, .312f), PageTextEdit.eraseBox(floatArrayOf(.1f, .2f, .5f, .3f)), 1e-5f)
        assertArrayEquals(floatArrayOf(0f, 0f, 1f, .112f), PageTextEdit.eraseBox(floatArrayOf(0f, 0f, 1f, .1f)), 1e-5f)
    }

    @Test
    fun theWordsTakeTheLinesHeightUnlessTheyWouldOverflowIt() {
        val box = floatArrayOf(.1f, .1f, .5f, .15f)
        // 1000 x 1000 page: line 50 px high, 400 px wide
        assertEquals(40f, PageTextEdit.fontPixels(box, 1000, 1000, 500f), 1e-3f)
        // at 40 px, words 1000 px wide at 100 would be 400 px: past 420? no
        assertEquals(40f, PageTextEdit.fontPixels(box, 1000, 1000, 1000f), 1e-3f)
        // 2000 at 100 → 800 px at 40: made smaller to fit 420
        assertEquals(21f, PageTextEdit.fontPixels(box, 1000, 1000, 2000f), 1e-3f)
    }

    @Test
    fun theInkIsTheLinesDarkestPart() {
        val paper = Color.rgb(250, 248, 240)
        val blue = Color.rgb(20, 40, 120)
        val line = IntArray(60) { if (it % 6 == 0) blue else paper }
        assertEquals(blue, PageTextEdit.inkColour(line))
        assertEquals(Color.BLACK, PageTextEdit.inkColour(IntArray(0)))
    }

    @Test
    fun aLineWithoutABoxIsNotChangedOnThePage() {
        assertNull(OcrRegions.box(org.json.JSONObject("""{"text":"a"}""")))
        assertNull(OcrRegions.box(org.json.JSONObject("""{"text":"a","box":[0.5,0.5,0.4,0.6]}""")))
        assertArrayEquals(floatArrayOf(.1f, .2f, .3f, .4f), OcrRegions.box(org.json.JSONObject("""{"box":[0.1,0.2,0.3,0.4]}""")), 1e-6f)
    }

    @Test
    fun theLineIsPaintedOverAndTheNewWordsDrawnInItsPlace() {
        val page = Store.Page()
        page.corners = "0,0,1,0,1,1,0,1"
        val box = floatArrayOf(.2f, .4f, .8f, .45f)
        page.ink = PageInk.replaceLine(page, box, "Total 42", Color.rgb(10, 10, 10), 600, 800)
        val marks = PageInk.decode(page.ink)
        assertEquals(listOf("eraseRect", "text"), marks.map { it.effect })
        assertEquals(MarkupFill.EDGE, marks[0].fill)
        assertEquals("Total 42", marks[1].text)
        assertEquals(.5f, marks[1].points[0][0], 1e-5f)
        assertEquals(.425f, marks[1].points[0][1], 1e-5f)
        // a page that was turned a quarter: the marks are kept in the photo's own frame
        val turned = Store.Page()
        turned.corners = "0,0,1,0,1,1,0,1"
        turned.turns = 1
        val inTurned = PageInk.decode(PageInk.replaceLine(turned, box, "x", Color.BLACK, 800, 600))
        assertTrue(kotlin.math.abs(inTurned[1].points[0][0] - .5f) > .01f || kotlin.math.abs(inTurned[1].points[0][1] - .425f) > .01f)
        // drawn: words dark where the line was, nothing drawn beyond the erase box
        val bitmap = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        val plain = PageInk.decode(page.ink).filter { it.effect == "text" }
        val wordsOnly = Store.Page().apply { corners = page.corners; ink = PageInk.encode(plain) }
        PageInk.paint(bitmap, wordsOnly)
        var dark = 0
        for (y in 0 until 800) for (x in 0 until 600) if (Color.red(bitmap.getPixel(x, y)) < 128) {
            dark++
            assertTrue("($x, $y)", y in 300..380 && x in 100..500)
        }
        assertTrue(dark > 50)
    }
}
