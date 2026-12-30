package io.github.artcraftandroid.pdfcraft.engine

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Serves the files of a folder by their last path segment, as a storage provider does. */
class FolderProvider : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(File(context!!.cacheDir, "provider/${uri.lastPathSegment}"), ParcelFileDescriptor.parseMode(mode))
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?) = null
    override fun getType(uri: Uri) = "application/pdf"
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}

/** A save never writes over what another app put in the file (#1319), and one file is known by several addresses (#1320). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OriginalChangedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val files = DocumentFiles(context)
    private val folder = File(context.cacheDir, "provider")
    private val picked = Uri.parse("content://picker.test/storage/emulated/0/Download/book.pdf")
    private val managed = Uri.parse("content://manager.test/device_storage/0/Download/book.pdf")
    private val original = File(folder, "book.pdf")
    private val working = File(context.cacheDir, "working.pdf")

    @Before fun setUp() {
        folder.deleteRecursively()
        folder.mkdirs()
        File(context.filesDir, "Documents").listFiles()?.forEach { it.deleteRecursively() }
        for (authority in listOf("picker.test", "manager.test")) Robolectric.buildContentProvider(FolderProvider::class.java).create(authority)
        original.writeText(pdf("as opened"))
        working.writeText(pdf("as opened, with my strokes"))
    }

    private fun pdf(text: String) = "%PDF-1.7\n$text\n%%EOF\n"

    @Test fun anUnchangedOriginalGetsTheChanges() {
        val opened = files.originalPrint(picked)
        assertNotNull(opened)
        files.markPendingWriteBack(picked, working, opened)
        val now = files.writeOriginal(picked, opened) { files.writeBack(working, picked) }
        assertEquals(working.readText(), original.readText())
        assertEquals(files.originalPrint(picked), now)
        assertFalse(files.hasPendingWriteBack(picked))
        assertNull(files.owedOriginalPrint(picked))
    }

    @Test fun anotherAppsChangesAreNotWrittenOver() {
        val opened = files.originalPrint(picked)
        files.markPendingWriteBack(picked, working, opened)
        original.writeText(pdf("changed on the computer"))
        assertThrows(ChangedElsewhereException::class.java) { files.writeOriginal(picked, opened) { files.writeBack(working, picked) } }
        assertEquals(pdf("changed on the computer"), original.readText())
        // PdfCraft's changes stay owed, and a later visit still knows why
        assertTrue(files.hasPendingWriteBack(picked))
        assertTrue(originalChanged(files.owedOriginalPrint(picked), files.originalPrint(picked)))
    }

    @Test fun aChangeThatKeepsTheLengthIsSeen() {
        val opened = files.originalPrint(picked)
        original.writeText(pdf("AS OPENED"))
        assertTrue(originalChanged(opened, files.originalPrint(picked)))
    }

    @Test fun anOriginalPdfCraftItselfDamagedIsWrittenAgain() {
        val opened = files.originalPrint(picked)
        files.markPendingWriteBack(picked, working, opened)
        assertThrows(IOException::class.java) {
            files.writeOriginal(picked, opened) { original.writeText("%PDF-1.7 half"); throw IOException("ENOSPC (No space left on device)") }
        }
        // nothing says another app did it: the recovery copy may go over it
        assertNull(files.owedOriginalPrint(picked))
        files.writeOriginal(picked, files.owedOriginalPrint(picked)) { files.writeBack(working, picked) }
        assertEquals(working.readText(), original.readText())
    }

    @Test fun oneFileUnderTwoAddressesIsOneTab() {
        val other = "content://picker.test/storage/emulated/0/Documents/other.pdf"
        assertEquals(picked, files.sameFileAmong(managed, listOf(other, picked.toString())))
    }

    @Test fun aCopyOfAFileIsAnotherFile() {
        File(folder, "copy.pdf").writeText(original.readText())
        assertNull(files.sameFileAmong(Uri.parse("content://manager.test/device_storage/0/Download/copy.pdf"), listOf(picked.toString())))
    }

    @Test fun aChatAppsFileKeepsItsOwnCopy() {
        files.markOneVisit(managed)
        assertNull(files.sameFileAmong(managed, listOf(picked.toString())))
    }
}
