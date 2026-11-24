package org.folioscan.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import kotlin.math.*

/** Recheck a still whose inferred border extends beyond the photo and would severely stretch it. */
internal object OverlapCrop {
    const val REVIEW = Store.FULL + ",review"
    const val RECOVERED = ",recovered"

    @JvmStatic fun suspect(p: IntArray, w: Int, h: Int): Boolean {
        // Measure opposing edges in sensor pixels. A long, narrow receipt has similar opposite edges.
        val outside = (0..3).any {
            p[2 * it] !in -w / 100..w + w / 100 || p[2 * it + 1] !in -h / 100..h + h / 100
        }
        return outside && unequalOppositeEdges(p, 4.0)
    }

    @JvmStatic fun recheckImport(crop: String, width: Int, height: Int): Boolean {
        if (crop.endsWith(RECOVERED) || crop == REVIEW) return false
        val q = Images.corners(crop)
        val nearEdge = q.any { it < .03f || it > .97f }
        return nearEdge && unequalOppositeEdges(ScannerBounds.pixels(q, width, height), 2.5)
    }

    @JvmStatic fun reconcile(working: String, original: String?): String {
        if (original == null || original == REVIEW) return REVIEW
        if (original.endsWith(RECOVERED)) return original
        val a = Images.corners(working)
        val b = Images.corners(original)
        return if (a.indices.all { abs(a[it] - b[it]) <= .03f }) working else REVIEW
    }

    private fun unequalOppositeEdges(p: IntArray, ratio: Double): Boolean {
        val lengths = DoubleArray(4) { i ->
            val j = (i + 1) % 4
            hypot((p[2 * i] - p[2 * j]).toDouble(), (p[2 * i + 1] - p[2 * j + 1]).toDouble())
        }
        return (0..1).any { max(lengths[it], lengths[it + 2]) > ratio * min(lengths[it], lengths[it + 2]) }
    }

