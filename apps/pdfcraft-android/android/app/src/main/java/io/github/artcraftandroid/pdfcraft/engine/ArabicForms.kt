package io.github.artcraftandroid.pdfcraft.engine

import java.text.Normalizer

/**
 * Arabic presentation forms as the letters they show. Older Arabic PDFs hold one code for each
 * joined shape of a letter (U+FB50 to U+FEFC): on the page they look right, but copied into
 * another app they can't be searched or corrected, and a voice may not know them.
 */
object ArabicForms {
    private fun isForm(c: Char) = c in '\uFB50'..'\uFDFB' || c in '\uFE70'..'\uFEFC'

    /** [text] with its presentation forms as letters; the signs that are whole phrases (ﷺ) stay signs. */
    fun toLetters(text: String): String {
        if (text.none(::isForm)) return text
        return buildString(text.length + 8) { for (c in text) append(letters(c)?.takeUnless { ' ' in it } ?: c.toString()) }
    }

    /** The letters of the form [c], a phrase's words apart; null when it is no form, or draws only itself. */
    private fun letters(c: Char): String? {
        if (!isForm(c)) return null
        val parts = Normalizer.normalize(c.toString(), Normalizer.Form.NFKD)
        if (parts.length == 1 && parts[0] == c) return null
        // a mark on its own is a space or a tatweel with the mark on it
        val alone = parts.length <= 4 && (parts[0] == ' ' || parts[0] == TATWEEL)
        return Normalizer.normalize(if (alone) parts.drop(1) else parts, Normalizer.Form.NFC)
    }

    /**
     * [text] as a voice should get it: presentation forms (phrases too) as letters, without the
     * tatweel that only stretches a word and without the characters that only guide line breaks.
     * [at] has one number for each character of [text]; the result's says the same of its own.
     */
    fun spoken(text: String, at: List<UInt>): Pair<String, List<UInt>> {
        if (text.none { isForm(it) || silent(it) } || at.size != text.length) return text to at
        val out = StringBuilder(text.length + 8)
        val from = ArrayList<UInt>(text.length + 8)
        for ((i, c) in text.withIndex()) {
            if (silent(c)) continue
            val letters = letters(c) ?: c.toString()
            out.append(letters)
            repeat(letters.length) { from += at[i] }
        }
        return out.toString() to from
    }

    private fun silent(c: Char) = c == TATWEEL || c == '\u00AD' || c == '\u200B' || c == '\u2060' || c == '\uFEFF'

    private const val TATWEEL = '\u0640'
}
