package io.github.artcraftandroid.pdfcraft.scanner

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

/** Pro Scan's last step: white paper and darker print (#1041). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProScanFinishTest {
    private fun grey(v: Int) = (0xff shl 24) or (v shl 16) or (v shl 8) or v

    @Test
    fun theCurveWhitensPaperBlackensInkAndNeverBrightensAGrey() {
        val curve = ProScanFinish.curve()
        assertEquals(0, curve[0])
        assertEquals(0, curve[ProScanFinish.BLACK])
        assertEquals(255, curve[ProScanFinish.WHITE])
        assertEquals(255, curve[255])
        for (v in 1..255) assertTrue("curve falls at $v", curve[v] >= curve[v - 1])
        // a photocopy's grey mottling (230-250) becomes paper
        for (v in 230..250) assertEquals(0xffffffff.toInt(), ProScanFinish.pixel(grey(v)))
        // a thin stroke's mid grey reads darker than it was
        for (v in ProScanFinish.BLACK + 1 until ProScanFinish.WHITE) assertTrue(curve[v] < v + 40)
        assertTrue(curve[150] < 150)
    }

    @Test
    fun colouredInkKeepsItsHue() {
        // a blue stamp stays bluer than it is red or green
        val blue = (0xff shl 24) or (60 shl 16) or (80 shl 8) or 200
        val out = ProScanFinish.pixel(blue)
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
            val out = ProScanFinish.pixel(argb)
            val r = (out shr 16) and 255
            val g = (out shr 8) and 255
            val b = out and 255
            // lifted towards white, so the channel spread shrinks a little (pink 55 -> 38), but stays coloured
            assertTrue("%08x became white".format(argb), maxOf(r, g, b) - minOf(r, g, b) >= 30)
        }
        // a slightly tinted grey of the paper still becomes white
        assertEquals(0xffffffff.toInt(), ProScanFinish.pixel((0xff shl 24) or (238 shl 16) or (236 shl 8) or 228))
    }

    @Test
    fun aMutablePageIsFinishedInPlace() {
        val page = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
        page.eraseColor(grey(240))
        page.setPixel(10, 10, grey(60))
        val out = ProScanFinish.apply(page)
        assertSame(page, out)
        assertEquals(0xffffffff.toInt(), out.getPixel(200, 300))
        assertEquals(grey(0), out.getPixel(10, 10))
    }

    /** A page 300 wide whose dark stroke (x 100-139) fades to paper over 6 px each side, like a soft photocopy edge. */
    private fun softStroke(): Bitmap {
        val page = Bitmap.createBitmap(300, 60, Bitmap.Config.ARGB_8888)
        for (x in 0 until 300) {
            val v = when {
                x in 100..139 -> 30
                x in 94..99 -> 30 + (100 - x) * 35
                x in 140..145 -> 30 + (x - 139) * 35
                else -> 240
            }.coerceAtMost(240)
            for (y in 0 until 60) page.setPixel(x, y, grey(v))
        }
        return page
    }

    private fun greyFringe(page: Bitmap): Int =
        (0 until 300).count { x -> (page.getPixel(x, 30) and 255) in 41..214 }

    @Test
    fun sharpeningNarrowsASoftEdge() {
        // #1052: the grey fringe between ink and paper gets narrower; paper and ink stay as they were
        val plain = ProScanFinish.apply(softStroke(), 0)
        val sharp = ProScanFinish.apply(softStroke(), 2)
        assertTrue("fringe ${greyFringe(sharp)} vs ${greyFringe(plain)}", greyFringe(sharp) < greyFringe(plain))
        assertEquals(0xffffffff.toInt(), sharp.getPixel(20, 30))
        assertEquals(0xffffffff.toInt(), sharp.getPixel(280, 30))
        assertEquals(grey(0), sharp.getPixel(120, 30))
        // the stroke does not swell: its ink is no more than 2 px wider each side
        val ink = (0 until 300).count { x -> (sharp.getPixel(x, 30) and 255) < 128 }
        val plainInk = (0 until 300).count { x -> (plain.getPixel(x, 30) and 255) < 128 }
        assertTrue("ink $ink vs $plainInk", ink <= plainInk + 4)
    }

    @Test
    fun theRadiusFollowsThePageSize() {
        assertEquals(1, ProScanFinish.sharpRadius(300, 400))
        assertEquals(2, ProScanFinish.sharpRadius(2000, 3000))
        assertEquals(3, ProScanFinish.sharpRadius(3000, 4500))
    }
}
