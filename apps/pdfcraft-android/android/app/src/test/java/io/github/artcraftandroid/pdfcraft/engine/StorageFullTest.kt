package io.github.artcraftandroid.pdfcraft.engine

import java.io.IOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageFullTest {
    @Test fun theSystemsAndTheEnginesWordsAreKnownEvenBehindAnotherFailure() {
        assertTrue(IOException("write failed: ENOSPC (No space left on device)").isStorageFull())
        assertTrue(IOException("could not save: No space left on device (os error 28)").isStorageFull())
        assertTrue(IllegalStateException("copy", IOException("x", IOException("ENOSPC"))).isStorageFull())
    }

    @Test fun otherFailuresAreNot() {
        assertFalse(IOException("open failed: EACCES (Permission denied)").isStorageFull())
        assertFalse(IOException().isStorageFull())
    }
}
