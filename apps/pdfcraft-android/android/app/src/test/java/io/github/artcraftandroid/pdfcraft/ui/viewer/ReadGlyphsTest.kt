package io.github.artcraftandroid.pdfcraft.ui.viewer

import io.github.artcraftandroid.pdfcraft.core.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Reading mode's text and the page's glyphs it came from (#1404), and a selection over pages (#1406). */
class ReadGlyphsTest {
    private val box = ReadBox(0f, 0f, 100f, 10f)
    private fun part(text: String, page: Int, first: Int) =
        ReadGlyphs.line(text, text.indices.map { (first + it).toUInt() }, page).let { (t, g) -> ReadPart(box, t, glyphs = g) }
    private fun range(page: Int, start: Int, end: Int) = TextRange(page.toUInt(), start.toUInt(), end.toUInt())

    @Test fun aLineKeepsItsGlyphsWhenItsSpacesAreCleaned() {
        val (text, glyphs) = ReadGlyphs.line(" a\u00a0\u202fb ", listOf(0u, 1u, 2u, 2u, 3u, 4u), 3)
        assertEquals("a b", text)
        assertEquals(GlyphSpot(3u, 1u), glyphs!![0])
        assertEquals(GlyphSpot(3u, 3u), glyphs[2])
        // text whose glyphs are not known is still read
        assertEquals("ab" to null, ReadGlyphs.line("ab", listOf(1u), 0))
    }

    @Test fun aParagraphOverTwoPagesPointsToBoth() {
        val p = part("photo-", 0, 10).joined(part("graphs go", 1, 0))
        assertEquals("photographs go", p.text)
        assertEquals(setOf(0, 1), p.glyphs!!.pages)
        assertEquals(listOf(range(0, 12, 15), range(1, 0, 6)), p.glyphs!!.runs(2, 11))
        assertEquals(listOf(5..10), p.glyphs!!.characters(1, listOf(0u until 6u)))
        // with a space between the lines, which is no glyph's
        assertEquals("go on", part("go", 0, 0).joined(part("on", 0, 2)).text)
        assertEquals(listOf(range(0, 0, 4)), part("go", 0, 0).joined(part("on", 0, 2)).glyphs!!.runs(0, 5))
    }

    @Test fun whatIsSelectedOverParagraphsAndATableIsTheirText() {
        fun cell(r: Int, c: Int, text: String, first: Int) = part(text, 0, first).let { ReadCell(r, c, 1, 1, ReadBox(c * 50f, r * 20f, c * 50f + 50f, r * 20f + 20f), it.text, glyphs = it.glyphs) }
        val table = ReadTable(listOf(cell(0, 0, "No", 20), cell(0, 1, "City", 22), cell(1, 0, "1", 26), cell(1, 1, "Giza", 27)), 10f)
        val blocks = readBlocks(0, listOf(part("First words", 0, 0), ReadPart(box), ReadPart(table.box, table.text, table = table), part("Last", 0, 40)))
        assertEquals(listOf("First words", "No", "City", "1", "Giza", "Last"), blocks.map { it.text })
        val sel = ReadSelection.between(ReadSpot(BlockKey(0, 3), 2), ReadSpot(BlockKey(0, 0), 6))
        val (text, runs) = sel.text(blocks)
        assertEquals("words\nNo\tCity\n1\tGiza\nLa", text)
        // glyphs 31 to 39 stand in between on the page (another column), and are not selected
        assertEquals(listOf(range(0, 6, 11), range(0, 20, 31), range(0, 40, 42)), runs)
        assertNull(sel.of(BlockKey(0, 4), 5))
    }

    @Test fun anArabicTableIsReadFromItsRightColumn() {
        fun cell(r: Int, c: Int, text: String) = ReadCell(r, c, 1, 1, ReadBox(c * 50f, r * 20f, c * 50f + 50f, r * 20f + 20f), text)
        val table = ReadTable(listOf(cell(0, 0, "العدد"), cell(0, 1, "المدينة"), cell(1, 0, "٢"), cell(1, 1, "الجيزة")), 10f)
        assertEquals(listOf("المدينة", "العدد", "الجيزة", "٢"), table.order.map { it.text })
    }

    @Test fun selectedTextGoesOnOverThePages() {
        val count: (UInt) -> UInt = { if (it == 2u) 0u else 100u }
        assertEquals(listOf(range(1, 5, 10)), runsBetween(GlyphSpot(1u, 9u), GlyphSpot(1u, 5u), count))
        // from page 1 to page 3, dragged either way; page 2 is a picture
        val over = listOf(range(1, 90, 100), range(3, 0, 5))
        assertEquals(over, runsBetween(GlyphSpot(1u, 90u), GlyphSpot(3u, 4u), count))
        assertEquals(over, runsBetween(GlyphSpot(3u, 4u), GlyphSpot(1u, 90u), count))
        val sel = Selection(over.map { SelectedRun(it, listOf(floatArrayOf(0f, 0f, 1f, 1f))) }, null, null)
        assertEquals(setOf(1, 3), sel.byPage.keys)
        assertEquals(15, sel.chars)
    }

    @Test fun aHeldHandleScrollsOnlyNearTheEdges() {
        assertEquals(0f, edgeScroll(400f, 100f, 800f, 50f), 0f)
        assertEquals(.5f, edgeScroll(775f, 100f, 800f, 50f), .001f)
        assertEquals(1f, edgeScroll(900f, 100f, 800f, 50f), 0f)
        assertEquals(-1f, edgeScroll(20f, 100f, 800f, 50f), 0f)
    }
}
