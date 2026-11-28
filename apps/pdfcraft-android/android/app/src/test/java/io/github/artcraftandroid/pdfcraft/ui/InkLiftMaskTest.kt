package io.github.artcraftandroid.pdfcraft.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidPath
import io.github.artcraftandroid.pdfcraft.ui.viewer.*
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class InkLiftMaskTest {
    private fun mask(stroke: InkStroke, zoom: Float, fresh: Boolean = false): IntArray {
        val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.translate(100f, 100f)
        canvas.scale(zoom, zoom)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK; style = Paint.Style.FILL }
        (if (fresh) InkPathCache() else stroke.paths).runs(stroke).forEach {
            canvas.save()
            it.nib?.let { nib -> canvas.rotate(nib.angleDeg); canvas.scale(1f, nib.roundness) }
            canvas.drawPath(it.path.asAndroidPath(), paint)
            canvas.restore()
        }
        if (!stroke.lifted) inkTailStart(stroke)?.let { (last, tip, scale) ->
            val tail = inkTailPoints(last, tip, null)
            if (tail.size >= 2) {
                val tailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.BLACK
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    strokeWidth = inkStylePointWidths(listOf(scale), stroke.appearance.width, stroke.appearance.style).first()
                }
                canvas.drawLine(tail[0].x, tail[0].y, tail[1].x, tail[1].y, tailPaint)
            }
        }
        return IntArray(256 * 256).also { bmp.getPixels(it, 0, 256, 0, 0, 256, 256) }
    }

    @Test fun singleSampleTapIsVisibleBeforeAndAfterLift() {
        for (style in listOf(InkStyle.Brush, InkStyle.Fountain)) for (zoom in listOf(.65f, 3f)) {
            val d = PenDynamics(PenDials.default(style), PressureSource.Pen, PressureRange(), 4f, dpPerPt = zoom)
            val s = InkStroke(0, InkAppearance(0xff000000.toInt(), 1f, 4f, null, style, nib = PenDials.default(style).inkNib), varies = true, dynamics = d, dpPerPt = zoom)
            s.add(Offset.Zero, 0L, .5f)
            val before = mask(s, zoom)
            assertTrue("$style single sample visible at zoom $zoom", before.any { (it ushr 24) > 0 })
            s.catchUp()
            d.finish(s.points, s.scales)
            s.widthVersion++
            val savedPoints = persistedInkTapPoints(s.points.toList())
            if (savedPoints.size == 2 && s.points.size == 1) {
                s.points.add(savedPoints.last())
                s.scales.add(s.scales.first())
            }
            val after = mask(s, zoom)
            val different = before.indices.count { ((before[it] ushr 24) >= 128) != ((after[it] ushr 24) >= 128) }
            // The PDF tap adds a 0.01 pt segment; its raster edge can shift by a few pixels.
            assertTrue("$style tap changed pixels=$different zoom=$zoom", different <= 3)
        }
    }

    @Test fun tapBecomesStrokeOnMoveInScreenSpace() {
        for (zoom in listOf(.65f, 3f)) {
            val d = PenDynamics(PenDials.default(InkStyle.Brush), PressureSource.Pen, PressureRange(), 4f, dpPerPt = zoom)
            val s = InkStroke(0, InkAppearance(0xff000000.toInt(), 1f, 4f, null, InkStyle.Brush), varies = true, dynamics = d, dpPerPt = zoom)
            s.add(Offset.Zero, 0L, .5f)
            assertTrue(s.tapActive)
            s.add(Offset(.9f / zoom, 0f), 8L, .7f)
            assertTrue(s.tapActive)
            val initialWidths = s.tapScales.toList()
            val beforeMove = mask(s, zoom)
            s.add(Offset(1.1f / zoom, 0f), 16L, .7f)
            assertTrue(!s.tapActive)
            assertEquals(initialWidths, s.scales.take(initialWidths.size))
            val afterMove = mask(s, zoom)
            val oldPixels = beforeMove.count { (it ushr 24) >= 128 }
            val removed = beforeMove.indices.count { (beforeMove[it] ushr 24) >= 128 && (afterMove[it] ushr 24) < 128 }
            assertTrue("zoom=$zoom: transition removed $removed of $oldPixels pixels", removed <= maxOf(1, oldPixels / 4))
            s.add(Offset.Zero, 24L, .7f)
            assertTrue("movement must not re-enter tap state", !s.tapActive)
        }
    }

    @Test fun crossing128PointsDoesNotEraseExistingInk() {
        val s = InkStroke(0, InkAppearance(0xff000000.toInt(), 1f, 4f, null, InkStyle.Brush), varies = true)
        repeat(127) { i -> s.points.add(Offset(i * .002f, 0f)); s.scales.add(.6f + i * .001f) }
        for (i in 127..128) {
            val before = mask(s, 3f)
            s.points.add(Offset(i * .002f, 0f)); s.scales.add(.6f + i * .001f)
            val after = mask(s, 3f)
            val removed = before.indices.count { (before[it] ushr 24) >= 128 && (after[it] ushr 24) < 128 }
            assertTrue("point ${i + 1}: erased $removed pixels", removed <= 1)
        }
    }

    @Test fun crossingNibWidthDoesNotEraseExistingInk() {
        val s = InkStroke(0, InkAppearance(0xff000000.toInt(), 1f, 4f, null, InkStyle.Brush), varies = true)
        for (x in listOf(0f, 2f, 3.99f)) { s.points.add(Offset(x, 0f)); s.scales.add(.8f) }
        val before = mask(s, 3f)
        s.points.add(Offset(4.01f, 0f)); s.scales.add(.8f)
        val after = mask(s, 3f)
        val removed = before.indices.count { (before[it] ushr 24) >= 128 && (after[it] ushr 24) < 128 }
        assertTrue("crossing nib width erased $removed pixels", removed <= 1)
    }

    @Test fun returningLoopUsesTheSameCachedAndFreshMask() {
        for (style in listOf(InkStyle.Brush, InkStyle.Fountain)) for (zoom in listOf(.65f, 3f)) {
            val d = PenDynamics(PenDials.default(style), PressureSource.Pen, PressureRange(), 4f, dpPerPt = zoom)
            val s = InkStroke(0, InkAppearance(0xff000000.toInt(), 1f, 4f, null, style, nib = PenDials.default(style).inkNib), varies = true, dynamics = d, dpPerPt = zoom)
            // A loop goes beyond the nib diameter and returns to the start, crossing the cache boundary.
            repeat(81) { i ->
                val theta = i * 2.0 * Math.PI / 80.0
                val point = Offset((5.5 * kotlin.math.sin(theta)).toFloat(), (5.5 * (1.0 - kotlin.math.cos(theta))).toFloat())
                s.add(point, i * 8L, (.35 + .25 * kotlin.math.sin(theta)).toFloat())
                val cached = mask(s, zoom)
                val rebuilt = mask(s, zoom, fresh = true)
                val changed = cached.indices.count { ((cached[it] ushr 24) >= 128) != ((rebuilt[it] ushr 24) >= 128) }
                assertTrue("$style zoom=$zoom sample=$i cached vs rebuilt changed $changed pixels", changed <= 1)
            }
            val before = mask(s, zoom)
            s.catchUp()
            if (!s.tapActive) d.finish(s.points, s.scales)
            s.widthVersion++
            val after = mask(s, zoom)
            val changed = before.indices.count { ((before[it] ushr 24) >= 128) != ((after[it] ushr 24) >= 128) }
            assertTrue("$style zoom=$zoom loop lift changed $changed pixels", changed <= 3)
        }
    }

    @Test fun fountainDoesNotThickenAnEarlierCrossSectionAsThePenMoves() {
        val style = InkStyle.Fountain
        val d = PenDynamics(PenDials.default(style), PressureSource.Pen, PressureRange(), 4f, dpPerPt = 3f)
        val s = InkStroke(0, InkAppearance(0xff000000.toInt(), 1f, 4f, null, style, nib = PenDials.default(style).inkNib), varies = true, dynamics = d, dpPerPt = 3f)
        val crossSections = mutableListOf<Int>()
        repeat(28) { i ->
            s.add(Offset(i.toFloat(), 0f), i * 14L, .5f)
            if (i >= 19) {
                val pixels = mask(s, 3f)
                crossSections += (70..130).count { y -> (pixels[y * 256 + 145] ushr 24) >= 128 }
            }
        }
        println("FOUNTAIN_CROSS_SECTION=$crossSections")
        assertTrue("earlier ink changed thickness while moving: $crossSections", crossSections.max() - crossSections.min() <= 1)
        val before = mask(s, 3f)
        s.catchUp(); d.finish(s.points, s.scales); s.widthVersion++
        val after = mask(s, 3f)
        val changed = before.indices.count { ((before[it] ushr 24) >= 128) != ((after[it] ushr 24) >= 128) }
        assertTrue("lifting changed $changed pixels", changed <= 3)
    }

    @Test fun upgradedFountainPreferencesKeepAStoredTaperButUseNewDefaultWhenAbsent() {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("ink-upgrade-test", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().putInt(PenTuning.MODEL_KEY, PenTuning.MODEL).commit()
        assertEquals(0f, PenTuning(prefs).dials(InkStyle.Fountain).taperEnd, 0f)
        prefs.edit().putFloat("fountain.taperEnd", 2f).putFloat("fountain.smoothing", .7f).commit()
        val restored = PenTuning(prefs).dials(InkStyle.Fountain)
        assertEquals(2f, restored.taperEnd, 0f)
        assertEquals(.7f, restored.smoothing, 0f)
    }

    @Test fun customFountainTaperKeepsItsPreviewOnLift() {
        val dials = PenDials.default(InkStyle.Fountain).copy(taperEnd = 2f)
        val d = PenDynamics(dials, PressureSource.Pen, PressureRange(), 4f, dpPerPt = 3f)
        val s = InkStroke(0, InkAppearance(0xff000000.toInt(), 1f, 4f, null, InkStyle.Fountain, nib = dials.inkNib), varies = true, dynamics = d, dpPerPt = 3f)
        repeat(35) { i -> s.add(Offset(i.toFloat(), 0f), i * 14L, .3f + .4f * (i % 7) / 6f) }
        val before = mask(s, 3f)
        s.catchUp(); d.finish(s.points, s.scales); s.widthVersion++
        val after = mask(s, 3f)
        val changed = before.indices.count { ((before[it] ushr 24) >= 128) != ((after[it] ushr 24) >= 128) }
        assertTrue("saved taper changed $changed pixels on lift", changed <= 3)
    }

    @Test fun stationaryTouchTracksPressureAndDoesNotGrowOnLift() {
        for (style in listOf(InkStyle.Brush, InkStyle.Fountain)) {
            val d = PenDynamics(PenDials.default(style), PressureSource.Pen, PressureRange(), 4f)
            val s = InkStroke(0, InkAppearance(0xff000000.toInt(), 1f, 4f, null, style, nib = PenDials.default(style).inkNib), varies = true, dynamics = d)
            s.add(Offset.Zero, 0L, .25f)
            val first = s.tapWidth
            repeat(40) { s.add(Offset.Zero, (it + 1) * 2L, .8f) }
            assertTrue("$style stationary pressure fills the dot", s.tapWidth > first)
            assertEquals(1, s.tapSamples.size)
            val before = mask(s, 3f)
            s.catchUp()
            val after = mask(s, 3f)
            assertEquals(before.toList(), after.toList())
        }
    }

    @Test fun transitionDoesNotTurnBackAcrossItsBoundary() {
        val d = PenDynamics(PenDials.default(InkStyle.Fountain), PressureSource.Pen, PressureRange(), 4f, dpPerPt = 3f)
        val s = InkStroke(0, InkAppearance(0xff000000.toInt(), 1f, 4f, null, InkStyle.Fountain, nib = PenDials.default(InkStyle.Fountain).inkNib), varies = true, dynamics = d, dpPerPt = 3f)
        for ((i, x) in listOf(0f, .1f, .2f, .3f, .37f, .5f, .7f).withIndex()) s.add(Offset(x, 0f), i * 8L, .5f)
        s.catchUp()
        assertTrue("points must not move backward: ${s.points}", s.points.zipWithNext().all { (a, b) -> b.x + 1e-5f >= a.x })
    }

    @Test fun longJitterKeepsTapStorageBounded() {
        val d = PenDynamics(PenDials.default(InkStyle.Brush), PressureSource.Pen, PressureRange(), 4f)
        val s = InkStroke(0, InkAppearance(0xff000000.toInt(), 1f, 4f, null, InkStyle.Brush), varies = true, dynamics = d)
        repeat(3000) { i -> s.add(Offset(if (i % 2 == 0) 0f else .8f, 0f), i * 8L, .5f) }
        assertTrue(s.tapActive)
        assertTrue("stored ${s.tapSamples.size} samples", s.tapSamples.size <= 256)
        repeat(1000) { i -> s.add(Offset(if (i % 2 == 0) .8f else 0f, 0f), (3000L + i) * 8L, if (i % 2 == 0) .9f else .2f) }
        val a = s.tapSamples.lastIndex - 1
        val distance = (s.tapSamples[a + 1] - s.tapSamples[a]).getDistance()
        val delta = kotlin.math.abs(s.tapScales[a + 1] - s.tapScales[a])
        assertTrue("last join changed $delta across $distance", delta <= distance / 4f + 1e-5f)
        val before = mask(s, 3f)
        val expectedEnd = s.penTip!!
        s.catchUp()
        assertEquals(Offset.Zero, s.points.first())
        assertEquals(expectedEnd, s.points.last())
        val after = mask(s, 3f)
        val different = before.indices.count { ((before[it] ushr 24) >= 128) != ((after[it] ushr 24) >= 128) }
        assertTrue("long jitter changed $different pixels on lift", different <= 3)
    }

    @Test fun heldPressureAfterMovingStillChangesTheWidth() {
        val d = PenDynamics(PenDials.default(InkStyle.Brush), PressureSource.Pen, PressureRange(), 4f)
        val s = InkStroke(0, InkAppearance(0xff000000.toInt(), 1f, 4f, null, InkStyle.Brush), varies = true, dynamics = d)
        s.add(Offset.Zero, 0L, .2f)
        s.add(Offset(1.1f, 0f), 8L, .2f)
        val before = s.scales.last()
        val lowMask = mask(s, 3f)
        repeat(80) { s.add(Offset(1.1f, 0f), 10L + it * 4L, .9f) }
        val heldMask = mask(s, 3f)
        val freshHeldMask = mask(s, 3f, fresh = true)
        assertEquals("cached and rebuilt live masks", 0, heldMask.indices.count { heldMask[it] != freshHeldMask[it] })
        val lowPixels = lowMask.count { (it ushr 24) >= 128 }
        val heldPixels = heldMask.count { (it ushr 24) >= 128 }
        assertTrue("held pressure must visibly change the live mask: $lowPixels -> $heldPixels", heldPixels > lowPixels)
        s.catchUp()
        assertTrue("pressure after movement must change width", s.scales.last() > before)
        d.finish(s.points, s.scales)
        s.widthVersion++
        val liftedMask = mask(s, 3f)
        val changed = heldMask.indices.count { ((heldMask[it] ushr 24) >= 128) != ((liftedMask[it] ushr 24) >= 128) }
        assertTrue("lifting after pressure changed $changed pixels", changed <= 3)
    }

    @Test fun exportActualShortStrokeFixtureForPdfRoundTrip() {
        val style = InkStyle.Brush
        val d = PenDynamics(PenDials.default(style), PressureSource.Pen, PressureRange(), 4f, dpPerPt = 3f)
        val appearance = InkAppearance(0xff000000.toInt(), 1f, 4f, null, style, nib = PenDials.default(style).inkNib)
        val s = InkStroke(0, appearance, varies = true, dynamics = d, dpPerPt = 3f)
        repeat(5) { i -> s.add(Offset(100f + .2f * i, 100f), i * 8L, if (i < 2) .3f else .7f) }
        s.catchUp()
        if (!s.tapActive) d.finish(s.points, s.scales)
        val command = inkSaveCommands(listOf(InkSaveStroke(0, appearance, s.points.toList(), s.scales.toList(), true))) { "#000000" }.single()
        val path = java.io.File(System.getProperty("java.io.tmpdir"), "pdfcraft-ink-jvm-fixture.json")
        path.writeText(org.json.JSONObject(command).toString())
        println("PDFCRAFT_INK_FIXTURE=${path.absolutePath}")
    }

    @Test fun replayShortMovementsKeepsTheEndpointAtFitAndZoom() {
        for (style in listOf(InkStyle.Brush, InkStyle.Fountain)) for (distance in listOf(0f, .34f, .36f, .8f)) for (zoom in listOf(.65f, 3f)) {
            val d = PenDynamics(PenDials.default(style), PressureSource.Pen, PressureRange(), 4f, dpPerPt = zoom)
            val s = InkStroke(0, InkAppearance(0xff000000.toInt(), 1f, 4f, null, style, nib = PenDials.default(style).inkNib), varies = true, dynamics = d, dpPerPt = zoom)
            repeat(5) { i -> s.add(Offset(distance * i / 4f, 0f), i * 8L, if (i < 2) .3f else .7f) }
            val before = mask(s, zoom)
            s.catchUp()
            if (!s.tapActive) d.finish(s.points, s.scales)
            s.widthVersion++
            assertEquals("$style endpoint distance=$distance zoom=$zoom", distance, s.points.last().x, .05f)
            val after = mask(s, zoom)
            val different = before.indices.count { ((before[it] ushr 24) >= 128) != ((after[it] ushr 24) >= 128) }
            assertTrue("$style distance=$distance zoom=$zoom changed pixels=$different", different <= 3)
        }
    }

    @Test fun shortMarksAndStationaryTouchesKeepTheirActualCachedMaskOnLift() {
        for (style in listOf(InkStyle.Brush, InkStyle.Fountain)) for (distance in listOf(0f, .34f, .36f, .8f)) for (zoom in listOf(.65f, 3f)) {
            val dynamics = PenDynamics(PenDials.default(style), PressureSource.Pen, PressureRange(), 4f, dpPerPt = zoom)
            val s = InkStroke(0, InkAppearance(0xff000000.toInt(), 1f, 4f, null, style, nib = PenDials.default(style).inkNib), varies = true, dynamics = dynamics, dpPerPt = zoom)
            repeat(5) { i ->
                val p = Offset(distance * i / 4f, 0f)
                s.points.add(p)
                s.scales.add(dynamics.next(p, i * 8L, if (i < 2) .3f else .7f))
            }
            val before = mask(s, zoom)
            s.catchUp()
            dynamics.finish(s.points, s.scales)
            s.widthVersion++
            val after = mask(s, zoom)
            val different = before.indices.count { ((before[it] ushr 24) >= 128) != ((after[it] ushr 24) >= 128) }
            assertTrue("$style distance=$distance zoom=$zoom changed pixels=$different", different <= 1)
        }
    }
}
