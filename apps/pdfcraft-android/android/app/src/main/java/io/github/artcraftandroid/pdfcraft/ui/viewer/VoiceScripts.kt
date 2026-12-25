package io.github.artcraftandroid.pdfcraft.ui.viewer

import java.lang.Character.UnicodeScript

/**
 * Which voice language reads a piece of text (#1208): the text's writing system decides, so an
 * Arabic book on an English phone is read by an Arabic voice, and the English sentences of a mixed
 * paragraph by an English one. Pure text rules; whether a voice is installed is asked by the caller.
 */
object VoiceScripts {
    /** A run of text [start] until [end] (characters) written in [script] (null: no letters at all). */
    data class Run(val start: Int, val end: Int, val script: String?)

    /** The writing system of a character by its ISO 15924 name, or null for digits, spaces, marks and punctuation. */
    fun scriptOf(codePoint: Int): String? {
        if (!Character.isLetter(codePoint)) return null
        return when (UnicodeScript.of(codePoint)) {
            UnicodeScript.LATIN -> "Latn"
            UnicodeScript.ARABIC -> "Arab"
            UnicodeScript.HEBREW -> "Hebr"
            UnicodeScript.CYRILLIC -> "Cyrl"
            UnicodeScript.GREEK -> "Grek"
            UnicodeScript.DEVANAGARI -> "Deva"
            UnicodeScript.BENGALI -> "Beng"
            UnicodeScript.TAMIL -> "Taml"
            UnicodeScript.THAI -> "Thai"
            UnicodeScript.HAN -> "Hani"
            UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA -> "Jpan"
            UnicodeScript.HANGUL -> "Kore"
            UnicodeScript.ARMENIAN -> "Armn"
            UnicodeScript.GEORGIAN -> "Geor"
            UnicodeScript.ETHIOPIC -> "Ethi"
            else -> null
        }
    }

    /** The script most letters of [text] from [start] until [end] are in; kana anywhere makes Han text Japanese. */
    fun dominant(text: String, start: Int = 0, end: Int = text.length): String? {
        val counts = HashMap<String, Int>()
        var i = start
        while (i < end) {
            val cp = text.codePointAt(i)
            scriptOf(cp)?.let { counts[it] = (counts[it] ?: 0) + 1 }
            i += Character.charCount(cp)
        }
        if ("Jpan" in counts && "Hani" in counts) counts["Jpan"] = counts.getValue("Jpan") + counts.remove("Hani")!!
        return counts.maxByOrNull { it.value }?.key
    }

    /** [code] as a two-letter ISO 639-1 code where it has one: voices may report "ara" or "eng". */
    fun twoLetter(code: String): String {
        val c = code.lowercase()
        if (c.length != 3) return c
        return java.util.Locale.getISOLanguages().firstOrNull { runCatching { java.util.Locale.forLanguageTag(it).isO3Language }.getOrNull() == c } ?: c
    }

    /** The script a language (ISO 639 code, two or three letters) is usually written in. */
    fun scriptOfLanguage(language: String): String = when (twoLetter(language)) {
        "ar", "fa", "ur", "ps", "ckb", "sd", "ug" -> "Arab"
        "he", "iw", "yi" -> "Hebr"
        "ru", "uk", "be", "bg", "sr", "mk", "kk", "ky", "mn", "tg" -> "Cyrl"
        "el" -> "Grek"
        "hi", "mr", "ne", "sa" -> "Deva"
        "bn", "as" -> "Beng"
        "ta" -> "Taml"
        "th" -> "Thai"
        "zh", "yue", "cmn" -> "Hani"
        "ja" -> "Jpan"
        "ko" -> "Kore"
        "hy" -> "Armn"
        "ka" -> "Geor"
        "am", "ti" -> "Ethi"
        else -> "Latn"
    }

    /** The language a voice reads [script] in when neither the chosen nor the phone's language uses it. */
    fun defaultLanguage(script: String): String = when (script) {
        "Arab" -> "ar"
        "Hebr" -> "he"
        "Cyrl" -> "ru"
        "Grek" -> "el"
        "Deva" -> "hi"
        "Beng" -> "bn"
        "Taml" -> "ta"
        "Thai" -> "th"
        "Hani" -> "zh"
        "Jpan" -> "ja"
        "Kore" -> "ko"
        "Armn" -> "hy"
        "Geor" -> "ka"
        "Ethi" -> "am"
        else -> "en"
    }

