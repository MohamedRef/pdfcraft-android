package io.github.artcraftandroid.pdfcraft.ui

import android.app.Application
import io.github.artcraftandroid.pdfcraft.engine.HitKind
import io.github.artcraftandroid.pdfcraft.engine.LibraryItem
import io.github.artcraftandroid.pdfcraft.engine.SearchFold
import io.github.artcraftandroid.pdfcraft.scanner.ScanArchive
import io.github.artcraftandroid.pdfcraft.scanner.ScanTexts
import io.github.artcraftandroid.pdfcraft.ui.home.FileRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Search inside every file and saved scan (#1230). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class InsideSearchTest {
    private fun row(key: String, date: Long, path: String? = null) = FileRow(key, "$key.pdf", path, "Downloads", date, 1L, false) {}

    @Test
    fun everyFileIsIndexedOnceTheNewestFirst() {
        val items = listOf(LibraryItem("lib", "Lib.pdf"), LibraryItem("picked", "Same.pdf", path = "/storage/emulated/0/Same.pdf"), LibraryItem("both", "Both.pdf"))
        val rows = listOf(row("old", 1), row("device", 3, "/storage/emulated/0/Same.pdf"), row("both", 2), row("new", 9))
        // the library's address stands for the file wherever else it is listed
        assertEquals(listOf("new", "picked", "both", "old", "lib"), indexTargets(items, rows).map { it.uri })
    }

    @Test
    fun scansAreFoundByTitleAndByRecognizedText() {
        val pages = listOf(
            ScanArchive.PageText(7, "فاتورة الكهرباء", 0, ""),
            ScanArchive.PageText(7, "فاتورة الكهرباء", 1, "إجمالي الفَاتُورة ٢٥٠ جنيه"),
            ScanArchive.PageText(3, "Notes", 0, "nothing"),
        ) + List(9) { ScanArchive.PageText(2, "Book", it, "فاتوره") }
        val hits = scanHits(pages, SearchFold.query("فاتوره"))
        assertEquals(listOf(7L, 7L, 2L, 2L, 2L), hits.map { scanIdOf(it.uri) })
        assertEquals(listOf(HitKind.Name to -1, HitKind.Text to 1), hits.take(2).map { it.kind to it.page })
        assertEquals("فَاتُورة", hits[1].snippet.substring(hits[1].start, hits[1].start + hits[1].length))
        assertEquals(1, scanHits(pages, SearchFold.query("250")).size)
        assertEquals(4, scanHits(pages, SearchFold.query("فاتوره"), limit = 4).size)
        assertNull(scanIdOf("content://a"))
    }

    @Test
    fun savedScansGiveTheirTextInPageOrder() {
        val app = RuntimeEnvironment.getApplication()
        ScanTexts.save(app, "Older", listOf("one", ""))
        ScanTexts.save(app, "Newer", listOf("first", "second"))
        val texts = ScanArchive.texts(app)
        assertEquals(setOf("Older", "Newer"), texts.map { it.title }.toSet())
        assertEquals(listOf(0 to "first", 1 to "second"), texts.filter { it.title == "Newer" }.map { it.index to it.text })
        assertEquals(listOf(0 to "one", 1 to ""), texts.filter { it.title == "Older" }.map { it.index to it.text })
    }
}
