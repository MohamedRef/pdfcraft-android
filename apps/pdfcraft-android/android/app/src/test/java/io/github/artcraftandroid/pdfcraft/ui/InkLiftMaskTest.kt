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
    private fun mask(stroke: InkStroke, zoom: Float): IntArray {
        val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.translate(100f, 100f)
        canvas.scale(zoom, zoom)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK; style = Paint.Style.FILL }
        stroke.paths.runs(stroke).forEach {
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
            assertTrue("$style distance=$distance zoom=$zoom changed pixels=$different", different <= 2)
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
