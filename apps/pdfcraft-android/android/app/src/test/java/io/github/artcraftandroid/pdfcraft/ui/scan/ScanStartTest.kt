package io.github.artcraftandroid.pdfcraft.ui.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Starting a scan from photos already taken (#617): which shares start a scan, in what order. */
class ScanStartTest {
    private val send = "android.intent.action.SEND"
    private val sendMany = "android.intent.action.SEND_MULTIPLE"

    @Test
    fun sharedPicturesLaunchOnceAcrossHostRecreation() {
        for (action in listOf(send, sendMany)) {
            assertFalse(replayingScanLaunch(false, action, "image/jpeg"))
            assertTrue(replayingScanLaunch(true, action, "  IMAGE/JPEG "))
            assertTrue(replayingScanLaunch(true, action, "image/*"))
        }
    }

    @Test
    fun pdfRecoveryStillUsesTheDocumentPolicy() {
        for (action in listOf(send, sendMany, "android.intent.action.VIEW")) {
            assertFalse(replayingScanLaunch(true, action, "application/pdf"))
            assertFalse(replayingScanLaunch(true, action, null))
        }
        assertFalse(replayingScanLaunch(true, "android.intent.action.VIEW", "image/png"))
        assertFalse(replayingScanLaunch(true, null, null))
    }

    @Test
    fun returningFromAShortcutDoesNotStartTheCameraOrPickerAgain() {
        for (action in listOf(ScanShortcuts.ACTION_NEW_SCAN, ScanShortcuts.ACTION_SCAN_PHOTOS, ScanShortcuts.ACTION_OPEN_FILE)) {
            assertTrue(replayingScanLaunch(true, action, null))
            assertFalse(replayingScanLaunch(false, action, null))
        }
    }

    @Test
    fun oneSharedPictureIsOnePage() {
        assertEquals(listOf("a"), scanSharedImages(send, "image/jpeg", listOf("a"), emptyList()))
    }

    @Test
    fun severalSharedPicturesKeepTheirOrderOnce() {
        // the clip repeats the streams (as most galleries send them) and adds one more at the end
        assertEquals(listOf("c", "a", "b", "d"), scanSharedImages(sendMany, "image/*", listOf("c", "a", null, "b"), listOf("c", "a", "b", "d")))
    }

    @Test
    fun aSharedPdfOrOtherTypeIsNotAScan() {
        assertNull(scanSharedImages(send, "application/pdf", listOf("a"), emptyList()))
        assertNull(scanSharedImages(send, null, listOf("a"), emptyList()))
        assertNull(scanSharedImages("android.intent.action.VIEW", "image/png", listOf("a"), emptyList()))
    }

    @Test
    fun aShareWithNothingInItIsEmptyNotIgnored() {
        assertEquals(emptyList<String>(), scanSharedImages(sendMany, "IMAGE/PNG", listOf<String?>(null), emptyList()))
    }
}
