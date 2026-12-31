package io.github.artcraftandroid.pdfcraft.ui

import androidx.test.core.app.ApplicationProvider
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.initText
import io.github.artcraftandroid.pdfcraft.text
import io.github.artcraftandroid.pdfcraft.ui.viewer.A11Y_SENTENCES
import io.github.artcraftandroid.pdfcraft.ui.viewer.PDFA_SENTENCES
import io.github.artcraftandroid.pdfcraft.ui.viewer.PRINT_SENTENCES
import io.github.artcraftandroid.pdfcraft.ui.viewer.Wording
import io.github.artcraftandroid.pdfcraft.ui.viewer.printReport
import io.github.artcraftandroid.pdfcraft.ui.viewer.sayInAppLanguage
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the accessibility, print and PDF/A checks found is said in the app's language, also after an engine update. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ar")
class EngineSentencesTest {
    @Before
    fun arabic() = initText(ApplicationProvider.getApplicationContext())

    private fun crate(path: String): String =
        generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "crates/$path") }.first { it.isFile }.readText()

    private fun literals(rust: String) = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(rust).map { it.groupValues[1].replace("\\\"", "\"") }.toList()

    private fun wordings(path: String): Set<String> {
        val source = crate(path)
        val list = source.substringAfter("pub const WORDINGS: &[&str] = &[").substringBefore("\n];").lines().filterNot { it.trim().startsWith("//") }.joinToString("\n")
        val more = if ("AND_MORE" in list) literals(source.substringAfter("const AND_MORE: &str =").substringBefore(";")) else emptyList()
        return (literals(list) + more).toSet()
    }

    @Test
    fun everySentenceOfTheCheckersIsKnown() {
        assertEquals(wordings("a11y/src/lib.rs"), A11Y_SENTENCES.map { it.pattern }.toSet())
        assertEquals(wordings("preflight/src/lib.rs"), PDFA_SENTENCES.map { it.pattern }.toSet())
    }

    @Test
    fun everyPrintFindingIsKnown() {
        fun holes(s: String) = s.replace("placements", "placement{}").replace(Regex("\\{[^}]*\\}"), "{}")
        val source = crate("engine/src/printcheck.rs").substringBefore("#[cfg(test)]")
        val said = source.split("message:").drop(1).flatMap { literals(it.substringBefore("page: ")) }.filter { it.endsWith(".") }.map(::holes).toSet()
        val known = PRINT_SENTENCES.map { holes(it.pattern) }
        assertEquals(said, known.filter { "placement couldn't" !in it }.toSet())
    }

    @Test
    fun eachSentenceIsFoundAndLeavesNoEnglish() {
        for (list in listOf(A11Y_SENTENCES, PRINT_SENTENCES, PDFA_SENTENCES)) for (w: Wording in list) {
            var n = 6
            val message = w.holes.fold(w.pattern) { s, h -> s.replaceFirst(h, if (h == "{what}") "no summary" else "${n++}") }
            assertEquals(message, w, list.first { it.values(message) != null })
            val said = sayInAppLanguage(message, list)
            assertTrue(said, said != message && Regex("[\u0621-\u064A]").containsMatchIn(said))
        }
    }

    @Test
    fun valuesKeepTheirPlace() {
        assertEquals(
            text(R.string.a11y_find_element_on_page, "\u2068Table\u2069", "%d".format(12), text(R.string.a11y_what_columns, "%d".format(2), "%d".format(3))),
            sayInAppLanguage("Table element on page 12: rows have between 2 and 3 columns", A11Y_SENTENCES),
        )
        // a heading's level is part of its name
        assertTrue("H3" in sayInAppLanguage("H3 element: H3 follows an H1; headings should not skip levels", A11Y_SENTENCES))
        assertEquals("Something new", sayInAppLanguage("Something new", A11Y_SENTENCES))
    }

    @Test
    fun thePrintReportIsArabic() {
        val report = printReport(
            JSONObject(
                """{"output_intents":["sRGB"],"pages":[{"page":1,"media_mm":[210.0,297.0],"trim_mm":[200.0,287.0],"trim_set":true,"bleed_set":true,"bleed_margin_mm":[3.0,2.5,3.0,3.0]},
                {"page":2,"media_mm":[210.0,297.0],"trim_mm":[210.0,297.0],"trim_set":false,"bleed_set":false,"bleed_margin_mm":[0.0,0.0,0.0,0.0]}],
                "images":[{"page":1,"name":"Im0","ppi":120.4,"pixels":[800,600],"size_mm":[100.0,75.0]},{"page":1,"name":"object 12 0","ppi":90.0,"pixels":[0,0],"size_mm":[0.0,0.0]}],
                "resolution_unknown":1,"fonts_not_embedded":["Arial","unnamed font"],"pdfa_issues":[{"clause":"6","message":"The font Arial isn't embedded","page":null},{"clause":"6","message":"Page 2 has additional actions","page":2}],
                "findings":[],"text":""}""",
            ),
        )
        val lines = report.lines()
        assertEquals(report, 12, lines.size)
        assertTrue(lines.all { Regex("[\u0621-\u064A]").containsMatchIn(it) })
        for (english in listOf("Page", "Image", "object", "embedded", "unnamed", "Output")) assertFalse(english, english in report)
    }
}
