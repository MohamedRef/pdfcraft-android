package io.github.artcraftandroid.pdfcraft.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.text.Normalizer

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
    fun aKoreanSyllableIsComparedWhole() {
        assertEquals("한국", SearchFold.query("한국"))
        assertEquals("한국", found("대한국민", "한국"))
        // these start with the same consonants
        assertNull(found("학교", "한국"))
        assertNull(found("하기", "한국"))
        // written as separate letters, as a Mac names files
        val apart = Normalizer.normalize("대한국민", Normalizer.Form.NFD)
        assertEquals("대한국민", SearchFold.query(apart))
        assertEquals(Normalizer.normalize("한국", Normalizer.Form.NFD), found(apart, "한국"))
        // and accents around it go as before
        assertEquals("cafe 가", SearchFold.query("Café 가"))
    }
}
