package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph
import io.github.artcraftandroid.pdfcraft.ui.viewer.ReadBox
import io.github.artcraftandroid.pdfcraft.ui.viewer.ReadPage
import io.github.artcraftandroid.pdfcraft.ui.viewer.ReadPart
import io.github.artcraftandroid.pdfcraft.ui.viewer.ReaderState
import io.github.artcraftandroid.pdfcraft.ui.viewer.bridgePages
import io.github.artcraftandroid.pdfcraft.ui.viewer.paragraphs
import io.github.artcraftandroid.pdfcraft.ui.viewer.readingRtl
import io.github.artcraftandroid.pdfcraft.ui.viewer.readingText
import io.github.artcraftandroid.pdfcraft.ui.viewer.readerFigureBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderLayoutTest {
    private fun line(text: String, y: Int = 100, x: Int = 40) =
        ReadPart(ReadBox(x.toFloat(), y.toFloat(), x + 170f, y + 15f), text)
    private fun page(vararg parts: ReadPart) = ReadPage(500f, 700f, parts.toList())

    @Test fun cleansSpacingWithinRunsOnly() {
        assertEquals("a b c ١٢ كتاب", readingText(" a\u00a0\u202fb\t c\u2002١٢   كتاب "))
        assertEquals("سطر\nثان", readingText("سطر\nثان"))
    }

    @Test fun bothColumnsFinishBeforeTheFigure() {
        val image = ReadPart(ReadBox(40f, 260f, 460f, 330f))
        val p = page(line("A1 First", 100), line("B1 Third", 100, 280), line("A2 Second", 150),
            line("B2 Fourth", 150, 280), image, line("A3 Later", 400), line("B3 Last", 400, 280))
        assertEquals(listOf("A1 First", "A2 Second", "B1 Third", "B2 Fourth", "", "A3 Later", "B3 Last"),
            p.paragraphs(null, null, true).map { it.text })
    }

    @Test fun rightColumnFirstAndArabicDigitsStayLogical() {
        val p = page(line("الثالث", 100), line("الأول ١٢", 100, 280), line("الرابع", 160), line("الثاني", 160, 280))
        assertEquals(listOf("الأول ١٢", "الثاني", "الثالث", "الرابع"), p.paragraphs(null, null, true).map { it.text })
        assertTrue(readingRtl("١٢ ملف PDF"))
        assertFalse(readingRtl("PDF ١٢"))
    }

    @Test fun onlyRepeatedEdgeFurnitureIsHiddenInFlow() {
        val a = page(line("عنوان", 20), line("عنوان", 200), line("صفحة ١ من ٢", 660))
        val b = page(line("عنوان", 20), line("نص", 200), line("صفحة ٢ من ٢", 660))
        assertEquals(listOf("عنوان"), a.paragraphs(null, b, true).map { it.text })
        assertEquals(3, a.paragraphs(null, b, false).size)
        assertEquals(3, a.paragraphs(null, null, true).size)
    }

    @Test fun joinsAPageTurnExactlyOnceAndNeverSwallowsAHeading() {
        val a = listOf(line("the photo-"))
        val b = listOf(line("graphs."), line("The next part").copy(heading = true))
        assertEquals("the photographs.", bridgePages(0, emptyList(), a, b).single().text)
        assertEquals(b.last(), bridgePages(1, a, b, emptyList()).single())
        val ar = listOf(line("وعندما رأينا"))
        assertEquals("وعندما رأينا سربًا من الطيور.", bridgePages(0, emptyList(), ar, listOf(line("سربًا من الطيور."))).single().text)
        assertEquals(ar, bridgePages(0, emptyList(), ar, listOf(line("العودة").copy(heading = true))))
    }

    @Test fun scanAndSingleParagraphChainsLoseNothing() {
        val pages = listOf(listOf(line("one")), listOf(line("two")), listOf(line("three")), listOf(line("")))
        val output = pages.flatMapIndexed { i, p -> bridgePages(i, pages.getOrNull(i - 1).orEmpty(), p, pages.getOrNull(i + 1).orEmpty()) }
        assertEquals(listOf("one two", "three", ""), output.map { it.text })
    }

    @Test fun overlappingRowsAreNotStitchedAndHyphenationWithinAParagraphIs() {
        val p = page(line("first photo-", 100), line("graph", 122), line("• another", 144), line("• item", 167))
        assertEquals(listOf("first photograph", "• another", "• item"), p.paragraphs(null, null, true).map { it.text })
    }

    @Test fun delayedExtractionCannotPopulateAnotherTabOrANewerRevision() {
        val lake = EditPages()
        val nile = EditPages()
        val pending = lake.paragraphs
        lake.invalidate()
        val p = Paragraph(0, 1, "Lake", floatArrayOf(0f, 0f, 8f, 16f), "", 14f, false, false, null)
        pending[0] = listOf(p)
        assertTrue(lake.paragraphs.isEmpty())
        assertTrue(nile.paragraphs.isEmpty())
        lake.paragraphs[0] = listOf(p)
        nile.paragraphs[0] = listOf(p.copy(text = "النيل"))
        assertEquals("Lake", lake.paragraphs[0]?.single()?.text)
        assertEquals("النيل", nile.paragraphs[0]?.single()?.text)
    }

    @Test fun distinctNumberedHeadingsStayAndFigureMemoryIsBounded() {
        val a = page(line("Chapter 1", 15), line("One.", 105))
        val b = page(line("Chapter 2", 15), line("Two.", 105))
        assertEquals("Chapter 1", a.paragraphs(null, b, true).first().text)
        assertEquals(1_048_576, readerFigureBudget(1))
        for (n in 1..16) assertTrue(n * readerFigureBudget(n) <= 2_097_152)
    }

    @Test fun tabsKeepIndependentPreferencesAndLocations() {
        val lake = ReaderState().apply { flow = true; page = 2; size = 27f }
        val nile = ReaderState()
        assertFalse(nile.flow)
        assertEquals(-1, nile.page)
        nile.reset()
        assertEquals(2, lake.page)
        assertEquals(27f, lake.size, 0f)
    }
}
