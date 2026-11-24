package io.github.artcraftandroid.pdfcraft.ui.scan

import android.graphics.Matrix
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScanFrameGeometryTest {
    @Test
    fun theSameSensorPointStaysOnTheDisplayedPaperAtEveryQuarterTurn() {
        val toSensor = Matrix().apply {
            setScale(4f, 4f)
            postTranslate(200f, 100f)
        }
        val toView = Matrix().apply {
            setScale(.5f, .5f)
            postTranslate(-90f, -20f)
        }
        // A point at (160, 288) in a 640×480 buffer, as returned by the upright detector.
        val points = listOf(floatArrayOf(.25f, .6f), floatArrayOf(.4f, .25f),
            floatArrayOf(.75f, .4f), floatArrayOf(.6f, .75f))
        for ((quarterTurn, point) in points.withIndex()) {
            val geometry = ScanFrameGeometry(640, 480, quarterTurn * 90, toSensor)
            assertArrayEquals(floatArrayOf(330f, 606f), geometry.inView(point, toView), .001f)
            val aspect = if (quarterTurn % 2 == 0) 4f / 3f else 3f / 4f
            assertEquals(aspect, geometry.aspect, .0001f)
        }
    }
}
