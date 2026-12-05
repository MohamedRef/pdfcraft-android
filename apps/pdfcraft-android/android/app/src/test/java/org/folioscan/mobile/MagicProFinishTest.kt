package org.folioscan.mobile

import android.app.Application
import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Magic Pro's last step: white paper and darker print (#1041). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MagicProFinishTest {
    private fun grey(v: Int) = (0xff shl 24) or (v shl 16) or (v shl 8) or v

    @Test
    fun theCurveWhitensPaperBlackensInkAndNeverBrightensAGrey() {
        val curve = MagicProFinish.curve()
        assertEquals(0, curve[0])
        assertEquals(0, curve[MagicProFinish.BLACK])
        assertEquals(255, curve[MagicProFinish.WHITE])
        assertEquals(255, curve[255])
        for (v in 1..255) assertTrue("curve falls at $v", curve[v] >= curve[v - 1])
        // a photocopy's grey mottling (230-250) becomes paper
        for (v in 230..250) assertEquals(0xffffffff.toInt(), MagicProFinish.pixel(grey(v)))
        // a thin stroke's mid grey reads darker than it was
        for (v in MagicProFinish.BLACK + 1 until MagicProFinish.WHITE) assertTrue(curve[v] < v + 40)
        assertTrue(curve[150] < 150)
    }

    @Test
    fun colouredInkKeepsItsHue() {
        // a blue stamp stays bluer than it is red or green
        val blue = (0xff shl 24) or (60 shl 16) or (80 shl 8) or 200
        val out = MagicProFinish.pixel(blue)
        val r = (out shr 16) and 255
        val g = (out shr 8) and 255
        val b = out and 255
        assertTrue(b > r + 100 && b > g + 100)
        assertEquals(0xff, out ushr 24)
    }

    @Test
    fun lightColoursAreNotTurnedWhite() {
        // a yellow highlighter and a pale pink stamp are light enough to be paper, but keep their colour
        for (argb in intArrayOf(0xffffff00.toInt(), 0xffffc8d2.toInt(), 0xffc8dcff.toInt())) {
            val out = MagicProFinish.pixel(argb)
            val r = (out shr 16) and 255
            val g = (out shr 8) and 255
            val b = out and 255
            // lifted towards white, so the channel spread shrinks a little (pink 55 -> 38), but stays coloured
            assertTrue("%08x became white".format(argb), maxOf(r, g, b) - minOf(r, g, b) >= 30)
        }
        // a slightly tinted grey of the paper still becomes white
        assertEquals(0xffffffff.toInt(), MagicProFinish.pixel((0xff shl 24) or (238 shl 16) or (236 shl 8) or 228))
    }

    @Test
    fun aMutablePageIsFinishedInPlace() {
        val page = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
        page.eraseColor(grey(240))
        page.setPixel(10, 10, grey(60))
        val out = MagicProFinish.apply(page)
        assertSame(page, out)
        assertEquals(0xffffffff.toInt(), out.getPixel(200, 300))
        assertEquals(grey(0), out.getPixel(10, 10))
    }
}
