package io.github.artcraftandroid.pdfcraft.ui.scan

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ScanLaunchTest {
    private val a = Uri.parse("content://test.media/1")
    private val b = Uri.parse("content://test.media/2")
    private fun single(uri: Uri) = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri)
    private fun many(vararg uris: Uri) = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*")
        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(*uris))

    @Test
    fun restoredShareMatchesOnlyTheImagesAlreadyHandled() {
        val first = single(a)
        val saved = requireNotNull(scanLaunch(first)).key
        assertEquals(32, saved.size)
        assertTrue(requireNotNull(scanLaunch(Intent(first))).repeats(saved))
        assertFalse(requireNotNull(scanLaunch(single(b))).repeats(saved))
        assertFalse(requireNotNull(scanLaunch(single(a))).repeats(null))
    }

    @Test
    fun restoredBatchUsesStreamOrderAndAllAdditionalClipItems() {
        val batch = many(a, b)
        val saved = requireNotNull(scanLaunch(batch)).key
        assertTrue(requireNotNull(scanLaunch(many(a, b))).repeats(saved))
        assertFalse(requireNotNull(scanLaunch(many(b, a))).repeats(saved))
        val other = many(a)
        other.clipData = ClipData.newRawUri("page", b)
        assertTrue(requireNotNull(scanLaunch(other)).repeats(saved))
        other.clipData = ClipData.newRawUri("page", a)
        assertFalse(requireNotNull(scanLaunch(other)).repeats(saved))
    }

    @Test
    fun clipOnlySharesWithTheSameMimeTypeCanBeDifferentRequests() {
        val share = Intent(Intent.ACTION_SEND).setType("image/png")
        share.clipData = ClipData.newRawUri("page", a)
        val saved = requireNotNull(scanLaunch(share)).key
        share.clipData = ClipData.newRawUri("page", b)
        val fresh = requireNotNull(scanLaunch(share))
        assertEquals(listOf(b), fresh.images)
        assertFalse(fresh.repeats(saved))
    }

    @Test
    fun pdfRecoveryStillUsesTheDocumentPolicy() {
        assertNull(scanLaunch(single(a).setType("application/pdf")))
        assertNull(scanLaunch(many(a).setType("application/pdf")))
        assertNull(scanLaunch(Intent(Intent.ACTION_VIEW).setDataAndType(a, "image/png")))
        assertNull(scanLaunch(null))
    }

    @Test
    fun differentOrNewlyDeliveredShortcutsStillLaunch() {
        val first = Intent(ScanShortcuts.ACTION_SCAN_PHOTOS)
        val saved = requireNotNull(scanLaunch(first)).key
        assertTrue(requireNotNull(scanLaunch(Intent(first))).repeats(saved))
        assertFalse(requireNotNull(scanLaunch(first)).repeats(null))
        assertFalse(requireNotNull(scanLaunch(Intent(ScanShortcuts.ACTION_NEW_SCAN))).repeats(saved))
        assertFalse(requireNotNull(scanLaunch(Intent(ScanShortcuts.ACTION_OPEN_FILE))).repeats(saved))
        assertFalse(requireNotNull(scanLaunch(first.setIdentifier("another"))).repeats(saved))
    }
}
