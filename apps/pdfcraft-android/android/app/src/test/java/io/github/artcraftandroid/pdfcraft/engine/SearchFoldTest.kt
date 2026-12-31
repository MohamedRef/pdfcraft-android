package io.github.artcraftandroid.pdfcraft.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text as the app's searches compare it (#1228). */
class SearchFoldTest {
    private fun found(text: String, query: String): String? = SearchFold.of(text).find(SearchFold.query(query))?.let { text.substring(it.start, it.end) }

    @Test
    fun ignoresCaseAccentsAndLineBreaks() {
        assertEquals("cafe creme", SearchFold.query(" Café\n  Crème "))
        assertEquals("Crème", found("Café Crème", "creme"))
        assertEquals("Krebs\n cycle", found("the Krebs\n cycle", "krebs cycle"))
        assertNull(found("Café", "tea"))
    }

    @Test
    fun readsArabicHoweverItIsWritten() {
        for ((text, query) in listOf(
            "كِتَابًا" to "كتابا", "كتـــاب" to "كتاب", "كتاب" to "كِتـاب", "أحمد" to "احمد", "الإسلام" to "الاسلام", "آدم" to "ٱدم",
            "مستشفى المدينة" to "مستشفي المدينه", "مسؤول شئون" to "مسوول شيون", "\uFEB3\uFEFC\uFEE1" to "سلام", "سلام" to "\uFEB3\uFEFC\uFEE1",
            "\uFDF2" to "الله", "٢٠٢٦" to "2026", "2026" to "٢٠٢٦", "۲۰۲۶" to "2026", "کتاب" to "كتاب", "می\u200Cخواهم" to "ميخواهم",
        )) assertEquals("$query in $text", text, found(text, query))
        assertEquals("صلى الله عليه وسلم", 4, SearchFold.query("\uFDFA").split(' ').size)
        assertNull(found("كتاب", "كتيب"))
    }

    @Test
    fun aMatchHoldsTheMarksOnItsLastLetterAndNothingAfterThem() {
        assertEquals("كِتَابٌ", found("هذا كِتَابٌ مفيد", "كتاب"))
        assertEquals("كِتَابٌ", found("كِتَابٌ", "كتاب"))
        // a letter of a ligature marks the whole ligature
        assertEquals("\uFEFB", found("\uFEFB", "ا"))
    }

    @Test
    fun onlyArabicAndDigitsCanVary() {
        assertTrue(SearchFold.varies("كتاب"))
        assertTrue(SearchFold.varies("page 7"))
        assertTrue(SearchFold.varies("Cafe"))
        assertFalse(SearchFold.varies("- ?"))
    }
}
