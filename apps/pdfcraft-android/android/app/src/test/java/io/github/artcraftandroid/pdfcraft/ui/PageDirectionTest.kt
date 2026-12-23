package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.ui.viewer.DocLayout
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageMode
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageSize
import io.github.artcraftandroid.pdfcraft.ui.viewer.Spread
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewLayout
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerState
import io.github.artcraftandroid.pdfcraft.ui.viewer.directionSamplePages
import io.github.artcraftandroid.pdfcraft.ui.viewer.mostlyRightToLeft
import io.github.artcraftandroid.pdfcraft.ui.viewer.rightToLeftLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pages that follow each other right to left, as in an Arabic book (#1219). */
class PageDirectionTest {
    private val letter = PageSize(612f, 792f)

    private fun layout(mode: PageMode, spread: Spread, rtl: Boolean, pages: Int = 5) =
        DocLayout(List(pages) { letter }, mode, 2000f, 1200f, gap = 20f, margin = 10f, padTop = 0f, padBottom = 0f, spread = spread, rightToLeft = rtl)

    @Test
    fun theFirstPageOfAPairIsOnTheRight() {
        for (mode in PageMode.entries) {
            val l = layout(mode, Spread.TwoUp, rtl = true)
            assertTrue("$mode", l.rects[1].right < l.rects[0].left)
            assertEquals("$mode", 20f, l.rects[0].left - l.rects[1].right, 0.1f)
        }
    }

    @Test
    fun theNextSpreadIsToTheLeft() {
        val single = layout(PageMode.SinglePage, Spread.Single, rtl = true)
        assertEquals(4, single.slotOf(0))
        assertEquals(0, single.slotOf(4))
        val row = layout(PageMode.Horizontal, Spread.Single, rtl = true)
        for (i in 0 until 4) assertTrue(row.rects[i + 1].right < row.rects[i].left)
    }

    @Test
    fun aSinglePageColumnIsTheSameBothWays() {
        assertEquals(layout(PageMode.Continuous, Spread.Single, rtl = false).rects, layout(PageMode.Continuous, Spread.Single, rtl = true).rects)
    }

    @Test
    fun everyPageIsFoundWhereItIsShown() {
        for (mode in PageMode.entries) for (spread in Spread.entries) for (rtl in listOf(false, true)) {
            val l = layout(mode, spread, rtl)
            l.rects.forEachIndexed { i, r ->
                val (x, y) = (r.left + r.right) / 2f to (r.top + r.bottom) / 2f
                val at = "$mode $spread rtl=$rtl page $i"
                assertEquals(at, i, l.pageAt(x, y))
                assertEquals(at, i, l.nearestPage(x, y))
                assertTrue(at, i in l.visible(r.left + 1f, r.top + 1f, r.right - 1f, r.bottom - 1f))
            }
        }
    }

    @Test
    fun changingTheDirectionStaysOnThePageAndTurningGoesOn() {
        for (mode in listOf(PageMode.SinglePage, PageMode.Horizontal)) {
            val v = ViewerState(List(9) { letter })
            v.switchMode(mode)
            v.setViewport(1080f, 1600f)
            v.goToPage(4)
            assertEquals(4, v.currentPage)
            v.chooseDirection(choice = true)
            assertEquals("$mode", 4, v.currentPage)
            val x = v.scrollX
            v.turnPage(1)
            assertEquals("$mode", 5, v.currentPage)
            assertTrue("$mode", v.scrollX < x)
        }
    }

    @Test
    fun aRememberedDirectionOpensOnTheFirstPage() {
        for (mode in PageMode.entries) {
            val v = ViewerState(List(9) { letter })
            v.switchMode(mode)
            v.chooseDirection(choice = true)
            v.setViewport(1080f, 1600f)
            assertEquals("$mode", 0, v.currentPage)
        }
    }

    @Test
    fun theReadersChoiceWinsOverTheFile() {
        val v = ViewerState(List(3) { letter })
        v.chooseDirection(file = true)
        assertTrue(v.rightToLeft)
        v.chooseDirection(choice = false)
        assertFalse(v.rightToLeft)
        assertTrue(v.fileRightToLeft)
    }

    @Test
    fun theDirectionIsRemembered() {
        for (rtl in listOf(null, true, false)) for (fit in listOf(null, true, false)) {
            val l = ViewLayout(PageMode.SinglePage, Spread.TwoUp, fitEach = fit, rightToLeft = rtl)
            assertEquals(l, ViewLayout.decode(l.encode()))
        }
        assertNull(ViewLayout.decode("SinglePage:TwoUp")!!.rightToLeft)
        assertNull(ViewLayout.decode("SinglePage:TwoUp:Sideways"))
    }

    @Test
    fun arabicTextTellsTheDirection() {
        val arabic = "هذا كتاب عربي يقرأ من اليمين إلى اليسار وفيه بعض الكلمات الإنجليزية مثل PDF و Android "
        assertTrue(mostlyRightToLeft(arabic.repeat(2)))
        assertFalse(mostlyRightToLeft("كتاب"))
        assertFalse(mostlyRightToLeft("An English page that quotes one word, كتاب, and then goes on for a good while in English."))
        assertFalse(mostlyRightToLeft("1234567890 ".repeat(20)))
        assertTrue(rightToLeftLanguage("ar-EG"))
        assertFalse(rightToLeftLanguage("en"))
        assertFalse(rightToLeftLanguage(null))
        assertEquals(listOf(25, 50, 75), directionSamplePages(100))
        assertEquals(listOf(0), directionSamplePages(1))
        assertEquals(emptyList<Int>(), directionSamplePages(0))
    }
}