    @JvmStatic fun enabled(context: Context) =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).sheetCheck

    @JvmStatic fun check(context: Context, bitmap: Bitmap, primary: FloatArray, w: Int, h: Int): String {
        val enabled = enabled(context)
        val result = if (!enabled) Images.encode(primary) else {
            val recovered = recover(context, bitmap, primary)
            if (recovered == null) REVIEW else Images.encode(BorderGeometry.trim(recovered, w, h, 5f)) + RECOVERED
        }
        Diag.event(DiagArea.Scan, "still_border_check", "sheet_check" to enabled,
            "decision" to when {
                !enabled -> "disabled"
                result == REVIEW -> "review"
                else -> "recovered"
            })
        return result
    }

    private fun bounds(p: FloatArray) = RectF(p[0], p[1], p[0], p[1]).apply {
        for (i in 1..3) {
            left = min(left, p[2 * i])
            right = max(right, p[2 * i])
            top = min(top, p[2 * i + 1])
            bottom = max(bottom, p[2 * i + 1])
        }
    }

    private fun recover(context: Context, source: Bitmap, primary: FloatArray): FloatArray? {
        val w = source.width
        val h = source.height
        val q = FloatArray(8) { primary[it] * if (it % 2 == 0) w else h }
        // Aim the second observation halfway back toward the photo centre. One bad corner
        // can move the primary box, so never accept geometry from this partial view alone.
        val window = bounds(q)
        window.offset((w * .5f - window.centerX()) * .5f, (h * .5f - window.centerY()) * .5f)
        val seed = observe(context, source, Matrix(), window) ?: return null
        val clipped = (0..3).singleOrNull { clippedEdge(seed, it, window) } ?: return null
        val a = (clipped + 2) % 4
        val b = (a + 1) % 4
        val angle = atan2(seed[2 * b + 1] - seed[2 * a + 1], seed[2 * b] - seed[2 * a])
        val axes = Matrix().apply { setRotate(-Math.toDegrees(angle.toDouble()).toFloat()) }
        val first = refine(context, source, seed, axes, .15f) ?: return null
        val second = refine(context, source, seed, axes, .30f) ?: return null
        val shortEdge = (0..3).minOf { distance(first, it, first, (it + 1) % 4) }
        val tolerance = shortEdge * .12f
        if ((0..3).any { distance(first, it, second, it) > tolerance } ||
            (0..3).none { distance(seed, it, first, it) <= tolerance }) return null
        // A wrong seed can straddle two sheets. Confirm the same four physical corners again
        // with a different orientation and a window based entirely on the new page.
        val turned = Matrix(axes).apply { postRotate(90f) }
        val confirmed = refine(context, source, first, turned, .35f) ?: return null
        if ((0..3).any { distance(first, it, confirmed, it) > tolerance }) return null
        val normalized = FloatArray(8) { (first[it] + second[it]) * .5f / if (it % 2 == 0) w else h }
        return normalized.takeIf(Images::valid)
    }

    private fun clippedEdge(seed: FloatArray, i: Int, window: RectF): Boolean {
        val start = 2 * i
        val end = 2 * ((i + 1) % 4)
        val dx = window.width() * .02f
        val dy = window.height() * .02f
        return closeToBorder(seed[start], seed[end], window.left, dx) ||
            closeToBorder(seed[start], seed[end], window.right, dx) ||
            closeToBorder(seed[start + 1], seed[end + 1], window.top, dy) ||
            closeToBorder(seed[start + 1], seed[end + 1], window.bottom, dy)
    }

    private fun closeToBorder(a: Float, b: Float, border: Float, tolerance: Float) =
        abs(a - border) < tolerance && abs(b - border) < tolerance

    // Every accepted vertex must be observable, away from synthetic cut edges.
    private fun refine(context: Context, source: Bitmap, anchor: FloatArray,
                       orientation: Matrix, margin: Float): FloatArray? {
        val view = bounds(anchor.clone().also { orientation.mapPoints(it) })
        view.inset(-view.width() * margin, -view.height() * margin)
        val found = observe(context, source, orientation, view) ?: return null
        val local = found.clone().also { orientation.mapPoints(it) }
        view.inset(view.width() * .025f, view.height() * .025f)
        for (i in 0..3) {
            if (!view.contains(local[2 * i], local[2 * i + 1]) ||
                found[2 * i] !in 0f..source.width.toFloat() ||
                found[2 * i + 1] !in 0f..source.height.toFloat()) return null
        }
        val offset = (0..3).minBy { k ->
            (0..3).sumOf { i -> distance(anchor, i, found, (i + k) % 4).toDouble() }
        }
        return FloatArray(8) { found[(it + 2 * offset) % 8] }
    }

    private fun distance(p: FloatArray, i: Int, q: FloatArray, j: Int) =
        hypot(p[2 * i] - q[2 * j], p[2 * i + 1] - q[2 * j + 1])

    /** Return source-pixel vertices for a bounded, rotated detector input. */
    private fun observe(context: Context, source: Bitmap, axes: Matrix, window: RectF): FloatArray? {
        if (min(window.width(), window.height()) < 16f) return null
        val scale = min(1f, 1400f / max(window.width(), window.height()))
        val w = (window.width() * scale).roundToInt()
        val h = (window.height() * scale).roundToInt()
        if (w < 8 || h < 8) return null
        val transform = Matrix(axes).apply {
            postTranslate(-window.left, -window.top)
            postScale(w / window.width(), h / window.height())
        }
        val inverse = Matrix()
        if (!transform.invert(inverse)) return null
        val work = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(work)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(source, transform, Paint(Paint.FILTER_BITMAP_FLAG))
            val points = LearnedCorners.importPlane(context, work) ?: return null
            return FloatArray(8) { points[it].toFloat() }.also { inverse.mapPoints(it) }
        } finally { work.recycle() }
    }
}
