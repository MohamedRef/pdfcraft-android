package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** After Enhance, a picture shared from another app opens its document (#1042). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ScanFlowFactsTest {
    @Test
    fun onlyFreshPhotoImportsUseTheQuickFlow() {
        for (action in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE, ScanActivity.ACTION_PHOTOS)) {
            assertTrue(ScanFlowFacts.quickPhotos(action, true, false, true))
            assertFalse(ScanFlowFacts.quickPhotos(action, true, false, false))
            assertFalse(ScanFlowFacts.quickPhotos(action, true, true, true))
            assertFalse(ScanFlowFacts.quickPhotos(action, false, false, true))
        }
        for (action in listOf(null, ScanActivity.ACTION_EDIT_DRAFT, ScanActivity.ACTION_FILES, ScanActivity.ACTION_CAMERA)) {
            assertFalse(ScanFlowFacts.quickPhotos(action, true, false, true))
        }
    }

    @Test
    fun aSingleDetectedPageOpensEnhanceAndAnUncertainPageKeepsCrop() {
        val crop = "0.1,0.1,0.9,0.1,0.9,0.9,0.1,0.9"
        assertTrue(ScanFlowFacts.enhanceFirst(true, 1, crop))
        assertFalse(ScanFlowFacts.enhanceFirst(true, 2, crop))
        assertFalse(ScanFlowFacts.enhanceFirst(false, 1, crop))
        for (uncertain in listOf(null, "", Store.FULL, OverlapCrop.REVIEW)) {
            assertFalse(ScanFlowFacts.enhanceFirst(true, 1, uncertain))
        }
    }

    @Test
    fun anAlmostFullFrameIsFlaggedUntilConfirmedWithoutMovingTheCorners() {
        val edge = "0.002,0.003,0.998,0.003,0.998,0.997,0.002,0.997"
        val flagged = ScanFlowFacts.flagFrame(edge)
        assertTrue(ScanFlowFacts.needsReview(flagged))
        assertFalse(ScanFlowFacts.enhanceFirst(true, 1, flagged))
        assertTrue(Images.corners(edge).contentEquals(Images.corners(flagged)))
        assertFalse(CaptureScenes.preserveSource(flagged))
        assertFalse(ScanFlowFacts.needsReview(CaptureScenes.editedCrop(flagged, Images.corners(flagged))))
        assertFalse(ScanFlowFacts.needsReview(ScanFlowFacts.flagFrame(edge.replace("0.998", "0.90"))))
        assertFalse(ScanFlowFacts.needsReview(ScanFlowFacts.flagFrame(edge + OverlapCrop.RECOVERED)))
    }

    @Test
    fun onlySharesFromOtherAppsSkipThePageReview() {
        assertTrue(ScanFlowFacts.sharedIn(Intent.ACTION_SEND))
        assertTrue(ScanFlowFacts.sharedIn(Intent.ACTION_SEND_MULTIPLE))
        assertFalse(ScanFlowFacts.sharedIn(null))
        assertFalse(ScanFlowFacts.sharedIn(ScanActivity.ACTION_CAMERA))
        assertFalse(ScanFlowFacts.sharedIn(ScanActivity.ACTION_PHOTOS))

        assertTrue(ScanFlowFacts.straightToDocument(shared = true, optionOn = true))
        assertFalse(ScanFlowFacts.straightToDocument(shared = true, optionOn = false))
        assertFalse(ScanFlowFacts.straightToDocument(shared = false, optionOn = true))
    }
}
