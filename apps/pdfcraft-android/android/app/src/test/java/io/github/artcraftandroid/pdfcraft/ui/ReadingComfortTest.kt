package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.droppedPdf
import io.github.artcraftandroid.pdfcraft.ui.viewer.AUTO_SCROLL_LEVELS
import io.github.artcraftandroid.pdfcraft.ui.viewer.AutoScroll
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageMode
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageSize
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageTrims
import io.github.artcraftandroid.pdfcraft.ui.viewer.SideTrim
import io.github.artcraftandroid.pdfcraft.ui.viewer.Spread
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewLayout
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerState
import io.github.artcraftandroid.pdfcraft.ui.viewer.autoScrollSpeed
import io.github.artcraftandroid.pdfcraft.ui.viewer.blankSides
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Margins left out (#1388), auto-scroll (#1390), the volume keys' step (#1391) and dropped files (#1392). */
class ReadingComfortTest {
    private val letter = PageSize(600f, 800f)

    private fun state(pages: List<PageSize> = List(9) { letter }) = ViewerState(pages).apply {
        gap = 10f
        setPadding(100f, 50f)
        setViewport(1000f, 1400f)
    }

    /** A page of [paper] with a dark block between columns [from] and [to]. */
    private fun picture(paper: Int, from: Int, to: Int, ink: Int = 0): ByteArray {
        val out = ByteArray(100 * 100 * 4) { if (it % 4 == 3) -1 else paper.toByte() }
        for (y in 30..60) for (x in from..to) for (k in 0..2) out[(y * 100 + x) * 4 + k] = ink.toByte()
        return out
    }

    @Test
    fun theBlankStripsAreFoundOnWhiteAndOnDarkPaper() {
        assertEquals(SideTrim(0.2f, 0.1f), blankSides(picture(255, 20, 89), 100, 100))
        assertEquals(SideTrim(0.2f, 0.1f), blankSides(picture(20, 20, 89, ink = 230), 100, 100))
        assertNull(blankSides(picture(255, 1, 0), 100, 100))
    }

    @Test
    fun theTextFillsTheWidthAndNothingFoundIsCut() {
        val usual = SideTrim(0.2f, 0.1f)
        // page 4 has something near its left edge, page 5 a short text
        val trims = PageTrims.of(List(9) { letter }, mapOf(0 to usual, 2 to usual, 4 to SideTrim(0.05f, 0.1f), 1 to SideTrim(0.1f, 0.2f), 3 to SideTrim(0.1f, 0.2f), 5 to SideTrim(0.1f, 0.7f)))!!
        val v = state()
        val before = v.pixelsPerPoint(0)
        v.showTrims(trims)
        assertEquals(before / 0.7f, v.pixelsPerPoint(0), 0.01f)
        for (p in 0 until 9) {
            val t = trims.of(p)
            assertTrue("$p", v.pageToScreen(p, t.left * 600f, 0f).x >= -0.5f)
            assertTrue("$p", v.pageToScreen(p, (1f - t.right) * 600f, 0f).x <= 1000.5f)
        }
        // odd pages mirror even ones; a short text keeps its place and its size
        assertEquals(SideTrim(0.1f, 0.2f), trims.of(7))
        assertEquals(v.pageToScreen(3, 60f, 0f).x, v.pageToScreen(5, 60f, 0f).x, 0.01f)
        assertEquals(v.pixelsPerPoint(3), v.pixelsPerPoint(5), 0.001f)
    }

    @Test
    fun theReaderStaysOnTheirLineAndGetsWholePagesBack() {
        val v = state()
        v.goToPage(5, 300f)
        val spot = v.spot()
        v.showTrims(PageTrims.of(v.pages, mapOf(0 to SideTrim(0.15f, 0.15f))))
        assertEquals(spot.page, v.spot().page)
        assertEquals(spot.yPoints, v.spot().yPoints, 1f)
        v.showTrims(null)
        assertEquals(spot.yPoints, v.spot().yPoints, 1f)
        assertEquals(0f, v.pageRectOnScreen(5).left, 1f)
    }

    @Test
    fun twoPagesSideBySideStayWhole() {
        val v = state()
        v.showSpread(Spread.TwoUp)
        val whole = v.layout.rects
        v.showTrims(PageTrims.of(v.pages, mapOf(0 to SideTrim(0.15f, 0.15f))))
        assertEquals(whole, v.layout.rects)
    }

    @Test
    fun theChoiceIsRememberedWithTheLayout() {
        val l = ViewLayout(PageMode.Continuous, Spread.Single, fitEach = true, rightToLeft = true, trim = true)
        assertEquals(l, ViewLayout.decode(l.encode()))
        assertFalse(ViewLayout.decode("Continuous:Single")!!.trim)
    }

    @Test
    fun aKeySkipsNoLineOfAPageTallerThanTheScreen() {
        val v = state()
        v.zoomTo(2f, androidx.compose.ui.geometry.Offset(500f, 100f))
        val y = v.scrollY
        v.turnScreen(1)
        assertEquals(y + 1250f * 0.9f, v.scrollY, 1f)
        v.turnScreen(-1)
        assertEquals(y, v.scrollY, 1f)
        val fits = ViewerState(List(9) { PageSize(600f, 600f) }).apply { setViewport(1000f, 1400f) }
        fits.turnScreen(1)
        assertEquals(fits.layout.rects[1].top, fits.scrollY, 1f)
    }

    @Test
    fun aTouchPausesAutoScrollAndItsTapDoesNothingElse() {
        val a = AutoScroll(99)
        assertEquals(AUTO_SCROLL_LEVELS, a.level)
        a.touched()
        assertFalse(a.running)
        assertTrue(a.takeTap())
        assertFalse(a.takeTap())
        a.resume()
        assertTrue(a.running)
        for (l in 2..AUTO_SCROLL_LEVELS) assertTrue(autoScrollSpeed(l) > autoScrollSpeed(l - 1))
    }

    @Test
    fun onlyPdfsAreOpenedFromADrop() {
        assertTrue(droppedPdf("application/pdf"))
        assertTrue(droppedPdf(null))
        assertFalse(droppedPdf("image/png"))
    }
}
