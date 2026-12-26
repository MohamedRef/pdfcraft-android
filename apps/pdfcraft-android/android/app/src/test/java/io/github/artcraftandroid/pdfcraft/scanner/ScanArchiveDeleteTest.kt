package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Saved scans named [titles], for tests of the Scanner tab; returns their ids. */
fun savedScans(context: Context, vararg titles: String): List<Long> =
    Store(context).use { store -> titles.map { store.append(0, it, listOf("$it.jpg")) } }

/** Deleting several saved scans at once (#1271). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ScanArchiveDeleteTest {
    @Test
    fun onlyTheChosenScansGo() {
        val app = RuntimeEnvironment.getApplication()
        val ids = savedScans(app, "Passport", "Invoice", "Lease")
        assertEquals(2, ScanArchive.delete(app, listOf(ids[0], ids[2])))
        assertEquals(listOf("Invoice"), ScanArchive.entries(app).map { it.title })
    }
}
