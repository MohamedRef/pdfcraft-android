package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.ui.home.FileRow
import io.github.artcraftandroid.pdfcraft.engine.RecentFile
import org.junit.Assert.assertEquals
import org.junit.Test

/** Recent and Search list a file once, though Recent kept an old address of it that can't open (#712). */
class EachFileOnceTest {
    private fun row(key: String, size: Long, name: String = "PdfCraft-test-sample.pdf") = FileRow(key, name, null, "Downloads", 0L, size, false) {}

    // the address 0.0.41 opened the file at, whose access was lost (#705), and the one it has now
    private val old = row("content://com.android.providers.downloads.documents/document/raw%3A%2Fstorage%2Femulated%2F0%2FDownload%2FPdfCraft-test-sample.pdf", 10_900)
    private val current = row("content://com.android.providers.downloads.documents/document/msf%3A524", 210_500)
    private val onDevice = row("content://com.android.externalstorage.documents/tree/primary%3ADownload/document/primary%3ADownload%2FPdfCraft-test-sample.pdf", 210_500)

    @Test
    fun filesOfIdenticalNameAndSizeAtDifferentProvidersSurviveSearch() {
        val cloud = row("content://cloud.example/7", onDevice.size)
        val other = row("content://other.example/7", onDevice.size)
        val rows = listOf(onDevice, cloud, other)
        assertEquals(rows, filesMatching(rows + cloud, "sample", emptySet()))
    }

    @Test
    fun searchListsTheFileOnce() {
        // Home › Search said "2 results on this device" for the one file in Download: the old
        // entry has the size the file had then, so name and size did not tell it was the same
        val rows = listOf(onDevice) + eachFileOnce(listOf(current, old), setOf(old.key))
        assertEquals(listOf(onDevice), filesMatching(rows, "test-sample", setOf(old.key)))
    }

    @Test
    fun recentListsTheFileOnce() {
        assertEquals(listOf(current), eachFileOnce(listOf(current, old), setOf(old.key)))
    }

    @Test
    fun searchDropsTheOldEntryBesideTheFileOnTheDeviceAlone() {
        assertEquals(listOf(onDevice), filesMatching(listOf(onDevice, old), "sample", setOf(old.key)))
    }

    @Test
    fun anEntryThatCannotOpenStaysWhenNoOtherRowHasItsName() {
        // opening it says the access was lost and how to open the file again
        assertEquals(listOf(old), eachFileOnce(listOf(old), setOf(old.key)))
        assertEquals(listOf(old), filesMatching(listOf(row("content://other/1", 5, name = "Other.pdf"), old), "test-sample", setOf(old.key)))
    }

    @Test
    fun twoFilesOfOneNameThatBothOpenStay() {
        val elsewhere = row("content://com.android.externalstorage.documents/document/primary%3ADocuments%2FPdfCraft-test-sample.pdf", 4_200)
        assertEquals(listOf(current, elsewhere), eachFileOnce(listOf(current, elsewhere), emptySet()))
        assertEquals(listOf(current, elsewhere), filesMatching(listOf(current, elsewhere), "test-sample", emptySet()))
    }

    private val chat = RecentFile("content://chat.example/7", onDevice.name, 1, 3, onDevice.size, starred = true)

    @Test fun aStarFromAnotherAddressFollowsTheOnlyMatchingDeviceRow() {
        val stars = DeviceStars(listOf(chat), mapOf(chat.uri to ("/data/app/copy" to "Chat")))
        stars.count(onDevice.key, onDevice.name, onDevice.size)
        assertEquals(setOf(chat.uri), stars.sources(onDevice.key, null, onDevice.name, onDevice.size))
        assertEquals(emptySet<String>(), stars.sources("other", null, onDevice.name, onDevice.size + 1))
    }

    @Test fun aNameAndSizeCollisionDoesNotStarBothCopies() {
        val stars = DeviceStars(listOf(chat), emptyMap())
        repeat(2) { stars.count("row", chat.name, chat.size) }
        assertEquals(emptySet<String>(), stars.sources(onDevice.key, null, chat.name, chat.size))
        assertEquals(setOf(chat.uri), stars.sources(chat.uri, null, chat.name, chat.size))
    }

    @Test fun aDeviceFileThatChangedSizeDoesNotStarTheOldCopy() {
        val stars = DeviceStars(listOf(chat), emptyMap())
        stars.count(chat.uri, chat.name, chat.size + 1)
        stars.count("old", chat.name, chat.size)
        assertEquals(setOf(chat.uri), stars.sources(chat.uri, null, chat.name, chat.size + 1))
        assertEquals(emptySet<String>(), stars.sources("old", null, chat.name, chat.size))
    }

    @Test fun aKnownPathWinsOverANameAndSizeMatch() {
        val path = "/storage/emulated/0/Download/sample.pdf"
        val stars = DeviceStars(listOf(chat), mapOf(chat.uri to (path to "Download")))
        stars.count("row", chat.name, chat.size)
        assertEquals(emptySet<String>(), stars.sources("card", "/storage/card/sample.pdf", chat.name, chat.size))
        assertEquals(setOf(chat.uri), stars.sources("device", path, chat.name, chat.size + 1))
    }

    @Test fun ambiguousRecentEntriesAndUnknownLengthsDoNotTransferStars() {
        for (entries in listOf(listOf(chat, chat.copy(uri = "other", starred = false)), listOf(chat.copy(size = 0)), listOf(chat.copy(starred = false)))) {
            val stars = DeviceStars(entries, emptyMap())
            val file = entries.first()
            stars.count("device", file.name, file.size)
            assertEquals(emptySet<String>(), stars.sources("device", null, file.name, file.size))
        }
    }
}
