package io.github.artcraftandroid.pdfcraft.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeenDocumentsTest {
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
}
