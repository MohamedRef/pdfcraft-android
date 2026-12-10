package io.github.artcraftandroid.pdfcraft.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Remove Watermark (#1043) in the filter strip. */
class RemoveWatermarkFilterTest {
    @Test
    fun itIsListedAfterProScanOnce() {
        assertEquals("Remove Watermark", ScanFilters.NAMES[ScanFilters.REMOVE_WATERMARK])
        val order = ScanFilters.DISPLAY_ORDER.toList()
        assertEquals(order.indexOf(3) + 1, order.indexOf(ScanFilters.REMOVE_WATERMARK))
        assertEquals(ScanFilters.NAMES.size, order.distinct().size)
    }

    @Test
    fun theTestingOptionHidesItExceptOnAPageThatUsesIt() {
        assertTrue(ScanFilters.offered(ScanFilters.REMOVE_WATERMARK, 3, true))
        assertFalse(ScanFilters.offered(ScanFilters.REMOVE_WATERMARK, 3, false))
        assertTrue(ScanFilters.offered(ScanFilters.REMOVE_WATERMARK, ScanFilters.REMOVE_WATERMARK, false))
        assertTrue(ScanFilters.offered(3, 0, false))
    }
}
