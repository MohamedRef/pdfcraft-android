package io.github.artcraftandroid.pdfcraft.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The camera's record of pages not yet in a scan (#1221). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CameraBatchTest {
    @get:Rule val temporary = TemporaryFolder()
    private lateinit var folder: File

    @Before fun setUp() { folder = temporary.newFolder("capture") }

    private fun photo(name: String) = File(folder, name).apply { writeBytes(byteArrayOf(1, 2, 3)) }

    private fun batch(vararg names: String): CameraBatch = CameraBatch.open(folder, null).also { b ->
        b.write(CameraBatch.Contents(CaptureScenes.BATCH, "portrait", true, names.map { CameraBatch.Page(photo(it), "crop-$it", "book-$it") }))
    }

    @Test fun aBatchLeftBehindIsFoundWithItsTrims() {
        val b = batch("page-1.jpg", "page-2.jpg")
        assertNull("a camera is still adding to it", CameraBatch.unfinished(folder))
        b.close()
        val found = CameraBatch.unfinished(folder)!!.read()!!
        assertEquals(listOf("crop-page-1.jpg", "crop-page-2.jpg"), found.pages.map { it.crop })
        assertEquals(CaptureScenes.BATCH, found.scene)
        assertTrue(found.extractText)
        val intent = CameraBatch.result(CameraBatch.unfinished(folder)!!, found)
        assertEquals(listOf("book-page-1.jpg", "book-page-2.jpg"), intent.getStringArrayListExtra(CaptureScenes.EXTRA_BOOK))
    }

    @Test fun aMissingPhotoTakesItsOwnTrimOnly() {
        val b = batch("page-1.jpg", "page-2.jpg", "page-3.jpg")
        b.close()
        File(folder, "page-2.jpg").delete()
        assertEquals(listOf("crop-page-1.jpg", "crop-page-3.jpg"), CameraBatch.unfinished(folder)!!.read()!!.pages.map { it.crop })
    }

    @Test fun savedAndDiscardedBatchesLeaveNothing() {
        batch("page-1.jpg").saved()
        assertEquals(0, folder.list()!!.size)
        batch("page-1.jpg").discarded()
        assertEquals(0, folder.list()!!.size)
    }

    @Test fun aRecordWithNoPhotosOrThatCannotBeReadIsRemoved() {
        batch("page-1.jpg").close()
        File(folder, "page-1.jpg").delete()
        File(folder, "batch-broken.json").writeText("{")
        assertNull(CameraBatch.unfinished(folder))
        assertEquals(0, folder.list()!!.size)
    }

    @Test fun onlyOldPhotosNoRecordNamesAreRemoved() {
        batch("page-1.jpg").close()
        val old = photo("page-old.jpg")
        val fresh = photo("page-new.jpg")
        val day = 24L * 3600 * 1000
        val now = System.currentTimeMillis()
        old.setLastModified(now - 2 * day)
        File(folder, "page-1.jpg").setLastModified(now - 2 * day)
        assertEquals(1, CameraBatch.removeOrphans(folder, now))
        assertFalse(old.exists())
        assertTrue(fresh.exists())
        assertTrue(File(folder, "page-1.jpg").exists())
    }
}
