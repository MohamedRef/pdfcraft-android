package org.folioscan.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** No Watermark (#1043) in the filter strip. */
class NoWatermarkFilterTest {
    @Test
    fun itIsListedAfterMagicProOnce() {
        assertEquals("No Watermark", ScanFilters.NAMES[ScanFilters.NO_WATERMARK])
        val order = ScanFilters.DISPLAY_ORDER.toList()
        assertEquals(order.indexOf(3) + 1, order.indexOf(ScanFilters.NO_WATERMARK))
        assertEquals(ScanFilters.NAMES.size, order.distinct().size)
    }

    @Test
    fun theTestingOptionHidesItExceptOnAPageThatUsesIt() {
        assertTrue(ScanFilters.offered(ScanFilters.NO_WATERMARK, 3, true))
        assertFalse(ScanFilters.offered(ScanFilters.NO_WATERMARK, 3, false))
        assertTrue(ScanFilters.offered(ScanFilters.NO_WATERMARK, ScanFilters.NO_WATERMARK, false))
        assertTrue(ScanFilters.offered(3, 0, false))
    }
}
