package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Versions the app was closed on before they reached the backup folder (#1323). */
class WaitingBackupsTest {
    private val dir: File = Files.createTempDirectory("pdfcraft-backup-").toFile()

    @After fun clean() { dir.deleteRecursively() }

    private fun saved(base: String, time: Long, comments: Boolean = false): WaitingBackup {
        val pdf = File(dir, "$time-${base.hashCode()}.pdf").apply { writeText("$base at $time") }
        val xfdf = if (comments) File(dir, "$time-${base.hashCode()}.xfdf").apply { writeText("comments") } else null
        return WaitingBackup(base, time, pdf, xfdf)
    }

    @Test fun aVersionIsFoundAgainAfterARestart() {
        val a = saved("Notes (2)", 1_000, comments = true).also(WaitingBackups::keep)
        val b = saved("كتاب", 2_000).also(WaitingBackups::keep)
        assertEquals(setOf(a, b), WaitingBackups.load(dir, staleBefore = Long.MAX_VALUE).toSet())
        assertTrue(a.pdf.isFile && a.xfdf!!.isFile && b.pdf.isFile)
    }

    @Test fun onlyTheNewestOfADocumentStays() {
        val old = saved("Notes", 1_000).also(WaitingBackups::keep)
        val new = saved("Notes", 2_000).also(WaitingBackups::keep)
        assertEquals(listOf(new), WaitingBackups.load(dir, staleBefore = 0))
        assertFalse(old.pdf.exists())
    }

    @Test fun aBrokenOffCopyIsClearedOnceItIsOld() {
        val half = saved("Notes", 1_000)
        assertTrue(WaitingBackups.load(dir, staleBefore = half.pdf.lastModified()).isEmpty())
        assertTrue("it may still be being written", half.pdf.exists())
        WaitingBackups.load(dir, staleBefore = half.pdf.lastModified() + 1)
        assertFalse(half.pdf.exists())
    }

    @Test fun oneCopiedOutLeavesNothing() {
        saved("Notes", 1_000, comments = true).also(WaitingBackups::keep).delete()
        assertEquals(emptyList<File>(), dir.listFiles()!!.toList())
    }
}
