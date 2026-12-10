package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkAppearance
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkNib
import io.github.artcraftandroid.pdfcraft.ui.viewer.PEN_MIN_OVAL
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkShapeMode
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkStroke
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkStyle
import io.github.artcraftandroid.pdfcraft.ui.viewer.PenTuning
import io.github.artcraftandroid.pdfcraft.ui.viewer.drawInkStroke
import io.github.artcraftandroid.pdfcraft.ui.viewer.finishInkStroke
import io.github.artcraftandroid.pdfcraft.ui.viewer.inkStyleOpacity
import io.github.artcraftandroid.pdfcraft.ui.viewer.newInkStroke

/**
 * Markup's pens through the app's own pen engine (#856): the viewer's pen model (pressure from
 * the stylus, or from speed for a finger, smoothing, start and end taper, a fountain or
 * calligraphy nib, a pencil's grain), with the owner's pen calibration from the Pen lab
 * (`pen_lab` preferences), and the viewer's drawing of the outline. A stroke is worked out in a
 * page of [PAGE_LONG] points on its longer side; its points, widths and pencil densities are kept,
 * so the saved page draws the same line at any size.
 */
internal object MarkupPen {
    /** The page's longer side in pen points: an A4 page is 842 points high, so widths read as in the viewer. */
    const val PAGE_LONG = 842f

    /** The pens Markup offers, in order; the highlighter is its own tool. */
    @JvmStatic val styles: Array<String> = arrayOf(
        InkStyle.Ballpoint.key, InkStyle.Fountain.key, InkStyle.Calligraphy.key, InkStyle.Pencil.key, InkStyle.Brush.key,
    )

    @JvmStatic fun known(style: String?): Boolean = InkStyle.fromKey(style) != null

    /** The viewer's name for a pen style. */
    @JvmStatic fun label(style: String): Int = when (InkStyle.fromKey(style)) {
        InkStyle.Fountain -> io.github.artcraftandroid.pdfcraft.R.string.ink_style_fountain
        InkStyle.Calligraphy -> io.github.artcraftandroid.pdfcraft.R.string.ink_style_calligraphy
        InkStyle.Pencil -> io.github.artcraftandroid.pdfcraft.R.string.ink_style_pencil
        InkStyle.Brush -> io.github.artcraftandroid.pdfcraft.R.string.ink_style_brush
        InkStyle.Highlighter -> io.github.artcraftandroid.pdfcraft.R.string.ink_style_highlighter
        else -> io.github.artcraftandroid.pdfcraft.R.string.ink_style_ballpoint
    }

    private fun appearance(style: String, argb: Int, widthPt: Float): InkAppearance {
        val s = InkStyle.fromKey(style) ?: InkStyle.Ballpoint
        return InkAppearance(argb or (0xFF shl 24), inkStyleOpacity(1f, s), widthPt.coerceIn(0.2f, 60f), null, s)
    }

    /**
     * The pen's lean from upright and the way it points (radians) for pointer [index] of [e], as
     * the viewer reads them as the pen comes down (#893): NaN for each one the device doesn't report.
     */
    @JvmStatic fun downLean(e: android.view.MotionEvent, index: Int): FloatArray {
        fun reported(axis: Int) = runCatching { e.device?.getMotionRange(axis, e.source) != null }.getOrDefault(false)
        val tilt = reported(android.view.MotionEvent.AXIS_TILT)
        val lean = if (tilt) e.getAxisValue(android.view.MotionEvent.AXIS_TILT, index) else Float.NaN
        val pointing = if (tilt && reported(android.view.MotionEvent.AXIS_ORIENTATION)) e.getAxisValue(android.view.MotionEvent.AXIS_ORIENTATION, index) else Float.NaN
        return floatArrayOf(lean, pointing)
    }

