package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import java.nio.file.Files
import java.time.ZoneOffset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A renamed file has a new address: what is kept for it under the old one goes with it. */
class RenamedFileTest {
    private val dir: File = Files.createTempDirectory("renamed").toFile()
    private val old = "content://tree/Old.pdf"
    private val new = "content://tree/New.pdf"

    @After fun tidy() { dir.deleteRecursively() }

    @Test fun theCardsStayInTheFilesDeck() {
        val cards = Flashcards(File(dir, "cards.json"))
        cards.putAll(listOf(Flashcard("1", old, "Old.pdf", "f", "b", memory = Memory(2.0, 5.0)), Flashcard("2", "other", "Other.pdf", "f", "b"), Flashcard("3", new, "New.pdf", "f", "b")))
        cards.moveDeck(old, new, "New.pdf")
        assertEquals(setOf("1", "3"), cards.deck(new).map { it.id }.toSet())
        assertEquals(setOf("New.pdf"), cards.deck(new).map { it.deckName }.toSet())
        assertEquals(Memory(2.0, 5.0), cards.deck(new).first { it.id == "1" }.memory)
        assertEquals(emptyList<Flashcard>(), cards.deck(old))
        assertEquals("Other.pdf", cards.deck("other").single().deckName)
    }

    @Test fun aFileThatKeepsItsAddressGetsTheNewNameOnItsCards() {
        val cards = Flashcards(File(dir, "cards.json"))
        cards.put(Flashcard("1", old, "Old.pdf", "f", "b"))
        cards.moveDeck(old, old, "New.pdf")
        assertEquals("New.pdf", cards.deck(old).single().deckName)
    }

    @Test fun theReadingTimeGoesOnInOneRecord() {
        val stats = StudyStats(File(dir, "study.json")) { ZoneOffset.UTC }
        stats.record(old, "Old.pdf", 10, setOf(0, 1), 1, 60_000, DAY_MS, path = "/storage/Books/Old.pdf")
        stats.move(old, new, "Old.pdf", "New.pdf")
        // opened again: the record of the new path is found, not a second one started
        stats.record(new, "New.pdf", 10, setOf(2), 2, 30_000, 2 * DAY_MS, path = "/storage/Books/New.pdf")
        val one = stats.all().single()
        assertEquals(new, one.uri)
        assertEquals("New.pdf", one.name)
        assertEquals(90_000L, one.activeMs)
        assertEquals(setOf(0, 1, 2), one.pagesSeen)
        assertEquals("/storage/Books/New.pdf", one.path)
    }

    @Test fun readingTimeAlreadyUnderTheNewAddressIsAddedTo() {
        val stats = StudyStats(File(dir, "study.json")) { ZoneOffset.UTC }
        stats.record(old, "Old.pdf", 10, setOf(0), 0, 60_000, DAY_MS)
        stats.record(new, "New.pdf", 10, setOf(5), 5, 30_000, 2 * DAY_MS)
        stats.move(old, new, "Old.pdf", "New.pdf")
        assertEquals(90_000L, stats.all().single().activeMs)
        assertEquals(5, stats.get(new)!!.lastPage)
        stats.move("nothing", "nowhere", "a", "b")
        assertEquals(1, stats.all().size)
        stats.move(new, new, "New.pdf", "Newer.pdf")
        assertEquals("Newer.pdf", stats.get(new)!!.name)
        assertEquals(90_000L, stats.get(new)!!.activeMs)
    }

    @Test fun aNotebookStaysANotebook() {
        val books = Notebooks(File(dir, "notebooks.json"))
        books.put(old, NotebookPage.User("Lined.pdf"))
        books.move(old, new)
        assertEquals(NotebookPage.User("Lined.pdf"), books.get(new))
        assertNull(books.get(old))
        books.move(new, new)
        assertEquals(NotebookPage.User("Lined.pdf"), books.get(new))
    }

    @Test fun theLectureRecordingsGoWithTheFile() {
        val lectures = Lectures(File(dir, "lectures"))
        lectures.put(old, Lecture("lecture-1", 1, 10, listOf(LectureMark("c", 0, 5))))
        lectures.put(new, Lecture("lecture-2", 2, 10, emptyList()))
        lectures.move(old, new)
        assertEquals(listOf("lecture-2", "lecture-1"), lectures.list(new).map { it.id })
        assertEquals("c", lectures.list(new).last().marks.single().comment)
        assertEquals(emptyList<Lecture>(), lectures.list(old))
        lectures.move(new, new)
        assertEquals(2, lectures.list(new).size)
    }
}
