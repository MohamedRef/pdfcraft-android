package io.github.artcraftandroid.pdfcraft.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** #816: page text with symbol-font characters shows without "no glyph" boxes. */
class DisplayTextTest {
    @Test
    fun plainTextIsKept() {
        val s = "Azithromycin prevents acute exacerbations — 5 mg/kg, α-blockers, مرحبا"
        assertSame(s, DisplayText.clean(s))
    }

    @Test
    fun symbolFontCodesBecomeTheirCharacters() {
        assertEquals("↑→ mucus clearance", DisplayText.clean("→ mucus clearance"))
        assertEquals("37 °C ± 0.5, x ≥ 2", DisplayText.clean("37 C  0.5, x  2"))
        assertEquals("β-blockers", DisplayText.clean("-blockers"))
    }

    @Test
    fun wordBulletsBecomeBullets() {
        assertEquals("• the stairs", DisplayText.clean(" the stairs"))
        assertEquals("▪ item", DisplayText.clean("\titem"))
        assertEquals("➢ next", DisplayText.clean(" next"))
        // A lone Wingdings letter at the start of a line is a bullet, not a Greek letter
        assertEquals("● first", DisplayText.clean(" first"))
        assertEquals("a ● b", DisplayText.clean("a\n b"))
        assertEquals("• odd", DisplayText.clean(" odd"))
    }

    @Test
    fun unrenderableCharactersAreDropped() {
        assertEquals("→ mucus clearance", DisplayText.clean("→ mucus clearance"))
        assertEquals("a b", DisplayText.clean("a  b"))
        assertEquals("ab c", DisplayText.clean("a\u0001b� c￿"))
        assertEquals("x y", DisplayText.clean("x󰀀 y"))
    }

    @Test
    fun highlightFollowsTheCleanedText() {
        val (s, start, end) = DisplayText.cleanAround(" Azithromycin", 3, 8)
        assertEquals("• Azithromycin", s)
        assertEquals("Azith", s.substring(start, end))
    }
}