    /**
     * The languages to try, best first, for text in [script]: the chosen language when it is
     * written that way, then the phone's, then the script's usual language. Empty for no script.
     */
    fun candidates(script: String?, chosen: String, phone: String): List<String> {
        if (script == null) return emptyList()
        return buildList {
            if (scriptOfLanguage(chosen) == script) add(chosen)
            if (scriptOfLanguage(phone) == script) add(phone)
            add(defaultLanguage(script))
        }.distinct()
    }

    private fun sentenceEnd(c: Char) = c == '.' || c == '!' || c == '?' || c == '؟' || c == '؛' || c == ';' ||
        c == '…' || c == '\n' || c == '。' || c == '！' || c == '？' || c == '۔'

    /**
     * [text] from [from] on, cut at sentence ends into runs of one script each: neighbouring
     * sentences in the same script stay one run, and a sentence with no letters joins the run before
     * it (or the next, at the start). Runs cover every character from [from] to the end.
     */
    fun runs(text: String, from: Int = 0): List<Run> {
        if (from >= text.length) return emptyList()
        // sentences: each ends after its closing mark and the spaces that follow it
        val sentences = ArrayList<Run>()
        var start = from
        var i = from
        while (i < text.length) {
            if (sentenceEnd(text[i])) {
                var end = i + 1
                while (end < text.length && (sentenceEnd(text[end]) || text[end].isWhitespace())) end++
                sentences += Run(start, end, dominant(text, start, end))
                start = end
                i = end
            } else i++
        }
        if (start < text.length) sentences += Run(start, text.length, dominant(text, start, text.length))
        val out = ArrayList<Run>()
        for (s in sentences) {
            val last = out.lastOrNull()
            when {
                last == null -> out += s
                s.script == null || s.script == last.script -> out[out.size - 1] = last.copy(end = s.end)
                last.script == null -> out[out.size - 1] = Run(last.start, s.end, s.script)
                else -> out += s
            }
        }
        return out
    }

    /**
     * [runs] with none longer than [max] characters, the most a voice takes at once: a longer one
     * is cut after the last sentence that fits, else the last word, else at [max].
     */
    fun fitting(text: String, runs: List<Run>, max: Int): List<Run> = runs.flatMap { r ->
        if (max <= 1 || r.end - r.start <= max) return@flatMap listOf(r)
        buildList {
            var start = r.start
            while (r.end - start > max) {
                val limit = start + max
                // a cut in the first half would leave many short pieces
                val half = start + max / 2
                val sentence = (limit downTo half + 1).firstOrNull { text[it - 1].isWhitespace() && it >= 2 && sentenceEnd(text[it - 2]) }
                val cut = sentence ?: (limit downTo half + 1).firstOrNull { text[it - 1].isWhitespace() || sentenceEnd(text[it - 1]) }
                    ?: if (text[limit - 1].isHighSurrogate()) limit - 1 else limit
                add(r.copy(start = start, end = cut))
                start = cut
            }
            add(r.copy(start = start))
        }
    }

    /**
     * Where the word after the one at [from] starts in [text], or -1 when it is the last. A
     * Chinese or Japanese character is a word of its own: they are written without spaces.
     */
    fun nextWord(text: String, from: Int): Int = (from + 1 until text.length).firstOrNull { startsWord(text, it) } ?: -1

    /** Where the word before the one at [from] starts in [text], or -1 when it is the first. */
    fun wordBefore(text: String, from: Int): Int = (minOf(from, text.length) - 1 downTo 0).firstOrNull { startsWord(text, it) } ?: -1

    private fun startsWord(text: String, i: Int): Boolean =
        !text[i].isWhitespace() && (i == 0 || text[i - 1].isWhitespace() || solid(text[i]) || (solid(text[i - 1]) && text[i].isLetterOrDigit()))

    private fun solid(c: Char) = c in '\u3040'..'\u30FF' || c in '\u3400'..'\u4DBF' || c in '\u4E00'..'\u9FFF' || c in '\uF900'..'\uFAFF'
}
