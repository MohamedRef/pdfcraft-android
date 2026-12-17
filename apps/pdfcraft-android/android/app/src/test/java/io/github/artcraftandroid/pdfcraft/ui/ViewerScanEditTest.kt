package io.github.artcraftandroid.pdfcraft.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Edit as scan from the viewer through the scanner (#877). */
class ViewerScanEditTest {
    @Test
    fun a_pdf_names_a_scanner_draft_or_an_earlier_scan_and_nothing_else() {
        assertEquals("draft-42", scanLinkId(listOf(SCAN_LINK_KEY to " draft-42 ")))
        assertEquals("draft-42-0123456789abcdef", scanLinkId(listOf(SCAN_LINK_KEY to "draft-42-0123456789abcdef")))
        assertNull(scanLinkId(listOf(SCAN_LINK_KEY to "draft-42-0123")))
        assertEquals("scan-1731571200000-4242", scanLinkId(listOf(SCAN_LINK_KEY to "scan-1731571200000-4242")))
        assertNull(scanLinkId(listOf(SCAN_LINK_KEY to "draft-")))
        assertNull(scanLinkId(listOf(SCAN_LINK_KEY to "draft-12/../x")))
        assertNull(scanLinkId(listOf(SCAN_LINK_KEY to "draft-1234567890123456789")))
        assertNull(scanLinkId(listOf("Other" to "draft-1")))
    }

    @Test
    fun a_draft_goes_back_over_the_whole_pdf_only_while_the_page_counts_match() {
        assertTrue(draftWholePdf(3, 3))
        // pages added in the viewer after the scan was saved would be deleted (#973)
        assertEquals(false, draftWholePdf(3, 8))
        // pages removed in the viewer: the draft's would not line up with the PDF's
        assertEquals(false, draftWholePdf(3, 2))
        assertEquals(false, draftWholePdf(0, 0))
    }

    @Test
    fun the_same_number_of_pages_is_replaced_in_place() {
        assertEquals(listOf(ScanPutStep.Replace(listOf(4), listOf(1))), scanPutSteps(4..4, 1))
        assertEquals(listOf(ScanPutStep.Replace(listOf(1, 2, 3), listOf(1, 2, 3))), scanPutSteps(1..3, 3))
    }

    @Test
    fun more_scan_pages_go_in_after_the_replaced_ones() {
        assertEquals(
            listOf(ScanPutStep.Replace(listOf(4), listOf(1)), ScanPutStep.Insert(5, listOf(2, 3))),
            scanPutSteps(4..4, 3),
        )
    }

    @Test
    fun fewer_scan_pages_drop_the_pdfs_extra_pages() {
        assertEquals(
            listOf(ScanPutStep.Replace(listOf(1, 2), listOf(1, 2)), ScanPutStep.Delete(listOf(3, 4, 5))),
            scanPutSteps(1..5, 2),
        )
    }

    @Test
    fun nothing_to_put_back_makes_no_change() {
        assertTrue(scanPutSteps(1..3, 0).isEmpty())
        assertTrue(scanPutSteps(IntRange.EMPTY, 2).isEmpty())
    }
}