    /** A stroke being written: samples go in as page points, and it draws as it will be saved. */
    class Live @JvmOverloads constructor(
        context: Context, style: String, argb: Int, widthPt: Float, stylus: Boolean, dpPerPt: Float,
        /** The pen's lean and the way it points as it came down, radians, NaN when not reported ([downLean]). */
        leanRad: Float = Float.NaN, pointingRad: Float = Float.NaN,
    ) {
        private val tuning = PenTuning(context.getSharedPreferences("pen_lab", Context.MODE_PRIVATE))
        // the brush's tip lies the way this pen leans (#893), read from Markup's own touch: the
        // viewer's StylusLog is not fed in the scanner's activity (#975)
        val stroke: InkStroke = newInkStroke(0, appearance(style, argb, widthPt), stylus, InkShapeMode.Freehand, tuning, dpPerPt,
            downLean = floatArrayOf(leanRad, pointingRad))

        fun add(x: Float, y: Float, timeMs: Long, pressure: Float) = stroke.add(Offset(x, y), timeMs, pressure)

        /** The pen has lifted: the end taper goes on. */
        fun finish() = finishInkStroke(stroke, tuning)

        /** x, y, x, y … in page points. */
        fun points(): FloatArray = FloatArray(stroke.points.size * 2) { i -> stroke.points[i / 2].let { if (i % 2 == 0) it.x else it.y } }
        fun scales(): FloatArray = stroke.scales.toFloatArray()
        fun densities(): FloatArray = stroke.densities.toFloatArray()
        fun varies(): Boolean = stroke.pressureSensitive

        /** The pen's oval tip (#896): angle in page degrees and roundness, or empty for a round tip. */
        fun nib(): FloatArray = stroke.appearance.nib?.let { floatArrayOf(it.angleDeg, it.roundness) } ?: FloatArray(0)

        /** Draw on [canvas] with page point (0, 0) at ([originX], [originY]) and [scale] pixels a point. */
        fun draw(canvas: android.graphics.Canvas, originX: Float, originY: Float, scale: Float, pageHeightPt: Float) =
            paint(canvas, stroke, originX, originY, scale, pageHeightPt)
    }

    /**
     * Draw a saved stroke: [points] x, y … in page points with a width multiple each ([scales]) and
     * a pencil's density each ([densities], empty for solid ink), and the pen's oval tip ([nib],
     * angle and roundness as [Live.nib] gave them; empty for a round tip, as strokes saved before #896).
     */
    @JvmStatic fun saved(style: String, argb: Int, widthPt: Float, varies: Boolean, points: FloatArray, scales: FloatArray, densities: FloatArray, nib: FloatArray): Saved? {
        val n = points.size / 2
        if (n == 0) return null
        val tip = if (nib.size == 2 && nib[0].isFinite() && nib[1] in PEN_MIN_OVAL..1f) InkNib(nib[0], nib[1]) else null
        val stroke = InkStroke(0, appearance(style, argb, widthPt).copy(nib = tip), varies, InkShapeMode.Freehand)
        for (i in 0 until n) {
            stroke.points.add(Offset(points[2 * i], points[2 * i + 1]))
            stroke.scales.add(scales.getOrElse(i) { 1f })
        }
        if (densities.size == n) densities.forEach { stroke.densities.add(it) }
        return Saved(stroke)
    }

    /** A saved stroke ready to draw; its outline is kept after the first drawing. Use it from one thread. */
    class Saved internal constructor(internal val stroke: InkStroke)

    /** Draw [saved] with page point (0, 0) at ([originX], [originY]) and [scale] pixels a point. */
    @JvmStatic fun draw(canvas: android.graphics.Canvas, saved: Saved, originX: Float, originY: Float, scale: Float, pageHeightPt: Float) =
        paint(canvas, saved.stroke, originX, originY, scale, pageHeightPt)

    private fun paint(canvas: android.graphics.Canvas, stroke: InkStroke, originX: Float, originY: Float, scale: Float, pageHeightPt: Float) {
        if (stroke.points.isEmpty() || !(scale > 0f)) return
        val w = canvas.width.toFloat()
        val h = canvas.height.toFloat()
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(canvas), Size(w, h)) {
            drawInkStroke(
                runs = stroke.paths.runs(stroke),
                color = Color(stroke.appearance.argb),
                opacity = stroke.appearance.opacity,
                highlighter = stroke.appearance.style == InkStyle.Highlighter,
                origin = Offset(originX, originY),
                scale = scale,
                pageBoundsOnScreen = Rect(0f, 0f, w, h),
                pageHeightPt = pageHeightPt,
            )
        }
    }
}
