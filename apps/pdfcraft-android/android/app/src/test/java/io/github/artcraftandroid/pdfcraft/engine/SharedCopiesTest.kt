package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SharedCopiesTest {
    @get:Rule val temp = TemporaryFolder()

    private fun copies(vararg names: String): List<String> {
        val sources = names.mapIndexed { i, name ->
            temp.newFile("source$i.pdf").apply { writeText("page $i") } to name
        }
        val dir = temp.newFolder()
        val copies = stageSharedCopies(dir, sources)
        assertEquals(sources.size, copies.toSet().size)
        copies.forEachIndexed { i, file ->
            assertEquals(dir, file.parentFile)
            assertEquals("page $i", file.readText())
            assertEquals("page $i", sources[i].first.readText())
        }
        return copies.map(File::getName)
    }

    @Test fun repeatedNamesRespectEarlierNumbersAndCase() {
        assertEquals(
            listOf("report.pdf", "report (2).pdf", "Report (3).PDF", "report (4).pdf"),
            copies("report.pdf", "report (2).pdf", "Report.PDF", "report.pdf"),
        )
    }

    @Test fun namesAreUniqueAfterCleaning() {
        assertEquals(
            listOf("a_b.jpg", "a_b (2).jpg", "a_b (3).jpg", "a_b (4).jpg"),
            copies("a/b.jpg", "a:b.jpg", "a?b.jpg", "a_b.jpg"),
        )
    }

    @Test fun emptyAndDotNamesUseTheSourceName() {
        assertEquals(listOf("source0.pdf", "source1.pdf", "source2.pdf"), copies(" ", ".", ".."))
    }

    @Test fun exportsKeepTheirExtensionAndFilesWithoutOneCanRepeat() {
        val names = listOf("Lesson.csv", "Lesson.xfdf", "تصوير.png", "README")
        assertEquals(names + "README (2)", copies(*names.toTypedArray(), "README"))
    }

    @Test fun longNamesRespectTheByteLimitWithoutSplittingCharacters() {
        val stem = "ش".repeat(123) + "📄"
        val names = copies("$stem.pdf", "$stem.pdf", "$stem📄.pdf")
        assertEquals("$stem.pdf", names.first())
        for (name in names) {
            assertTrue(name.toByteArray().size <= 255)
            assertTrue(name.endsWith(".pdf"))
            assertEquals(name, String(name.toByteArray()))
        }
    }

    @Test fun attachmentNamesAreCheckedAndSharedUnderTheSameExtension() {
        assertEquals("fig_1.png", "fig/1.png ".cleanShareName())
        assertEquals("note.apk", "note.apk\u00a0".cleanShareName())
        assertEquals(".apk", ".apk".cleanShareName())
        assertEquals("", " .. ".cleanShareName())
    }

    @Test fun missingEntriesAndDirectoriesCannotBeHandedOutAsFiles() {
        val dir = temp.newFolder()
        for (source in listOf(temp.newFolder(), File(dir, "missing"))) {
            assertThrows(IOException::class.java) { stageSharedCopies(dir, listOf(source to "file.pdf")) }
        }
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun anExistingCopyIsNeverOverwritten() {
        val dir = temp.newFolder()
        val existing = File(dir, "a.pdf").apply { writeText("first") }
        val other = temp.newFile().apply { writeText("second") }
        assertThrows(IOException::class.java) { stageSharedCopies(dir, listOf(other to "a.pdf")) }
        assertEquals("first", existing.readText())
        assertEquals("second", other.readText())
    }

    @Test fun aTemporaryCopyIsMovedAndAnyOtherFileStays() {
        val mine = temp.newFile("out-1.pdf").apply { writeText("temporary") }
        val theirs = temp.newFile("book.pdf").apply { writeText("a person's file") }
        val copies = stageSharedCopies(temp.newFolder(), listOf(mine to "a.pdf", theirs to "b.pdf"), owned = setOf(mine))
        assertEquals(listOf("temporary", "a person's file"), copies.map { it.readText() })
        assertTrue(!mine.exists())
        assertTrue(theirs.exists())
    }
}
