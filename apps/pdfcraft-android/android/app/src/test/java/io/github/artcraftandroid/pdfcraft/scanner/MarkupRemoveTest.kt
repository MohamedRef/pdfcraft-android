package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.graphics.Matrix
import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Remove marks takes away the marks a drag comes near, and Undo puts them back where they were (#864). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkupRemoveTest {
    private val area = RectF(0f, 0f, 1000f, 1000f)

    @Test
    fun eachKindOfMarkIsHitNearItAndMissedAwayFromIt() {
        val marks = PageInk.decode(
            """[{"color":-16777216,"width":0,"effect":"pen","style":"ballpoint","widthPt":2,"points":[0.1,0.1,0.3,0.1]},
            {"color":-16777216,"width":0,"effect":"text","text":"Hello","size":0.04,"points":[0.5,0.5]},
            {"color":-16777216,"width":0,"effect":"shape","style":"rectangle","widthPt":2,"points":[0.6,0.6,0.8,0.8]},
            {"color":-1,"width":0,"effect":"eraseRect","fill":"paper","points":[0.1,0.7,0.3,0.7,0.3,0.9,0.1,0.9]},
            {"color":-1,"width":0.02,"effect":"whiteout","fill":"paper","points":[0.7,0.2,0.9,0.2]}]""",
        )
        val m = Matrix()
        assertEquals(5, marks.size)
        // the pen line along y = 100 from x = 100 to 300
        assertTrue(PageInk.touches(marks[0], area, m, 200f, 108f, 10f))
        assertFalse(PageInk.touches(marks[0], area, m, 200f, 140f, 10f))
        // the text box around (500, 500)
        assertTrue(PageInk.touches(marks[1], area, m, 500f, 500f, 0f))
        assertFalse(PageInk.touches(marks[1], area, m, 500f, 700f, 10f))
        // the rectangle's outline, not its empty middle
        assertTrue(PageInk.touches(marks[2], area, m, 600f, 700f, 5f))
        assertFalse(PageInk.touches(marks[2], area, m, 700f, 700f, 5f))
        // an erased rectangle anywhere inside it
        assertTrue(PageInk.touches(marks[3], area, m, 200f, 800f, 0f))
        assertFalse(PageInk.touches(marks[3], area, m, 400f, 800f, 10f))
        // a whiteout stroke with its width
        assertTrue(PageInk.touches(marks[4], area, m, 800f, 209f, 0f))
        assertFalse(PageInk.touches(marks[4], area, m, 800f, 260f, 10f))
        // nothing left by an earlier removal is hit
        assertFalse(PageInk.touches(PageInk.Stroke(0, 0f).apply { effect = "none"; points.add(floatArrayOf(.5f, .5f)) }, area, m, 500f, 500f, 50f))
    }

    @Test
    fun undoPutsRemovedMarksBackInTheirPlaces() {
        val a = PageInk.Stroke(0, .01f)
        val b = PageInk.Stroke(0, .01f)
        val c = PageInk.Stroke(0, .01f)
        val d = PageInk.Stroke(0, .01f)
        val strokes = mutableListOf(a, b, c, d)
        // a drag takes c, then a, as removeNear does
        val removed = mutableListOf<PageInk.Stroke>()
        val at = mutableListOf<Int>()
        for (s in listOf(c, a)) { at += strokes.indexOf(s); strokes.remove(s); removed += s }
        assertEquals(listOf(b, d), strokes)
        val gone = PageInk.Stroke(0, 0f).apply { effect = "none"; this.removed = removed; removedAt = at.toIntArray() }
        PageInk.putBack(strokes, gone)
        assertEquals(listOf(a, b, c, d), strokes)
        // and the tombstone is never saved
        assertEquals("[]", PageInk.encode(listOf(gone)))
    }
}
