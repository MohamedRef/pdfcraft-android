package io.github.artcraftandroid.pdfcraft.scanner

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.sin

/** Marks stay on their print when a curved page is flattened, or no longer is (#1368). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkPlaceTest {
    private val corners = "0.1,0.12,0.88,0.08,0.93,0.9,0.07,0.86"
    private val tighter = "0.15,0.2,0.8,0.18,0.85,0.8,0.12,0.78"

    /** A page whose lines sag by up to [depth] of its height, more to the right. */
    private fun curve(depth: Float) = ClassicRectifier.CurveGrid(9, 13, FloatArray(9 * 13 * 2).also { xy ->
        for (r in 0..12) for (c in 0..8) {
            val u = c / 8f
            val v = r / 12f
            xy[2 * (r * 9 + c)] = u + .02f * sin(PI.toFloat() * v)
            xy[2 * (r * 9 + c) + 1] = v + depth * sin(PI.toFloat() * u) * (.5f + u / 2)
        }
    })

    private fun page(corners: String, flat: Boolean) = Store.Page().apply {
        this.corners = corners
        file = "a.jpg"
        lookOptions = ProScanOptions.set(ProScanOptions.DEFAULT, ProScanOptions.FLATTEN, flat)
    }

    /** The middle of the dark dot on [b]. */
    private fun dot(b: Bitmap): FloatArray {
        var x = 0f; var y = 0f; var n = 0
        for (j in 0 until b.height) for (i in 0 until b.width) if (Color.red(b.getPixel(i, j)) < 100) { x += i; y += j; n++ }
        assertTrue("no dot", n > 5)
        return floatArrayOf((x / n + .5f) / b.width, (y / n + .5f) / b.height)
    }

    /** Where [ink]'s one point is drawn on a page cut out at [corners]. */
    private fun shown(stroke: PageInk.Stroke, corners: String) = stroke.points[0].clone().also {
        MarkPlace.Sheet(Images.corners(corners), 800, 1000, null).toPage.mapPoints(it)
    }

    /** A dot printed on the photo, a mark put on it on one page, and the photo cut out the other way. */
    private fun staysOnTheDot(from: Pair<String, Boolean>, to: Pair<String, Boolean>) {
        val grids = mapOf(corners to curve(.05f), tighter to curve(.03f))
        for ((dx, dy) in listOf(250 to 300, 400 to 520, 560 to 700)) {
            val photo = Bitmap.createBitmap(800, 1000, Bitmap.Config.ARGB_8888)
            photo.eraseColor(Color.WHITE)
            for (y in dy - 6..dy + 6) for (x in dx - 6..dx + 6) photo.setPixel(x, y, Color.BLACK)
            fun cut(at: Pair<String, Boolean>) =
                dot(ClassicRectifier.render(photo, Images.corners(at.first), 0, null, if (at.second) grids[at.first] else null, true))
            val s = PageInk.Stroke(Color.RED, .01f)
            s.points.add(cut(from).also { MarkPlace.Sheet(Images.corners(from.first), 800, 1000, null).fromPage.mapPoints(it) })
            s.placed = MarkPlace.key(page(from.first, from.second))
            val target = page(to.first, to.second)
            MarkPlace.settle(target, MarkPlace.key(target), listOf(s), 800, 1000) { grids[it] }
            assertArrayEquals("$from to $to, dot $dx $dy", cut(to), shown(s, to.first), .004f)
            assertEquals(MarkPlace.key(target), s.placed)
        }
    }

    @Test fun flatteningKeepsAMarkOnItsPrint() = staysOnTheDot(corners to false, corners to true)

    @Test fun flattenOffKeepsAMarkOnItsPrint() = staysOnTheDot(corners to true, corners to false)

    @Test fun croppingAFlattenedPageAgainKeepsAMarkOnItsPrint() = staysOnTheDot(corners to true, tighter to true)

    @Test fun croppingAndFlattenOffTogetherKeepAMarkOnItsPrint() = staysOnTheDot(corners to true, tighter to false)

    @Test fun theCurveWorksBothWaysAlsoPastThePage() {
        val g = curve(.06f)
        for (u in listOf(-.1f, 0f, .01f, .33f, .5f, .97f, 1f, 1.1f)) for (v in listOf(-.1f, 0f, .4f, .99f, 1.1f)) {
            val there = MarkPlace.at(g, u, v)
            assertArrayEquals("$u $v", floatArrayOf(u, v), MarkPlace.inverse(g, there[0], there[1]), 1e-3f)
        }
    }

    @Test fun aPageThatNeverCurvedMovesNothing() {
        val s = PageInk.Stroke(Color.RED, .01f).apply { points.add(floatArrayOf(.4f, .6f)); placed = MarkPlace.PHOTO }
        val target = page(corners, true)
        MarkPlace.settle(target, MarkPlace.key(target), listOf(s), 800, 1000) { null }
        assertArrayEquals(floatArrayOf(.4f, .6f), s.points[0], 0f)
    }

    private val old = """[{"color":-65536,"width":0.01,"effect":"ink","points":[0.5,0.5]},{"color":-65536,"width":0.01,"effect":"ink","points":[0.6,0.5]}]"""

    @Test fun thePlaceIsSavedOnceForMarksThatShareIt() {
        val tagged = MarkPlace.tagged(old, page(corners, true))!!
        assertEquals(1, Regex("\"placed\"").findAll(tagged).count())
        val strokes = PageInk.decode(tagged)
        assertEquals(listOf("flat|$corners", "flat|$corners"), strokes.map { it.placed })
        assertSame(tagged, MarkPlace.tagged(tagged, page(corners, false)))
        strokes[1].placed = null
        assertEquals(listOf("flat|$corners", null), PageInk.decode(PageInk.encode(strokes)).map { it.placed })
        assertEquals("[]", MarkPlace.tagged("[]", page(corners, true)))
    }

    @Test fun flattenForAllPagesRemembersWhereTheirOlderMarksWere() {
        Store(RuntimeEnvironment.getApplication()).use { store ->
            val doc = store.append(0, "All", listOf("m1.jpg", "m2.jpg"))
            store.edit(store.pages(doc)[1].apply { ink = old })
            val first = store.pages(doc)[0]
            first.lookOptions = ProScanOptions.set(first.lookOptions, ProScanOptions.FLATTEN, false)
            store.edit(first, true)
            val second = store.pages(doc)[1]
            assertEquals(MarkPlace.PHOTO, MarkPlace.key(second))
            assertEquals("flat|${second.corners}", PageInk.decode(second.ink)[0].placed)
        }
    }
}
