package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.net.Uri
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A PDF imported into the scanner keeps its pages as they are (#1206). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PdfImportFactsTest {
    @Test
    fun aPdfHeaderIsFoundAtTheStartOrAfterLeadingJunk() {
        val plain = "%PDF-1.7\n%\u00e2\u00e3".toByteArray(Charsets.ISO_8859_1)
        assertTrue(PdfImportFacts.looksLikePdf(plain, plain.size))
        val junk = ByteArray(300) { 0x20 } + plain
        assertTrue(PdfImportFacts.looksLikePdf(junk, junk.size))
        // only the bytes actually read count
        assertFalse(PdfImportFacts.looksLikePdf(plain, 3))
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16, 'J'.code.toByte())
        assertFalse(PdfImportFacts.looksLikePdf(jpeg, jpeg.size))
        val far = ByteArray(2000) { 0x20 } + plain
        assertFalse(PdfImportFacts.looksLikePdf(far, far.size))
    }

    @Test
    fun onlyAnUnclearTypeIsSniffed() {
        assertFalse(PdfImportFacts.needsSniff("image/jpeg"))
        assertFalse(PdfImportFacts.needsSniff("IMAGE/HEIC"))
        assertFalse(PdfImportFacts.needsSniff("application/pdf"))
        assertTrue(PdfImportFacts.needsSniff(null))
        assertTrue(PdfImportFacts.needsSniff(""))
        assertTrue(PdfImportFacts.needsSniff("application/octet-stream"))
        assertTrue(PdfImportFacts.needsSniff("*/*"))
    }

    @Test
    fun aPdfWithoutATypeIsKnownByItsBytes() {
        val context = RuntimeEnvironment.getApplication()
        val dir = File(context.cacheDir, "pdf-import-facts").apply { mkdirs() }
        val pdf = File(dir, "noname").apply { writeBytes("%PDF-1.4\n1 0 obj\n".toByteArray()) }
        val photo = File(dir, "photo").apply { writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte())) }
        val empty = File(dir, "empty").apply { writeBytes(ByteArray(0)) }
        assertTrue(PdfImportFacts.isPdf(context, Uri.fromFile(pdf)))
        assertFalse(PdfImportFacts.isPdf(context, Uri.fromFile(photo)))
        assertFalse(PdfImportFacts.isPdf(context, Uri.fromFile(empty)))
        assertFalse(PdfImportFacts.isPdf(context, Uri.fromFile(File(dir, "missing"))))
    }

    @Test
    fun aPdfPageStartsWholeAndInTheOriginalLook() {
        assertEquals(CaptureScenes.PRESERVE_SOURCE, PdfImportFacts.startCrop(true, ""))
        assertTrue(CaptureScenes.preserveSource(PdfImportFacts.startCrop(true, "")))
        assertEquals("0.1,0.1,0.9,0.1,0.9,0.9,0.1,0.9", PdfImportFacts.startCrop(false, "0.1,0.1,0.9,0.1,0.9,0.9,0.1,0.9"))
        assertEquals(0, PdfImportFacts.startLook(true, 3))
        assertEquals(3, PdfImportFacts.startLook(false, 3))
        assertEquals("Original", ScanFilters.NAMES[PdfImportFacts.PAGE_LOOK])
    }

    @Test
    fun theTestingOptionIsOnByDefaultAndRoundTrips() {
        assertTrue(ScanLab().pdfPagesAsIs)
        assertTrue(ScanLab.decode("keep=1").pdfPagesAsIs)
        val off = ScanLab(pdfPagesAsIs = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("pdf_pages_as_is"))
        val context = RuntimeEnvironment.getApplication()
        assertTrue(PdfImportFacts.asIs(context))
        context.getSharedPreferences("app", 0).edit().putString("scanLab", off.encode()).commit()
        assertFalse(PdfImportFacts.asIs(context))
    }
}
