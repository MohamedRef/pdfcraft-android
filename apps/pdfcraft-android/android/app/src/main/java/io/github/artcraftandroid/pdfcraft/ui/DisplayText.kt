package io.github.artcraftandroid.pdfcraft.ui

/**
 * Text taken from a page, made fit to show in the app's own font (#816).
 *
 * PDFs made with Word often draw bullets, arrows and math signs with the Symbol or Wingdings font
 * and no ToUnicode map, so their extracted text holds Private Use Area code points (U+F020 to
 * U+F0FF, the font's own code plus 0xF000). The UI font has no glyph for them and shows an empty
 * "no glyph" box. This maps the common ones to the Unicode character they draw, drops any other
 * private-use, control or replacement character, and turns tabs and line breaks into spaces.
 * Only what is shown changes: copy and the engine's text keep the original characters.
 */
object DisplayText {
    /** [text] ready to show; runs of spaces left by a dropped or replaced character become one. */
    fun clean(text: String): String {
        if (text.none(::mayChange)) return text
        val out = StringBuilder(text.length)
        var lineStart = true
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val next = i + Character.charCount(cp)
            when {
                cp == '\n'.code || cp == '\r'.code || cp == 0x2028 || cp == 0x2029 -> { out.append(' '); lineStart = true }
                cp == '\t'.code -> out.append(' ')
                cp in 0xF020..0xF0FF -> symbol(cp - 0xF000, lineStart && endsWord(text, next))?.let { out.append(it); lineStart = false }
                isPrivateUse(cp) || cp == 0xFFFD || isNonCharacter(cp) -> Unit
                Character.getType(cp) == Character.CONTROL.toInt() || Character.getType(cp) == Character.SURROGATE.toInt() -> Unit
                else -> { out.appendCodePoint(cp); if (!Character.isWhitespace(cp)) lineStart = false }
            }
            i = next
        }
        return out.toString().replace(SPACES, " ")
    }

    private val SPACES = Regex(" {2,}")

    /** A snippet with a highlighted part: each piece cleaned, and where the highlight now is. */
    fun cleanAround(text: String, start: Int, end: Int): Triple<String, Int, Int> {
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        val before = clean(text.substring(0, s))
        val match = clean(text.substring(s, e))
        val after = clean(text.substring(e))
        return Triple(before + match + after, before.length, before.length + match.length)
    }

    private fun mayChange(c: Char): Boolean =
        c in ''..'' || c.isSurrogate() || c == '�' || c == '￾' || c == '￿' || Character.getType(c) == Character.CONTROL.toInt() || c == ' ' || c == ' '

    private fun endsWord(text: String, at: Int): Boolean = at >= text.length || text[at].isWhitespace()

    private fun isPrivateUse(cp: Int): Boolean = Character.getType(cp) == Character.PRIVATE_USE.toInt()

    private fun isNonCharacter(cp: Int): Boolean = (cp in 0xFDD0..0xFDEF) || (cp and 0xFFFE) == 0xFFFE

    /**
     * What a Symbol or Wingdings code draws, or null to drop it. Codes used as bullets in both fonts
     * map to the bullet; a lone letter code at the start of a line is a Wingdings bullet (l, n, q, u, v),
     * elsewhere it is a Symbol Greek letter.
     */
    internal fun symbol(code: Int, loneAtLineStart: Boolean): String? {
        BULLETS[code]?.let { return it }
        if (loneAtLineStart) return LETTER_BULLETS[code] ?: SYMBOL[code]?.takeUnless { it[0].isLetter() } ?: "•"
        return SYMBOL[code]
    }

    /** Wingdings and Symbol codes that Word uses as list bullets, whatever the font. */
    private val BULLETS = mapOf(0xA7 to "▪", 0xB7 to "•", 0xD8 to "➢", 0xFC to "✓", 0xE8 to "➔")

    /** Wingdings letters that draw a bullet. */
    private val LETTER_BULLETS = mapOf(0x6C to "●", 0x6E to "■", 0x71 to "❑", 0x75 to "◆", 0x76 to "❖")

    /** The Symbol font's encoding (Adobe), for the codes that differ from ASCII or matter in text. */
    private val SYMBOL: Map<Int, String> = buildMap {
        for (c in 0x20..0x3F) put(c, c.toChar().toString())
        put(0x22, "∀"); put(0x24, "∃"); put(0x27, "∋"); put(0x2A, "∗"); put(0x2D, "−"); put(0x40, "≅")
        val lower = "αβχδεφγηιϕκλμνοπθρστυϖωξψζ"
        val upper = "ΑΒΧΔΕΦΓΗΙϑΚΛΜΝΟΠΘΡΣΤΥςΩΞΨΖ"
        for (k in 0 until 26) { put(0x61 + k, lower[k].toString()); put(0x41 + k, upper[k].toString()) }
        put(0x5B, "["); put(0x5C, "∴"); put(0x5D, "]"); put(0x5E, "⊥"); put(0x5F, "_")
        put(0x7B, "{"); put(0x7C, "|"); put(0x7D, "}"); put(0x7E, "∼")
        val high = mapOf(
            0xA1 to "ϒ", 0xA2 to "′", 0xA3 to "≤", 0xA4 to "⁄", 0xA5 to "∞", 0xA6 to "ƒ", 0xA8 to "♦", 0xA9 to "♥",
            0xAA to "♠", 0xAB to "↔", 0xAC to "←", 0xAD to "↑", 0xAE to "→", 0xAF to "↓", 0xB0 to "°", 0xB1 to "±",
            0xB2 to "″", 0xB3 to "≥", 0xB4 to "×", 0xB5 to "∝", 0xB6 to "∂", 0xB8 to "÷", 0xB9 to "≠", 0xBA to "≡",
            0xBB to "≈", 0xBC to "…", 0xBF to "↵", 0xC5 to "⊕", 0xC6 to "∅", 0xC7 to "∩", 0xC8 to "∪", 0xD7 to "⋅",
            0xDB to "⇔", 0xDC to "⇐", 0xDD to "⇑", 0xDE to "⇒", 0xDF to "⇓", 0xE0 to "◊", 0xE5 to "∑", 0xF2 to "∫",
        )
        putAll(high)
    }
}
