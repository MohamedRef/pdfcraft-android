package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.ui.viewer.inkJournalName
import io.github.artcraftandroid.pdfcraft.ui.viewer.moveInkJournal
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Strokes on their way to the engine are waited for before a copy is made (#1318), and follow a renamed file (#1321). */
class PendingEditsSettleTest {
    @Test fun aCopyWaitsForTheLastStroke() = runBlocking {
        val pending = MutableStateFlow(2)
        launch { delay(20); pending.value = 1; delay(20); pending.value = 0 }
        assertTrue(pendingEditsSettle(pending, 5_000))
        assertEquals(0, pending.value)
    }

    @Test fun strokesThatNeverArriveAreSaid() = runBlocking {
        assertFalse(pendingEditsSettle(MutableStateFlow(1), 30))
    }

    @Test fun unsavedStrokesFollowARenamedFile() {
        val dir = Files.createTempDirectory("pdfcraft-ink-").toFile()
        try {
            File(dir, inkJournalName("content://old")).writeText("strokes")
            moveInkJournal(dir, "content://old", "content://new")
            assertEquals("strokes", File(dir, inkJournalName("content://new")).readText())
            assertFalse(File(dir, inkJournalName("content://old")).exists())
            moveInkJournal(dir, "content://none", "content://new")
            assertEquals("strokes", File(dir, inkJournalName("content://new")).readText())
        } finally {
            dir.deleteRecursively()
        }
    }
}
