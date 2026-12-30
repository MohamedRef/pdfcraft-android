package io.github.artcraftandroid.pdfcraft.scanner

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Recognized text as invisible text in saved PDFs (#1220). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ScanTextLayerTest {
    private fun box(l: Double, t: Double, r: Double, b: Double) = JSONArray(listOf(l, t, r, b))

    private fun layout(line: JSONObject) = JSONObject().put("lines", JSONArray().put(line)).toString()

    private fun word(text: String, box: JSONArray) = JSONObject().put("text", text).put("box", box)

    @Test fun aCorrectedLineIsWrittenWhole() {
        val line = JSONObject().put("text", "one two").put("box", box(.1, .1, .5, .2))
            .put("words", JSONArray().put(word("one", box(.1, .12, .25, .2))).put(word("two", box(.3, .1, .5, .2))))
        val words = ScanTextLayer.runs(layout(line))
        assertEquals(listOf("one", "two"), words.map { it.text })
        assertEquals(.1f, words[0].top, 1e-6f)
        line.put("text", "one three")
        assertEquals(listOf("one three"), ScanTextLayer.runs(layout(line)).map { it.text })
    }

    /** A label and its value far across the line stay one line to copy, #1316. */
    @Test fun aWideGapIsWrittenAsASpace() {
        val words = JSONArray().put(word("الاسم", box(.8, .1, .95, .2))).put(word("سامي", box(.3, .1, .4, .2))).put(word("كريم", box(.15, .1, .28, .2)))
        val line = JSONObject().put("text", "الاسم سامي كريم").put("box", box(.15, .1, .95, .2)).put("words", words)
        val page = JSONObject(layout(line)).put("pageWidth", 1000).put("pageHeight", 1000).toString()
        val runs = ScanTextLayer.runs(page)
        assertEquals(listOf("الاسم", " ", "سامي", "كريم"), runs.map { it.text })
        assertEquals(.4f, runs[1].left, 1e-6f)
        assertEquals(.8f, runs[1].right, 1e-6f)
    }

    /** #1307: pages read as English before Arabic was the choice are read again, corrected ones are not. */
    @Test fun aPageReadInAnotherLanguageIsOutdatedUntilCorrected() {
        val line = JSONObject().put("text", "one two").put("box", box(.1, .1, .5, .2))
            .put("words", JSONArray().put(word("one", box(.1, .12, .25, .2))).put(word("two", box(.3, .1, .5, .2))))
        fun read(language: String, model: Int = ScanTextLayer.ARABIC_MODEL) = JSONObject(layout(line)).put("language", language).put("model", model).toString()
        assertTrue("read before the model knew all Arabic digits", ScanTextLayer.outdated(read("ara+eng", 1), "ara+eng"))
        assertFalse(ScanTextLayer.outdated(read("eng", 1), "eng"))
        assertTrue(ScanTextLayer.outdated(read("eng"), "ara+eng"))
        assertFalse(ScanTextLayer.outdated(read("ara+eng"), "ara+eng"))
        assertFalse(ScanTextLayer.outdated("", "ara+eng"))
        line.put("text", "one three")
        assertFalse(ScanTextLayer.outdated(read("eng"), "ara+eng"))
        line.remove("words")
        assertFalse(ScanTextLayer.outdated(read("eng"), "ara+eng"))
    }

    @Test fun oldAndBrokenLayoutsAreHandled() {
        val line = JSONObject().put("text", "a line").put("box", box(.1, .1, .5, .2))
        assertEquals(listOf("a line"), ScanTextLayer.runs(layout(line)).map { it.text })
        assertTrue(ScanTextLayer.runs("").isEmpty())
        assertTrue(ScanTextLayer.runs("{").isEmpty())
        assertTrue(ScanTextLayer.runs(layout(line.put("box", box(.5, .1, .5, .2)))).isEmpty())
    }

    @Test fun arabicIsStoredAsItIsSeen() {
        assertEquals("ابحرم", ScanTextLayer.visual("مرحبا"))
        assertEquals("Hello 12", ScanTextLayer.visual("Hello 12"))
        // the number stays readable, to the left of the word before it
        assertEquals("2026 ةنس", ScanTextLayer.visual("سنة 2026"))
    }

    @Test fun eachWordFillsItsBox() {
        val content = ScanTextLayer.content(listOf(ScanTextLayer.Run("ab", .1f, .2f, .3f, .25f)), 0f, 0f, 500f, 800f)
        assertTrue(content, content.contains("100.0000 0 0 40.0000 50.000 600.000 Tm <00610062> Tj"))
        assertTrue(content.contains("3 Tr"))
        assertEquals("", ScanTextLayer.content(emptyList(), 0f, 0f, 500f, 800f))
    }

    @Test fun directionMarksAreLeftOut() {
        assertEquals("PDF ملف", ScanTextLayer.clean("\u200EPDF\u200F ملف"))
    }

    @Test fun theFontRefersToItsOwnObjects() {
        val font = ScanTextLayer.font(20, ByteArray(4))
        assertEquals(ScanTextLayer.FONT_OBJECTS, font.size)
        assertTrue(font[0].dictionary.contains("[21 0 R]") && font[0].dictionary.contains("/ToUnicode 23 0 R"))
        assertTrue(font[1].dictionary.contains("/CIDToGIDMap 22 0 R") && font[1].dictionary.contains("/FontDescriptor 24 0 R"))
        assertTrue(font[4].dictionary.contains("/FontFile2 25 0 R"))
    }
}
