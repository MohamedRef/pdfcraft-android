package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.engine.Flashcard
import io.github.artcraftandroid.pdfcraft.engine.Flashcards
import io.github.artcraftandroid.pdfcraft.engine.Library
import io.github.artcraftandroid.pdfcraft.engine.StudyStats
import io.github.artcraftandroid.pdfcraft.ui.home.FileRow
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AppDataBackupTest {
    @Test fun theBackupHoldsFlashcardsAndStudyTimeToo() {
        val dir = Files.createTempDirectory("backup").toFile()
        Library(File(dir, "library.json")).addCollection("Physics", null)
        Flashcards(File(dir, "flashcards.json")).put(Flashcard(id = "1", deck = "u", deckName = "Book", page = 0, front = "f", back = "b"))
        StudyStats(File(dir, "study.json")).record("u", "Book", 10, setOf(1), 1, 60_000, at = 1_700_000_000_000)
        val out = appDataBackup(dir, 5)
        assertEquals("Physics", out.getJSONObject("library").getJSONArray("collections").getJSONObject(0).getString("name"))
        assertEquals("f", out.getJSONArray("flashcards").getJSONObject(0).getString("front"))
        assertEquals("u", out.getJSONArray("study").getJSONObject(0).getString("uri"))
        assertFalse(out.has("notebooks"))
        assertEquals(5, out.getLong("time"))
    }

    @Test fun nameSearchKeepsItsOrders() {
        fun row(name: String, date: Long) = FileRow(name, name, null, "", date, 1, false) {}
        val rows = listOf(row("My math.pdf", 9), row("math B.pdf", 1), row("Math a.pdf", 5))
        fun names(sort: Int) = sortedMatches(rows, " math", sort).map { it.name }
        assertEquals(listOf("Math a.pdf", "math B.pdf", "My math.pdf"), names(0))
        assertEquals(listOf("Math a.pdf", "math B.pdf", "My math.pdf"), names(1))
        assertEquals(listOf("My math.pdf", "math B.pdf", "Math a.pdf"), names(2))
        assertEquals(listOf("math B.pdf", "Math a.pdf", "My math.pdf"), names(3))
        assertEquals(listOf("My math.pdf", "Math a.pdf", "math B.pdf"), names(4))
    }
}
