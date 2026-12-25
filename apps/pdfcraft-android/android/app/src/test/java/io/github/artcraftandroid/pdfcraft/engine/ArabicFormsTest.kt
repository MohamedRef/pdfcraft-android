package io.github.artcraftandroid.pdfcraft.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ArabicFormsTest {
    @Test
    fun formsOfOldPdfsBecomeLetters() {
        // كتاب and الأولى as an old PDF holds them, one code for each joined shape
        assertEquals("كتاب", ArabicForms.toLetters("\uFEDB\uFE98\uFE8E\uFE8F"))
        assertEquals("الأولى", ArabicForms.toLetters("\uFE8D\uFEF7\uFEED\uFEDF\uFEF0"))
        assertEquals("page 5: لا", ArabicForms.toLetters("page 5: \uFEFB"))
        // a vowel mark's own form is the mark
        assertEquals("بَ", ArabicForms.toLetters("\uFE8F\uFE76"))
    }

    @Test
    fun ordinaryTextAndSignsStay() {
        val text = "كِتاب ـ Book ﴿١﴾ ﷺ"
        assertEquals(text, ArabicForms.toLetters(text))
        val plain = "كتاب جميل"
        assertSame(plain, ArabicForms.toLetters(plain))
    }

    @Test
    fun spokenTextKeepsEachCharactersPlace() {
        // a stretched word, a lam-alef glyph and a soft hyphen
        val (text, at) = ArabicForms.spoken("كتـــاب \uFEFB so\u00ADft", (0u..15u).toList().take(15))
        assertEquals("كتاب لا soft", text)
        assertEquals(listOf(0u, 1u, 5u, 6u, 7u, 8u, 8u, 9u, 10u, 11u, 13u, 14u), at)
        assertEquals("صلى الله عليه وسلم", ArabicForms.spoken("ﷺ", listOf(3u)).first)
    }
}
