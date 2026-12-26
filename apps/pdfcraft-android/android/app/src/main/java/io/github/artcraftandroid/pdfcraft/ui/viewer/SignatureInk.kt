package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.geometry.Offset

/** The line drawn on the signature pad, and saved, at [width] px in [color] (ARGB). */
internal class SignatureInk(val width: Float, val color: Int) {
    private val line = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = this@SignatureInk.color
    }
    private val dot = Paint(line).apply { style = Paint.Style.FILL }

    /** One stroke as a curve through its points; a tap is a dot, as over or under an Arabic letter (#1275). */
    fun draw(canvas: android.graphics.Canvas, stroke: List<Offset>, dx: Float = 0f, dy: Float = 0f) {
        val first = stroke.firstOrNull() ?: return
        if (stroke.isDot(width)) {
            canvas.drawCircle(first.x + dx, first.y + dy, width * 0.75f, dot)
            return
        }
        val path = Path()
        path.moveTo(first.x + dx, first.y + dy)
        // each point pulls the curve towards it; the curve joins half way between points, so it has no corners
        for (i in 1 until stroke.lastIndex) {
            val a = stroke[i]
            val b = stroke[i + 1]
            path.quadTo(a.x + dx, a.y + dy, (a.x + b.x) / 2 + dx, (a.y + b.y) / 2 + dy)
        }
        val last = stroke.last()
        path.lineTo(last.x + dx, last.y + dy)
        canvas.drawPath(path, line)
    }

    /** The [strokes] as a transparent picture, cropped to the ink; null when nothing was drawn. */
    fun render(strokes: List<List<Offset>>): Bitmap? {
        val points = strokes.flatten()
        if (points.isEmpty()) return null
        val pad = width + 4f
        val left = points.minOf { it.x } - pad
        val top = points.minOf { it.y } - pad
        val w = (points.maxOf { it.x } + pad - left).toInt().coerceAtLeast(1)
        val h = (points.maxOf { it.y } + pad - top).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        for (s in strokes) draw(canvas, s, -left, -top)
        return bitmap
    }
}

/** Whether these points never left the spot they began on. */
private fun List<Offset>.isDot(width: Float): Boolean = all { (it - first()).getDistance() < width * 0.5f }

/** A signature cut out of a picture: ARGB [pixels], [width] across. */
internal class SignatureCutout(val pixels: IntArray, val width: Int, val height: Int)

/** Pixels across and down that the paper's brightness is measured over, at most this many each way. */
private const val PAPER_CELLS = 24

/**
 * The signature in a picture of [w] by [h] ARGB [pixels], without its paper and cropped to the ink;
 * null when there is none. The paper's brightness is measured around each spot, so a shadow over
 * part of it leaves no grey (#1275). A picture that is already see-through keeps its own pixels.
 */
internal fun cutOutSignature(pixels: IntArray, w: Int, h: Int): SignatureCutout? {
    if (w <= 0 || h <= 0 || pixels.size < w * h) return null
    val clear = pixels.count { (it ushr 24) < 32 }
    val out = if (clear > pixels.size / 20) pixels else withoutPaper(pixels, w, h)
    return cropToInk(out, w, h)
}

private fun light(p: Int): Int = (((p shr 16) and 0xFF) * 3 + ((p shr 8) and 0xFF) * 6 + (p and 0xFF)) / 10

private fun withoutPaper(pixels: IntArray, w: Int, h: Int): IntArray {
    val cell = maxOf(8, (maxOf(w, h) + PAPER_CELLS - 1) / PAPER_CELLS)
    val cols = (w + cell - 1) / cell
    val rows = (h + cell - 1) / cell
    // the paper in each cell: brighter than 4 in 5 of its pixels, since writing covers little of it
    val paper = FloatArray(cols * rows)
    val counts = IntArray(256)
    fun brightest(share: Float): Int {
        var left = (counts.sum() * share).toInt()
        for (v in 255 downTo 0) {
            left -= counts[v]
            if (left < 0) return v
        }
        return 0
    }
    val all = IntArray(256)
    for (r in 0 until rows) for (c in 0 until cols) {
        counts.fill(0)
        for (y in r * cell until minOf(h, (r + 1) * cell)) for (x in c * cell until minOf(w, (c + 1) * cell)) counts[light(pixels[y * w + x])]++
        paper[r * cols + c] = brightest(0.2f).toFloat()
        for (v in 0..255) all[v] += counts[v]
    }
    // a cell filled with ink has no paper to measure: none counts as darker than a deep shadow
    all.copyInto(counts)
    val floor = brightest(0.1f) * 0.45f
    for (i in paper.indices) paper[i] = maxOf(paper[i], floor, 1f)
    val out = IntArray(w * h)
    for (y in 0 until h) {
        val fy = ((y + 0.5f) / cell - 0.5f).coerceIn(0f, (rows - 1).toFloat())
        val r0 = fy.toInt()
        val r1 = minOf(r0 + 1, rows - 1)
        val ty = fy - r0
        for (x in 0 until w) {
            val fx = ((x + 0.5f) / cell - 0.5f).coerceIn(0f, (cols - 1).toFloat())
            val c0 = fx.toInt()
            val c1 = minOf(c0 + 1, cols - 1)
            val tx = fx - c0
            val above = paper[r0 * cols + c0] * (1 - tx) + paper[r0 * cols + c1] * tx
            val below = paper[r1 * cols + c0] * (1 - tx) + paper[r1 * cols + c1] * tx
            val p = pixels[y * w + x]
            val ratio = light(p) / (above * (1 - ty) + below * ty)
            // paper becomes transparent, ink keeps its strength
            val a = ((0.88f - ratio) / 0.4f * 255).toInt().coerceIn(0, 255)
            out[y * w + x] = (a shl 24) or (p and 0xFFFFFF)
        }
    }
    return out
}

/** The part of the picture that holds ink, with a little room around it; specks alone in a row or column don't count. */
private fun cropToInk(pixels: IntArray, w: Int, h: Int): SignatureCutout? {
    val across = IntArray(w)
    val down = IntArray(h)
    for (y in 0 until h) for (x in 0 until w) if ((pixels[y * w + x] ushr 24) > 96) {
        across[x]++
        down[y]++
    }
    val left = across.indexOfFirst { it > 1 }
    val top = down.indexOfFirst { it > 1 }
    if (left < 0 || top < 0) return null
    val room = 2 + maxOf(w, h) / 100
    val x0 = (left - room).coerceAtLeast(0)
    val y0 = (top - room).coerceAtLeast(0)
    val x1 = (across.indexOfLast { it > 1 } + room + 1).coerceAtMost(w)
    val y1 = (down.indexOfLast { it > 1 } + room + 1).coerceAtMost(h)
    val out = IntArray((x1 - x0) * (y1 - y0))
    for (y in y0 until y1) pixels.copyInto(out, (y - y0) * (x1 - x0), y * w + x0, y * w + x1)
    return SignatureCutout(out, x1 - x0, y1 - y0)
}
