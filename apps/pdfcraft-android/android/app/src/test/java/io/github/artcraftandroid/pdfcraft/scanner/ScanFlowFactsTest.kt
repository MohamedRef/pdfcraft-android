package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.content.Intent
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagSink
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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
    fun everyPlainImportUsesTheImportScreenUnlessSwitchedOff() {
        // #1207: Import files, the camera's Import and Add pages too
        for (action in listOf(null, ScanActivity.ACTION_FILES, ScanActivity.ACTION_CAMERA, ScanActivity.ACTION_EDIT_DRAFT, ScanActivity.ACTION_PHOTOS)) {
            assertTrue(ScanFlowFacts.quickImport(action, true, false, false, true, true))
            assertTrue(ScanFlowFacts.quickImport(action, true, true, false, true, true))
            // camera scenes and retakes, inserting into a PDF, and the main switch keep their flow
            assertFalse(ScanFlowFacts.quickImport(action, false, false, false, true, true))
            assertFalse(ScanFlowFacts.quickImport(action, true, false, true, true, true))
            assertFalse(ScanFlowFacts.quickImport(action, true, false, false, false, true))
        }
        // off: Photos and Share into a new scan only, as before
        assertTrue(ScanFlowFacts.quickImport(ScanActivity.ACTION_PHOTOS, true, false, false, true, false))
        assertFalse(ScanFlowFacts.quickImport(ScanActivity.ACTION_PHOTOS, true, true, false, true, false))
        assertFalse(ScanFlowFacts.quickImport(ScanActivity.ACTION_FILES, true, false, false, true, false))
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
    fun frameChecksLogOnlyPositionsAndKeepTheDecisionWithTheModelWhenOptedIn() {
        val app = RuntimeEnvironment.getApplication()
        val settings = app.getSharedPreferences("app", 0)
        val source = File(app.cacheDir, "private.jpg").apply { writeText("local test") }
        val scans = File(app.filesDir, "scan-tests")
        val sink = DiagSink(File(app.cacheDir, "log"))
        val original = Diag.sink
        try {
            Diag.sink = sink
            val clear = "0.1,0.1,0.9,0.1,0.9,0.9,0.1,0.9"
            assertEquals(clear, PhotoFrameCheck(1, 2).finish(app, source, clear))
            assertFalse(scans.exists())
            settings.edit().putString("scanLab", "keep=1").commit()
            val check = PhotoFrameCheck(2, 2)
            check.model = JSONObject().put("operation", "still_corner_model").put("found", false)
            assertTrue(ScanFlowFacts.needsReview(check.finish(app, source, Store.FULL)))
            val facts = JSONObject(scans.walk().single { it.extension == "json" }.readText())
            assertEquals("still_corner_model", facts.getString("operation"))
            assertFalse(facts.getBoolean("found"))
            assertEquals(2, facts.getInt("page"))
            assertTrue(facts.getBoolean("check_frame"))
            assertEquals(1, scans.walk().count { it.extension == "jpg" })
            sink.flush()
            assertEquals(listOf(
                "photo_frame_check page=1 pages=2 flagged=false",
                "photo_frame_check page=2 pages=2 flagged=true",
            ), sink.lines().map { it.substringAfter("] ") })
        } finally {
            Diag.sink = original
            settings.edit().remove("scanLab").commit()
            scans.deleteRecursively()
            source.delete()
        }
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
