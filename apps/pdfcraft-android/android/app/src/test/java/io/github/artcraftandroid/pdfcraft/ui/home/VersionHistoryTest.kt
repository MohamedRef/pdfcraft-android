package io.github.artcraftandroid.pdfcraft.ui.home

import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionHistoryTest {
    @Test fun eachReleaseLinksToItsPageSourceAndChangesSinceTheOneBefore() {
        val releases = parseReleaseDates("# comment\n2026.12.1 2026-12-01\n\n0.0.61-beta 2026-11-29\nbroken line\n")
        assertEquals(listOf("2026.12.1", "0.0.61-beta"), releases.map { it.version })
        val newest = releases.first()
        assertEquals(LocalDate.of(2026, 12, 1), newest.date)
        assertEquals("https://github.com/MohamedRef/pdfcraft-android/releases/tag/v2026.12.1", newest.pageUrl)
        assertEquals("https://github.com/MohamedRef/pdfcraft-android/tree/v2026.12.1", newest.sourceUrl)
        assertEquals("https://github.com/MohamedRef/pdfcraft-android/compare/v0.0.61-beta...v2026.12.1", newest.changesUrl)
        assertNull(releases.last().changesUrl)
    }

    @Test fun versionsShowTheBuildNumberOfTheInstalledAbi() {
        val release = PastRelease("2026.12.16", LocalDate.of(2026, 12, 17), null)
        assertEquals("2026.12.16 (2026120162)", release.label(ReleaseAbi.ARM64))
        assertEquals("2026.12.16 (2026120161)", release.label(ReleaseAbi.ARMV7))
    }

    /** The lists the app ships: every release has changes to show, and its notes name the build number shown. */
    @Test fun everyShippedReleaseHasReadableNotes() {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "docs/releases") }.first { it.isDirectory }
        val releases = parseReleaseDates(File(dir, "dates.txt").readText())
        assertTrue(releases.size >= 71)
        for (release in releases) {
            val notes = File(dir, "${release.version}.md").readText()
            assertTrue(release.version, updateNoteSections(notes).any { it.title != KNOWN_LIMITS })
            assertTrue(release.version, notes.lineSequence().first().endsWith(release.label(ReleaseAbi.ARM64)))
        }
    }
}
