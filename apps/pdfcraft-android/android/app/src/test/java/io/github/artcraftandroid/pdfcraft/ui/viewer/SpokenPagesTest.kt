package io.github.artcraftandroid.pdfcraft.ui.viewer

import io.github.artcraftandroid.pdfcraft.core.ReadingBlock
import io.github.artcraftandroid.pdfcraft.core.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What Read Aloud says at a page's edges: no running header, and a sentence whole over two pages. */
class SpokenPagesTest {
    private fun block(text: String) = ReadingBlock(text, TextRange(0u, 0u, text.length.toUInt()), text.indices.map { it.toUInt() })
    private fun page(vararg text: String) = text.map(::block)

    @Test fun aHeaderAndAPageNumberThatComeBackAreNotSaid() {
        val here = page("The Nile", "Water rose every year.", "12")
        val margins = mapOf(0 to "topthe nile", 2 to "bottom#")
        assertEquals(listOf("Water rose every year."), SpokenPages.body(here, margins, setOf("topthe nile", "bottom#")).map { it.text })
        // on this page only: a title, said
        assertEquals(listOf("The Nile", "Water rose every year."), SpokenPages.body(here, margins, setOf("bottom#")).map { it.text })
    }

    @Test fun aPageNumberOnTheHeadersLineGoesWithIt() {
        fun key(line: String, page: Int) = SpokenPages.numbered(line, page)
        // counts on with the pages, at either end of the line, in any digits
        assertEquals(key("top12 chapter one", 11), key("top13 chapter one", 12))
        assertEquals(key("topthe nile 12", 20), key("topthe nile 14", 22))
        assertEquals(key("bottomnile | 12", 11), key("bottom13 nile", 12))
        assertEquals(key("top١٢ الفصل الأول", 11), key("top13 الفصل الأول", 12))
        // numbered titles, and a number that doesn't follow the pages
        assertNotEquals(key("top1 introduction", 4), key("top2 methods", 5))
        assertNotEquals(key("top12 chapter one", 11), key("top12 chapter one", 12))
        assertNotEquals(key("top12 chapter one", 11), key("bottom13 chapter one", 12))
        assertNull(key("topquestion 3", 2))
        assertNull(key("topthe nile", 2))
        assertNull(key("bottom#", 2))

        val here = page("12 The Nile", "Water rose every year.")
        val numbers = mapOf(0 to key("top12 the nile", 11)!!)
        val margins = mapOf(0 to "top12 the nile")
        assertEquals(listOf("Water rose every year."), SpokenPages.body(here, margins, setOf(key("top13 the nile", 12)!!), numbers).map { it.text })
        assertEquals(2, SpokenPages.body(here, margins, setOf("top13 the nile"), numbers).size)
    }

    @Test fun aPageOfNothingButItsNumberIsPassedOver() {
        assertEquals(emptyList<ReadingBlock>(), SpokenPages.body(page("12"), mapOf(0 to "bottom#"), setOf("bottom#")))
        // a page whose only text comes back elsewhere still has it said
        assertEquals(1, SpokenPages.body(page("Notes"), mapOf(0 to "topnotes"), setOf("topnotes")).size)
    }

    @Test fun onlyTheShortParagraphsAtThePagesEndsAreMeasured() {
        val long = "word ".repeat(40)
        assertEquals(listOf(0, 2, 7), SpokenPages.edges(page("Header", long, "a", "b", "c", long, long, "7")))
        assertEquals(listOf(0), SpokenPages.edges(page("one")))
    }

    @Test fun aSentenceThatGoesOnOverThePageIsSaidWhole() {
        val last = "The old boats went down the river with the"
        val j = SpokenPages.join(last, "grain they had bought. Then it rained.")!!
        assertEquals("$last grain they had bought. ", j.text)
        assertEquals("grain they had bought. ", j.text.substring(j.turn))
        assertEquals("grain they had bought. ".length, j.taken)
    }

    @Test fun aWordDividedByThePageIsOneWord() {
        val j = SpokenPages.join("They sailed all night to the next har-", "bour, and slept")!!
        assertEquals("They sailed all night to the next harbour, and slept", j.text)
        assertEquals("bour, and slept", j.text.substring(j.turn))
    }

    @Test fun arabicAndChineseGoOnTheirOwnWay() {
        val a = SpokenPages.join("وكانت المراكب القديمة تنزل النهر محملة", "بالقمح والشعير؟ ثم جاء المطر.")!!
        assertEquals("بالقمح والشعير؟ ", a.text.substring(a.turn))
        val zh = "古老的船".repeat(10)
        assertEquals(zh + "沿河而下。", SpokenPages.join(zh, "沿河而下。后来下雨了。")!!.text)
    }

    @Test fun aNumberWithAPointDoesNotEndTheSentence() {
        val j = SpokenPages.join("The water of the river rose that year by", "3.5 metres. It fell again.")!!
        assertEquals("3.5 metres. ", j.text.substring(j.turn))
    }

    @Test fun whatIsFinishedIsNotJoined() {
        assertNull(SpokenPages.join("The old boats went down the river again.", "grain was dear"))
        assertNull(SpokenPages.join("They said \"the river is high this year.\"", "and left"))
        assertNull(SpokenPages.join("The old boats went down the river again", "Grain was dear"))
        assertNull(SpokenPages.join("The old boats went down the river with", "• grain"))
        assertNull(SpokenPages.join("Chapter One", "the river"))
        assertNull(SpokenPages.join("", ""))
    }
}
