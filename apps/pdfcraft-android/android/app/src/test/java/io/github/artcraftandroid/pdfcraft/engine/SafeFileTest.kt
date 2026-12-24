package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeFileTest {
    private val dir = Files.createTempDirectory("safe").toFile()
    private val file = File(dir, "a.json")
    private fun n(f: SafeFile = SafeFile(file)): Int? = f.read { JSONObject(it).getInt("n") }

    @Test fun readsWhatWasWrittenAndNothingFromNoFile() {
        assertNull(n())
        SafeFile(file).write("""{"n":1}""")
        assertEquals(1, n())
        assertEquals(listOf("a.json", "a.json.bak"), dir.list()!!.sorted())
    }

    @Test fun aDamagedFileIsReadFromItsCopy() {
        for (damage in listOf("", """{"n":""", "\u0000\u0000\u0000")) {
            SafeFile(file).write("""{"n":2}""")
            file.writeText(damage)
            val next = SafeFile(file)
            assertEquals(2, n(next))
            next.write("""{"n":3}""")
            assertEquals(3, n())
        }
        assertFalse(File(dir, "a.json.damaged").exists())
    }

    @Test fun whatNeitherCopyCanReadIsSetAside() {
        file.writeText("""{"n":4""")
        val store = SafeFile(file)
        assertNull(n(store))
        store.write("""{"n":5}""")
        assertEquals(5, n())
        assertEquals("""{"n":4""", File(dir, "a.json.damaged").readText())
    }

    @Test fun theCopyHoldsNothingThatWasDeleted() {
        val store = SafeFile(file)
        store.write("""{"n":1,"private":"x"}""")
        store.write("""{"n":2}""")
        assertEquals(file.readText(), File(dir, "a.json.bak").readText())
    }

    @Test fun aFailedWriteLeavesTheFile() {
        val store = SafeFile(file)
        store.write("""{"n":1}""")
        File(dir, "a.json.tmp").mkdirs() // can't be opened for writing
        assertTrue(runCatching { store.write("""{"n":2}""") }.isFailure)
        assertEquals(1, n())
    }

    @Test fun deleteLeavesNoCopy() {
        val store = SafeFile(file)
        repeat(3) { store.write("""{"n":$it}""") }
        store.delete()
        assertNull(n())
        assertEquals(0, dir.list()!!.size)
    }

    @Test fun storesKeepTheirContentsThroughADamagedFile() {
        val cards = File(dir, "flashcards.json")
        val card = Flashcard(id = "1", deck = "u", deckName = "Book", page = 0, front = "f", back = "b")
        Flashcards(cards).put(card)
        Flashcards(cards).put(card.copy(id = "2"))
        cards.writeText("[")
        Flashcards(cards).put(card.copy(id = "3"))
        assertEquals(listOf("1", "2", "3"), Flashcards(cards).all().map { it.id })

        val lib = File(dir, "library.json")
        Library(lib).addCollection("Physics", null)
        Library(lib).addItem("u", "a.pdf", 1)
        lib.writeText("")
        Library(lib).addItem("v", "b.pdf", 2)
        assertEquals(listOf("u", "v"), Library(lib).load().items.map { it.uri })
        assertEquals(listOf("Physics"), Library(lib).load().collections.map { it.name })

        val recent = File(dir, "recent.json")
        val r = RecentFiles(recent)
        r.touch(RecentFile("u", "a.pdf", 1, 1, 1))
        r.touch(RecentFile("v", "b.pdf", 2, 1, 1))
        r.clear()
        assertTrue(RecentFiles(recent).list().isEmpty())
        assertFalse(File(dir, "recent.json.bak").exists())
    }
}
