package io.github.artcraftandroid.pdfcraft.ui.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Starting a scan from photos already taken (#617): which shares start a scan, in what order. */
class ScanStartTest {
    private val send = "android.intent.action.SEND"
    private val sendMany = "android.intent.action.SEND_MULTIPLE"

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
