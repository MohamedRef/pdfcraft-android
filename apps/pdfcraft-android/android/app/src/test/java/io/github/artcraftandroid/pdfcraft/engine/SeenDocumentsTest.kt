package io.github.artcraftandroid.pdfcraft.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeenDocumentsTest {
    @Test
    fun skipsBackupsHiddenAndPrivateFiles() {
        assertTrue(listedPdf("a.pdf", "Download", "Archive"))
        assertTrue(listedPdf("a.pdf", "Archive2", "Archive"))
        assertFalse(listedPdf("a.pdf", "Archive/pdfs", "Archive"))
        assertFalse(listedPdf("a.pdf", "Documents/.hidden", null))
        assertFalse(listedPdf("a.pdf", "Android/data/com.test", null))
        assertFalse(listedPdf(".pending.pdf", "Download", null))
    }

    @Test
    fun differentProvidersCanReuseTheSameDocumentId() {
        val seen = SeenDocuments()
        assertTrue(seen.add("local.documents", "7"))
        assertTrue(seen.add("cloud.documents", "7"))
    }

    @Test
    fun overlappingFoldersInOneProviderListEachDocumentOnce() {
        val seen = SeenDocuments()
        assertTrue(seen.add("local.documents", "7"))
        assertFalse(seen.add("local.documents", "7"))
        assertTrue(seen.add("local.documents", "8"))
    }

    @Test
    fun anUnrelatedProviderCanReuseTheBackupFolderId() {
        val backup = BackupTree("cloud.documents", "7")
        assertTrue(backup.contains("cloud.documents", "7"))
        assertFalse(backup.contains("local.documents", "7"))
        assertFalse(backup.contains("cloud.documents", "7/item"))
    }

    @Test
    fun cloudIdsAreNotPathsOnTheDevice() {
        val backup = BackupTree("cloud.documents", "primary:Archive")
        assertTrue(listedPdf("a.pdf", "Archive", backup.relativeFor("external_primary")))
    }

    @Test
    fun aBackupOnPrimaryStorageDoesNotHideTheSameFolderOnACard() {
        val backup = BackupTree("com.android.externalstorage.documents", "primary:Archive")
        assertFalse(listedPdf("a.pdf", "Archive/pdfs", backup.relativeFor("external_primary")))
        assertFalse(listedPdf("a.pdf", "Archive", backup.relativeFor(null)))
        assertFalse(listedPdf("a.pdf", "Archive", backup.relativeFor("external")))
        assertTrue(listedPdf("a.pdf", "Archive", backup.relativeFor("1a2b-3c4d")))
    }

    @Test
    fun removableStorageVolumeNamesIgnoreCase() {
        val backup = BackupTree("com.android.externalstorage.documents", "1A2B-3C4D:Archive")
        assertFalse(listedPdf("a.pdf", "Archive", backup.relativeFor("1a2b-3c4d")))
        assertTrue(listedPdf("a.pdf", "Archive", backup.relativeFor("external_primary")))
    }

    @Test
    fun aGrantInsideTheBackupTreeStaysHiddenWithoutHidingSiblings() {
        val local = "com.android.externalstorage.documents"
        val backup = BackupTree(local, "primary:Archive")
        assertTrue(backup.contains(local, "primary:Archive"))
        assertTrue(backup.contains(local, "primary:Archive/2026"))
        assertFalse(backup.contains(local, "primary:Archive2"))
        assertFalse(backup.contains(local, "1A2B-3C4D:Archive"))
    }
}
