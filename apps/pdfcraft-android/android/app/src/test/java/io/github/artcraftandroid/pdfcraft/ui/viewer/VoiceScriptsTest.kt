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
}
