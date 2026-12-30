package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Intent
import android.graphics.RectF
import io.github.artcraftandroid.pdfcraft.R
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What leaving a page's Enhance stores, and where it reaches (#1331). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorVisitTest {
    private val ink = """[{"color":-16777216,"width":0.01,"effect":"ink","points":[0.5,0.5]}]"""

    @Before
    fun fresh() = PageHistory.clear()

    private fun withEditor(batch: Boolean = false, test: (ScanActivity, EditorSurface) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val doc = Store(app).use { store ->
            val doc = store.append(0, "Visit", listOf("v1.jpg", "v2.jpg"))
            store.edit(store.pages(doc)[1].apply { filter = 2; ocr = "words"; ocrLayout = "{}" })
            doc
        }
        val intent = Intent(app, ScanActivity::class.java).setAction(ScanActivity.ACTION_EDIT_DRAFT)
            .putExtra(ScanActivity.EXTRA_DOCUMENT_ID, doc)
        val controller = Robolectric.buildActivity(ScanActivity::class.java, intent)
        val a = controller.get()
        a.setTheme(R.style.PdfCraftScanTheme)
        controller.create()
        if (batch) a.batch = BatchEditSession.start(a.store, doc)
        a.active = a.store.pages(doc)[0].id
        a.nextEditor = EditorSurface.FILTER
        a.draw()
        test(a, a.editor)
        controller.destroy()
    }

    @Test
    fun signingOrTurningAPageLeavesTheOthersTheirLook() = withEditor { a, editor ->
        editor.applyAll = true
        editor.page.ink = ink
        editor.page.turns = 1
        editor.storeVisit()
        val (first, second) = a.store.pages(editor.page.doc)
        assertEquals(ink, first.ink)
        assertEquals(1, first.turns)
        assertEquals(2, second.filter)
        assertEquals("words", second.ocr)
    }

    @Test
    fun aLookChosenStillReachesEveryPage() = withEditor { a, editor ->
        editor.applyAll = true
        editor.page.filter = 5
        editor.storeVisit()
        assertEquals(listOf(5, 5), a.store.pages(editor.page.doc).map { it.filter })
    }

    @Test
    fun batchEditStoresMarksAndSendsTheTurnToEveryPage() = withEditor(batch = true) { a, editor ->
        editor.page.ink = ink
        editor.page.turns = 1
        editor.storeVisit()
        val (first, second) = a.store.pages(editor.page.doc)
        assertEquals(ink, first.ink)
        assertEquals(listOf(1, 1), listOf(first.turns, second.turns))
    }

    @Test
    fun cancelAfterRetakeKeepsTheNewPhotosOwnCrop() {
        Store(RuntimeEnvironment.getApplication()).use { store ->
            val doc = store.append(0, "Retake", listOf("old.jpg", "other.jpg"))
            store.edit(store.pages(doc)[0].apply { corners = "0.1,0.1,0.9,0.1,0.9,0.9,0.1,0.9"; ink = this@EditorVisitTest.ink })
            val batch = BatchEditSession.from(BatchEditSession.start(store, doc).save())!!
            store.replace(store.pages(doc)[0], "new.jpg")
            store.edit(store.pages(doc)[1].apply { filter = 5 })
            batch.restore(store)
            val (retaken, other) = store.pages(doc)
            assertEquals(listOf("new.jpg", Store.FULL, "[]"), listOf(retaken.file, retaken.corners, retaken.ink))
            assertEquals(0, other.filter)
        }
    }

    @Test
    fun undoingChangedWordsTakesTheirTextToo() {
        Store(RuntimeEnvironment.getApplication()).use { store ->
            val doc = store.append(0, "Words", listOf("w.jpg"))
            store.edit(store.pages(doc)[0].apply { ocr = "900"; ocrLayout = "{}"; ink = this@EditorVisitTest.ink })
            PageHistory.undo(store, store.pages(doc)[0].id)
            assertEquals(listOf("[]", "", ""), store.pages(doc)[0].let { listOf(it.ink, it.ocr, it.ocrLayout) })
        }
    }

    @Test
    fun aTiltedReceiptKeepsItsTopInProScan() {
        for (degrees in listOf(-40, -30, -20, 0, 20, 30, 40)) {
            val r = Math.toRadians(degrees.toDouble())
            val xy = IntArray(8)
            for ((i, c) in listOf(-200 to -600, 200 to -600, 200 to 600, -200 to 600).withIndex()) {
                xy[2 * i] = Math.round(1000 + c.first * Math.cos(r) - c.second * Math.sin(r)).toInt()
                xy[2 * i + 1] = Math.round(1000 + c.first * Math.sin(r) + c.second * Math.cos(r)).toInt()
            }
            assertArrayEquals("$degrees°", xy, ProScanPageCache.trimOrder(xy))
        }
    }

    /** The picture's own shape on screen, and whether it fills the view. */
    @Test
    fun thePreviewIsNeverStretched() {
        for (sensor in listOf(0, 90, 180, 270)) for (rot in listOf(0, 90, 180, 270)) {
            val turned = rot % 180 != 0
            val (w, h) = if ((sensor + rot) % 180 == 0) 1600f to 1000f else 1000f to 1600f
            val shown = RectF(0f, 0f, w, h)
            CameraActivity.previewMatrix(w, h, 1600f, 1200f, sensor, rot).mapRect(shown)
            // the buffer turned by the sensor, then by the display
            val wide = (sensor % 180 == 0) != turned
            assertEquals("sensor $sensor, display $rot", if (wide) 4f / 3 else 3f / 4, shown.width() / shown.height(), .01f)
            assertEquals(true, shown.width() >= w - 1 && shown.height() >= h - 1)
        }
    }
}
