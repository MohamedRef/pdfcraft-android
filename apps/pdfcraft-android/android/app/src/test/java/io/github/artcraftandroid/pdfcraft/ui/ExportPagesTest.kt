package io.github.artcraftandroid.pdfcraft.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import io.github.artcraftandroid.pdfcraft.ui.viewer.ExportKind
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageExport
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What pages can be exported as from Organize pages (#1308). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ExportPagesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun theLastChoiceIsRememberedByItsId() {
        for (e in PageExport.entries) assertEquals(e, PageExport.of(e.id))
        assertEquals(PageExport.OnePdf, PageExport.of(null as String?))
        assertEquals(PageExport.OnePdf, PageExport.of("gone"))
        // every tab has something in it
        for (k in ExportKind.entries) assertTrue(PageExport.of(k).size >= 2)
    }

    @Test fun anExportedFileKeepsItsOwnExtension() {
        assertEquals("Pages from book.docx", exportName("Pages from book", "docx"))
        assertEquals("a_b_c.txt", exportName("a/b:c", "txt"))
        assertEquals("Document.md", exportName(" ", "md"))
    }

    @Test fun aPageTooLargeForWebpIsMadeSmaller() {
        assertEquals(1, webpShrink(1240, 1754)) // A4 at 150 dpi
        assertEquals(1, webpShrink(4960, 7016)) // A4 at 600 dpi
        assertEquals(2, webpShrink(9921, 14031)) // A3 and up at 600 and more
        assertEquals(2, webpShrink(20_000, 1000))
        assertEquals(4, webpShrink(20_000, 20_000))
    }

    @Test fun aPngPageBecomesAWebpOnWhitePaper() {
        val png = folder.newFile("book_page_3.png")
        Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888).apply {
            for (x in 0 until 40) for (y in 0 until 20) setPixel(x, y, Color.BLACK)
            png.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val report = JSONObject().put("files", JSONArray().put(png.path))
        pagesToWebp(report, 3, 90)
        val made = File(report.getJSONArray("files").getString(0))
        assertEquals("book_page_3.webp", made.name)
        assertFalse(png.exists())
        assertNull(report.optJSONArray("lower_dpi"))
        val head = made.readBytes()
        assertEquals("RIFF", String(head, 0, 4))
        assertEquals("WEBP", String(head, 8, 4))
        val back = BitmapFactory.decodeFile(made.path)
        assertEquals(40 to 60, back.width to back.height)
        // the clear part is white paper, and the ink stays dark
        assertTrue(Color.red(back.getPixel(20, 50)) > 240 && Color.alpha(back.getPixel(20, 50)) == 255)
        assertTrue(Color.red(back.getPixel(20, 5)) < 20)
    }
}
