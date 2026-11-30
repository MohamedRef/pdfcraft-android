package io.github.artcraftandroid.pdfcraft.ui

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test

/** #958: a case-only rename must never replace a different file on case-sensitive storage. */
class CaseRenameTest {
    private fun <T> inTempDir(block: (File) -> T): T {
        val dir = Files.createTempDirectory("pdfcraft-rename").toFile()
        try { return block(dir) } finally { dir.deleteRecursively() }
    }

    @Test fun refusesAnotherFileThatDiffersOnlyInCase() = inTempDir { dir ->
        val lower = File(dir, "a.pdf").apply { writeBytes(byteArrayOf(1)) }
        val upper = File(dir, "A.pdf")
        // only meaningful where the storage is case-sensitive (the CI's Linux, ext4/f2fs on phones)
        assumeFalse(upper.exists())
        upper.writeBytes(byteArrayOf(2))
        assertFalse(canRenameOnto(lower, upper))
        assertFalse(canRenameOnto(upper, lower))
        assertArrayEquals(byteArrayOf(2), upper.readBytes())
    }

    @Test fun allowsANewCaseWhenNoOtherFileHasIt() = inTempDir { dir ->
        val lower = File(dir, "a.pdf").apply { writeBytes(byteArrayOf(1)) }
        assertTrue(canRenameOnto(lower, File(dir, "A.pdf")))
    }

    @Test fun allowsTheSameFileUnderItsOwnName() = inTempDir { dir ->
        val f = File(dir, "a.pdf").apply { writeBytes(byteArrayOf(1)) }
        assertTrue(canRenameOnto(f, File(dir, "a.pdf")))
    }

    @Test fun refusesAnyOtherExistingFile() = inTempDir { dir ->
        val f = File(dir, "a.pdf").apply { writeBytes(byteArrayOf(1)) }
        val other = File(dir, "b.pdf").apply { writeBytes(byteArrayOf(2)) }
        assertFalse(canRenameOnto(f, other))
    }

    @Test fun allowsAFreeName() = inTempDir { dir ->
        val f = File(dir, "a.pdf").apply { writeBytes(byteArrayOf(1)) }
        assertTrue(canRenameOnto(f, File(dir, "c.pdf")))
    }
}
