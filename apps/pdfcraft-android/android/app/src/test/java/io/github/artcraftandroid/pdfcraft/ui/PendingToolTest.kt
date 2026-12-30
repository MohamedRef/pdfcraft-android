package io.github.artcraftandroid.pdfcraft.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PendingToolTest {
    private val pending = PendingTool<String>()

    @Test fun startsOnceOnTheFileOpenedForIt() {
        pending.choose("compress")
        assertNull("no file yet", pending.take("content://a"))
        pending.opening("content://a", fromOtherApp = false)
        // the same file asked for again while it opens
        pending.opening("content://a", fromOtherApp = false)
        assertEquals("compress", pending.take("content://a"))
        assertNull(pending.take("content://a"))
    }

    @Test fun neverStartsOnAnotherFile() {
        pending.choose("compress")
        pending.opening("content://a", fromOtherApp = false)
        assertNull(pending.take("content://b"))
        pending.opening("content://b", fromOtherApp = false)
        assertNull(pending.tool)
    }

    @Test fun aFileAnotherAppSendsDropsIt() {
        pending.choose("compress")
        pending.opening("content://sent", fromOtherApp = true)
        assertNull(pending.take("content://sent"))
    }

    @Test fun aNewChoiceWaitsForItsOwnFile() {
        pending.choose("compress")
        pending.opening("content://a", fromOtherApp = false)
        pending.choose("protect")
        pending.opening("content://b", fromOtherApp = false)
        assertEquals("protect", pending.take("content://b"))
    }

    @Test fun clearedWhenNothingWasPicked() {
        pending.choose("compress")
        pending.clear()
        pending.opening("content://a", fromOtherApp = false)
        assertNull(pending.take("content://a"))
    }

    /** #1320: the file chosen is already open in a tab under another address. */
    @Test fun followsTheFileToTheTabItIsOpenIn() {
        pending.choose("compress")
        pending.opening("content://a", fromOtherApp = false)
        pending.fileIs("content://a", "content://tab")
        pending.opening("content://tab", fromOtherApp = false)
        assertEquals("compress", pending.take("content://tab"))
    }
}
