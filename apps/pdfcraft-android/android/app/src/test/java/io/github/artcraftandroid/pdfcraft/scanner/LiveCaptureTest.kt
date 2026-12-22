package io.github.artcraftandroid.pdfcraft.scanner

import io.github.artcraftandroid.pdfcraft.scanner.ShotReadiness.Companion.AE_CONVERGED
import io.github.artcraftandroid.pdfcraft.scanner.ShotReadiness.Companion.AE_FLASH_REQUIRED
import io.github.artcraftandroid.pdfcraft.scanner.ShotReadiness.Companion.AE_PRECAPTURE
import io.github.artcraftandroid.pdfcraft.scanner.ShotReadiness.Companion.AE_SEARCHING
import io.github.artcraftandroid.pdfcraft.scanner.ShotReadiness.Companion.AF_ACTIVE_SCAN
import io.github.artcraftandroid.pdfcraft.scanner.ShotReadiness.Companion.AF_FOCUSED_LOCKED
import io.github.artcraftandroid.pdfcraft.scanner.ShotReadiness.Companion.AF_PASSIVE_FOCUSED
import io.github.artcraftandroid.pdfcraft.scanner.ShotReadiness.Companion.AF_PASSIVE_SCAN
import io.github.artcraftandroid.pdfcraft.scanner.ShotReadiness.Step
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1212: when the camera's shot may go, where the outline is drawn, and the preview size. */
class LiveCaptureTest {
    @Test
    fun aSharpContinuousFocusShootsAtOnce() {
        val r = ShotReadiness(focusable = true, autoFlash = false, start = 0)
        assertEquals(Step.SHOOT, r.next(AF_PASSIVE_FOCUSED, AE_CONVERGED, fresh = true, now = 10))
        assertFalse(r.focusAsked)
        assertFalse(r.exposureAsked)
        assertFalse(r.timedOut)
        assertEquals(AF_PASSIVE_FOCUSED, r.firstFocus)
    }

    @Test
    fun aSearchingFocusIsAskedToLockOnceAndWaitedFor() {
        val r = ShotReadiness(focusable = true, autoFlash = false, start = 0)
        assertEquals(Step.FOCUS, r.next(AF_PASSIVE_SCAN, AE_CONVERGED, fresh = true, now = 0))
        assertTrue(r.focusAsked)
        // results made before the trigger are ignored
        assertEquals(Step.WAIT, r.next(AF_PASSIVE_SCAN, AE_CONVERGED, fresh = false, now = 30))
        // after it: still scanning, never asked twice
        assertEquals(Step.WAIT, r.next(AF_ACTIVE_SCAN, AE_CONVERGED, fresh = true, now = 60))
        assertEquals(Step.WAIT, r.next(AF_PASSIVE_SCAN, AE_CONVERGED, fresh = true, now = 90))
        assertEquals(Step.SHOOT, r.next(AF_FOCUSED_LOCKED, AE_CONVERGED, fresh = true, now = 300))
    }

    @Test
    fun aFocusThatNeverLocksStopsBeingWaitedFor() {
        val r = ShotReadiness(focusable = true, autoFlash = false, start = 0)
        r.next(AF_PASSIVE_SCAN, AE_CONVERGED, fresh = true, now = 0)
        assertEquals(Step.WAIT, r.next(AF_ACTIVE_SCAN, AE_CONVERGED, fresh = true, now = ShotReadiness.FOCUS_LIMIT_MS - 1))
        assertEquals(Step.SHOOT, r.next(AF_ACTIVE_SCAN, AE_CONVERGED, fresh = true, now = ShotReadiness.FOCUS_LIMIT_MS))
        assertFalse(r.timedOut)
    }

    @Test
    fun aTappedFocusStillScanningIsWaitedForWithoutANewTrigger() {
        val r = ShotReadiness(focusable = true, autoFlash = false, start = 0)
        assertEquals(Step.WAIT, r.next(AF_ACTIVE_SCAN, AE_CONVERGED, fresh = true, now = 0))
        assertFalse(r.focusAsked)
        assertEquals(Step.SHOOT, r.next(AF_FOCUSED_LOCKED, AE_CONVERGED, fresh = true, now = 200))
    }

    @Test
    fun aFixedFocusCameraOrOneWithoutStatesShootsAtOnce() {
        assertEquals(Step.SHOOT, ShotReadiness(false, false, 0).next(null, null, fresh = true, now = 0))
        assertEquals(Step.SHOOT, ShotReadiness(true, false, 0).next(null, null, fresh = true, now = 0))
    }

