package io.github.artcraftandroid.pdfcraft.engine

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.FileNotFoundException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What Share, Print, Combine and the like read for a file in Recent (#1245). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpenToReadTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val files = DocumentFiles(context)
    private val uri = Uri.parse("content://chat.app/files/7")
    private val documents = File(context.filesDir, "Documents")

    @Before fun clean() {
        documents.listFiles()?.forEach { it.deleteRecursively() }
    }

    private fun original(text: String) = shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { text.byteInputStream() }
    private fun refused(e: () -> Exception) = shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { throw e() }
    private fun ownCopy(text: String) = File(documents.listFiles()!!.single(), "Sent.pdf").writeText(text)
    private fun read() = files.openToRead(uri).use { it.readBytes().decodeToString() }

    @Test fun aChatAppsFileIsPdfCraftsCopyWithItsEdits() {
        original("as sent")
        files.markOneVisit(uri)
        ownCopy("with edits")
        assertEquals("with edits", read())
    }

    @Test fun aChatAppsFileIsReadAfterTheAccessEnded() {
        refused { SecurityException("Permission Denial") }
        files.markOneVisit(uri)
        ownCopy("kept")
        assertEquals("kept", read())
    }

    @Test fun changesOwedToTheOriginalAreRead() {
        original("before")
        files.markPendingWriteBack(uri)
        ownCopy("after")
        assertEquals("after", read())
    }

    @Test fun anyOtherFileIsItsOriginal() {
        original("original")
        assertEquals("original", read())
    }

    @Test fun aFailedCopyLeavesNothing() {
        refused { FileNotFoundException("gone") }
        val target = File(context.cacheDir, "out-1.pdf")
        assertThrows(Exception::class.java) { files.copyToRead(uri, target) }
        assertFalse(target.exists())
    }
}
