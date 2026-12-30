package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reader's bookmarks survive a restart, and one bad entry doesn't lose the rest (#125). */
class UserBookmarksTest {
    private fun file(json: String? = null): File =
        File(Files.createTempDirectory("bookmarks").toFile(), "bookmarks.json").also { f -> json?.let { f.writeText(it) } }

    @Test fun bookmarksAreReadSortedByPage() {
        val f = file("""{"a":[{"name":"Late","page":9},{"name":"Early","page":2}]}""")
        assertEquals(listOf(UserBookmark("Early", 2), UserBookmark("Late", 9)), UserBookmarks(f).list("a"))
    }

    @Test fun aMalformedDocumentEntryDoesNotHideTheOthers() {
        val f = file("""{"broken":"not a list","good":[{"name":"Intro","page":0}],"also":[{"name":"End","page":4},"junk"]}""")
        val b = UserBookmarks(f)
        assertEquals(listOf(UserBookmark("Intro", 0)), b.list("good"))
        assertEquals(listOf(UserBookmark("End", 4)), b.list("also"))
        assertTrue(b.list("broken").isEmpty())
    }

    @Test fun anUnreadableFileStartsEmpty() {
        assertTrue(UserBookmarks(file("{not json")).list("a").isEmpty())
        assertTrue(UserBookmarks(file()).list("a").isEmpty())
    }

    @Test fun renameMoveAndRemoveAreSavedForTheNextStart() {
        val f = file("""{"a":[{"name":"One","page":1},{"name":"Two","page":2}]}""")
        val b = UserBookmarks(f)
        b.rename("a", UserBookmark("One", 1), "First")
        b.remove("a", UserBookmark("Two", 2))
        b.move("a", "renamed")
        val again = UserBookmarks(f)
        assertTrue(again.list("a").isEmpty())
        assertEquals(listOf(UserBookmark("First", 1)), again.list("renamed"))
        assertTrue(again.has("renamed", 1))
        again.clear("renamed")
        assertTrue(UserBookmarks(f).list("renamed").isEmpty())
    }

    private val five = listOf(11u, 12u, 13u, 14u, 15u)
    private fun moved(marks: List<UserBookmark>, before: List<UInt>, after: List<UInt>, lost: Map<UInt, UserBookmark> = emptyMap()) =
        followPages(marks, before, after, lost) { "Page ${it + 1}" }

    @Test fun aBookmarkGoesWhereItsPageGoes() {
        val marks = listOf(UserBookmark("Page 3", 2), UserBookmark("Exam", 3))
        // a page put in before them, then the last page moved to the front
        assertEquals(listOf(UserBookmark("Page 4", 3), UserBookmark("Exam", 4)), moved(marks, five, listOf(20u) + five).first)
        assertEquals(listOf(UserBookmark("Page 1", 0), UserBookmark("Exam", 4)), moved(marks, five, listOf(13u, 11u, 12u, 15u, 14u)).first)
    }

    @Test fun aDeletedPagesBookmarkComesBackWithUndo() {
        val marks = listOf(UserBookmark("Page 2", 1), UserBookmark("Exam", 3))
        val without = listOf(11u, 13u, 14u, 15u)
        val (kept, lost) = moved(marks, five, without)
        assertEquals(listOf(UserBookmark("Exam", 2)), kept)
        assertEquals(mapOf(12u to UserBookmark("Page 2", 1)), lost)
        // another edit in between doesn't lose it
        val (still, waiting) = moved(kept, without, listOf(15u) + without.dropLast(1), lost)
        assertEquals(lost, waiting)
        val (back, none) = moved(still, listOf(15u) + without.dropLast(1), five, waiting)
        assertEquals(marks.toSet(), back.toSet())
        assertTrue(none.isEmpty())
    }

    @Test fun aPageReplacedInItsPlaceKeepsTheBookmark() {
        val marks = listOf(UserBookmark("Page 2", 1))
        assertEquals(marks, moved(marks, five, listOf(11u, 30u, 13u, 14u, 15u)).first)
        // nothing known of the pages: nothing is moved or lost
        assertEquals(marks, moved(marks, five, emptyList()).first)
        assertEquals(marks, moved(marks, emptyList(), five).first)
    }

    @Test fun followedBookmarksAreSaved() {
        val f = file("""{"a":[{"name":"Exam","page":3}]}""")
        UserBookmarks(f).follow("a", five, five.drop(1), emptyMap()) { "Page ${it + 1}" }
        assertEquals(listOf(UserBookmark("Exam", 2)), UserBookmarks(f).list("a"))
    }
}
