package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {
    private fun <T> withDir(f: (File) -> T): T {
        val dir = Files.createTempDirectory("lib").toFile()
        try { return f(dir) } finally { dir.deleteRecursively() }
    }

    @Test
    fun nestedCollectionsHoldFilesWithoutMovingThem() = withDir { dir ->
        val lib = Library(File(dir, "library.json"))
        lib.addCollection("Semester 1", null, id = "s1")
        lib.addCollection("Biology", "s1", id = "bio")
        lib.addCollection("Exam", null, id = "exam")
        lib.addItem("content://a", "Krebs.pdf", 1, collection = "bio")
        lib.addItem("content://a", "Krebs.pdf", 2, collection = "exam")
        lib.addItem("content://b", "Loose.pdf", 3)
        val d = lib.load()
        assertEquals(setOf("bio", "exam"), d.item("content://a")!!.collections)
        // a file in a sub-collection is in its parent too
        assertEquals(listOf("content://a"), d.itemsIn("s1").map { it.uri })
        assertEquals(listOf("Semester 1", "Biology"), d.path("bio").map { it.name })
        assertEquals(2, d.items.size)
        // deleting a collection deletes those under it, never the files
        val after = lib.deleteCollection("s1")
        assertEquals(listOf("exam"), after.collections.map { it.id })
        assertEquals(setOf("exam"), after.item("content://a")!!.collections)
        assertEquals(2, after.items.size)
    }

    @Test
    fun tagsColoursAndDanglingParentsSurviveTheFile() = withDir { dir ->
        val lib = Library(File(dir, "library.json"))
        lib.addItem("content://a", "A.pdf", 1)
        lib.setItem("content://a") { it.copy(tags = setOf(Library.cleanTag("#exam"), Library.cleanTag("  week   3 ")), color = 0xE53935) }
        val d = Library(File(dir, "library.json")).load()
        assertEquals(setOf("exam", "week 3"), d.item("content://a")!!.tags)
        assertEquals(0xE53935, d.item("content://a")!!.color)
        assertEquals(listOf("exam", "week 3"), d.allTags())
        val broken = LibraryData.fromJson(LibraryData(listOf(LibraryCollection("x", "X", parent = "gone"))).toJson())
        assertNull(broken.collection("x")!!.parent)
    }

    @Test
    fun findsAWordOnPage37Of50DocumentsQuickly() = withDir { dir ->
        val index = LibraryIndex(File(dir, "index"))
        val filler = "Lorem ipsum dolor sit amet, consectetur adipiscing elit. ".repeat(40)
        for (d in 0 until 50) {
            val pages = (0 until 60).map { p -> if (d == 23 && p == 36) "$filler The Krebs cycle makes ATP. $filler" else filler }
            index.put(IndexedDoc("content://doc$d", "Doc $d.pdf", "1:1", pages, comments = listOf(Triple(2, "check the Krebs table", d == 7))))
        }
        val t0 = System.nanoTime()
        val hits = index.search("krebs CYCLE", null)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("search took $ms ms", ms < 1000)
        val text = hits.single { it.kind == HitKind.Text }
        assertEquals("content://doc23", text.uri)
        assertEquals(36, text.page)
        assertEquals("krebs cycle", SearchFold.query(text.snippet.substring(text.start, text.start + text.length)))
        // comments are found and named as comments
        val comments = index.search("krebs table", null)
        assertEquals(50, comments.size)
        assertTrue(comments.all { it.kind == HitKind.Comment && it.page == 2 })
        assertEquals(1, index.get("content://doc7")!!.unresolvedComments)
    }

    // #1228: the index is searched as a reader spells, and the snippet marks the words as written
    @Test
    fun findsArabicInsideDocumentsHoweverItIsWritten() = withDir { dir ->
        val index = LibraryIndex(File(dir, "index"))
        index.put(IndexedDoc("content://a", "مُذَكِّرة.pdf", "1", listOf("صفحة", "قرأ أحمدُ كِتَابًا\nجديدًا"), outline = listOf(1 to "الفَصْل الأوّل")))
        val text = index.search("احمد كتابا جديدا", null).single()
        assertEquals(HitKind.Text, text.kind)
        assertEquals(1, text.page)
        assertEquals("أحمدُ كِتَابًا جديدًا", text.snippet.substring(text.start, text.start + text.length))
        assertEquals(HitKind.Name, index.search("مذكره", null).single().kind)
        assertEquals(HitKind.Outline, index.search("الفصل الاول", null).single().kind)
    }

    @Test
    fun indexIsBoundedAndCanBeWiped() = withDir { dir ->
        val index = LibraryIndex(File(dir, "index"), maxChars = 100)
        index.put(IndexedDoc("content://a", "A", "s", listOf("x".repeat(80), "y".repeat(80))))
        assertEquals(100, index.get("content://a")!!.pages.sumOf { it.length })
        assertTrue(index.has("content://a", "s"))
        index.retain(emptySet())
        assertNull(index.get("content://a"))
        index.put(IndexedDoc("content://b", "B", "s", listOf("z")))
        index.wipe()
        assertEquals(0, index.sizeBytes())
    }

    // #1230: with a phone full of PDFs, a search reads whole only the documents that have the words
    @Test
    fun aSearchReadsOnlyTheKeysOfDocumentsWithoutTheWords() = withDir { dir ->
        val folder = File(dir, "index")
        val index = LibraryIndex(folder)
        for (k in 0 until 6) index.put(IndexedDoc("content://$k", "Doc $k.pdf", "s", List(5) { if (k % 2 == 0) "the Krebs\ncycle" else "nothing" }))
        // a document without the words is not opened: its text could even be damaged
        folder.listFiles { f -> f.extension == "json" }!!.filter { "nothing" in it.readText() }.forEach { it.writeText("{") }
        val hits = index.search("krebs cycle", listOf("content://4", "content://1", "content://0"), perDoc = 2)
        assertEquals(listOf("content://4", "content://4", "content://0", "content://0"), hits.map { it.uri })
        assertEquals(listOf(0, 1, 0, 1), hits.map { it.page })
        assertTrue(index.search("krebs", null, active = { false }).isEmpty())
        // words are not found across two pages, nor in a signature
        assertTrue(index.search("cycle the", null).isEmpty())
    }

    @Test
    fun anIndexFromBeforeKeyFilesIsKept() = withDir { dir ->
        val folder = File(dir, "index")
        val index = LibraryIndex(folder)
        index.put(IndexedDoc("content://a", "A.pdf", "10:1", listOf("Krebs")))
        folder.listFiles { f -> f.extension == "key" }!!.single().delete()
        assertEquals(1, index.search("krebs", null).size)
        assertTrue(!index.has("content://a", "10:2"))
        assertTrue(index.has("content://a", "10:1"))
        assertEquals(1, folder.listFiles { f -> f.extension == "key" }!!.size)
    }

    @Test
    fun aFileThatCannotBeIndexedWaitsUntilItChanges() = withDir { dir ->
        val index = LibraryIndex(File(dir, "index"))
        index.put(IndexedDoc("content://a", "A.pdf", "10:1", listOf("Krebs")))
        index.skip("content://a", "11:2")
        assertTrue(index.has("content://a", "11:2"))
        assertTrue(!index.has("content://a", "12:3"))
        assertTrue(index.search("krebs", null).isEmpty())
        assertTrue(index.search("krebs", listOf("content://a")).isEmpty())
        index.retain(setOf("content://a"))
        assertTrue(index.has("content://a", "11:2"))
        index.remove("content://a")
        assertTrue(!index.has("content://a", "11:2"))
    }

    // keys are searched as bytes, a piece at a time: the words are found wherever the pieces are cut
    @Test
    fun wordsAreFoundAnywhereInALongDocument() = withDir { dir ->
        val index = LibraryIndex(File(dir, "index"))
        val filler = "قلم abc ".repeat(20_000)
        val bytes = 64 * 1024
        for (word in listOf("كتاب", "zebra", "قق")) {
            var start = 0
            var size = 0
            while (size < bytes - 60) size += filler[start++].toString().toByteArray().size
            for (at in listOf(0, filler.length) + (start..start + 40)) {
                val text = filler.substring(0, at) + word + filler.substring(at)
                index.put(IndexedDoc("u", "n", "s", listOf(text)))
                assertEquals("$word at $at", 1, index.search(word, listOf("u")).size)
            }
            index.put(IndexedDoc("u", "n", word, listOf(filler)))
            // neither in the text nor found in the signature
            assertEquals(0, index.search(word, listOf("u")).size)
        }
    }

    // #912: a renamed file keeps its collections, tags and category
    @Test
    fun aRenamedFileKeepsItsPlaceInTheLibrary() = withDir { dir ->
        val lib = Library(File(dir, "library.json"))
        lib.addCollection("Exams", null, id = "ex")
        lib.addItem("file:///s/Download/100.pdf", "100.pdf", 1L, collection = "ex")
        lib.setItem("file:///s/Download/100.pdf") { it.copy(tags = setOf("math"), category = "study", path = "/storage/emulated/0/Download/100.pdf") }
        lib.moveItem("file:///s/Download/100.pdf", "file:///s/Download/Plan.pdf", "100.pdf", "Plan.pdf")
        val d = lib.load()
        assertNull(d.item("file:///s/Download/100.pdf"))
        val moved = d.item("file:///s/Download/Plan.pdf")!!
        assertEquals("Plan.pdf", moved.name)
        assertEquals(setOf("ex"), moved.collections)
        assertEquals(setOf("math"), moved.tags)
        assertEquals("study", moved.category)
        assertEquals("/storage/emulated/0/Download/Plan.pdf", moved.path)
        // a MediaStore file keeps its address: only the name changes
        lib.moveItem("file:///s/Download/Plan.pdf", "file:///s/Download/Plan.pdf", "Plan.pdf", "Plan 2.pdf")
        assertEquals("Plan 2.pdf", lib.load().item("file:///s/Download/Plan.pdf")!!.name)
    }

    /** The Library's orders (#1407). */
    @Test fun filesAreOrderedByNameDateAddedOrLastOpened() {
        val items = listOf(LibraryItem("u1", "beta.pdf", added = 30), LibraryItem("u2", "Alpha.pdf", added = 10), LibraryItem("u3", "gamma.pdf", added = 20))
        fun order(sort: io.github.artcraftandroid.pdfcraft.ui.home.LibrarySort) =
            io.github.artcraftandroid.pdfcraft.ui.home.sortedLibrary(items, sort, mapOf("u3" to 5L)).map { it.uri }
        assertEquals(listOf("u2", "u1", "u3"), order(io.github.artcraftandroid.pdfcraft.ui.home.LibrarySort.Name))
        assertEquals(listOf("u1", "u3", "u2"), order(io.github.artcraftandroid.pdfcraft.ui.home.LibrarySort.Added))
        // the ones Recent no longer knows come after, by name
        assertEquals(listOf("u3", "u2", "u1"), order(io.github.artcraftandroid.pdfcraft.ui.home.LibrarySort.Opened))
    }
}
