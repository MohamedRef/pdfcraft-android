package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Batch Edit (#824): crops stored while moving between pages, and Cancel putting every page back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BatchEditSessionTest {
    private fun recipe(p: Store.Page) =
        listOf(p.turns, p.filter, p.brightness, p.contrast, p.sharpness, p.lookOptions, p.curvedCrop, p.corners, p.ocr, p.ink)

    @Test
    fun cancelRestoresEveryPageEditedDuringTheBatch() {
        val app = RuntimeEnvironment.getApplication()
        Store(app).use { store ->
            val doc = store.append(0, "Batch", listOf("a.jpg", "b.jpg", "c.jpg"))
            val first = store.pages(doc)
            first[1].filter = 2
            first[1].corners = "0.1,0.1,0.9,0.1,0.9,0.9,0.1,0.9"
            store.edit(first[1])
            val before = store.pages(doc).map(::recipe)

            val batch = BatchEditSession.start(store, doc)
            for ((i, page) in store.pages(doc).withIndex()) {
                page.corners = "0.2,0.2,0.8,0.2,0.8,0.8,0.2,0.8"
                page.turns = (i + 1) % 4
                page.filter = 5
                page.curvedCrop = true
                store.edit(page, i == 0, 0)
            }
            assertEquals(listOf(5, 5, 5), store.pages(doc).map { it.filter })

            batch.restore(store)
            assertEquals(before, store.pages(doc).map(::recipe))
        }
    }

    @Test
    fun theBatchSurvivesASavedStateRoundTrip() {
        val app = RuntimeEnvironment.getApplication()
        Store(app).use { store ->
            val doc = store.append(0, "Rotate", listOf("a.jpg", "b.jpg"))
            val pages = store.pages(doc)
            pages[0].filter = 4
            pages[0].ink = "[1]"
            store.edit(pages[0])
            val before = store.pages(doc).map(::recipe)

            val restored = BatchEditSession.from(BatchEditSession.start(store, doc).save())
            assertNotNull(restored)
            assertEquals(doc, restored!!.doc)
            for (page in store.pages(doc)) {
                page.filter = 6
                page.turns = 3
                store.edit(page)
            }
            restored.restore(store)
            assertEquals(before, store.pages(doc).map(::recipe))
            assertNull(BatchEditSession.from(null))
        }
    }

    @Test
    fun applyFilterToAllStartsOnAndRemembersTheUsersChoice() {
        val app = RuntimeEnvironment.getApplication()
        assertEquals(true, ScanPreferences.applyFilterToAll(app))
        ScanPreferences.applyFilterToAll(app, false)
        assertEquals(false, ScanPreferences.applyFilterToAll(app))
        ScanPreferences.applyFilterToAll(app, true)
        assertEquals(true, ScanPreferences.applyFilterToAll(app))
    }

    @Test
    fun applyingOneFilterToAllPagesKeepsEachPagesCropAndTurn() {
        val app = RuntimeEnvironment.getApplication()
        Store(app).use { store ->
            val doc = store.append(0, "One look", listOf("a.jpg", "b.jpg", "c.jpg"))
            val pages = store.pages(doc)
            pages[2].turns = 1
            pages[2].corners = "0.1,0.1,0.9,0.1,0.9,0.9,0.1,0.9"
            store.edit(pages[2])
            val chosen = store.pages(doc)[0]
            chosen.filter = 5
            store.edit(chosen, true, 0)
            val after = store.pages(doc)
            assertEquals(listOf(5, 5, 5), after.map { it.filter })
            assertEquals(1, after[2].turns)
            assertEquals("0.1,0.1,0.9,0.1,0.9,0.9,0.1,0.9", after[2].corners)
        }
    }

    @Test
    fun onlyAClearHorizontalSwipeChangesPage() {
        val density = 2f
        assertEquals(1, CropView.swipeStep(-200f, 20f, density))
        assertEquals(-1, CropView.swipeStep(200f, -20f, density))
        assertEquals(0, CropView.swipeStep(-60f, 0f, density))
        assertEquals(0, CropView.swipeStep(-200f, 180f, density))
    }
}
