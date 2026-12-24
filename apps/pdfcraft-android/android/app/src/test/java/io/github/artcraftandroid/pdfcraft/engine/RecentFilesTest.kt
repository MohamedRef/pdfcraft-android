package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Home's Recent list: newest first, what the reader set is kept, at most [RecentFiles.MAX] (#125). */
class RecentFilesTest {
    private fun recents() = RecentFiles(File(Files.createTempDirectory("recents").toFile(), "recent.json"))
    private fun entry(uri: String, opened: Long = 0) = RecentFile(uri, "$uri.pdf", opened, pages = 3, size = 100)

    @Test fun theLastOpenedComesFirstOnce() {
        val r = recents()
        r.touch(entry("a")); r.touch(entry("b")); r.touch(entry("a", opened = 5))
        assertEquals(listOf("a", "b"), r.list().map { it.uri })
        assertEquals(5L, r.list().first().opened)
    }

    @Test fun openingAgainKeepsTheStarReadingModeAndPlace() {
        val r = recents()
        r.touch(entry("a"))
        r.update("a") { it.copy(starred = true, reading = true, flowReading = true, lastX = 10f, lastY = 20f, lastZoom = 2f, layout = "two", panel = "closed:bookmarks") }
        r.touch(entry("a", opened = 9))
        val a = r.list().single()
        assertTrue(a.starred && a.reading && a.flowReading)
        assertEquals(listOf(10f, 20f, 2f), listOf(a.lastX, a.lastY, a.lastZoom))
        assertEquals("two", a.layout)
        assertEquals("closed:bookmarks", a.panel) // the tablet's side panel as it was left (#659)
    }

    @Test fun theListIsTrimmedToMax() {
        val r = recents()
        repeat(RecentFiles.MAX + 5) { r.touch(entry("u$it", opened = it.toLong())) }
        val list = r.list()
        assertEquals(RecentFiles.MAX, list.size)
        assertEquals("u${RecentFiles.MAX + 4}", list.first().uri)
    }

    @Test fun aStarredFileStaysHoweverManyAreOpenedAfterIt() {
        val r = recents()
        r.touch(entry("star")); r.touch(entry("plain"))
        r.update("star") { it.copy(starred = true, lastPage = 2) }
        repeat(RecentFiles.MAX + 5) { r.touch(entry("u$it", opened = it.toLong())) }
        val list = r.list()
        assertEquals(RecentFiles.MAX + 1, list.size)
        assertEquals("star", list.last().uri)
        assertEquals(2, list.last().lastPage)
        // without its star it leaves as any old one does
        r.setStarred(list.last(), emptySet(), false)
        assertEquals(RecentFiles.MAX, r.list().size)
    }

    @Test fun removeAndClear() {
        val r = recents()
        r.touch(entry("a")); r.touch(entry("b")); r.touch(entry("c"))
        r.remove(setOf("b"))
        assertEquals(listOf("c", "a"), r.list().map { it.uri })
        r.clear()
        assertTrue(r.list().isEmpty())
    }

    @Test fun aBrokenFileReadsAsEmptyAndEntriesWithoutUriAreSkipped() {
        val dir = Files.createTempDirectory("recents").toFile()
        File(dir, "bad.json").writeText("{oops")
        assertTrue(RecentFiles(File(dir, "bad.json")).list().isEmpty())
        File(dir, "mixed.json").writeText("""[{"name":"x"},{"uri":"content://ok","name":"ok.pdf"},7]""")
        assertEquals(listOf("content://ok"), RecentFiles(File(dir, "mixed.json")).list().map { it.uri })
    }

    @Test fun aDeviceFileCanBeStarredBeforeItIsOpened() {
        val r = recents()
        val file = entry("device").copy(pages = 0)
        r.setStarred(file, emptySet(), true)
        assertEquals(listOf(file.copy(starred = true)), r.list())
        r.touch(entry("device", 2))
        assertEquals(listOf(entry("device", 2).copy(starred = true)), r.list())
    }

    @Test fun removingAStarViaAnAliasPreservesTheOriginalReadingPosition() {
        val r = recents()
        val chat = entry("chat").copy(lastPage = 2, starred = true)
        val other = entry("other").copy(starred = true)
        r.touch(chat)
        r.touch(other)
        r.setStarred(entry("device"), setOf("chat"), false)
        assertEquals(listOf(other, chat.copy(starred = false)), r.list())
    }
}
