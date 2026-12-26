package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The signature pad's ink, and a signature cut out of a picture (#1275). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SignatureInkTest {
    private val ink = SignatureInk(width = 9f, color = 0xFF102030.toInt())

    private fun alphaAt(b: android.graphics.Bitmap, x: Int, y: Int) = b.getPixel(x, y) ushr 24

    @Test fun aTapLeavesADot() {
        val b = checkNotNull(ink.render(listOf(listOf(Offset(50f, 60f)))))
        assertTrue("a dot at least as wide as the line", (0 until b.width).count { alphaAt(b, it, b.height / 2) > 200 } >= 9)
        assertNull(ink.render(emptyList()))
    }

    @Test fun theSavedLineIsAsWideAsTheDrawnOne() {
        val b = checkNotNull(ink.render(listOf(listOf(Offset(0f, 0f), Offset(60f, 0f), Offset(120f, 0f)))))
        // its edges fall half way across a pixel
        assertEquals(9.0, (0 until b.height).sumOf { alphaAt(b, b.width / 2, it) } / 255.0, 0.3)
    }

    /** Four points of a sharp turn: the curve passes inside the corner instead of through it. */
    @Test fun strokesAreCurved() {
        val b = checkNotNull(ink.render(listOf(listOf(Offset(0f, 0f), Offset(100f, 0f), Offset(100f, 100f)))))
        val pad = 13
        assertTrue("the corner is cut", alphaAt(b, 100 + pad, pad) < 128)
        assertTrue("it ends where the finger did", alphaAt(b, 100 + pad, 98 + pad) > 200)
    }

    private val w = 480
    private val h = 320

    /** A page lit from the left ([bright] to [dark]) with a line of ink from (120, 150) to (360, 155). */
    private fun photo(bright: Int, dark: Int, inkShare: Float = 0.25f) = IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        val paper = bright + (dark - bright) * x / w
        val v = if (x in 120..360 && y in 150..155) (paper * inkShare).toInt() else paper
        (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    }

    @Test fun aShadowOverThePaperLeavesNoGrey() {
        val cut = checkNotNull(cutOutSignature(photo(bright = 240, dark = 120), w, h))
        assertTrue("cropped to the ink: ${cut.width} x ${cut.height}", cut.width in 241..262 && cut.height in 6..20)
        val opaque = cut.pixels.count { (it ushr 24) > 200 }
        assertTrue("the whole line is kept: $opaque", opaque >= 241 * 6 * 0.95)
        val haze = cut.pixels.count { (it ushr 24) in 1..200 }
        assertTrue("nothing half grey: $haze", haze < 20)
    }

    @Test fun aSeeThroughPictureKeepsItsInk() {
        // dark ink on nothing: read without its transparency it was one black box
        val px = IntArray(w * h) { i -> if (i % w in 200..260 && i / w in 100..110) 0xFF000080.toInt() else 0 }
        val cut = checkNotNull(cutOutSignature(px, w, h))
        assertEquals(61 * 11, cut.pixels.count { it == 0xFF000080.toInt() })
        assertTrue("the rest stays clear", cut.pixels.all { it == 0 || it == 0xFF000080.toInt() })
    }

    @Test fun blankPaperHoldsNoSignature() {
        assertNull(cutOutSignature(photo(240, 150, inkShare = 1f), w, h))
        assertNotNull(cutOutSignature(photo(255, 255), w, h))
    }
}