    @Test
    fun flashAutoRunsTheMeteringOnceAndWaitsForItsEnd() {
        val r = ShotReadiness(focusable = true, autoFlash = true, start = 0)
        assertEquals(Step.EXPOSE, r.next(AF_PASSIVE_FOCUSED, AE_CONVERGED, fresh = true, now = 0))
        assertTrue(r.exposureAsked)
        assertEquals(Step.WAIT, r.next(AF_PASSIVE_FOCUSED, AE_CONVERGED, fresh = false, now = 30))
        assertEquals(Step.WAIT, r.next(AF_PASSIVE_FOCUSED, AE_PRECAPTURE, fresh = true, now = 60))
        assertEquals(Step.SHOOT, r.next(AF_PASSIVE_FOCUSED, AE_FLASH_REQUIRED, fresh = true, now = 400))
    }

    @Test
    fun withoutFlashASearchingExposureIsWaitedForBriefly() {
        val r = ShotReadiness(focusable = true, autoFlash = false, start = 0)
        assertEquals(Step.WAIT, r.next(AF_PASSIVE_FOCUSED, AE_SEARCHING, fresh = true, now = 100))
        assertEquals(Step.SHOOT, r.next(AF_PASSIVE_FOCUSED, AE_SEARCHING, fresh = true, now = ShotReadiness.EXPOSURE_LIMIT_MS))
        assertFalse(r.exposureAsked)
    }

    @Test
    fun theShotAlwaysGoesAtTheLimit() {
        val r = ShotReadiness(focusable = true, autoFlash = true, start = 1_000)
        r.next(AF_PASSIVE_SCAN, AE_CONVERGED, fresh = true, now = 1_000)
        assertEquals(Step.WAIT, r.next(null, null, fresh = false, now = 1_000 + ShotReadiness.LIMIT_MS - 1))
        assertEquals(Step.SHOOT, r.next(null, null, fresh = false, now = 1_000 + ShotReadiness.LIMIT_MS))
        assertTrue(r.timedOut)
    }

    @Test
    fun theOutlineFollowsThePreviewsCrop() {
        // a 4:3 picture in a taller view: the view shows the middle of it, 1.25 times wider
        val w = 400
        val h = 800
        val scale = floatArrayOf(1.25f, 0f, -0.125f * w, 0f, 1f, 0f, 0f, 0f, 1f)
        val quad = floatArrayOf(0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f)
        val shown = LiveCapture.onView(quad, scale, w, h)!!
        assertArrayEquals(floatArrayOf(0f, 0.1f, 1f, 0.1f, 1f, 0.9f, 0f, 0.9f), shown, 1e-5f)
        assertArrayEquals(quad, LiveCapture.onFrame(shown, scale, w, h), 1e-5f)
    }

    @Test
    fun withoutAMatrixTheOutlineIsLeftAsItIs() {
        val quad = floatArrayOf(0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f)
        assertArrayEquals(quad, LiveCapture.onView(quad, null, 400, 800), 0f)
        assertNull(LiveCapture.onView(null, FloatArray(9), 400, 800))
        assertNull(LiveCapture.onFrame(quad, FloatArray(9), 400, 800))
    }

    @Test
    fun theSharpPreviewStaysWithinTheAreaEveryCameraStreams() {
        val sizes = intArrayOf(4000, 3000, 1920, 1440, 1600, 1200, 1280, 960, 1920, 1080, 640, 480)
        val sharp = LiveCapture.choosePreview(sizes, LiveCapture.SHARP_PREVIEW_AREA, 4.0 / 3, strictCap = true)
        assertEquals(1600, sizes[sharp * 2])
        val old = LiveCapture.choosePreview(sizes, LiveCapture.OLD_PREVIEW_AREA, 4.0 / 3, strictCap = false)
        assertEquals(1280, sizes[old * 2])
        // only sizes over the area: the closest is still taken
        assertEquals(0, LiveCapture.choosePreview(intArrayOf(4000, 3000), LiveCapture.SHARP_PREVIEW_AREA, 4.0 / 3, true))
        assertEquals(-1, LiveCapture.choosePreview(IntArray(0), LiveCapture.SHARP_PREVIEW_AREA, 4.0 / 3, true))
    }
}
