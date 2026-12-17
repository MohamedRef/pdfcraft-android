package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Undo and Redo on each page: its own steps, and a change stored on many pages as one step. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PageHistoryTest {
    private val crop = "0.1,0.1,0.9,0.1,0.9,0.9,0.1,0.9"

    @Before
    fun fresh() = PageHistory.clear()

    private fun withPages(count: Int, test: (Store, Long) -> Unit) {
        Store(RuntimeEnvironment.getApplication()).use { store ->
            val doc = store.append(0, "History", (0 until count).map { "p$it.jpg" })
            test(store, doc)
        }
    }

    private fun Store.page(doc: Long, i: Int) = pages(doc)[i]

    @Test
    fun undoTakesBackEachStepInTurnAndRedoBringsThemAgain() = withPages(1) { store, doc ->
        val id = store.page(doc, 0).id
        assertFalse(PageHistory.canUndo(id))
        store.edit(store.page(doc, 0).apply { filter = 2 })
        store.edit(store.page(doc, 0).apply { turns = 1 })
        store.edit(store.page(doc, 0).apply { corners = crop })

        assertTrue(PageHistory.undo(store, id))
        assertEquals(Store.FULL, store.page(doc, 0).corners)
        assertTrue(PageHistory.undo(store, id))
        assertEquals(0, store.page(doc, 0).turns)
        assertTrue(PageHistory.undo(store, id))
        assertEquals(0, store.page(doc, 0).filter)
        assertFalse(PageHistory.canUndo(id))
        assertFalse(PageHistory.undo(store, id))

        assertTrue(PageHistory.redo(store, id))
        assertTrue(PageHistory.redo(store, id))
        assertTrue(PageHistory.redo(store, id))
        val back = store.page(doc, 0)
        assertEquals(listOf(2, 1, crop), listOf(back.filter, back.turns, back.corners))
        assertFalse(PageHistory.canRedo(id))
    }

    @Test
    fun aNewChangeAfterUndoLeavesNothingToRedo() = withPages(1) { store, doc ->
        val id = store.page(doc, 0).id
        store.edit(store.page(doc, 0).apply { filter = 2 })
        PageHistory.undo(store, id)
        assertTrue(PageHistory.canRedo(id))
        store.edit(store.page(doc, 0).apply { brightness = 20 })
        assertFalse(PageHistory.canRedo(id))
        PageHistory.undo(store, id)
        assertEquals(listOf(0, 0), store.page(doc, 0).let { listOf(it.filter, it.brightness) })
    }

    @Test
    fun eachPageKeepsItsOwnSteps() = withPages(2) { store, doc ->
        val (first, second) = store.pages(doc)
        store.edit(first.apply { corners = crop })
        store.edit(second.apply { filter = 4 })

        assertTrue(PageHistory.undo(store, first.id))
        assertEquals(Store.FULL, store.page(doc, 0).corners)
        assertEquals(4, store.page(doc, 1).filter)
        assertFalse(PageHistory.canUndo(first.id))
        assertTrue(PageHistory.canUndo(second.id))
    }

    @Test
    fun aLookAppliedToAllPagesComesBackOnAllOfThemTogether() = withPages(3) { store, doc ->
        val pages = store.pages(doc)
        store.edit(pages[2].apply { turns = 3 })
        store.edit(pages[0].apply { filter = 3; contrast = 10 }, true)
        assertEquals(listOf(3, 3, 3), store.pages(doc).map { it.filter })

        // Undo from another page than the one it was applied on
        assertTrue(PageHistory.undo(store, pages[1].id))
        assertEquals(listOf(0, 0, 0), store.pages(doc).map { it.filter })
        assertEquals(listOf(0, 0, 0), store.pages(doc).map { it.contrast })
        assertEquals(3, store.page(doc, 2).turns)

        assertTrue(PageHistory.redo(store, pages[2].id))
        assertEquals(listOf(3, 3, 3), store.pages(doc).map { it.filter })
    }

    @Test
    fun turningPickedPagesTogetherIsOneStep() = withPages(2) { store, doc ->
        val pages = store.pages(doc)
        PageHistory.together { for (p in pages) store.edit(p.apply { turns = 1 }) }
        assertTrue(PageHistory.undo(store, pages[0].id))
        assertEquals(listOf(0, 0), store.pages(doc).map { it.turns })
        assertFalse(PageHistory.canUndo(pages[1].id))
    }

    @Test
    fun aBatchCancelIsOneStepThatUndoCanTakeBack() = withPages(2) { store, doc ->
        val batch = BatchEditSession.start(store, doc)
        for (p in store.pages(doc)) store.edit(p.apply { filter = 5 })
        batch.restore(store)
        assertEquals(listOf(0, 0), store.pages(doc).map { it.filter })

        assertTrue(PageHistory.undo(store, store.page(doc, 1).id))
        assertEquals(listOf(5, 5), store.pages(doc).map { it.filter })
    }

    @Test
    fun undoingATurnDropsTheRecognizedTextButUndoingALookKeepsIt() = withPages(1) { store, doc ->
        val id = store.page(doc, 0).id
        store.edit(store.page(doc, 0).apply { filter = 2 })
        store.edit(store.page(doc, 0).apply { ocr = "words"; ocrLayout = "{}" })
        PageHistory.undo(store, id)
        assertEquals(0, store.page(doc, 0).filter)
        assertEquals("words", store.page(doc, 0).ocr)

        PageHistory.redo(store, id)
        store.edit(store.page(doc, 0).apply { turns = 1 })
        store.edit(store.page(doc, 0).apply { ocr = "turned words"; ocrLayout = "{}" })
        PageHistory.undo(store, id)
        assertEquals(0, store.page(doc, 0).turns)
        assertEquals("", store.page(doc, 0).ocr)
    }

    @Test
    fun marksAreAStepToo() = withPages(1) { store, doc ->
        val id = store.page(doc, 0).id
        store.edit(store.page(doc, 0).apply { ink = "[1]" })
        PageHistory.undo(store, id)
        assertEquals("[]", store.page(doc, 0).ink)
    }

    @Test
    fun aRetakenPageStartsWithNoSteps() = withPages(1) { store, doc ->
        val page = store.page(doc, 0)
        store.edit(page.apply { filter = 2 })
        store.replace(page, "retake.jpg")
        assertFalse(PageHistory.canUndo(page.id))
        assertFalse(PageHistory.undo(store, page.id))
        assertEquals(0, store.page(doc, 0).filter)
    }

    @Test
    fun savingRecognizedTextAloneIsNoStep() = withPages(1) { store, doc ->
        val id = store.page(doc, 0).id
        store.edit(store.page(doc, 0).apply { ocr = "words"; ocrLayout = "{}" })
        assertFalse(PageHistory.canUndo(id))
    }

    @Test
    fun aDeletedScansStepsDoNotReachANewPageWithTheSameId() {
        Store(RuntimeEnvironment.getApplication()).use { store ->
            val old = store.append(0, "Old", listOf("old.jpg"))
            val oldId = store.pages(old)[0].id
            store.edit(store.pages(old)[0].apply { corners = crop; ink = "[1]" })
            assertTrue(PageHistory.canUndo(oldId))

            store.removeDoc(old)
            assertFalse(PageHistory.canUndo(oldId))
            val fresh = store.append(0, "New", listOf("new.jpg"))
            val page = store.pages(fresh)[0]
            assertFalse(PageHistory.undo(store, page.id))
            assertEquals(Store.FULL, store.pages(fresh)[0].corners)
        }
    }

    @Test
    fun undoLeavesAPageWhoseIdNowHoldsAnotherPhoto() {
        Store(RuntimeEnvironment.getApplication()).use { store ->
            val doc = store.append(0, "Swap", listOf("a.jpg"))
            val id = store.pages(doc)[0].id
            store.edit(store.pages(doc)[0].apply { filter = 2 })
            // the row now holds another photo without the store telling the history
            store.getWritableDatabase().execSQL("UPDATE pages SET file='b.jpg' WHERE id=?", arrayOf<Any>(id))

            PageHistory.undo(store, id)
            assertEquals(2, store.pages(doc)[0].filter)
            assertFalse(PageHistory.canUndo(id))
        }
    }
}
