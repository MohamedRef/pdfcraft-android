package io.github.artcraftandroid.pdfcraft.ui.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Read Aloud picks its voice from the text's script (#1208). */
class VoiceScriptsTest {
    @Test
    fun dominantScript() {
        assertEquals("Arab", VoiceScripts.dominant("بسم الله الرحمن الرحيم"))
        assertEquals("Latn", VoiceScripts.dominant("The quick brown fox"))
        assertEquals("Arab", VoiceScripts.dominant("هذا كتاب PDF جميل جدا"))
        assertEquals("Jpan", VoiceScripts.dominant("日本語のテキスト"))
        assertNull(VoiceScripts.dominant("12, 34. — ()"))
    }

    @Test
    fun arabicTextOnEnglishPhoneGetsArabicVoice() {
        assertEquals(listOf("ar"), VoiceScripts.candidates("Arab", "en", "en"))
    }

    @Test
    fun chosenLanguageWinsForItsScript() {
        assertEquals(listOf("fa", "ar"), VoiceScripts.candidates("Arab", "fa", "en"))
        assertEquals(listOf("fr", "en"), VoiceScripts.candidates("Latn", "fr", "ar"))
        assertEquals(listOf("de", "en"), VoiceScripts.candidates("Latn", "ar", "de"))
        assertEquals(emptyList<String>(), VoiceScripts.candidates(null, "ar", "en"))
    }

    @Test
    fun threeLetterCodesFromVoices() {
        assertEquals("Arab", VoiceScripts.scriptOfLanguage("ara"))
        assertEquals("Latn", VoiceScripts.scriptOfLanguage("eng"))
        assertEquals("ar", VoiceScripts.twoLetter("ara"))
    }

    @Test
    fun mixedParagraphSplitsPerSentence() {
        val text = "هذا أول سطر. وهذا ثاني سطر. This is English. And more! ثم عربي."
        val runs = VoiceScripts.runs(text)
        assertEquals(listOf("Arab", "Latn", "Arab"), runs.map { it.script })
        assertEquals(0, runs.first().start)
        assertEquals(text.length, runs.last().end)
        for (k in 1 until runs.size) assertEquals(runs[k - 1].end, runs[k].start)
        assertEquals("This is English. And more! ", text.substring(runs[1].start, runs[1].end))
    }

    @Test
    fun sentenceWithoutLettersJoinsItsNeighbour() {
        val runs = VoiceScripts.runs("1. 2. Hello there. ٣.")
        assertEquals(1, runs.size)
        assertEquals("Latn", runs[0].script)
    }

    @Test
    fun runsStartFromOffset() {
        val text = "First sentence. ثاني جملة."
        val runs = VoiceScripts.runs(text, 6)
        assertEquals(6, runs.first().start)
        assertEquals(listOf("Latn", "Arab"), runs.map { it.script })
        assertEquals(emptyList<VoiceScripts.Run>(), VoiceScripts.runs(text, text.length))
    }

    @Test
    fun singleScriptParagraphIsOneRun() {
        assertEquals(1, VoiceScripts.runs("One. Two. Three.").size)
    }

    @Test
    fun longRunsAreCutToWhatAVoiceTakes() {
        val text = "First one here. Second one there. Third is the last"
        val cut = VoiceScripts.fitting(text, VoiceScripts.runs(text), 36)
        assertEquals(listOf("First one here. Second one there. ", "Third is the last"), cut.map { text.substring(it.start, it.end) })
        // no sentence end: between words; no space either: at the limit, never inside a character
        val words = "word ".repeat(40)
        val parts = VoiceScripts.fitting(words, VoiceScripts.runs(words), 32)
        assertEquals(words, parts.joinToString("") { words.substring(it.start, it.end) })
        assertEquals(true, parts.all { it.end - it.start <= 32 && words[it.end - 1] == ' ' })
        val wide = "\uD835\uDC65".repeat(10)
        val pieces = VoiceScripts.fitting(wide, listOf(VoiceScripts.Run(0, wide.length, null)), 5)
        assertEquals(true, pieces.all { !wide[it.end - 1].isHighSurrogate() })
        assertEquals(wide.length, pieces.sumOf { it.end - it.start })
    }

    @Test
    fun skippingCountsWordsInEveryScript() {
        fun words(text: String) = generateSequence(0) { at -> VoiceScripts.nextWord(text, at).takeIf { it >= 0 } }.toList()
        assertEquals(listOf(0, 4, 9), words("هذا كتاب جميل"))
        assertEquals(listOf(0, 1, 2, 3), words("検知機構"))
        assertEquals(4, VoiceScripts.wordBefore("هذا كتاب جميل", 9))
        assertEquals(0, VoiceScripts.wordBefore("هذا كتاب", 4))
        assertEquals(-1, VoiceScripts.wordBefore("هذا", 0))
        assertEquals(8, VoiceScripts.wordBefore("one two three", 13))
    }
}
