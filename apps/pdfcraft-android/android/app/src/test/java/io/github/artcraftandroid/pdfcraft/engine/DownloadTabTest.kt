package io.github.artcraftandroid.pdfcraft.engine

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DownloadTabTest {
    private val file = Uri.parse("content://media/external/file/13")
    private val saved = Uri.parse("content://com.android.providers.downloads.documents/document/1")

    @Test
    fun onlyMediaFilesCanMatchAndOnlyDownloadsCanBeTheTarget() {
        assertTrue(canMatchDownloadTab(file, SenderKind.OTHER))
        assertTrue(canMatchDownloadTab(Uri.parse("content://media/external_primary/downloads/15"), null))
        assertTrue(isDownloadsDocument(saved))
        assertFalse(isDownloadsDocument(file))
        assertFalse(canMatchDownloadTab(saved, null))
    }

    @Test
    fun chatFilesUnknownProvidersAndCollectionUrisStaySeparate() {
        assertFalse(canMatchDownloadTab(file, SenderKind.CHAT_OR_MAIL))
        for (value in listOf(
            "content://example.com/external/file/13", "content://media/external/file",
            "content://media/external/images/13", "content://media/external/file/13?other=1",
            "file:///external/file/13", "content://media/external/file/13/preview",
            "content://media/external/file/invalid", "content://media/internal/file/13",
        )) assertFalse(canMatchDownloadTab(Uri.parse(value), null))
        assertFalse(isDownloadsDocument(Uri.parse("content://example.com/document/1")))
        assertFalse(isDownloadsDocument(Uri.parse("content://com.android.providers.downloads.documents/tree/1")))
    }

    private fun id(device: Long = 4, inode: Long = 10, size: Long = 670, offset: Long = 0,
                   declared: Long = -1, regular: Boolean = true) =
        downloadIdentity(regular, device, inode, size, offset, declared)

    @Test
    fun sameSizeCannotIdentifyTwoFilesAndInodesAreScopedToTheDevice() {
        assertEquals(id(), id(declared = 670))
        assertNotEquals(id(), id(inode = 11))
        assertNotEquals(id(), id(device = 5))
        assertNotEquals(id(), id(size = 671))
    }

    @Test
    fun rangesStreamsAndUnknownIdentitiesAreRejected() {
        assertNull(id(offset = 1))
        assertNull(id(declared = 669))
        assertNull(id(regular = false))
        assertNull(id(inode = 0))
        assertNull(id(device = 0))
        assertNull(id(size = 0))
    }

    private class Handle(val uri: Uri) : java.io.Closeable {
        var closed = false
        override fun close() { closed = true }
    }

    @Test
    fun savedDocumentsStayOpenUntilTheIncomingFileIsCompared() {
        val second = Uri.parse("content://com.android.providers.downloads.documents/document/2")
        val handles = mutableListOf<Handle>()
        val result = matchingDownloadTab(file, listOf(saved, second), { uri ->
            assertTrue(handles.none { it.closed })
            Handle(uri).also(handles::add)
        }) { if (it.uri == second) id(inode = 12) else id() }
        assertEquals(saved, result)
        assertEquals(listOf(saved, second, file), handles.map { it.uri })
        assertTrue(handles.all { it.closed })
    }

    @Test
    fun ambiguousMissingAndExcessiveCandidatesFallBackAndCloseHandles() {
        val second = Uri.parse("content://com.android.providers.downloads.documents/document/2")
        val handles = mutableListOf<Handle>()
        val open = { uri: Uri -> Handle(uri).also(handles::add) }
        assertNull(matchingDownloadTab(file, emptyList(), open) { id() })
        assertNull(matchingDownloadTab(file, List(9) { saved }, open) { id() })
        assertTrue(handles.isEmpty())
        assertNull(matchingDownloadTab(file, listOf(saved, second), open) { id() })
        assertNull(matchingDownloadTab(file, listOf(saved), open) { if (it.uri == file) id(device = 7) else id() })
        assertNull(matchingDownloadTab(file, listOf(saved, second), { if (it == second) null else open(it) }) { id() })
        assertTrue(handles.all { it.closed })
    }

    @Test
    fun providerExceptionReleasesAlreadyOpenedFiles() {
        val handles = mutableListOf<Handle>()
        val failure = runCatching {
            matchingDownloadTab(file, listOf(saved), { uri ->
                if (uri == file) throw SecurityException()
                Handle(uri).also(handles::add)
            }) { id() }
        }
        assertTrue(failure.exceptionOrNull() is SecurityException)
        assertTrue(handles.single().closed)
    }
}
