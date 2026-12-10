package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Markup's text boxes are kept with the page's marks and grow with the page (#861). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkupTextTest {
    @Test
    fun aTextBoxIsSavedAndARemovedOneIsNot() {
        val json = """[{"color":-14671840,"width":0,"effect":"text","text":"Page 4\nsee note","size":0.026,"points":[0.5,0.25]},
            {"color":-1,"width":0,"effect":"ink","points":[0.1,0.1,0.2,0.2]}]"""
        val strokes = PageInk.decode(json)
        assertEquals(2, strokes.size)
        assertEquals("Page 4\nsee note", strokes[0].text)
        assertEquals(0.026f, strokes[0].size, 1e-6f)
        val gone = PageInk.Stroke(0, 0f).apply { effect = "none" }
        val again = PageInk.decode(PageInk.encode(strokes + gone))
        assertEquals(2, again.size)
        assertEquals(strokes[0].text, again[0].text)
        assertEquals(strokes[0].points[0].toList(), again[0].points[0].toList())
        assertEquals(null, again[1].text)
    }

    @Test
    fun aTextBoxIsLaidOutAtItsCentreAndScalesWithThePage() {
        val s = PageInk.decode("""[{"color":0,"width":0,"effect":"text","text":"Hello","size":0.04,"points":[0.5,0.25]}]""")[0]
        val small = PageInk.textLayout(RectF(0f, 0f, 300f, 400f), Matrix(), s, Paint(Paint.ANTI_ALIAS_FLAG))
        val large = PageInk.textLayout(RectF(0f, 0f, 1500f, 2000f), Matrix(), s, Paint(Paint.ANTI_ALIAS_FLAG))
        assertEquals(150f, small[0], 1e-3f)
        assertEquals(100f, small[1], 1e-3f)
        assertEquals(16f, small[4], 1e-3f)
        assertEquals(80f, large[4], 1e-3f)
        assertTrue(large[2] > small[2] * 4 && large[3] > small[3] * 4)
    }

    @Test
    fun stampsAreTheViewersStandardOnesAndDrawInAFrame() {
        val labels = MarkupStamps.labels()
        assertEquals(17, labels.size)
        assertEquals("Approved", labels[0])
        assertEquals("For Public Release", labels[7])
        assertTrue(MarkupStamps.today(org.robolectric.RuntimeEnvironment.getApplication()).isNotBlank())
        val stamp = PageInk.decode("""[{"color":-3790808,"width":0,"effect":"stamp","text":"Approved","size":0.026,"points":[0.5,0.5]}]""")
        assertEquals("Approved", PageInk.decode(PageInk.encode(stamp))[0].text)
        assertEquals("stamp", PageInk.decode(PageInk.encode(stamp))[0].effect)
        val text = PageInk.decode("""[{"color":-3790808,"width":0,"effect":"text","text":"Approved","size":0.026,"points":[0.5,0.5]}]""")[0]
        val area = RectF(0f, 0f, 1000f, 1400f)
        val framed = PageInk.textLayout(area, Matrix(), stamp[0], Paint(Paint.ANTI_ALIAS_FLAG))
        val plain = PageInk.textLayout(area, Matrix(), text, Paint(Paint.ANTI_ALIAS_FLAG))
        // a stamp keeps room for its frame around the words
        assertTrue(framed[3] > plain[3])
    }

    @Test
    fun aBoxOrStampEditedWithTheOtherToolKeepsItsOwnColour() {
        val red = 0xffd32f2f.toInt()
        val grey = 0xff333333.toInt()
        // a red stamp opened while the Text tool is on stays red (#1009)
        assertEquals(red, PageInk.colourAfterEdit("stamp", red, "text", grey))
        assertEquals(grey, PageInk.colourAfterEdit("text", grey, "stamp", red))
        // with its own tool, the tool's colour is the one picked
        assertEquals(grey, PageInk.colourAfterEdit("stamp", red, "stamp", grey))
    }
}
