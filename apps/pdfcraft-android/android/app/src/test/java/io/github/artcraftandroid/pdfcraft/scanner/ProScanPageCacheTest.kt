package io.github.artcraftandroid.pdfcraft.scanner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A finished page is made once and then only read: opening it again never redoes the work. */
class ProScanPageCacheTest {
    private fun page(corners: String?, options: Int) = Store.Page().apply {
        file = "page.jpg"; filter = 3; this.corners = corners; lookOptions = options
    }

    @Test
    fun aFlattenedPageIsReadFromItsSavedResultLikeAnyCutOutPage() {
        val corners = "[0.1,0.1,0.9,0.1,0.9,0.9,0.1,0.9]"
        assertTrue(ProScanOptions.flattenGeometry(3, false, ProScanOptions.DEFAULT))
        assertTrue(ProScanPageCache.useMaster(null, page(corners, ProScanOptions.DEFAULT)))
        assertTrue(ProScanPageCache.useMaster(null, page(corners, 0)))
    }

    @Test
    fun aPageKeptAsTheWholePhotoIsNotCutOut() {
        assertFalse(ProScanPageCache.useMaster(null, page(CaptureScenes.PRESERVE_SOURCE, ProScanOptions.DEFAULT)))
    }
}
