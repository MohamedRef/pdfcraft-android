package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #1207: several imported pages open the grid first, and their edges are found after. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GridFirstTest {
    @Test
    fun aPendingPageReadsAsTheWholePhotoEverywhere() {
        assertTrue(GridFirst.pending(GridFirst.PENDING))
        assertFalse(GridFirst.pending(Store.FULL))
        assertFalse(GridFirst.pending(null))
        assertFalse(GridFirst.pending(CaptureScenes.PRESERVE_SOURCE))
        // the corners themselves are the whole photo, so a reader that ignores the mark is safe
        assertArrayEquals(Images.corners(Store.FULL), Images.corners(GridFirst.PENDING), 0f)
        assertFalse(CaptureScenes.preserveSource(GridFirst.PENDING))
        assertFalse(ScanFlowFacts.needsReview(GridFirst.PENDING))
        assertEquals(GridFirst.PENDING, ScanFlowFacts.flagFrame(GridFirst.PENDING))
    }

    @Test
    fun onlySeveralFreshPagesOnTheImportScreenOpenTheGridFirst() {
        assertTrue(GridFirst.applies(true, true, CaptureScenes.SINGLE, 2, true))
        assertTrue(GridFirst.applies(true, true, CaptureScenes.BATCH, 20, true))
        // one page still opens Enhance or Crop with its edges found
        assertFalse(GridFirst.applies(true, true, CaptureScenes.SINGLE, 1, true))
        assertFalse(GridFirst.applies(false, true, CaptureScenes.SINGLE, 5, true))
        assertFalse(GridFirst.applies(true, false, CaptureScenes.SINGLE, 5, true))
        assertFalse(GridFirst.applies(true, true, CaptureScenes.BOOK, 5, true))
        assertFalse(GridFirst.applies(true, true, CaptureScenes.SINGLE, 5, false))
    }

    @Test
    fun deferredPhotosWaitForTheirEdgesAndPdfPagesComeAsTheyAre() {
        val scene = SceneOutput(null)
        scene.defer(listOf("a.jpg", "pdf-1.jpg", "b.jpg"), setOf("pdf-1.jpg"))
        assertEquals(listOf("a.jpg", "pdf-1.jpg", "b.jpg"), scene.files)
        assertEquals(listOf(GridFirst.PENDING, CaptureScenes.PRESERVE_SOURCE, GridFirst.PENDING), scene.crops)
        assertEquals(listOf(0, -1, 0), scene.turns)
    }
}
