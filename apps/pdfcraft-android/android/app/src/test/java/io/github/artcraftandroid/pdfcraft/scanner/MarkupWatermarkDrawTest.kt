package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Markup's watermark (#1043) is kept with the page's marks and drawn see-through and turned into the page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkupWatermarkDrawTest {
    private val json = """[{"color":-6710887,"width":0,"effect":"watermark","text":"COPY","size":0.5,"angle":45,"alpha":0.5,"points":[0.5,0.5]}]"""

    @Test
    fun aWatermarkKeepsItsTurnAndOpacity() {
        val s = PageInk.decode(json)[0]
        assertTrue(PageInk.watermark(s) && PageInk.wordsMark(s))
        assertEquals(45f, s.angle, 1e-6f)
        assertEquals(.5f, s.alpha, 1e-6f)
        val again = PageInk.decode(PageInk.encode(listOf(s)))[0]
        assertEquals("watermark", again.effect)
        assertEquals(45f, again.angle, 1e-6f)
        assertEquals(.5f, again.alpha, 1e-6f)
        // a text box never carries them
        val text = PageInk.decode("""[{"color":0,"width":0,"effect":"text","text":"a","size":0.026,"points":[0.5,0.5]}]""")
        assertFalse(PageInk.encode(text).contains("alpha"))
    }

    @Test
    fun itSpansHalfTheDiagonal() {
        val s = PageInk.decode(json)[0]
        val box = PageInk.textLayout(RectF(0f, 0f, 600f, 800f), Matrix(), s, Paint(Paint.ANTI_ALIAS_FLAG))
        // the words' width (the box less its padding) is half of the 1000 px diagonal
        val words = box[2] - 2 * box[4] * .15f
        assertEquals(500f, words, 5f)
    }

    @Test
    fun itIsDrawnSeeThroughAlongTheDiagonalAndHitThere() {
        val page = Store.Page()
        page.corners = "0,0,1,0,1,1,0,1"
        page.ink = json
        val bitmap = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        PageInk.paint(bitmap, page)
        var darkest = 255
        var marked = 0
        var offDiagonal = 0
        for (y in 0 until 800 step 2) for (x in 0 until 600 step 2) {
            val v = Color.red(bitmap.getPixel(x, y))
            if (v < 250) {
                darkest = minOf(darkest, v)
                // bottom-left to top-right through the centre: x - 300 = -(y - 400)
                if (kotlin.math.abs((x - 300) + (y - 400)) < 120) marked++ else offDiagonal++
            }
        }
        // grey 0x99 at half opacity over white: about 204, never the full grey
        assertTrue("darkest $darkest", darkest in 190..215)
        assertTrue(marked > 500)
        assertEquals(0, offDiagonal)
        val s = PageInk.decode(json)[0]
        val area = RectF(0f, 0f, 600f, 800f)
        assertTrue(PageInk.touches(s, area, Matrix(), 400f, 300f, 0f))
        assertFalse(PageInk.touches(s, area, Matrix(), 560f, 480f, 0f))
    }
}
