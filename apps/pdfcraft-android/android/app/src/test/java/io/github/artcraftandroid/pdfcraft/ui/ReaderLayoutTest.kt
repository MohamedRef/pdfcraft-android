package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph
import io.github.artcraftandroid.pdfcraft.ui.viewer.ReadBox
import io.github.artcraftandroid.pdfcraft.ui.viewer.ReadPage
import io.github.artcraftandroid.pdfcraft.ui.viewer.ReadPart
import io.github.artcraftandroid.pdfcraft.ui.viewer.ReadStyle
import io.github.artcraftandroid.pdfcraft.ui.viewer.ReaderState
import io.github.artcraftandroid.pdfcraft.ui.viewer.bodyHeight
import io.github.artcraftandroid.pdfcraft.ui.viewer.bridgePages
import io.github.artcraftandroid.pdfcraft.ui.viewer.emphasized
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

    private fun wide(text: String, y: Int, end: Int = 460, x: Int = 40) =
        ReadPart(ReadBox(x.toFloat(), y.toFloat(), end.toFloat(), y + 13f), text)

    /** The lower table gives the page a gutter; a paragraph above it is one paragraph all the same. */
    @Test fun aTableLowerOnThePageDoesNotCutTheParagraphsAboveIt() {
        val rows = (0..4).flatMap { listOf(wide("Name $it", 300 + it * 30, 110), wide("value $it", 300 + it * 30, 460, 400)) }
        val p = page(wide("Every cell needs energy, made in the", 100), wide("smallest bodies.", 121, 200),
            wide("A new paragraph that fills its first", 160), wide("two lines and more of the page, then", 181),
            wide("ends.", 202, 80), *rows.toTypedArray())
        val texts = p.paragraphs(null, null, false).map { it.text }
        assertEquals("Every cell needs energy, made in the smallest bodies.", texts[0])
        assertEquals("A new paragraph that fills its first two lines and more of the page, then ends.", texts[1])
        assertEquals(12, texts.size)
    }

    @Test fun aRightToLeftParagraphIsNotCutByATableEither() {
        val rows = (0..4).flatMap { listOf(wide("اسم $it", 300 + it * 30, 460, 400), wide("قيمة $it", 300 + it * 30, 110)) }
        val p = page(wide("تقوم مدن كثيرة على ضفاف النيل ولكل مدينة", 100), wide("حكاية مع الماء.", 121, 460, 330), *rows.toTypedArray())
        assertEquals("تقوم مدن كثيرة على ضفاف النيل ولكل مدينة حكاية مع الماء.", p.paragraphs(null, null, false).first().text)
    }

    /** A full-width line right above two columns is not the start of the left one. */
    @Test fun aFullWidthLineAboveColumnsStaysOnItsOwn() {
        val p = page(wide("A line over both columns", 100), wide("left one", 118, 230), wide("right one", 118, 460, 270),
            wide("left two", 136, 230), wide("right two", 136, 460, 270))
        assertEquals(listOf("A line over both columns", "left one left two", "right one right two"),
            p.paragraphs(null, null, true).map { it.text })
    }

    @Test fun emphasisFollowsEachLineAndNotTheTitleAboveIt() {
        val title = wide("Where the energy comes from", 100, 265)
        val text = wide("into a small molecule called ATP, which the cell spends", 121)
        val styles = listOf(ReadStyle(title.box, "AAAAAA+Inter-SemiBold"),
            ReadStyle(ReadBox(40f, 121f, 200f, 134f), "Inter-Regular"), ReadStyle(ReadBox(200f, 121f, 226f, 134f), "Inter-Bold"),
            ReadStyle(ReadBox(226f, 121f, 460f, 134f), "Inter-Regular"))
        assertTrue(title.emphasized(styles).bold)
        assertFalse(text.emphasized(styles).bold)
        assertTrue(text.emphasized(listOf(ReadStyle(text.box, "Times-BoldItalic"))).let { it.bold && it.italic })
        assertFalse(text.emphasized(emptyList()).bold)
    }

    /** #1404: a line that is mostly bold cut the paragraph it stands in. */
    @Test fun aBoldLineInsideAParagraphDoesNotCutIt() {
        val p = page(
            wide("The river rises in the south and", 100), wide("must never be crossed at night", 118, 455).copy(bold = true), wide("when the water is high.", 136, 300),
            wide("Next part", 154, 110).copy(bold = true), wide("It starts on its own line here.", 172),
        )
        val out = p.paragraphs(null, null, true)
        assertEquals(listOf("The river rises in the south and must never be crossed at night when the water is high.", "Next part", "It starts on its own line here."), out.map { it.text })
        val spans = out[0].emphasis
        assertEquals("must never be crossed at night", out[0].text.substring(spans.single().start, spans.single().end))
        assertTrue(spans.single().bold && !out[0].bold && out[1].bold)
    }

    /** #1404: a header that holds the page's number on its line stayed in the text. */
    @Test fun aHeaderWithThePageNumberIsHiddenInFlow() {
        fun book(n: Int, header: String) = page(line(header, 20), line("Text of page $n.", 200))
        val pages = (10..14).associateWith { book(it, if (it % 2 == 0) "${it + 1} The River" else "Chapter One ${it + 1}") }
        // the pages beside have another header, those two away the same
        val out = pages.getValue(12).paragraphs(pages[11], pages[13], true, 12, mapOf(10 to pages.getValue(10), 14 to pages.getValue(14)))
        assertEquals(listOf("Text of page 12."), out.map { it.text })
        // "Question 3" is no page number
        val q = page(line("Question 3", 20), line("Why?", 200))
        assertEquals(2, q.paragraphs(page(line("Question 2", 20), line("When?", 200)), null, true, 2).size)
    }

    @Test fun manySmallLabelsDoNotTurnOrdinaryTextIntoHeadings() {
        fun line(text: String, height: Float) = ReadPart(ReadBox(0f, 0f, 100f, height), text)
        val labels = List(20) { line("Label", 7f) }
        val body = List(8) { line("An ordinary line of the page's text, much longer than a label", 12f) }
        assertEquals(12f, bodyHeight(labels + body + line("Title", 34f)), 0f)
        assertEquals(12f, bodyHeight(emptyList()), 0f)
    }

    @Test fun aTypographicHyphenDividesAWordToo() {
        val p = page(wide("every soft gra\u2010", 100), wide("dient is a promise", 118))
        assertEquals("every soft gradient is a promise", p.paragraphs(null, null, false).single().text)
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
