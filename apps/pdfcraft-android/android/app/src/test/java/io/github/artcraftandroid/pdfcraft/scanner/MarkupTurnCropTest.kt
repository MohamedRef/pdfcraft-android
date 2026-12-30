package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Marks keep their place, size and direction on the print when the page is turned or cropped (#1333). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkupTurnCropTest {
    private fun drawn(ink: String, turns: Int, corners: String, w: Int, h: Int): Bitmap {
        val page = Store.Page()
        page.corners = corners
        page.turns = turns
        page.ink = ink
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        PageInk.paint(bitmap, page)
        return bitmap
    }

    /** Left, top, right, bottom of what is drawn. */
    private fun extent(b: Bitmap): IntArray {
        val e = intArrayOf(b.width, b.height, -1, -1)
        for (y in 0 until b.height) for (x in 0 until b.width) if (Color.red(b.getPixel(x, y)) < 128) {
            e[0] = minOf(e[0], x); e[1] = minOf(e[1], y); e[2] = maxOf(e[2], x); e[3] = maxOf(e[3], y)
        }
        assertTrue("nothing drawn", e[2] >= 0)
        return e
    }

    private fun turned(b: Bitmap, turns: Int): Bitmap =
        Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { setRotate(90f * turns) }, false)

    private fun sameAfterTurns(ink: String) {
        val upright = drawn(ink, 0, Store.FULL, 600, 800)
        for (turns in 1..3) {
            val expected = extent(turned(upright, turns))
            val page = if (turns % 2 == 0) drawn(ink, turns, Store.FULL, 600, 800) else drawn(ink, turns, Store.FULL, 800, 600)
            val found = extent(page)
            for (i in 0..3) assertEquals("side $i after $turns turns", expected[i].toFloat(), found[i].toFloat(), 3f)
        }
    }

    @Test
    fun wordsTurnWithThePage() =
        sameAfterTurns("""[{"color":-16777216,"width":0,"effect":"text","text":"WORDS HERE","size":0.04,"quarter":0,"points":[0.3,0.2]}]""")

    @Test
    fun aRightTriangleKeepsItsCornerAsThePageTurns() {
        val ink = """[{"color":-16777216,"width":0,"effect":"shape","style":"right_triangle","widthPt":3,"varies":false,"scales":[],"quarter":0,"points":[0.2,0.2,0.7,0.4]}]"""
        sameAfterTurns(ink)
        val upright = drawn(ink, 0, Store.FULL, 600, 800)
        for (turns in 1..3) {
            val expected = turned(upright, turns)
            val found = drawn(ink, turns, Store.FULL, expected.width, expected.height)
            var differ = 0
            for (y in 0 until found.height) for (x in 0 until found.width)
                if ((Color.red(found.getPixel(x, y)) < 128) != (Color.red(expected.getPixel(x, y)) < 128)) differ++
            assertTrue("$differ pixels differ after $turns turns", differ < 1500)
        }
    }

    @Test
    fun olderMarksAreDrawnAsBefore() {
        val ink = """[{"color":-16777216,"width":0,"effect":"text","text":"WORDS HERE","size":0.04,"points":[0.5,0.5]}]"""
        assertEquals(-1, PageInk.decode(ink)[0].quarter)
        val e = extent(drawn(ink, 1, Store.FULL, 800, 600))
        assertTrue(e[2] - e[0] > e[3] - e[1])
        assertTrue(!PageInk.encode(PageInk.decode(ink)).contains("quarter"))
    }

    @Test
    fun aBrushCoversTheSamePrintAfterATighterCrop() {
        val full = Images.corners(Store.FULL)
        val tight = "0.2,0.3,0.8,0.3,0.8,0.7,0.2,0.7"
        val ink = """[{"color":-16777216,"width":0.05,"effect":"ink","points":[0.4,0.5,0.6,0.5]}]"""
        val before = extent(drawn(ink, 0, Store.FULL, 1000, 1000))
        // the same photo pixels: 600 x 400 of the 1000 x 1000
        val cropped = extent(drawn(PageInk.resized(ink, full, Images.corners(tight), 1000f, 1000f), 0, tight, 600, 400))
        assertEquals((before[3] - before[1]).toFloat(), (cropped[3] - cropped[1]).toFloat(), 2f)
        assertEquals(before[1] - 300f, cropped[1].toFloat(), 2f)
        assertEquals("[]", PageInk.resized("[]", full, Images.corners(tight), 1000f, 1000f))
    }

    @Test
    fun aSignatureNearAnEdgeMovesInWhole() {
        assertEquals(.14f, PageInk.inside(.01f, -.14f, .14f), 1e-6f)
        assertEquals(.86f, PageInk.inside(.99f, -.14f, .14f), 1e-6f)
        assertEquals(.5f, PageInk.inside(.5f, -.14f, .14f), 1e-6f)
        assertEquals(.5f, PageInk.inside(.1f, -.6f, .6f), 1e-6f)
    }
}
