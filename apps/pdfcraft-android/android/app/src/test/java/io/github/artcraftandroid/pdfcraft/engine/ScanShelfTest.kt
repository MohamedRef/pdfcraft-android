package io.github.artcraftandroid.pdfcraft.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Scan folders and sync (#1069): what a sync writes and removes, and the file round trip. */
class ScanShelfTest {
    private val names = mapOf("work" to "Work", "personal" to "Personal documents")
    private fun plan(drafts: List<ScanDraft>, data: ScanShelfData) = ScanSync.plan(drafts, data, { names[it] })

    @Test fun syncedScansAreWrittenIntoTheirFolders() {
        val data = ScanShelfData().withPlace(1) { it.copy(folder = "work") }
        val p = plan(listOf(ScanDraft(1, "Contract", 10, 2), ScanDraft(2, "Receipt", 10, 1)), data)
        assertEquals(listOf(ScanCopy(1, "Work", "Contract.pdf", 10), ScanCopy(2, "", "Receipt.pdf", 10)), p.copies)
        assertTrue(p.removals.isEmpty())
    }

    @Test fun aScanSetToNotSyncAndOneWithNoPagesAreLeftOut() {
        val data = ScanShelfData().withPlace(1) { it.copy(sync = false) }
        assertTrue(plan(listOf(ScanDraft(1, "A", 10, 2), ScanDraft(2, "B", 10, 0)), data).copies.isEmpty())
    }

    @Test fun syncNewOffLeavesScansWithoutAChoiceOut() {
        val data = ScanShelfData(syncNew = false).withPlace(2) { it.copy(sync = true) }
        assertEquals(listOf(2L), plan(listOf(ScanDraft(1, "A", 10, 1), ScanDraft(2, "B", 10, 1)), data).copies.map { it.id })
    }

    @Test fun anUnchangedScanIsNotWrittenAgainAndAChangedOneIs() {
        val data = ScanShelfData().withPlace(1) { it.copy(syncedFolder = "", syncedName = "A.pdf", syncedAt = 10) }
        assertTrue(plan(listOf(ScanDraft(1, "A", 10, 1)), data).copies.isEmpty())
        assertEquals(1, plan(listOf(ScanDraft(1, "A", 11, 1)), data).copies.size)
    }

    @Test fun aRenamedOrMovedScanHasItsOldCopyRemoved() {
        val data = ScanShelfData().withPlace(1) { it.copy(folder = "personal", syncedFolder = "", syncedName = "A.pdf", syncedAt = 10) }
        val p = plan(listOf(ScanDraft(1, "B", 10, 1)), data)
        assertEquals(listOf("" to "A.pdf"), p.removals)
        assertEquals(listOf(ScanCopy(1, "Personal documents", "B.pdf", 10)), p.copies)
    }

    @Test fun anOldNameAnotherScanNowTakesIsNotRemoved() {
        // 1 was "A" and is renamed; 2, also titled "A", now takes the plain name
        val data = ScanShelfData()
            .withPlace(1) { it.copy(syncedFolder = "", syncedName = "A.pdf", syncedAt = 10) }
        val p = plan(listOf(ScanDraft(1, "Z", 10, 1), ScanDraft(2, "A", 10, 1)), data)
        assertTrue(p.removals.isEmpty())
        assertEquals(setOf("Z.pdf", "A.pdf"), p.copies.map { it.name }.toSet())
    }

    @Test fun twoScansWithOneTitleInOneFolderDoNotOverwriteEachOther() {
        val p = plan(listOf(ScanDraft(5, "Scan", 10, 1), ScanDraft(3, "scan", 10, 1)), ScanShelfData())
        assertEquals(mapOf(3L to "scan.pdf", 5L to "Scan (1).pdf"), p.copies.associate { it.id to it.name })
    }

    @Test fun aTitleEndingInANumberNeverSharesAFileWithANumberedCopy() {
        val p = plan(listOf(ScanDraft(1, "A", 10, 1), ScanDraft(2, "A", 10, 1), ScanDraft(3, "A (1)", 10, 1)), ScanShelfData())
        assertEquals(3, p.copies.map { it.name.lowercase() }.toSet().size)
        assertEquals(mapOf(1L to "A.pdf", 2L to "A (1).pdf", 3L to "A (1) (1).pdf"), p.copies.associate { it.id to it.name })
    }

    @Test fun aDeletedFolderPutsItsScansInThePickedFolderItself() {
        val data = ScanShelfData().withPlace(1) { it.copy(folder = "gone") }
        assertEquals("", plan(listOf(ScanDraft(1, "A", 10, 1)), data).copies.single().folder)
    }

    @Test fun namesAFileSystemRefusesAreCleaned() {
        assertEquals("a_b.pdf", plan(listOf(ScanDraft(1, "a/b", 10, 1)), ScanShelfData()).copies.single().name)
        assertEquals("Scan.pdf", plan(listOf(ScanDraft(1, "  ", 10, 1)), ScanShelfData()).copies.single().name)
    }

    @Test fun aFileThePersonPutInTheFolderIsNeverWrittenOver() {
        // "Contract.pdf" is already in Work and is not one of our copies
        val data = ScanShelfData().withPlace(1) { it.copy(folder = "work") }
        val p = ScanSync.plan(listOf(ScanDraft(1, "Contract", 10, 1)), data, { names[it] }) { if (it == "Work") setOf("contract.pdf", "contract (1).pdf") else emptySet() }
        assertEquals("Contract (2).pdf", p.copies.single().name)
    }

    @Test fun aDeletedOrUnsyncedScansCopyIsNotWrittenOver() {
        // 1 was synced as Work/Contract.pdf, then set to Don't sync; 2 is gone; 3 is a new "Contract"
        val data = ScanShelfData()
            .withPlace(1) { it.copy(folder = "work", sync = false, syncedFolder = "Work", syncedName = "Contract.pdf", syncedAt = 5) }
            .withPlace(2) { it.copy(folder = "work", syncedFolder = "Work", syncedName = "Contract (1).pdf", syncedAt = 5) }
            .withPlace(3) { it.copy(folder = "work") }
        val p = ScanSync.plan(listOf(ScanDraft(1, "Contract", 10, 1), ScanDraft(3, "Contract", 10, 1)), data, { names[it] }) { setOf("contract.pdf", "contract (1).pdf") }
        assertEquals("Contract (2).pdf", p.copies.single().name)
    }

    @Test fun ourOwnCopyIsWrittenOverWithoutListingTheFolder() {
        val data = ScanShelfData().withPlace(1) { it.copy(folder = "work", syncedFolder = "Work", syncedName = "Contract.pdf", syncedAt = 5) }
        val p = ScanSync.plan(listOf(ScanDraft(1, "Contract", 10, 1)), data, { names[it] }) { error("listed a folder for our own copy") }
        assertEquals(ScanCopy(1, "Work", "Contract.pdf", 10), p.copies.single())
    }

    @Test fun jsonRoundTripKeepsEveryChoice() {
        val data = ScanShelfData(syncNew = false, lastSync = 99, lastFailed = 2)
            .withPlace(1) { it.copy(folder = "work", sync = true, syncedFolder = "", syncedName = "A.pdf", syncedAt = 7) }
            .withPlace(2) { it.copy(sync = false) }
        val back = ScanShelfData.fromJson(data.toJson())
        assertEquals(data, back)
        assertFalse(back.syncs(2))
        assertTrue(back.syncs(1))
    }

    @Test fun aPlaceBackToDefaultsIsDropped() {
        val data = ScanShelfData().withPlace(1) { it.copy(folder = "work") }.withPlace(1) { it.copy(folder = null) }
        assertTrue(data.places.isEmpty())
    }

    @Test fun forgetFolderTakesTheFolderOffItsScans() {
        val data = ScanShelfData().withPlace(1) { it.copy(folder = "work") }.forgetFolder("work")
        assertEquals(null, data.folderOf(1))
    }

    @Test fun theSameFolderPickedAgainKeepsOurCopiesAndWritesThemOverThemselves() {
        val synced = ScanShelfData(syncRoot = "content://tree/a")
            .withPlace(1) { it.copy(syncedFolder = "", syncedName = "A.pdf", syncedAt = 10) }
        // sync turned off and on with the same folder: "A.pdf" is still ours, so no "A (1).pdf"
        val again = synced.forFolder("content://tree/a", previous = null)
        val p = ScanSync.plan(listOf(ScanDraft(1, "A", 10, 1)), again, { names[it] }) { setOf("a.pdf") }
        assertEquals(listOf(ScanCopy(1, "", "A.pdf", 10)), p.copies)
        assertTrue(p.removals.isEmpty())
    }

    @Test fun anotherFolderHoldsNoneOfOurCopies() {
        val synced = ScanShelfData(syncRoot = "content://tree/a")
            .withPlace(1) { it.copy(syncedFolder = "", syncedName = "A.pdf", syncedAt = 10) }
        val moved = synced.forFolder("content://tree/b", previous = "content://tree/a")
        assertEquals("content://tree/b", moved.syncRoot)
        // the person's own "A.pdf" in the new folder is never written over
        val p = ScanSync.plan(listOf(ScanDraft(1, "A", 10, 1)), moved, { names[it] }) { setOf("a.pdf") }
        assertEquals(listOf(ScanCopy(1, "", "A (1).pdf", 10)), p.copies)
    }

    @Test fun aShelfFromBeforeTheFolderWasKeptFollowsTheFolderInUse() {
        val old = ScanShelfData().withPlace(1) { it.copy(syncedFolder = "", syncedName = "A.pdf", syncedAt = 10) }
        assertEquals("A.pdf", old.forFolder("content://tree/a", previous = "content://tree/a").place(1).syncedName)
        assertEquals(null, old.forFolder("content://tree/a", previous = null).place(1).syncedName)
    }

    @Test fun aCopyWrittenIntoTheOldFolderIsNotRecordedOnceAnotherIsPicked() {
        val copy = ScanCopy(1, "", "A.pdf", 10)
        val picked = ScanShelfData(syncRoot = "content://tree/b")
        assertEquals(picked, picked.recorded("content://tree/a", copy))
        val kept = picked.recorded("content://tree/b", copy)
        assertEquals("A.pdf", kept.place(1).syncedName)
        assertEquals("content://tree/b", ScanShelfData().recorded("content://tree/b", copy).syncRoot)
    }

    @Test fun jsonRoundTripKeepsTheSyncFolder() {
        val data = ScanShelfData(syncRoot = "content://tree/a")
        assertEquals(data, ScanShelfData.fromJson(data.toJson()))
        assertEquals(null, ScanShelfData.fromJson(ScanShelfData().toJson()).syncRoot)
    }
}
