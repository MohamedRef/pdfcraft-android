package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A deleted draft's id never names another draft (#1011): a PDF's `draft-<id>` link points at it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class StoreDocIdTest {
    @Test
    fun theNextIdIsAboveEveryIdEverUsed() {
        assertEquals(1L, Store.nextDocId(0, 0))
        assertEquals(8L, Store.nextDocId(7, 3))
        assertEquals(10L, Store.nextDocId(4, 9))
    }

    @Test
    fun deletingTheNewestDraftDoesNotHandItsIdToTheNextOne() {
        val app = RuntimeEnvironment.getApplication()
        Store(app).use { store ->
            val first = store.append(0, "First", listOf("a.jpg"))
            val newest = store.append(0, "Newest", listOf("b.jpg"))
            store.removeDoc(newest)
            val next = store.append(0, "Next", listOf("c.jpg"))
            assertTrue("$next must be above $newest", next > newest)
            val moved = store.moveToNew(first, listOf(store.pages(first).single().id), "Moved")
            assertTrue(moved > next)
        }
    }
}
