package io.github.artcraftandroid.pdfcraft.engine

import java.text.Normalizer

/**
 * Text as every search in the app outside an open document compares it (#1228): lower case,
 * without accents, one space for any run of white space, and Arabic as readers type it. Vowel
 * marks and tatweel are left out, the forms of alef, yeh, heh and waw are one letter each,
 * presentation forms are their letters and Arabic digits are 0 to 9. A Korean syllable is compared
 * whole, also where it is written as its separate letters (names of files from a Mac). The find bar follows the
 * same rules in the engine (`crates/render/src/text/arabic.rs`).
 */
object SearchFold {
    /** A folded [text] that knows which characters of the source each of its characters came from. */
    class Folded internal constructor(val text: String, private val at: IntArray, private val sourceLength: Int) {
        /**
         * The source range of the first match of the folded [query] at or after [from], a place in
         * [text]: from its first letter to before the next one, so marks on the last letter are in it.
         */
        fun find(query: String, from: Int = 0): Match? {
            if (query.isEmpty()) return null
            val i = text.indexOf(query, from)
            if (i < 0) return null
            val next = i + query.length
            return Match(at[i], maxOf(if (next < text.length) at[next] else sourceLength, at[next - 1] + 1), next)
        }
    }

    /** A match from [start] to [end] (exclusive) in the source; the next search starts at [next]. */
    class Match(val start: Int, val end: Int, val next: Int)

    fun of(source: String): Folded {
        val text = StringBuilder(source.length)
        var at = IntArray(source.length)
        var past = 0
        for ((i, ch) in source.withIndex()) {
            if (i < past) continue
            val syllable = syllableAt(source, i)
            if (syllable != null) past = i + syllable.second
            val folded = syllable?.first ?: fold(ch)
            if (folded == " " && (text.isEmpty() || text.last() == ' ')) continue
            for (c in folded) {
                if (text.length == at.size) at = at.copyOf(at.size * 2 + 8)
                at[text.length] = i
                text.append(c)
            }
        }
        return Folded(text.toString(), at, source.length)
    }

    /** What the reader typed, ready to look for in a [Folded] text. */
    fun query(typed: String): String = of(typed).text.trim()

    /** Whether [source] has the folded [query] in it; every text has an empty one. */
    fun contains(source: String, query: String): Boolean = query in of(source).text

    /** What each character reads as, filled as characters are met: a page repeats very few. */
    private val known = arrayOfNulls<String>(0x10000)

    private fun fold(ch: Char): String = known[ch.code] ?: read(ch).also { known[ch.code] = it }

    private fun read(ch: Char): String {
        if (ch.isWhitespace() || ch == '\u00A0') return " "
        if (ch == TATWEEL || isArabicMark(ch) || Character.getType(ch) == Character.FORMAT.toInt()) return ""
        // a presentation form is its letters; any other character only loses its accent
        val form = if (ch in '\uFB50'..'\uFEFC') Normalizer.Form.NFKD else Normalizer.Form.NFD
        // taken apart, a Korean syllable would leave only its first consonant
        if (ch in '\uAC00'..'\uD7A3') return ch.toString()
        val parts = Normalizer.normalize(ch.toString(), form)
        if (form == Normalizer.Form.NFD) return letter(parts.firstOrNull { !isMark(it) } ?: ch).toString()
        val phrase = parts.length > 4 // ﷺ and the like hold spaces between words; a lone mark holds one before it
        return buildString { for (c in parts) if (!isMark(c) && c != TATWEEL && (phrase || c != ' ')) append(letter(c)) }
    }

    /** The Korean syllable written as separate letters (a consonant, a vowel, often a last consonant) at [i], and how many it takes. */
    private fun syllableAt(source: String, i: Int): Pair<String, Int>? {
        if (source[i] !in '\u1100'..'\u1112' || source.getOrNull(i + 1) !in VOWELS) return null
        val length = if (source.getOrNull(i + 2) in LAST_CONSONANTS) 3 else 2
        return Normalizer.normalize(source.substring(i, i + length), Normalizer.Form.NFC) to length
    }

    private fun letter(c: Char): Char = when (c) {
        '\u0671', '\u0672', '\u0673' -> '\u0627'
        '\u0649', '\u06CC' -> '\u064A'
        '\u0629', '\u06C1', '\u06C3', '\u06D5' -> '\u0647'
        '\u06A9' -> '\u0643'
        in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
        in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
        else -> c.lowercaseChar()
    }

    private fun isMark(c: Char) = Character.getType(c) == Character.NON_SPACING_MARK.toInt()

    private fun isArabicMark(c: Char) = (c in '\u0600'..'\u06FF' || c in '\u0890'..'\u08FF') && isMark(c)

    private val VOWELS = '\u1161'..'\u1175'
    private val LAST_CONSONANTS = '\u11A8'..'\u11C2'
    private const val TATWEEL = '\u0640'
}
